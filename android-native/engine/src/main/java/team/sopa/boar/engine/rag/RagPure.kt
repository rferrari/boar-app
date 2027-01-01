package team.sopa.boar.engine.rag

import java.text.Normalizer
import kotlin.math.sqrt

/** A passage the retrieval found (ChunkRecord + RetrievedChunk of src/rag). */
data class Chunk(
    val chunkId: String,
    val docId: String,
    val title: String,
    val body: String,
    val source: String? = null,
    val collectionId: String? = null,
    /** After fusion: a normalized weighted sum, only meaningful relative to other chunks. */
    val score: Double = 0.0,
    val matchType: MatchType = MatchType.LEXICAL,
    /** Real cosine similarity to the question, when the semantic search saw this chunk. */
    val similarity: Double? = null,
    /** A what-to-do passage (a preparedness pack section like "During an earthquake"). */
    val action: Boolean = false,
    /** Share of the question's words its title and best sentence cover (0..1), what the UI shows; set by compression. */
    val relevance: Double? = null,
)

enum class MatchType { LEXICAL, SEMANTIC, HYBRID }

data class LexicalTerm(val forms: List<String>)
data class LexicalQuery(val match: String, val terms: List<LexicalTerm>)

data class ConversationTurn(val role: String, val text: String)
data class ConversationHistory(val summary: String? = null, val turns: List<ConversationTurn> = emptyList())
data class PromptMessage(val role: String, val content: String)

/** Pure retrieval and prompt helpers (port of src/rag/pure.ts). Outputs match the TS byte for byte (golden tests). */
object RagPure {
    /** bge-small cosine floor for a semantic hit to count (measured 2026-09-26; see pure.ts). */
    const val MIN_SEMANTIC_SIMILARITY = 0.55
    const val ANSWER_CONTEXT_CHUNKS = 4
    const val MAX_CHUNKS_PER_ARTICLE = 2
    /** Nothing below this real similarity is sent to the model (pure.ts ANSWER_MIN_SIMILARITY). */
    const val ANSWER_MIN_SIMILARITY = 0.7
    private const val MAX_LEXICAL_TERMS = 12

    fun cosine(a: FloatArray, b: FloatArray): Double {
        var dot = 0.0; var na = 0.0; var nb = 0.0
        for (i in a.indices) { dot += a[i] * b[i]; na += a[i] * a[i]; nb += b[i] * b[i] }
        return if (na == 0.0 || nb == 0.0) 0.0 else dot / (sqrt(na) * sqrt(nb))
    }

    /** Cosine against an int8 vector as stored in a knowledge pack (the per-vector scale cancels out). */
    fun cosineInt8(query: FloatArray, bytes: ByteArray): Double {
        var dot = 0.0; var nq = 0.0; var nv = 0.0
        for (i in bytes.indices) {
            val v = bytes[i].toDouble()
            dot += query[i] * v; nq += query[i] * query[i]; nv += v * v
        }
        return if (nq == 0.0 || nv == 0.0) 0.0 else dot / (sqrt(nq) * sqrt(nv))
    }

    fun <T> filterByMinScore(chunks: List<T>, minScore: Double, score: (T) -> Double): List<T> = chunks.filter { score(it) >= minScore }

    private val STOPWORDS = setOf(
        "a", "about", "after", "all", "also", "am", "an", "and", "any", "are", "as", "at",
        "be", "because", "been", "before", "being", "best", "better", "between", "both", "but", "by",
        "can", "could", "compare", "comparison", "describe", "detail", "details", "did",
        "difference", "differences", "do", "does", "doing", "during", "each", "explain",
        "for", "from", "give", "had", "has", "have", "having", "he", "her", "here", "him",
        "his", "how", "i", "if", "in", "into", "is", "it", "its", "just", "know", "like",
        "me", "mean", "means", "meant", "more", "most", "much", "my", "no", "not", "of",
        "on", "or", "other", "our", "overview", "please", "same", "she", "should", "show",
        "so", "some", "something", "such", "summarize", "summary", "tell", "than", "that",
        "the", "their", "them", "then", "there", "these", "they", "thing", "things", "this",
        "those", "through", "to", "too", "under", "up", "us", "very", "versus", "vs", "want",
        "was", "we", "were", "what", "when", "where", "which", "while", "who", "whom", "whose",
        "why", "will", "with", "work", "works", "would", "you", "your", "happen", "happened",
        "happens", "cause", "caused", "causes",
        // "what's" typed without its apostrophe, and its like: "what" and "s" were dropped, "whats" was a word to find (F3, Dec 13).
        "whats", "wheres", "whos", "hows", "whens",
    )

    private val COMBINING = Regex("[̀-ͯ]")
    private val NON_WORD = Regex("[^\\p{L}\\p{N}]+")
    private val SSISUS = Regex("(ss|is|us)$")
    private val ESES = Regex("(s|x|z|o|ch|sh)es$")

    /** NFKD, accents dropped, lower case, split on anything that isn't a letter or digit. */
    fun tokenize(text: String): List<String> =
        Normalizer.normalize(text, Normalizer.Form.NFKD).replace(COMBINING, "").lowercase()
            .split(NON_WORD).filter { it.isNotEmpty() }

    private fun singularsOf(token: String): List<String> {
        if (token.length < 4 || !token.endsWith("s") || SSISUS.containsMatchIn(token)) return emptyList()
        if (token.endsWith("ies")) return listOf(token.dropLast(3) + "y")
        if (ESES.containsMatchIn(token)) return listOf(token.dropLast(1), token.dropLast(2))
        return listOf(token.dropLast(1))
    }

    /** The question's content words as an FTS5 OR query, each quoted; null when only filler is left. */
    /**
     * Portuguese function words (t9 0226): "para" matched the article Pará for "Como as monções se formam, e por que
     * importam para a agricultura…". Only for a Portuguese question (validator R-D4: "What is DOS?", "What is Na?",
     * "Uma Thurman" lost their keyword). Folded forms, as tokenize gives them.
     */
    /**
     * An English question ("What is Na?"): a short one reads as Portuguese to looksPortuguese. No "do": it is Portuguese
     * too ("da agricultura do Brasil"), and kept every Portuguese function word as a keyword (validator P-C6, t9 0435).
     */
    private val EN_QUESTION = Regex("""(?<![\p{L}])(?:what|who|whom|which|how|why|when|where|is|are|was|were|does|did|the|of|and)(?![\p{L}])""", RegexOption.IGNORE_CASE)

    private val PT_STOPWORDS = setOf(
        "para", "por", "pelo", "pela", "como", "que", "uma", "um", "das", "dos", "da", "do", "de", "em", "no", "na", "nos", "nas",
        "ao", "aos", "sem", "se", "seu", "sua", "qual", "quais", "quando", "onde", "porque", "entre", "sobre",
    )

    /** Whether search treats [query] as Portuguese: the English names it mentions are looked up, its function words dropped. */
    fun searchesInPortuguese(query: String): Boolean =
        // Also a Portuguese-only word ending (AnswerLanguage.ptByEnding): "Compare a Revolução Francesa e a Revolução Industrial." found no sources (X6, 30 Nov).
        PtLexicon.looksPortuguese(query) || team.sopa.boar.engine.answer.AnswerLanguage.ptByEnding(query)

    fun buildLexicalQuery(query: String): LexicalQuery? {
        val seen = HashSet<String>()
        val terms = ArrayList<LexicalTerm>()
        val pt = (searchesInPortuguese(query) || team.sopa.boar.engine.routing.QueryContext.isPortugueseQuestion(query)) && !EN_QUESTION.containsMatchIn(query)
        for (token in tokenize(query)) {
            if (token.length < 2 || token in STOPWORDS || (pt && token in PT_STOPWORDS)) continue
            val forms = listOf(token) + singularsOf(token)
            if (forms.any { it in seen }) continue
            seen += forms
            terms += LexicalTerm(forms)
            if (terms.size >= MAX_LEXICAL_TERMS) break
        }
        if (terms.isEmpty()) return null
        return LexicalQuery(terms.flatMap { t -> t.forms.map { "\"$it\"" } }.joinToString(" OR "), terms)
    }

    /** Short queries need every term, longer ones a strict majority. */
    fun requiredTermMatches(termCount: Int): Int = if (termCount <= 2) termCount else termCount / 2 + 1

    fun countMatchedTerms(text: String, terms: List<LexicalTerm>): Int {
        val tokens = tokenize(text).toHashSet()
        return terms.count { t -> t.forms.any { it in tokens } }
    }

    fun filterByTermCoverage(hits: List<Chunk>, terms: List<LexicalTerm>): List<Chunk> {
        val required = requiredTermMatches(terms.size)
        return hits.filter { countMatchedTerms("${it.title} ${it.body}", terms) >= required }
    }

    /**
     * Weighted-sum fusion of two scored result sets, each normalized to its own max; at most
     * [MAX_CHUNKS_PER_ARTICLE] per title. A relative re-ranking, not a relevance gate. A set weighted 0 is left out,
     * not added at score 0 where it would still fill the remaining places.
     */
    fun fuse(lexical: List<Chunk>, semantic: List<Chunk>, topK: Int, lexicalWeight: Double = 0.5, semanticWeight: Double = 0.5): List<Chunk> {
        val byId = LinkedHashMap<String, Chunk>()
        fun add(chunks: List<Chunk>, weight: Double) {
            if (chunks.isEmpty() || weight <= 0.0) return
            val max = maxOf(chunks.maxOf { it.score }, 1e-9)
            for (c in chunks) {
                val norm = (c.score / max) * weight
                val existing = byId[c.chunkId]
                byId[c.chunkId] = if (existing != null) {
                    existing.copy(
                        score = existing.score + norm,
                        matchType = MatchType.HYBRID,
                        similarity = if (c.similarity != null) maxOf(existing.similarity ?: -1.0, c.similarity) else existing.similarity,
                    )
                } else c.copy(score = norm)
            }
        }
        add(lexical, lexicalWeight)
        add(semantic, semanticWeight)
        val perTitle = HashMap<String, Int>()
        val out = ArrayList<Chunk>()
        for (c in byId.values.sortedByDescending { it.score }) {
            val key = c.title.trim().lowercase()
            val n = perTitle[key] ?: 0
            if (n >= MAX_CHUNKS_PER_ARTICLE) continue
            perTitle[key] = n + 1
            out += c
            if (out.size >= topK) break
        }
        return out
    }

    fun gateByRelevance(chunks: List<Chunk>, minSimilarity: Double = ANSWER_MIN_SIMILARITY): List<Chunk> =
        chunks.filter { it.similarity != null && it.similarity >= minSimilarity }

    private const val CONTEXT_INSTRUCTION =
        " Use the context below when relevant, and cite a source you used by its number, like [1] or [2]. " +
            "If the context doesn't cover it, say so, then answer briefly from general knowledge, without specific figures or names you're unsure of."

    /** The end of [FILES_ONLY_INSTRUCTION], left out of a plain summary (PersonalFiles.summaryOfWhole). */
    const val FILES_ONLY_NOT_FOUND =
        " If the context doesn't contain the answer, say exactly: " + team.sopa.boar.engine.answer.PersonalFiles.NOT_FOUND

    /**
     * The Personal Files style's context instruction: the user's own files only, quoted as written, and a fixed line
     * when they don't hold the answer, never an answer from general knowledge.
     */
    const val FILES_ONLY_INSTRUCTION =
        " Use only the context below, from the user's own files, and cite it by its number, like [1]. " +
            "Quote numbers, names and dates exactly as the file writes them." + FILES_ONLY_NOT_FOUND

    private fun contextInstruction(filesOnly: Boolean) = if (filesOnly) FILES_ONLY_INSTRUCTION else CONTEXT_INSTRUCTION

    /** A search ran and sent nothing (NothingRelevant): its note, in the answer's language, where the context instruction goes. */
    private fun nothingFoundInstruction(nothingFound: Boolean, lang: team.sopa.boar.engine.answer.AnswerLanguage.Lang, health: Boolean) =
        if (nothingFound) " " + NothingRelevant.note(lang, health) else ""

    /** Its line next to the question, naming the words the library doesn't have when there are any; [health]: the first-aid wording. */
    private fun nothingFoundLine(nothingFound: Boolean, lang: team.sopa.boar.engine.answer.AnswerLanguage.Lang, words: List<String>, health: Boolean) =
        if (nothingFound) "\n\n" + NothingRelevant.userNote(lang, words, health) else ""

    /** Who BOAR is and what it can't do; every answer gets it, Deep Research's write-up included. */
    const val GROUNDING_INSTRUCTION =
        "You are BOAR, an offline AI research app running on this phone; \"Boar\" is the app's name, never the animal, so never describe yourself as one. " +
            "You have no ability to control real-world devices or take physical actions — no alarms, " +
            "lights, thermostats, timers, or any other device or system. You can only respond with text. " +
            "Treat greetings and casual small talk conversationally and briefly, not as a command or task. " +
            "Never claim to have done something (set, adjusted, turned on/off, scheduled, etc.) that you " +
            "don't actually have the ability to do."

    private fun instructionOf(systemPrompt: String?) =
        if (systemPrompt != null && systemPrompt.trim().isNotEmpty()) systemPrompt.trim() else "You are an offline research assistant."

    private fun styleSection(styleReminder: String?): String {
        val s = styleReminder?.trim()
        return if (!s.isNullOrEmpty()) "\n\n(Response style: $s)" else ""
    }

    /**
     * The answer's language, next to the question (AnswerLanguage, t9 0420): nothing for English, so its prompt is as it
     * was; r4to's Portuguese line for a Portuguese question. [languageOf]: the text that decides, when the query is the
     * app's own words.
     */
    private fun languageSection(languageOf: String, history: ConversationHistory?, withSources: Boolean, filesOnly: Boolean): String {
        val lang = team.sopa.boar.engine.answer.AnswerLanguage.of(languageOf, history?.turns.orEmpty().filter { it.role == "user" }.map { it.text })
        return team.sopa.boar.engine.answer.AnswerLanguage.line(lang, withSources, filesOnly)?.let { "\n\n$it" } ?: ""
    }

    private fun langOf(languageOf: String, history: ConversationHistory?) =
        team.sopa.boar.engine.answer.AnswerLanguage.of(languageOf, history?.turns.orEmpty().filter { it.role == "user" }.map { it.text })

    /** Arms 2 and 3 (bench only): the style reminder, then also the style prompt, in Portuguese for a Portuguese question. */
    private fun reminderFor(reminder: String?, lang: team.sopa.boar.engine.answer.AnswerLanguage.Lang) =
        if (lang == team.sopa.boar.engine.answer.AnswerLanguage.Lang.PT && team.sopa.boar.engine.answer.AnswerLanguage.arm >= 2) team.sopa.boar.engine.answer.StylePt.of(reminder) else reminder
    private fun promptFor(systemPrompt: String?, lang: team.sopa.boar.engine.answer.AnswerLanguage.Lang) =
        if (lang == team.sopa.boar.engine.answer.AnswerLanguage.Lang.PT && team.sopa.boar.engine.answer.AnswerLanguage.arm >= 3) team.sopa.boar.engine.answer.StylePt.of(systemPrompt) else systemPrompt

    /**
     * The numbered sources. Beside the library's, the user's own file says so ([filesOnly]: they all are): given the policy
     * with its deductible, a 1.7B answered "How much is my deductible?" with "check with your insurer" (F3, 31 Dec).
     */
    private fun contextOf(chunks: List<Chunk>, filesOnly: Boolean) = chunks.mapIndexed { i, c ->
        "[${i + 1}] ${c.title}${if (c.collectionId != null && !filesOnly) OWN_FILE_LABEL else ""}\n${c.body}"
    }.joinToString("\n\n")
    const val OWN_FILE_LABEL = " (the user's own file)"

    /** Personal Files' list of the user's files (OwnFiles.note), right before the context it explains. */
    private fun filesSection(filesNote: String?, sep: String) = filesNote?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it$sep" } ?: ""

    /**
     * The completion-style prompt ("Question: …\n\nAnswer:"). [filesOnly]: the Personal Files instruction; [filesNote]: its
     * list of the user's files.
     */
    fun assemblePrompt(
        userQuery: String, chunks: List<Chunk>, systemPrompt: String? = null, history: ConversationHistory? = null, styleReminder: String? = null,
        filesOnly: Boolean = false, filesNote: String? = null, languageOf: String = userQuery, nothingFound: Boolean = false,
        nothingFoundWords: List<String> = emptyList(), nothingFoundHealth: Boolean = false,
    ): String {
        val lang = langOf(languageOf, history)
        val instruction = instructionOf(promptFor(systemPrompt, lang))
        val summary = history?.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { "Summary of earlier conversation:\n$it\n\n" } ?: ""
        val turns = history?.turns?.takeIf { it.isNotEmpty() }?.let { t ->
            "Recent conversation:\n${t.joinToString("\n") { "${if (it.role == "user") "User" else "Assistant"}: ${it.text}" }}\n\n"
        } ?: ""
        val hasContext = chunks.isNotEmpty()
        val ctxInstr = if (hasContext) contextInstruction(filesOnly) else nothingFoundInstruction(nothingFound, lang, nothingFoundHealth)
        val ctx = if (hasContext) "Context:\n${contextOf(chunks, filesOnly)}\n\n" else ""
        return "$instruction$ctxInstr $GROUNDING_INSTRUCTION\n\n$summary$turns${filesSection(filesNote, "\n\n")}${ctx}Question: $userQuery${styleSection(reminderFor(styleReminder, lang))}${nothingFoundLine(nothingFound && !hasContext, lang, nothingFoundWords, nothingFoundHealth)}${languageSection(languageOf, history, chunks.isNotEmpty(), filesOnly)}\n\nAnswer:"
    }

    /** The fixed start of every sourced answer prompt for a tone, kept prefilled in the KV cache. */
    fun answerPromptPrefix(systemPrompt: String? = null, withContext: Boolean = true, filesOnly: Boolean = false): Pair<String, String> {
        // Without sources the prompt has no context instruction, so the two start differently right after the tone.
        val head = "${instructionOf(systemPrompt)}${if (withContext) contextInstruction(filesOnly) else ""} $GROUNDING_INSTRUCTION"
        return head to "$head\n\n"
    }

    /** The same content as role-separated messages, for the model's own chat template. */
    fun assembleChatMessages(
        userQuery: String, chunks: List<Chunk>, systemPrompt: String? = null, history: ConversationHistory? = null, styleReminder: String? = null,
        filesOnly: Boolean = false, filesNote: String? = null, languageOf: String = userQuery, nothingFound: Boolean = false,
        nothingFoundWords: List<String> = emptyList(), nothingFoundHealth: Boolean = false,
    ): List<PromptMessage> {
        val lang = langOf(languageOf, history)
        val instruction = instructionOf(promptFor(systemPrompt, lang))
        val hasContext = chunks.isNotEmpty()
        val ctxInstr = if (hasContext) contextInstruction(filesOnly) else nothingFoundInstruction(nothingFound, lang, nothingFoundHealth)
        val ctx = if (hasContext) "\n\nContext:\n${contextOf(chunks, filesOnly)}" else ""
        val summary = history?.summary?.trim()?.takeIf { it.isNotEmpty() }?.let { "\n\nSummary of earlier conversation:\n$it" } ?: ""
        // After the fixed start (kept prefilled), so the list costs only its own tokens.
        val files = filesSection(filesNote, "").let { if (it.isEmpty()) "" else "\n\n$it" }
        val system = PromptMessage("system", "$instruction$ctxInstr $GROUNDING_INSTRUCTION$summary$files$ctx")
        val past = history?.turns.orEmpty().map { PromptMessage(it.role, it.text) }
        return listOf(system) + past + PromptMessage("user", userQuery + styleSection(reminderFor(styleReminder, lang)) + nothingFoundLine(nothingFound && !hasContext, lang, nothingFoundWords, nothingFoundHealth) + languageSection(languageOf, history, chunks.isNotEmpty(), filesOnly))
    }
}
