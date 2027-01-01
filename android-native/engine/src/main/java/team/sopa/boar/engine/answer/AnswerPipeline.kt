package team.sopa.boar.engine.answer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.Sampling
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.rag.Compress
import team.sopa.boar.engine.rag.ConversationHistory
import team.sopa.boar.engine.rag.RagPure
import team.sopa.boar.engine.rag.WholePassages

/** One question for the default answer path. */
data class AnswerRequest(
    val query: String,
    val systemPrompt: String?,
    val styleReminder: String? = null,
    val maxTokens: Int = 512,
    val history: ConversationHistory? = null,
    /** Advanced tweak; off by default (EngineTweaks.thinking). */
    val enableThinking: Boolean = false,
    /** A question about the user's files ([PersonalFiles.request]): whole parts, the files-only instruction, [notFoundText]. */
    val filesOnly: Boolean = false,
    /** The context the model was opened with (n_ctx), which whole parts must fit next to the prompt and the answer. */
    val contextSize: Int? = null,
    /** [filesOnly]'s answer when the search found nothing: written as is, without the model. */
    val notFoundText: String = PersonalFiles.NOT_FOUND,
    /** [filesOnly]'s list of the user's switched-on files (OwnFiles.note), so "which files do I have?" has an answer. */
    val filesNote: String? = null,
)

enum class AnswerStage { RETRIEVING, THINKING, GENERATING }

sealed interface AnswerEvent {
    data class Stage(val stage: AnswerStage) : AnswerEvent
    /** The passages the model will read, numbered [1]..[n] in this order, with what compression saved. */
    data class Sources(val chunks: List<Chunk>, val retrievalMs: Double, val tokensBefore: Int, val tokensAfter: Int) : AnswerEvent
    data class Piece(val text: String) : AnswerEvent
    data class Done(
        /** The model's full text (thinking included, as the TS stores it). */
        val text: String,
        val sources: List<Chunk>,
        val taskType: String,
        val retrieved: Boolean,
        val retrievalMs: Double?,
        val tokensBefore: Int?,
        val tokensAfter: Int?,
        val promptFormat: String,
        val metrics: GenerationMetrics?,
        /** Personal Files found nothing: the answer is the fixed line, and no model ran. */
        val notFound: Boolean = false,
    ) : AnswerEvent
}

/**
 * The default answer path, the one the Android app runs when neither Deep Research nor adaptive routing is on
 * (ChatScreen's runFixedModelChat, and the eval's fixed-model plan in src/routing/executor.ts): classify; retrieve
 * and keep the answering sentences unless the task needs no documents; then generate with the model's own chat
 * template (a hand-built prompt with stop words only for a model without one). Same prompts as the TS (golden tests).
 */
class AnswerPipeline(
    private val session: TextModel,
    /** retrieve(query, topK): Retriever.retrieve on the phone. */
    private val retrieve: (String, Int) -> List<Chunk>,
    /** classifyTask: the task type's name ("lookup", "greeting", …). */
    private val classify: (String) -> String,
    /** isRetrievalIrrelevant for a task type name. */
    private val retrievalIrrelevant: (String) -> Boolean,
    private val clock: () -> Double = { System.nanoTime() / 1e6 },
    /**
     * The passages the model reads, from what the search found (query, found, task type). Null: today's
     * [Compress.forAnswer] (SearchArm.D). The chat sets it for S1 (MoreOfArticle.contextFor), as StagedAnswer's.
     */
    private val context: ((String, List<Chunk>, String) -> Compress.Result)? = null,
) {
    fun answer(req: AnswerRequest): Flow<AnswerEvent> = flow {
        val task = classify(req.query)
        var sources: List<Chunk> = emptyList()
        var retrievalMs: Double? = null
        var before: Int? = null
        var after: Int? = null
        var searchedFor: String? = null
        // The search itself came back empty (not a passage Compress then left out for the prompt's budget).
        var foundNone = false
        // A question to BOAR about itself searches its guide even as a "conversation" (X6, 1 Dec).
        // A question on the user's files always reads them: "According to my health plan, how much is a dentist visit?" was
        // taken as a sum and answered without the file, with an invented price (desktop, 31 Dec).
        val retrieved = req.filesOnly || !retrievalIrrelevant(task) || team.sopa.boar.engine.rag.BoarPack.searchesAnyway(req.query)
        if (retrieved) {
            emit(AnswerEvent.Stage(AnswerStage.RETRIEVING))
            val t0 = clock()
            // A follow-up ("What did he publish?") is searched with the previous question (FollowUp).
            val found = FollowUp.search(req.query, req.history, { c: Chunk -> "${c.title} ${c.body}" }) { retrieve(it, ANSWER_CONTEXT_CHUNKS) }
            searchedFor = found.searchedFor
            foundNone = found.chunks.isEmpty()
            // Only the sentences that answer: a shorter prompt brings the first word sooner. Personal Files sends the
            // user's parts whole while they fit (WholePassages).
            val c = if (req.filesOnly) WholePassages.fit(found.searchedFor, found.chunks, req.contextSize ?: FALLBACK_CONTEXT, promptTokens(req), req.maxTokens)
            else LabRanges.shortened(found.chunks, AnswerLanguage.of(req.query) == AnswerLanguage.Lang.PT) { context?.invoke(found.searchedFor, it, task) ?: Compress.forAnswer(found.searchedFor, it, task) }
            retrievalMs = clock() - t0
            sources = c.chunks
            before = c.tokensBefore
            after = c.tokensAfter
            emit(AnswerEvent.Sources(sources, retrievalMs, c.tokensBefore, c.tokensAfter))
            // Nothing in the user's files: the fixed line, never an answer from memory.
            if (req.filesOnly && sources.isEmpty()) {
                emit(AnswerEvent.Piece(req.notFoundText))
                emit(AnswerEvent.Done(req.notFoundText, sources, task, true, retrievalMs, before, after, "none", null, notFound = true))
                return@flow
            }
        }
        emit(AnswerEvent.Stage(AnswerStage.THINKING))
        // The search ran and found nothing: the note that the library has nothing on it (NothingRelevant).
        val nothingFound = retrieved && foundNone && sources.isEmpty() && !req.filesOnly && team.sopa.boar.engine.rag.NothingRelevant.enabled
        val missing = if (nothingFound) team.sopa.boar.engine.rag.NothingRelevant.declinedWords(searchedFor ?: req.query) else emptyList()
        // A health or first-aid question: the note asks for well-established guidance and medical help instead.
        val healthNote = nothingFound && team.sopa.boar.engine.rag.NothingRelevant.healthNote(req.query, searchedFor ?: req.query)
        val useTemplate = session.hasChatTemplate
        // A plain summary of the files has nothing to look for: it isn't offered the not-found line.
        val whole = req.filesOnly && PersonalFiles.summaryOfWhole(req.query)
        fun sent(text: String) = if (whole) PersonalFiles.withoutNotFound(text) else text
        val (prompt, stops) = if (useTemplate) {
            val messages = RagPure.assembleChatMessages(req.query, sources, req.systemPrompt, req.history, req.styleReminder, req.filesOnly, req.filesNote, nothingFound = nothingFound, nothingFoundWords = missing, nothingFoundHealth = healthNote).map { ChatMessage(it.role, sent(it.content)) }
            // llama.rn left enable_thinking at the template's default (on); here it's the user's tweak, off by default,
            // so a thinking model doesn't spend the answer's token cap reasoning.
            val f = session.formatChat(messages, enableThinking = req.enableThinking)
            f.prompt to f.stops
        } else {
            sent(RagPure.assemblePrompt(req.query, sources, req.systemPrompt, req.history, req.styleReminder, req.filesOnly, req.filesNote, nothingFound = nothingFound, nothingFoundWords = missing, nothingFoundHealth = healthNote)) to DEFAULT_STOP_SEQUENCES
        }
        val text = StringBuilder()
        var metrics: GenerationMetrics? = null
        var first = true
        session.generate(prompt, Sampling(nPredict = req.maxTokens, temperature = AnswerTemperature.current, stops = stops)).collect { e ->
            when (e) {
                is GenerationEvent.Piece -> {
                    if (first) { first = false; emit(AnswerEvent.Stage(AnswerStage.GENERATING)) }
                    text.append(e.text)
                    emit(AnswerEvent.Piece(e.text))
                }
                is GenerationEvent.Done -> metrics = e.metrics
            }
        }
        emit(AnswerEvent.Done(text.toString(), sources, task, retrieved, retrievalMs, before, after, if (useTemplate) "chat-template" else "plain", metrics))
    }

    /** The prompt without its passages, estimated as the plain prompt plus the files-only instruction and its heading. */
    private fun promptTokens(req: AnswerRequest): Int =
        Compress.approxTokens(RagPure.assemblePrompt(req.query, emptyList(), req.systemPrompt, req.history, req.styleReminder, filesNote = req.filesNote) +
            RagPure.FILES_ONLY_INSTRUCTION + "Context:\n\n")

    companion object {
        /** The smallest context BOAR opens (EngineTweaks.contextSizeForRam), for a model that doesn't say its own. */
        const val FALLBACK_CONTEXT = 2048
        /** Passages retrieved per answer (src/rag/pure.ts ANSWER_CONTEXT_CHUNKS). */
        const val ANSWER_CONTEXT_CHUNKS = 4
        /** Turn ends for the hand-built prompt only (src/inference/LlamaEngine.ts DEFAULT_STOP_SEQUENCES). */
        val DEFAULT_STOP_SEQUENCES = listOf("\nUser:", "\n\nUser:", "\nQuestion:", "\n\nQuestion:")
    }
}
