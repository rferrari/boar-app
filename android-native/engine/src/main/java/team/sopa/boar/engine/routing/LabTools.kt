package team.sopa.boar.engine.routing

import team.sopa.boar.engine.answer.AnswerText
import team.sopa.boar.engine.rag.Facts

/**
 * The Boar Labs answer plugins' decisions, pure: which question each tool takes (with the language and health guards
 * that keep it off the rest), what Boar Guard repairs, the order the tool slot tries them in, and when the check slot
 * runs. The lab objects in app/src/labs/plugins wrap these; LabToolsCombinationTest runs them together.
 */
object LabTools {
    /** [tool]: the receipt code ("calculator-battery", "facts-population", "verdict-guard-date"); [text]: the answer. */
    data class Hit(val tool: String, val text: String)

    private fun notEnglish(q: String) = QueryContext.isPortugueseQuestion(q) || QueryContext.isSpanishQuestion(q)

    /** Longer than any calculation, trip or fact question: a pasted text goes to the model and the instant tools don't scan
     * it (their patterns took about 180 ms on 20,000 characters on a desktop JVM, several times that on a phone). Boar
     * Cohazard reads any length: it is the safety answer and about ten times cheaper. */
    const val MAX_QUESTION = 2_000

    /** A seed phrase or private key anywhere in the question: an instant fact or distance would drop that half of it. */
    private fun seed(q: String) = QueryContext.isSeedPhraseQuestion(q)

    /** Boar Calculator: CalcShortcut, with its own NumGuard lexicon over this and the earlier user turns. */
    fun calc(query: String, userTurns: List<String>): Hit? =
        if (query.length > MAX_QUESTION) null else CalcShortcut.answer(query, userTurns)?.let { Hit(it.code, it.text) }

    /** Boar Distance: English only, not a seed phrase; NumGuard's health lexicon over this and the earlier user turns keeps it off health. */
    fun distance(table: TravelDistance?, query: String, userTurns: List<String>): Hit? {
        if (query.length > MAX_QUESTION || notEnglish(query) || seed(query) || (listOf(query) + userTurns).any(NumGuard::healthLexicon)) return null
        return table?.answer(query)?.let { Hit("calculator-travel-distance", it.text) }
    }

    /** Boar Facts: English only, not a seed phrase; QueryContext's health detector over this and the earlier user turns keeps it off health. */
    fun facts(table: Facts?, query: String, userTurns: List<String>): Hit? {
        if (query.length > MAX_QUESTION || notEnglish(query) || seed(query) || (listOf(query) + userTurns).any(QueryContext::isHealthQuestion)) return null
        return table?.answer(query)?.let { Hit("facts-${it.template}", it.text) }
    }

    /**
     * Boar Facts as a source (adam, Dec 15): the table's line for the question, for the model to answer from, under the
     * same gates as [facts]: none for a health question, nor in a conversation whose earlier [userTurns] were about health.
     */
    fun factsSource(table: Facts?, query: String, userTurns: List<String> = emptyList()): team.sopa.boar.engine.rag.Chunk? {
        if (query.length > MAX_QUESTION || notEnglish(query) || seed(query) || (listOf(query) + userTurns).any(QueryContext::isHealthQuestion)) return null
        return table?.source(query)
    }

    /** The acute carbon monoxide card's tool id: Cohazard's, no bypass, never merged (as the planning card). */
    const val CO_ACUTE = "safety-fact-co-acute"

    /** Boar Cohazard: the acute card first, then planning questions about a fuel-burning device in an enclosed space.
     * English as before; then the Portuguese and Spanish patterns (draft answers in the question's language), whatever
     * the language detectors say: "gerador na garagem fechada" has none of their words. */
    fun coHazard(query: String): Hit? {
        // An alarm going off, a reading above 0 or a symptom with carbon monoxide named, or a symptom with a fuel-burning
        // device: the acute card first, in any of the three languages (t9 1535, 0110).
        CoHazard.acuteLanguage(query)?.let { return Hit(CO_ACUTE, CoHazard.acuteAnswer(query, it)) }
        if (!notEnglish(query) && CoHazard.isCoHazardQuestion(query)) return Hit("safety-fact-co-hazard", CoHazard.coHazardAnswer(query))
        return CoHazard.coHazardLanguage(query)?.let { Hit("safety-fact-co-hazard", CoHazard.coHazardAnswer(query, it)) }
    }

    /** Boar Guard: English, not health, no thinking block; else VerdictGuard's repair. */
    fun guard(question: String, answer: String): Hit? {
        if (notEnglish(question) || QueryContext.isHealthQuestion(question)) return null
        if (AnswerText.splitThinking(answer).let { it.thinking != null || it.thinkingInProgress }) return null
        return VerdictGuard.check(question, answer)?.let { Hit("verdict-guard-${it.kind}", it.text) }
    }

    /** Safety answers before the rest: Boar Cohazard's CO answer must win over a calculation or a fact in the same
     * question ("How long can I run a propane heater in the camper at 0.5 kg per hour?"). Then Boar Polyglot: a question
     * BOAR can't read gets its reply before a tool half-reads it. Grid order within a rank. */
    fun slotRank(labId: String): Int = when (labId) { "cohazard" -> 0; "polyglot" -> 1; else -> 2 }

    /** The first item with an answer; one that throws is skipped. Both slots dispatch through this. */
    fun <T, R : Any> first(items: List<T>, run: (T) -> R?): R? = items.firstNotNullOfOrNull { runCatching { run(it) }.getOrNull() }

    /** The check slot reads only a model's finished answer: not an instant tool answer, a stopped, timed-out or failed one,
     * an empty one, or one written by Deep Research or a recap ([path] other than null, "adaptive" or "staged"). Staged
     * answers are checked too (adam, Nov 14: Staged is the main answer style, on by default; Guard missed "No countries
     * are bigger than India" in one). */
    fun checksAnswer(instant: Boolean, stopped: Boolean, timedOut: Boolean, failed: Boolean, path: String?, blank: Boolean): Boolean =
        !instant && !stopped && !timedOut && !failed && path in CHECKED_PATHS && !blank

    private val CHECKED_PATHS = setOf(null, "adaptive", "staged")
}
