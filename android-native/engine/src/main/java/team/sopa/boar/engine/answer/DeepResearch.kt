package team.sopa.boar.engine.answer

import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.EngineTweaks
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.rag.ConversationHistory
import team.sopa.boar.engine.rag.Js
import team.sopa.boar.engine.routing.ResearchContext

/**
 * One instruction-style generation: system + user in the model's chat template, or a plain prompt ending in "Answer:"
 * for a model without one (src/inference/format.ts taskRequest). Returns the text; [onToken] streams it.
 */
fun interface StageGenerator {
    /** Generates within [timeoutMs] (null: no limit); on timeout it returns what was written and reports it through [GenResult.timedOut]. */
    suspend fun generate(system: String, user: String, nPredict: Int, temperature: Float, timeoutMs: Long?, onToken: ((String) -> Unit)?): GenResult
}

enum class ResearchStage { DECOMPOSING, RESEARCHING, SYNTHESIZING }

data class ResearchProgress(
    val stage: ResearchStage,
    val subQuestionIndex: Int? = null,
    val subQuestionCount: Int? = null,
    val subQuestion: String? = null,
    val answering: Boolean = false,
)

data class ResearchResult(
    val answer: String,
    val subQuestions: List<String>,
    /** Global numbered sources: "[n]" in the answer is citations[n - 1]. */
    val citations: List<Chunk>,
    /** The same sources as retrieved, before compression. */
    val fullCitations: List<Chunk>,
    /** A stage hit its time limit and was cut off. */
    val timedOut: Boolean = false,
    /** Written from the previous answer alone ("summary", "continue"): its sources are the previous answer's. */
    val fromPreviousAnswer: Boolean = false,
    /** The write-up's own numbers (context read, speed), for the answer's receipt; null when nothing was written. */
    val metrics: GenerationMetrics? = null,
)

/**
 * Deep Research (port of src/services/orchestrator.ts): one model, several passes. Decompose the question into 2–3
 * sub-questions, research each over its own retrieval (compressed, off-topic sources dropped, numbered globally),
 * then synthesize one answer. Same prompts as the TS (golden test with a recording generator).
 */
class DeepResearch(
    private val generator: StageGenerator,
    /** retrieve(query, topK) */
    private val retrieve: (String, Int) -> List<Chunk>,
    /** Time limit for a stage of n tokens (EngineTweaks.stageTimeoutMs, the user's setting); null = none. */
    private val timeoutFor: (Int) -> Long? = EngineTweaks()::stageTimeoutMs,
    /** The final write-up's limit (EngineTweaks.writeUpTimeoutMs: none on Auto, since Stop ends it). */
    private val writeUpTimeoutFor: (Int) -> Long? = timeoutFor,
    /**
     * More sources for each sub-question (sub-question, what its search found, the sources kept today): S1 on a 12 GB
     * phone (MoreOfArticle.researchFor). Null: the kept sources as they are (SearchArm.D, as before).
     */
    private val moreSources: ((String, List<Chunk>, List<Chunk>) -> List<Chunk>)? = null,
) {
    suspend fun run(
        query: String,
        systemPrompt: String?,
        history: ConversationHistory?,
        maxTokens: Int,
        onProgress: (ResearchProgress) -> Unit = {},
        onToken: (String) -> Unit = {},
        shouldStop: () -> Boolean = { false },
        retrieveK: Int = 6,
        answerLanguage: String? = null,
        onSources: (List<Chunk>) -> Unit = {},
        onPartialSources: (List<Chunk>, Int, Int) -> Unit = { _, _, _ -> },
        /** The last answer in full (history keeps only its opening): what a meta follow-up is written from. */
        previousAnswer: String? = null,
        /** Every earlier exchange, oldest first (history keeps only the last few): what a conversation recap is written from. */
        conversation: List<Exchange> = emptyList(),
        /** The write-up streamed so far is thrown away and a new one starts (the fallback answer): clear what's shown. */
        onRestart: () -> Unit = {},
    ): ResearchResult {
        timedOut = false
        lastMetrics = null
        // "Summarize our conversation in 3 bullet points" covered only the last two topics of nine (X6, Oct 16).
        // Earlier recaps and summaries are left out: read back, the next recap copied them instead of the topics (X6, Oct 16).
        val topics = conversation.filterNot { isConversationRecap(it.question) || isSummaryFollowUp(it.question) }
        if (topics.isNotEmpty() && isConversationRecap(query)) {
            onProgress(ResearchProgress(ResearchStage.SYNTHESIZING))
            val answer = recap(query, topics, history?.summary, systemPrompt, maxTokens, onToken, answerLanguage)
            return ResearchResult(answer, emptyList(), emptyList(), emptyList(), timedOut, metrics = lastMetrics)
        }
        onProgress(ResearchProgress(ResearchStage.DECOMPOSING))
        // A follow-up ("conclusion", "continue", "and its side effects?") is split, searched and judged as a standalone
        // question; split as written it searched for "conclusion" and refused (X6, Oct 13).
        val meta = isMetaFollowUp(query)
        // A meta follow-up refers to the last answer whatever its wording ("TL;DR" reads as a name to FollowUp's rule).
        val exchange = if (meta) lastAnswered(query, history) else lastExchange(query, history)
        val asked = query
        // "summary", "conclusion", "TL;DR", "continue": the answer is already on screen, so write from it instead of
        // researching again (~5 min of splitting and searching for a summary, X6, Oct 14).
        if (exchange != null && meta) {
            onProgress(ResearchProgress(ResearchStage.SYNTHESIZING))
            val answer = fromPrevious(query, exchange, previousAnswer, systemPrompt, maxTokens, onToken, answerLanguage)
            return ResearchResult(answer, emptyList(), emptyList(), emptyList(), timedOut, fromPreviousAnswer = true, metrics = lastMetrics)
        }
        @Suppress("NAME_SHADOWING") val query = if (exchange != null) standalone(query, exchange) else query
        // Stop cancels only the generation running at that moment: the next stage would start a new one.
        if (shouldStop()) return ResearchResult("", emptyList(), emptyList(), emptyList(), timedOut)
        val subQuestions = decompose(query)
        val subResults = ArrayList<Pair<String, String>>()
        val perQuestion = ArrayList<List<Chunk>>()
        var all: List<Chunk> = emptyList()
        val fullById = LinkedHashMap<String, Chunk>()
        fun full() = all.map { fullById[it.chunkId] ?: it }
        for ((i, sub) in subQuestions.withIndex()) {
            if (shouldStop()) return ResearchResult("", subQuestions, all, full(), timedOut)
            onProgress(ResearchProgress(ResearchStage.RESEARCHING, i, subQuestions.size, sub))
            val retrieved = retrieve(sub, retrieveK)
            for (c in retrieved) fullById.putIfAbsent(c.chunkId, c)
            val compressed = ResearchContext.compressContext(sub, retrieved, tokenBudget = SUB_QUESTION_CONTEXT_TOKENS).chunks
            // A source off the topic of this sub-question, or of the whole question, is not read, numbered or shown.
            val kept = compressed.filter { ResearchContext.onTopic(sub, it) || ResearchContext.onTopic(query, it) }
            // S1 on a 12 GB phone: more of the top articles among those kept (MoreOfArticle.researchFor); D: as kept.
            val chunks = moreSources?.invoke(sub, retrieved, kept) ?: kept
            perQuestion += chunks
            val merged = ResearchContext.mergeSources(perQuestion)
            val grew = merged.sources.size > all.size
            all = merged.sources
            if (grew) onPartialSources(all, i, subQuestions.size)
            onProgress(ResearchProgress(ResearchStage.RESEARCHING, i, subQuestions.size, sub, answering = true))
            // A sub-question with nothing written (only reasoning, twice) is left out: an empty perspective gave the
            // write-up nothing but its label, and it wrote the sub-questions back as the answer (X6, Nov 10).
            researchSubQuestion(sub, chunks, merged.indexMaps[i], systemPrompt, history).takeIf { it.isNotBlank() }?.let { subResults += sub to it }
        }
        onSources(all)
        if (shouldStop()) return ResearchResult("", subQuestions, all, full(), timedOut)
        onProgress(ResearchProgress(ResearchStage.SYNTHESIZING))
        // No perspective at all: one answer straight from every source found, as a normal answer would be.
        if (subResults.isEmpty()) {
            val answer = directAnswer(query, all, systemPrompt, maxTokens, onToken, answerLanguage)
            return ResearchResult(answer, subQuestions, all, full(), timedOut, metrics = lastMetrics)
        }
        val answer = synthesize(query, subResults, systemPrompt, maxTokens, onToken, answerLanguage, exchange?.let { it to asked })
        // A write-up with nothing in it, or only the sub-questions read back, is not an answer: write one from the sources.
        if (!shouldStop() && onlyRepeats(AnswerText.stripThinking(answer), subQuestions, query)) {
            onRestart()
            val again = directAnswer(query, all, systemPrompt, maxTokens, onToken, answerLanguage)
            return ResearchResult(again, subQuestions, all, full(), timedOut, metrics = lastMetrics)
        }
        return ResearchResult(answer, subQuestions, all, full(), timedOut, metrics = lastMetrics)
    }

    private var timedOut = false
    /** The latest stage's numbers: after the write-up, the write-up's. */
    private var lastMetrics: GenerationMetrics? = null


    /**
     * An internal step (not shown while it's written): its reasoning left out of what it returns, since the next step
     * reads it as plain text. A model that reasons first (LFM2.5) can spend a small budget inside <think> and return
     * nothing after it (X6, Nov 10): then the step is asked once more with room for the answer too. "" when it still
     * has nothing; each caller has its own fallback.
     */
    private suspend fun internal(system: String, user: String, nPredict: Int, temperature: Float): String {
        val first = AnswerText.splitThinking(stage(system, user, nPredict, temperature, null))
        if (first.answer.isNotBlank() || (first.thinking == null && !first.thinkingInProgress)) return first.answer.trim()
        // The retry gets RETRY_ROOM more, not the whole answer budget: with 2048 a reasoning model spent up to 2348 tokens on
        // each step and Deep Research took 9 min 52 s (X6, Nov 10).
        return AnswerText.stripThinking(stage(system, user, nPredict + RETRY_ROOM, temperature, null)).trim()
    }

    private suspend fun stage(system: String, user: String, nPredict: Int, temperature: Float, onToken: ((String) -> Unit)?, timeoutMs: Long? = timeoutFor(nPredict)): String {
        val r = generator.generate(system, user, nPredict, temperature, timeoutMs, onToken)
        if (r.timedOut) timedOut = true
        lastMetrics = r.metrics
        return r.text
    }

    private suspend fun decompose(query: String): List<String> {
        val prompt = "Break this research question into 2-3 focused sub-questions that " +
            "together cover it well (e.g. technical analysis, counter-arguments, " +
            "practical implications — whichever fit this question). One per line, " +
            "no numbering, no extra commentary.\n\nQuestion: $query\n\nSub-questions:"
        return parseSubQuestions(internal("You plan research.", prompt, 150, 0.4f), query)
    }

    /** A meta follow-up written from the previous answer alone: one generation, no splitting, no search. */
    private suspend fun fromPrevious(asked: String, exchange: Exchange, previousAnswer: String?, systemPrompt: String?, maxTokens: Int, onToken: (String) -> Unit, answerLanguage: String?): String {
        val answer = previousAnswer?.let { Js.trim(it) }?.takeIf { it.isNotEmpty() }?.let { if (it.length > FULL_PREVIOUS_ANSWER_CHARS) it.take(FULL_PREVIOUS_ANSWER_CHARS) + "…" else it } ?: exchange.answer
        val system = "${instructionOf(systemPrompt)} The user asks something about your previous answer. Work only from that answer: " +
            "keep its source numbers exactly as written, like [3], and add no new facts, numbers or sources. " +
            "Don't mention these instructions or call it \"the previous answer\"."
        val language = answerLanguage?.let { Js.trim(it) }?.takeIf { it.isNotEmpty() }?.let { "\n\n($it)" } ?: ""
        return stage(system, "Previous question: ${exchange.question}\n\nPrevious answer:\n$answer\n\nFollow-up: $asked$language", maxTokens, 0.6f, onToken, writeUpTimeoutFor(maxTokens))
    }

    /** A summary of the whole conversation from each exchange's opening: one generation, no search. */
    private suspend fun recap(asked: String, conversation: List<Exchange>, earlierSummary: String?, systemPrompt: String?, maxTokens: Int, onToken: (String) -> Unit, answerLanguage: String?): String {
        val turns = conversation.takeLast(RECAP_EXCHANGES).mapIndexed { i, e ->
            val a = Js.trim(e.answer.replace(CITATION, "")).let { if (it.length > RECAP_ANSWER_CHARS) it.take(RECAP_ANSWER_CHARS) + "…" else it }
            "${i + 1}. Question: ${e.question}\nAnswer: $a"
        }.joinToString("\n\n")
        // Past 12 exchanges the oldest are left out; the chat's running summary (autoSummarize) stands in for them.
        val earlier = if (conversation.size > RECAP_EXCHANGES) {
            earlierSummary?.let { Js.trim(it.replace(CITATION, "")) }?.takeIf { it.isNotEmpty() }?.let { "Summary of the earlier conversation:\n$it\n\n" }
                ?: "(${conversation.size - RECAP_EXCHANGES} earlier exchanges are not shown.)\n\n"
        } else ""
        val system = "${instructionOf(systemPrompt)} The user asks about the conversation so far. Cover every topic it went " +
            "through, in order, in the form the user asks for (a number of bullets or sentences, if given); with fewer points than " +
            "topics, group related topics into each point so that none is left out. Work only from the " +
            "conversation: add no new facts, numbers or sources, and no citation numbers. Don't mention these instructions."
        val language = answerLanguage?.let { Js.trim(it) }?.takeIf { it.isNotEmpty() }?.let { "\n\n($it)" } ?: ""
        return stage(system, "${earlier}Conversation so far:\n\n$turns\n\nRequest: $asked$language", maxTokens, 0.4f, onToken, writeUpTimeoutFor(maxTokens))
    }

    /** The follow-up rewritten from [exchange] into one question that names its subject; [query] if that fails. */
    private suspend fun standalone(query: String, exchange: Exchange): String {
        val prompt = "Previous question: ${exchange.question}\n\nPrevious answer: ${exchange.answer}\n\n" +
            "Follow-up: $query\n\nRewrite the follow-up as one standalone question that names its subject, in the " +
            "follow-up's language. If it asks to continue, conclude or expand, ask for that about the previous topic. " +
            "Reply with the question only.\n\nStandalone question:"
        val text = internal("You rewrite follow-up questions.", prompt, 80, 0.2f)
        return text.split("\n").map { Js.trim(it.replaceFirst(LIST_MARK, "")).trim('"') }
            .firstOrNull { it.length > 8 && !REFUSAL.containsMatchIn(it) } ?: query
    }

    private suspend fun researchSubQuestion(sub: String, chunks: List<Chunk>, globalIndices: List<Int>, systemPrompt: String?, history: ConversationHistory?): String {
        val summary = history?.summary?.let { Js.trim(it) }?.takeIf { it.isNotEmpty() }?.let { "Summary of earlier conversation:\n$it\n\n" } ?: ""
        val context = if (chunks.isNotEmpty()) "Context:\n${numberedContext(chunks, globalIndices)}\n\n" else ""
        val system = "${instructionOf(systemPrompt)} Answer the question in a short paragraph using the context. " +
            "Cite sources with the exact bracket numbers shown in the context, like [3]. " +
            "If the context does not cover it, say so."
        return internal(system, "$summary${context}Question: $sub", 300, 0.6f)
    }

    /** The fallback write-up: the question answered from every source found, numbered as they're shown, streamed. */
    private suspend fun directAnswer(query: String, sources: List<Chunk>, systemPrompt: String?, maxTokens: Int, onToken: (String) -> Unit, answerLanguage: String?): String {
        val context = if (sources.isNotEmpty()) "Context:\n${numberedContext(sources, sources.indices.toList())}\n\n" else ""
        val system = "${instructionOf(systemPrompt)} Answer the question using the context. " +
            "Cite sources with the exact bracket numbers shown in the context, like [3]. If the context does not cover it, say so. " +
            team.sopa.boar.engine.rag.RagPure.GROUNDING_INSTRUCTION
        val language = answerLanguage?.let { Js.trim(it) }?.takeIf { it.isNotEmpty() }?.let { "\n\n($it)" } ?: ""
        return stage(system, "${context}Question: $query$language", maxTokens, 0.6f, onToken, writeUpTimeoutFor(maxTokens))
    }

    /** [followUp]: the last exchange and the follow-up as the user wrote it, when [query] was rewritten from them. */
    private suspend fun synthesize(query: String, results: List<Pair<String, String>>, systemPrompt: String?, maxTokens: Int, onToken: (String) -> Unit, answerLanguage: String?, followUp: Pair<Exchange, String>? = null): String {
        val perspectives = results.mapIndexed { i, (q, a) -> "Perspective ${i + 1} ($q):\n$a" }.joinToString("\n\n")
        val system = "${instructionOf(systemPrompt)} You are synthesizing multiple research perspectives into one answer. " +
            "Compare them, reconcile any conflicts, and write one unified, well-reasoned answer. " +
            "Keep the source numbers exactly as the perspectives cite them, like [3]; do not renumber or invent sources." +
            // A Detailed write-up ended with "Synthesis of Perspectives: Perspective 1… 2… 3…" (X6, Oct 14); the TS prompt
            // stops at the sentence above, so the golden recordings carry this one added.
            " Do this silently: the reader never sees the perspectives, so never mention them, the sub-questions or the research steps, and add no section about them." +
            // The write-up is the answer the user reads: it gets BOAR's identity as a normal answer does, whatever the style.
            " " + team.sopa.boar.engine.rag.RagPure.GROUNDING_INSTRUCTION
        val language = answerLanguage?.let { Js.trim(it) }?.takeIf { it.isNotEmpty() }?.let { "\n\n($it)" } ?: ""
        val earlier = followUp?.let { (e, asked) -> "Previous question: ${e.question}\n\nPrevious answer: ${e.answer}\n\nFollow-up as asked: $asked\n\n" } ?: ""
        return stage(system, "${earlier}Original question: $query\n\n$perspectives$language", maxTokens, 0.6f, onToken, writeUpTimeoutFor(maxTokens))
    }

    companion object {
        /** Per-sub-question context budget: three of these plus the synthesis still prefill fast. */
        const val SUB_QUESTION_CONTEXT_TOKENS = 600
        /** The extra tokens an internal step gets on its one retry, after it spent its own budget reasoning. */
        const val RETRY_ROOM = 512
        private val LIST_MARK = Regex("^[-*\\d.)${Js.WS.removePrefix("[").removeSuffix("]")}]+")

        /** The earlier question and the answer to it, for a follow-up. */
        data class Exchange(val question: String, val answer: String)

        /** Characters of the previous answer a follow-up's rewrite and synthesis see (its opening carries the topic). */
        const val PREVIOUS_ANSWER_CHARS = 800
        /** Characters of the previous answer a meta follow-up is written from (about 1,500 tokens: a 2,048-token answer fits). */
        const val FULL_PREVIOUS_ANSWER_CHARS = 6000

        /** What a meta follow-up asks for (English and Portuguese): summarize, conclude, continue. */
        private val META_CORE = setOf(
            "summary", "summarize", "summarise", "sum", "recap", "tldr", "conclusion", "conclude", "continue", "go", "more", "expand",
            "resumo", "resuma", "resumir", "resume", "conclusão", "conclusao", "concluir", "conclua", "continua", "continuar", "prossiga", "mais",
        )
        /** Words that may come with it ("a brief summary please", "go on", "tell me more", "um resumo por favor"). */
        private val META_FILLER = setOf(
            "up", "on", "going", "keep", "a", "an", "the", "please", "pls", "brief", "short", "quick", "executive", "final", "give",
            "me", "can", "you", "could", "write", "make", "now", "it", "this", "that", "of", "so", "and", "just", "tell", "in",
            "um", "uma", "o", "por", "favor", "faça", "faca", "dê", "de", "isso", "agora", "breve", "curto", "rápido", "executivo", "em",
        )

        /**
         * A short message that only asks to summarize, conclude or continue the last answer ("TL;DR", "a brief summary
         * please", "continue", "resuma"). A question with a subject of its own ("summary of the causes of war") isn't one.
         */
        fun isMetaFollowUp(query: String): Boolean {
            val words = query.lowercase().replace("tl;dr", "tldr").replace("tl dr", "tldr").split(Regex("[^\\p{L}]+")).filter { it.isNotEmpty() }
            if (words.isEmpty() || words.size > 6) return false
            val content = words.filter { it !in META_FILLER }
            return content.isNotEmpty() && content.all { it in META_CORE }
        }

        /** Words of a meta follow-up that ask for more rather than a summary ("continue", "tell me more", "prossiga"). */
        private val META_MORE = setOf("continue", "go", "more", "expand", "continua", "continuar", "prossiga", "mais")

        /**
         * A meta follow-up that only asks to summarize or conclude the last answer ("TL;DR", "a brief summary please"):
         * plain chat writes it from that answer. "continue" isn't one: written from the last answer with nothing new
         * allowed, it repeated that answer word for word (X6, Oct 16).
         */
        fun isSummaryFollowUp(query: String): Boolean =
            isMetaFollowUp(query) && query.lowercase().split(Regex("[^\\p{L}]+")).none { it in META_MORE }

        /** Exchanges a recap reads (the most recent ones) and characters of each answer: 12 × ~600 stays near 2,500 tokens. */
        const val RECAP_EXCHANGES = 12
        const val RECAP_ANSWER_CHARS = 600

        private val RECAP_ASK = Regex("\\b(summar(y|ize|ise)|recap|tl;?dr|resum[aoeir]*|resumo)\\b", RegexOption.IGNORE_CASE)
        // "Write an artifact about our conversation", "faça um relatório da nossa conversa": a write-up of the chat is a
        // recap too (it searched the library instead and saw only the last exchanges, Oct 18).
        // The verb, then the document later on the same line. Two searches, not one "verb.*document" regex: that one
        // retried ".*" from every verb and took 2.7 s on 20,000 characters of "write," (LabToolsCompoundTest).
        private val WRITE_UP_VERB = Regex(
            "\\b(write|make|create|draft|prepare|compile|turn|put|give me|escrev\\p{L}*|fa[çc]a|fazer|cri[ae]\\p{L}*|mont\\p{L}*|ger[ae]\\p{L}*|prepar\\p{L}*)\\b",
            RegexOption.IGNORE_CASE,
        )
        private val WRITE_UP_DOC = Regex(
            "\\b(report|document|doc|notes|artifact|write-?up|overview|memo|brief|article|outline|relat[óo]rio|documento|notas|artefato|texto|artigo)\\b",
            RegexOption.IGNORE_CASE,
        )
        // The line ends "." stops at.
        private val LINE_END = Regex("[\\n\\r\\u0085\\u2028\\u2029]")

        private fun isWriteUpAsk(query: String): Boolean = query.split(LINE_END).any { line ->
            WRITE_UP_VERB.find(line)?.let { WRITE_UP_DOC.find(line, it.range.last + 1) } != null
        }
        // This chat, not a conversation named in the question ("the conversation between Kennedy and Khrushchev").
        // A write-up must name the chat itself: "a report on Bitcoin's history so far" is about Bitcoin (CodeRabbit, Oct 18).
        private val CHAT_REFERENCE = Regex(
            "\\b((our|this|my) (whole |entire )?(conversation|chat|discussion|session)|(what )?we('ve| have)? (talked about|discussed|covered)|" +
                "(nossa|essa|esta) conversa|(o que )?(falamos|conversamos|discutimos))\\b",
            RegexOption.IGNORE_CASE,
        )
        private val RECAP_OBJECT = Regex(
            "\\b((our|this|my) (whole |entire )?(conversation|chat|discussion|session)|all (of )?(this|that)|" +
                "(what )?we('ve| have)? (talked about|discussed|covered)|so far|" +
                "(nossa|essa|esta) conversa|(o que )?(falamos|conversamos|discutimos))\\b",
            RegexOption.IGNORE_CASE,
        )

        /** Citation numbers like [3]: a recap shows no sources, so the earlier answers' numbers would point at nothing. */
        private val CITATION = Regex("\\s*\\[\\d{1,4}\\]")

        /** A request to summarize this conversation ("Summarize our conversation in 3 bullet points", "resuma a nossa conversa"). */
        fun isConversationRecap(query: String): Boolean =
            query.split(Regex("\\s+")).count { it.isNotBlank() } <= 16 &&
                (RECAP_ASK.containsMatchIn(query) && RECAP_OBJECT.containsMatchIn(query) ||
                    isWriteUpAsk(query) && CHAT_REFERENCE.containsMatchIn(query))

        /** A model declining instead of answering ("I'm sorry, but…", "Desculpe, não posso…"). */
        private val REFUSAL = Regex(
            "^(i'?m sorry|i am sorry|sorry|i (cannot|can't|can ?not|am unable|'m unable|don't have|do not have)|as an ai|" +
                "unfortunately|desculp|lamento|infelizmente|não (posso|consigo|tenho)|nao (posso|consigo|tenho))",
            RegexOption.IGNORE_CASE,
        )

        /**
         * The last exchange before [query] when [query] reads as a follow-up (FollowUp.plan: it points back, or it is short
         * with no name of its own); null for a question that stands alone or a conversation's first.
         */
        fun lastExchange(query: String, history: ConversationHistory?): Exchange? {
            val p = FollowUp.plan(query, history)
            if (p.direct == null && p.fallback == null) return null
            return lastAnswered(query, history)
        }

        /** The latest question in [history] that got an answer, and that answer (cut to [PREVIOUS_ANSWER_CHARS]). */
        fun lastAnswered(@Suppress("UNUSED_PARAMETER") query: String, history: ConversationHistory?): Exchange? {
            val turns = history?.turns.orEmpty()
            // The latest question that got an answer: a stopped answer leaves its question in the history with no
            // answer, and "continue" after a stopped "conclusion" researched "conclusion" itself (argumentation, X6, Oct 14).
            fun answerAfter(i: Int): String = turns.drop(i + 1).takeWhile { it.role != "user" }
                .firstOrNull { it.role == "assistant" }?.text?.let { Js.trim(it) }.orEmpty()
            val i = turns.indices.lastOrNull {
                // The same words asked before count too: a second "continue" builds on the first one's answer.
                turns[it].role == "user" && Js.trim(turns[it].text).isNotEmpty() && answerAfter(it).isNotEmpty()
            } ?: return null
            val answer = answerAfter(i)
            return Exchange(Js.trim(turns[i].text), if (answer.length > PREVIOUS_ANSWER_CHARS) answer.take(PREVIOUS_ANSWER_CHARS) + "…" else answer)
        }

        /**
         * A write-up that isn't an answer: empty, or the [subQuestions] read back with next to nothing else (one at least
         * found in it, and fewer than 20 letters or digits left once they're taken out). A short real answer stays.
         */
        fun onlyRepeats(answer: String, subQuestions: List<String>, query: String? = null): Boolean {
            fun norm(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
            val whole = norm(answer)
            if (whole.isEmpty()) return true
            val asked = query?.let(::norm)?.takeIf { it.isNotEmpty() }
            var rest = " $whole "
            var found = false
            var askedBack = false
            // Every sub-question read back comes out of the remainder; the one that is the question itself (not split)
            // doesn't count as found on its own: a short real answer often restates it (validator T-1, F-1).
            for (q in subQuestions.map(::norm).filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }) {
                if (" $q " in rest) { rest = rest.replace(" $q ", " "); if (q != asked) found = true else askedBack = true }
            }
            if (asked != null && " $asked " in rest) { rest = rest.replace(" $asked ", " "); askedBack = true }
            // The question read back alone ("Capital of Australia?") is no answer either.
            if (askedBack && rest.count { it.isLetterOrDigit() } < 3) return true
            return found && rest.count { it.isLetterOrDigit() } < 20
        }
        /** The decomposition's lines as sub-questions (at most 3), refusals dropped; the question itself when none is usable. */
        fun parseSubQuestions(text: String, query: String): List<String> {
            val lines = text.split("\n").map { Js.trim(it.replaceFirst(LIST_MARK, "")) }.filter { it.length > 8 && !REFUSAL.containsMatchIn(it) }
            return lines.take(3).ifEmpty { listOf(query) }
        }

        /** Context block numbered with global source numbers. */
        fun numberedContext(chunks: List<Chunk>, globalIndices: List<Int>): String =
            chunks.mapIndexed { i, c -> "[${globalIndices[i] + 1}] ${c.title}\n${c.body}" }.joinToString("\n\n")

        private fun instructionOf(systemPrompt: String?): String =
            systemPrompt?.let { Js.trim(it) }?.takeIf { it.isNotEmpty() } ?: "You are an offline research assistant."
    }
}
