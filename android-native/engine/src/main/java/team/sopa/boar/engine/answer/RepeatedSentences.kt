package team.sopa.boar.engine.answer

/**
 * The details' sentences that repeat the short answer, dropped (adam, 1 Dec: "dedupe go"). The 1.7B copied its short
 * answer word for word at the start of the details, despite the prompt (check7: Kenya, Greenland). A sentence counts as a
 * repeat when its words (citations and punctuation aside) are the same as a short-answer sentence's, or nearly (90%), or
 * when 80% of its content words are already in the short answer, said in other words (the mosquito answer, check7).
 */
object RepeatedSentences {
    private val SPLIT = Regex("""(?<=[.!?])\s+|(?<=\])\s+(?=\p{Lu})""")
    private val CITATION = Regex("""\[\d+]""")
    private val WORD = Regex("""[\p{L}\p{N}]+""")

    private fun words(s: String) = WORD.findAll(CITATION.replace(s, " ").lowercase()).map { it.value }.toList()

    private fun same(a: List<String>, b: List<String>): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        val sa = a.toSet(); val sb = b.toSet()
        return sa.intersect(sb).size.toDouble() / sa.union(sb).size >= 0.9
    }

    /** Small words that say nothing on their own, left out of the "same content" share. EN and PT. */
    private val STOP = ("a an the and or but of to in on at by for with as is are was were be been it its this that these those " +
        "they them their he she his her which who also such than then there not no do does did has have had from into over " +
        "o os as um uma uns umas e ou de do da dos das em no na nos nas por para com como que se é são foi eram ele ela eles elas seu sua").split(" ").toSet()

    private fun content(ws: List<String>) = ws.filter { it !in STOP }.toSet()

    /** At least this many content words, and this share of them already in the short answer: the same point again. */
    private const val MIN_CONTENT = 6
    private const val SAME_SHARE = 0.8

    /** Numbers and capitalised words: a sentence that brings one the short answer lacks says something new. */
    private val FACT = Regex("""\p{N}[\p{N}.,]*|\p{Lu}[\p{L}]+""")
    private fun facts(s: String) = FACT.findAll(CITATION.replace(s, " ")).map { it.value.lowercase().trimEnd('.', ',') }.toSet()

    fun drop(intro: String, details: String): String {
        val seen = intro.split(SPLIT).map(::words).filter { it.isNotEmpty() }
        if (seen.isEmpty()) return details
        // The short answer's content words and facts, all its sentences together: a details sentence can merge two of them.
        val introContent = content(seen.flatten())
        val introFacts = facts(intro)
        // The details' sentences with their places in the text, so what stays keeps its own line breaks and lists.
        val pieces = ArrayList<IntRange>()
        var from = 0
        for (m in SPLIT.findAll(details)) { if (m.range.first > from) pieces += from until m.range.first; from = m.range.last + 1 }
        if (from < details.length) pieces += from until details.length
        val drop = HashSet<Int>()
        var droppedLast = false
        for ((i, r) in pieces.withIndex()) {
            val text = details.substring(r)
            val w = words(text)
            // A citation-only piece ("[1]") after a dropped sentence goes with it.
            if (w.isEmpty()) { if (droppedLast) drop += i; continue }
            val cw = content(w)
            droppedLast = seen.any { same(it, w) } ||
                (cw.size >= MIN_CONTENT && cw.count { it in introContent }.toDouble() / cw.size >= SAME_SHARE && (facts(text) - introFacts).isEmpty())
            if (droppedLast) drop += i
        }
        if (drop.isEmpty()) return details
        val out = StringBuilder()
        var keepFrom = 0
        for ((i, r) in pieces.withIndex()) if (i in drop) {
            out.append(details, keepFrom, r.first)
            // The space after a dropped sentence goes with it.
            var next = r.last + 1
            while (next < details.length && details[next].isWhitespace()) next++
            keepFrom = next
        }
        out.append(details, keepFrom, details.length)
        return out.toString().trim()
    }
}
