package team.sopa.boar.engine.answer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.Sampling
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.rag.Compress
import team.sopa.boar.engine.rag.ConversationHistory
import team.sopa.boar.engine.rag.RagPure

/** The steps of a staged answer, in the order they run. */
enum class StagedStep { SOURCES, ANSWER, CHECK }

/** A sentence from a source that answers the question, shown before the model writes: [source] is its index in the sources. */
data class KeyFact(val source: Int, val sentence: String)

/**
 * When each step happened, in ms from the start of the staged answer (the model load included). Null: it didn't run.
 * The answer's first piece and its end keep the names "introFirst" and "introDone", as saved receipts and eval rows have
 * them (an answer saved before Dec 1 may also have "research" and "detailsFirst", from the details turn since removed).
 */
data class StageTimes(
    val sourcesMs: Double? = null,
    val modelReadyMs: Double? = null,
    val introFirstMs: Double? = null,
    val introDoneMs: Double? = null,
    val totalMs: Double? = null,
) {
    fun toMap(): Map<String, Double> = listOfNotNull(
        sourcesMs?.let { "sources" to it }, modelReadyMs?.let { "model" to it }, introFirstMs?.let { "introFirst" to it },
        introDoneMs?.let { "introDone" to it }, totalMs?.let { "total" to it },
    ).toMap()
}

data class StagedRequest(
    val query: String,
    val systemPrompt: String?,
    /** Succinct's style line, for an answer kept short: written within [StagedAnswer.INTRO_TOKENS]. */
    val shortReminder: String?,
    /**
     * The picked style's line (Detailed's): the whole answer in one generation, at [maxTokens]. Null: the answer is kept
     * short ([shortReminder]; Succinct, or a health question under Detailed).
     */
    val styleReminder: String?,
    val maxTokens: Int,
    val history: ConversationHistory? = null,
    val enableThinking: Boolean = false,
    /**
     * A note the model reads with the sources, in the files note's place: this phone's plugins for a question to BOAR
     * about itself (PluginsNote; adam, 1 Dec). Null: none.
     */
    val note: String? = null,
)

sealed interface StagedEvent {
    data class Step(val step: StagedStep) : StagedEvent
    /** What the search found, before any model runs: the passages ([1]..[n]) and the sentences that answer best. */
    data class Cards(val sources: List<Chunk>, val keyFacts: List<KeyFact>, val retrievalMs: Double) : StagedEvent
    data class Piece(val step: StagedStep, val text: String) : StagedEvent
    /**
     * The short answer so far is dropped and written again with the whole budget (a model that reasons first spent the
     * short budget on its reasoning): clear what's shown.
     */
    data object Restart : StagedEvent
    /** Numbers in the answer that no source (nor the question) has. */
    data class Checked(val unsupported: List<String>) : StagedEvent
    data class Done(
        /** The answer as saved, thinking left out. */
        val text: String,
        val sources: List<Chunk>,
        val keyFacts: List<KeyFact>,
        val unsupported: List<String>?,
        val times: StageTimes,
        val retrievalMs: Double?,
        val metrics: GenerationMetrics?,
        /** The model couldn't be loaded: the cards are all there is. */
        val noModel: Boolean = false,
        /** Stop was pressed: what was shown so far is the answer. */
        val stopped: Boolean = false,
    ) : StagedEvent
}

/**
 * Boar Staged answers: the sources show first, and Stop keeps whatever is on screen. SOURCES: search and the sentences
 * that answer, before the model is loaded. ANSWER: one generation, the picked style's whole answer (Detailed: a direct
 * answer, then only the detail the sources support), or Succinct's two or three sentences. CHECK: each number written
 * must be in a source (in code, no second model).
 *
 * Until Dec 1 a Detailed answer took two turns: a short intro, a second search, then a "details" turn reading the intro
 * back. A desktop benchmark (arm D, adam 1 Dec) found one generation with the Detailed prompt never worse, half the
 * words and time, and fewer confidently wrong answers; so the details turn is gone and Detailed is one answer.
 */
class StagedAnswer(
    private val retrieve: (String, Int) -> List<Chunk>,
    private val classify: (String) -> String,
    private val retrievalIrrelevant: (String) -> Boolean,
    private val clock: () -> Double = { System.nanoTime() / 1e6 },
    /**
     * The passages the model reads, from what the search found (query, found, task type), as AnswerPipeline's. Null:
     * today's [Compress.forAnswer] (SearchArm.D, the prompt byte for byte as before). S1: MoreOfArticle.contextFor.
     */
    private val context: ((String, List<Chunk>, String) -> Compress.Result)? = null,
) {
    fun answer(req: StagedRequest, load: suspend () -> TextModel?, shouldStop: () -> Boolean): Flow<StagedEvent> = flow {
        val t0 = clock()
        fun now() = clock() - t0
        var times = StageTimes()
        val task = classify(req.query)
        var sources: List<Chunk> = emptyList()
        /** [sources] as the model reads them. */
        var given: List<Chunk> = emptyList()
        var keyFacts: List<KeyFact> = emptyList()
        var retrievalMs: Double? = null
        var searchedFor: String? = null
        // The search itself came back empty (not a passage Compress then left out for the prompt's budget).
        var foundNone = false
        // A question to BOAR about itself searches its guide even as a "conversation" (X6, 1 Dec).
        val searched = !retrievalIrrelevant(task) || team.sopa.boar.engine.rag.BoarPack.searchesAnyway(req.query)
        if (searched) {
            emit(StagedEvent.Step(StagedStep.SOURCES))
            val found = FollowUp.search(req.query, req.history, { c: Chunk -> "${c.title} ${c.body}" }) { retrieve(it, AnswerPipeline.ANSWER_CONTEXT_CHUNKS) }
            searchedFor = found.searchedFor
            foundNone = found.chunks.isEmpty()
            // A user's results come with BOAR's marks against their ranges; the sources shown leave out what the model is told.
            given = LabRanges.shortened(found.chunks, AnswerLanguage.of(req.query) == AnswerLanguage.Lang.PT) { context?.invoke(found.searchedFor, it, task) ?: Compress.forAnswer(found.searchedFor, it, task) }.chunks
            sources = given.map { it.copy(body = LabRanges.shown(it.body)) }
            keyFacts = keyFacts(found.searchedFor, sources)
            retrievalMs = now()
            times = times.copy(sourcesMs = retrievalMs)
            emit(StagedEvent.Cards(sources, keyFacts, retrievalMs))
        }
        fun done(text: String, metrics: GenerationMetrics?, unsupported: List<String>?, noModel: Boolean = false) =
            StagedEvent.Done(text, sources, keyFacts, unsupported, times.copy(totalMs = now()), retrievalMs, metrics, noModel, shouldStop())
        if (shouldStop()) { emit(done("", null, null)); return@flow }

        emit(StagedEvent.Step(StagedStep.ANSWER))
        val session = load()
        times = times.copy(modelReadyMs = now())
        if (session == null) { emit(done("", null, null, noModel = true)); return@flow }
        // The picked style's whole answer at its budget (the same prompt as AnswerPipeline's), or Succinct's short one.
        val whole = req.styleReminder != null
        val budget = if (whole) req.maxTokens else INTRO_TOKENS.coerceAtMost(req.maxTokens)
        // The search ran and found nothing: the note that the library has nothing on it (NothingRelevant).
        val nothingFound = searched && foundNone && sources.isEmpty() && team.sopa.boar.engine.rag.NothingRelevant.enabled
        val missing = if (nothingFound) team.sopa.boar.engine.rag.NothingRelevant.declinedWords(searchedFor ?: req.query) else emptyList()
        // A health or first-aid question: the note asks for well-established guidance and medical help instead.
        val healthNote = nothingFound && team.sopa.boar.engine.rag.NothingRelevant.healthNote(req.query, searchedFor ?: req.query)
        val written = StringBuilder()
        var metrics = generate(session, prompt(session, req.query, given, req.systemPrompt, req.history, req.styleReminder ?: req.shortReminder, req.enableThinking, note = req.note, nothingFound = nothingFound, missing = missing, health = healthNote), budget) { piece ->
            if (times.introFirstMs == null) times = times.copy(introFirstMs = now())
            written.append(piece)
            emit(StagedEvent.Piece(StagedStep.ANSWER, piece))
        }
        var text = AnswerText.stripThinking(written.toString()).trim()
        // Only reasoning came back within the short budget (LFM2.5 spent the 160 tokens inside <think>, X6, Nov 10):
        // write it again with the whole budget.
        if (text.isEmpty() && written.isNotBlank() && budget < req.maxTokens && !shouldStop()) {
            emit(StagedEvent.Restart)
            written.setLength(0)
            metrics = generate(session, prompt(session, req.query, given, req.systemPrompt, req.history, req.shortReminder, req.enableThinking, note = req.note, nothingFound = nothingFound, missing = missing, health = healthNote), req.maxTokens) { piece ->
                written.append(piece)
                emit(StagedEvent.Piece(StagedStep.ANSWER, piece))
            }
            text = AnswerText.stripThinking(written.toString()).trim()
        }
        // After a retry too, so the answer's end is the written answer's (CodeRabbit).
        times = times.copy(introDoneMs = now())

        var unsupported: List<String>? = null
        if (text.isNotEmpty() && sources.isNotEmpty()) {
            emit(StagedEvent.Step(StagedStep.CHECK))
            unsupported = unsupportedNumbers(text, sources.map { "${it.title}\n${it.body}" } + req.query)
            emit(StagedEvent.Checked(unsupported))
        }
        emit(done(text, metrics, unsupported))
    }

    private suspend fun generate(session: TextModel, p: Pair<String, List<String>>, maxTokens: Int, onPiece: suspend (String) -> Unit): GenerationMetrics? {
        var metrics: GenerationMetrics? = null
        session.generate(p.first, Sampling(nPredict = maxTokens, temperature = AnswerTemperature.current, stops = p.second)).collect { e ->
            when (e) {
                is GenerationEvent.Piece -> onPiece(e.text)
                is GenerationEvent.Done -> metrics = e.metrics
            }
        }
        return metrics
    }

    private suspend fun prompt(session: TextModel, query: String, sources: List<Chunk>, systemPrompt: String?, history: ConversationHistory?, reminder: String?, thinking: Boolean,
                               note: String? = null, nothingFound: Boolean = false, missing: List<String> = emptyList(), health: Boolean = false): Pair<String, List<String>> =
        if (session.hasChatTemplate) {
            val f = session.formatChat(RagPure.assembleChatMessages(query, sources, systemPrompt, history, reminder, filesNote = note, nothingFound = nothingFound, nothingFoundWords = missing, nothingFoundHealth = health).map { ChatMessage(it.role, it.content) }, enableThinking = thinking)
            f.prompt to f.stops
        } else RagPure.assemblePrompt(query, sources, systemPrompt, history, reminder, filesNote = note, nothingFound = nothingFound, nothingFoundWords = missing, nothingFoundHealth = health) to AnswerPipeline.DEFAULT_STOP_SEQUENCES

    companion object {
        /** A short answer's cap: Succinct's two or three sentences with room to finish one. */
        const val INTRO_TOKENS = 160

        const val KEY_FACTS = 3
        private const val KEY_FACT_CHARS = 280
        /**
         * One source's line for the "+N sources" list (adam, Nov 10): its best answering sentence, or its first sentence
         * when none holds a word of the question; cut like the key facts.
         */
        fun factOf(query: String, source: Chunk): String = fact(query, fileOnly(source))

        /** A quote is the source's own words, never BOAR's marks on a user's results (LabRanges). */
        private fun fileOnly(c: Chunk) = c.copy(body = LabRanges.fileText(c.body))

        private fun fact(query: String, source: Chunk): String {
            val best = Compress.scoreSentences(query, listOf(source)).filter { it.score > 0 }.maxByOrNull { it.score }
            val text = if (Compress.splitSentences(source.body).isEmpty()) source.body.trim() else withHeading(source, best?.position ?: 0)
            return cut(text)
        }

        private fun cut(t: String) = if (t.length > KEY_FACT_CHARS) t.take(KEY_FACT_CHARS).trimEnd() + "…" else t

        private const val HEADING_WORDS = 2
        /** A list number alone ("1.", "2)") is not a word: a heading before a numbered list still takes the item after it. */
        private val LIST_NUMBER = Regex("\\(?\\d{1,3}[.)]")
        private fun words(t: String) = t.split(Regex("\\s+")).count { w -> w.any { it.isLetterOrDigit() } && !LIST_NUMBER.matches(w) }

        /**
         * The sentence at [position] of [source], or, when it is a heading of at most [HEADING_WORDS] words ("Objectives"), the
         * heading with the sentences after it until there is more than a heading (F3, Dec 13: a PDF's card quoted only its heading).
         */
        private fun withHeading(source: Chunk, position: Int): String {
            val all = Compress.splitSentences(source.body)
            var text = all.getOrNull(position)?.trim() ?: return source.body.trim()
            var next = position + 1
            while (words(text) <= HEADING_WORDS && next < all.size) {
                val sep = if (next == position + 1 && text.last().isLetterOrDigit()) ": " else " "
                text += sep + all[next++].trim()
            }
            return text
        }

        /**
         * The quote cards for any answer's sources (adam, Dec 13: one cards style for every answer): the [keyFacts], then every
         * other source behind "+N sources" with its best sentence ([factOf]). Staged builds the same from its own sources.
         */
        fun cards(query: String, sources: List<Chunk>): Pair<List<KeyFact>, List<KeyFact>> {
            val facts = keyFacts(query, sources)
            val shown = facts.map { it.source }.toSet()
            return facts to sources.indices.filter { it !in shown }.map { KeyFact(it, factOf(query, sources[it])) }
        }

        /** The best answering sentence of each source, best first, at most [KEY_FACTS]; none when no word of the question is in it. */
        fun keyFacts(query: String, sources: List<Chunk>): List<KeyFact> = facts(query, sources.map(::fileOnly))

        private fun facts(query: String, sources: List<Chunk>): List<KeyFact> =
            Compress.scoreSentences(query, sources).filter { it.score > 0 }
                .groupBy { it.chunkIndex }.values.map { s -> s.maxBy { it.score } }
                .sortedByDescending { it.score }.take(KEY_FACTS)
                .map { KeyFact(it.chunkIndex, cut(withHeading(sources[it.chunkIndex], it.position))) }

        private val NUMBER = Regex("\\d[\\d,.]*\\d|\\d")
        private val CITATION = Regex("\\[\\d+(?:\\s*[,–-]\\s*\\d+)*]")
        private val LIST_MARK = Regex("(?m)^\\s*\\d+[.)]\\s")

        /**
         * The numbers in [text] that none of [evidence] has (Commonplace's check, done in code): "1,200" and "1200" match.
         * Citations, list numbers and numbers up to 10 are left out (counts like "3 steps" are the model's own wording).
         */
        fun unsupportedNumbers(text: String, evidence: List<String>): List<String> {
            fun norm(n: String) = n.trimEnd('.', ',').replace(",", "")
            val known = evidence.flatMap { e -> NUMBER.findAll(e).map { norm(it.value) } }.toSet()
            val values by lazy { evidence.flatMap { e -> NUMBER.findAll(e).mapNotNull { valueOf(it.value.trimEnd('.', ',')) } } }
            val body = text.replace(CITATION, " ").replace(LIST_MARK, " ")
            return NUMBER.findAll(body)
                // Small counts are the model's own wording ("3 steps"), unless a scale word makes them big ("1.5 million").
                .filter { m -> norm(m.value).toDoubleOrNull()?.let { it > 10 } ?: true || SCALE.containsMatchIn(body.substring(m.range.last + 1)) }
                .filter { m -> norm(m.value) !in known && !scaledMatch(m, body, values) }
                .map { it.value.trimEnd('.', ',') }.distinct().toList()
        }

        /** A scale word right after a number: "146 million", "1,5 bilhão", "200 mil". */
        private val SCALE = Regex("""^\s*(thousand|million|millions|billion|billions|trillion|mil|milhão|milhao|milhões|milhoes|bilhão|bilhao|bilhões|bilhoes|trilhão|trilhões)(?![\p{L}])""", RegexOption.IGNORE_CASE)

        /**
         * "146 million" against a source's 146,119,928 (t9 0400 item 3: flagged on the F3): a figure written with a scale
         * word is backed when some source number, at that scale, rounds to it at the digits stated ("146", "1.5", "1,5").
         */
        private fun scaledMatch(m: MatchResult, body: String, values: List<Double>): Boolean {
            val word = SCALE.find(body.substring(m.range.last + 1))?.groupValues?.get(1)?.lowercase() ?: return false
            val scale = when {
                word == "thousand" || word == "mil" -> 1e3
                word.startsWith("mil") -> 1e6
                word.startsWith("bil") -> 1e9
                else -> 1e12
            }
            val raw = m.value.trimEnd('.', ',')
            // The scale word says the mark (validator R-B6: "1.234 million" was read 1,234 million, a 1000x accept):
            // English "million" takes a decimal dot ("1.234 million", "1,500 million" in thousands), Portuguese "milhões"
            // a decimal comma ("1,234 milhões", "1.500 milhões" in thousands).
            val ptWord = word != "thousand" && word != "million" && word != "millions" && word != "billion" && word != "billions" && word != "trillion"
            val decimalMark = if (ptWord) ',' else '.'
            val single = raw.count { it == '.' || it == ',' } == 1
            val dec = single && raw.contains(decimalMark)
            val stated = (if (dec) raw.replace(if (ptWord) "." else ",", "").replace(',', '.') else raw.replace(",", "").replace(".", "")).toDoubleOrNull() ?: return false
            val places = if (dec) raw.length - raw.indexOf(decimalMark) - 1 else 0
            val f = Math.pow(10.0, places.toDouble())
            return values.any { v -> Math.round(v / scale * f) / f == stated }
        }

        /** A written number's value: "146,119,928", "146.119.928" (pt), "8,515,767.5", "3,5"; null when it can't tell. */
        private fun valueOf(n: String): Double? = when {
            Regex("""^\d{1,3}(,\d{3})+(\.\d+)?$""").matches(n) -> n.replace(",", "").toDoubleOrNull()
            Regex("""^\d{1,3}(\.\d{3})+(,\d+)?$""").matches(n) -> n.replace(".", "").replace(',', '.').toDoubleOrNull()
            Regex("""^\d+,\d{1,2}$""").matches(n) -> n.replace(',', '.').toDoubleOrNull()
            else -> n.toDoubleOrNull()
        }
    }
}
