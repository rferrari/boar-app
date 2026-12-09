package team.sopa.boar.engine.answer

import team.sopa.boar.engine.rag.Js

/** A reasoning model's answer split from its thinking (port of src/services/thinking.ts). */
data class SplitThinking(val answer: String, val thinking: String?, val thinkingInProgress: Boolean)

/** Text helpers of the answer path; each a port of the TS function named in its comment, matched by golden tests. */
object AnswerText {
    private val MARKERS = listOf("<think>" to "</think>", "<|channel>thought" to "<channel|>")

    private fun orNull(s: String) = s.ifEmpty { null }

    private fun split(text: String, open: String, close: String): SplitThinking? {
        val o = text.indexOf(open)
        if (o == -1) {
            // Some templates open the block in the prompt, so only the closing marker is generated.
            val c = text.indexOf(close)
            if (c == -1) return null
            return SplitThinking(Js.trim(text.substring(c + close.length)), orNull(Js.trim(text.substring(0, c))), false)
        }
        val before = text.substring(0, o)
        val rest = text.substring(o + open.length)
        val c = rest.indexOf(close)
        if (c == -1) return SplitThinking(Js.trim(before), orNull(Js.trim(rest)), true)
        return SplitThinking(Js.trim(before + rest.substring(c + close.length)), orNull(Js.trim(rest.substring(0, c))), false)
    }

    /** splitThinking: <think>…</think> (Qwen3, LFM2.5) or <|channel>thought…<channel|> (Gemma 4). */
    fun splitThinking(text: String): SplitThinking {
        for ((open, close) in MARKERS) split(text, open, close)?.let { return it }
        // Mid-stream, only part of an opening marker may have arrived ("<|chan").
        val start = text.trimStart(Js::isSpace)
        if (start.isNotEmpty() && MARKERS.any { it.first.startsWith(start) }) return SplitThinking("", null, true)
        return SplitThinking(text, null, false)
    }

    /** stripThinking: the answer alone, for copying and history. */
    fun stripThinking(text: String): String = splitThinking(text).answer

    private val NOT_SPACE = "[^" + Js.WS.removePrefix("[").removeSuffix("]") + "]"
    private val INLINE = Regex("([.!?:])[ \\t]+-[ \\t]+(?=$NOT_SPACE)")
    private val NUMBERED = Regex("([.!?:])[ \\t]+(\\d{1,2})\\.[ \\t]+(?=$NOT_SPACE)")
    private val NUMBERED_BULLET = Regex("^- (\\d{1,2})\\. ")

    /** splitInlineBullets (src/services/answerFormat.ts): "Takeaway. - One. - Two." on separate lines. Display only. */
    fun splitInlineBullets(text: String): String {
        val lines = text.split("\n")
            .map { if (INLINE.findAll(it).count() >= 2) it.replace(INLINE, "$1\n- ") else it }
            .map { if (NUMBERED.findAll(it).count() >= 2) it.replace(NUMBERED, "$1\n$2. ") else it }
            .joinToString("\n")
            .split("\n")
        // "- 1. Drop… - 2. Cover…": an ordered list, not bullets holding numbers.
        return lines.mapIndexed { i, line ->
            val run = NUMBERED_BULLET.containsMatchIn(line) &&
                (NUMBERED_BULLET.containsMatchIn(lines.getOrElse(i - 1) { "" }) || NUMBERED_BULLET.containsMatchIn(lines.getOrElse(i + 1) { "" }))
            if (run) line.replaceFirst(NUMBERED_BULLET, "$1. ") else line
        }.joinToString("\n")
    }

    private val REF_LIST = Regex("(?i)\\n[ \\t]*(?:\\*\\*|__)?(?:references?|sources?)(?:\\*\\*|__)?[ \\t]*:(?:\\*\\*|__)?[^\\n]*(?:\\n[\\s\\S]*)?\\z")
    private val LITERAL_N = Regex("(?i)[ \\t]*\\[n\\]")
    private val NUMBER_CITE = Regex("[ \\t]*\\[(\\d+)\\]")
    private val SPACE_PUNCT = Regex("[ \\t]+([.,;:!?])")
    private val DOUBLE_SEP = Regex("([,;])(${Js.WS}*[,;])+")
    private val SPACES = Regex("[ \\t]{2,}")
    // The same marker twice in a row, side by side or across a full stop: "aegypti [1]. [1]" (LFM3-BR, adam on the X6, Dec 8).
    private val REPEAT_CITE = Regex("\\[(\\d+)\\]([.!?]?)[ \\t]*\\[\\1\\](?:\\2)?")
    // Markers left after the last full stop, at the very end: "no topo do menu [3]. [2]" (LFM3-BR, adam on the X6, Dec 9).
    // The whole run of marks moves with them: "Espera... [1]" gives "Espera [1]..." (CodeRabbit).
    private val TRAILING_CITES = Regex("([.!?…]+)((?:[ \\t]*\\[\\d+\\])+)[ \\t]*\\z")

    /**
     * cleanCitations (src/services/citations.ts): drops invented citations ("[n]", numbers past the sources, a trailing
     * "References:" list) and a marker that repeats the one just before it. [sourceCount] null (unknown) leaves numbered
     * citations alone. Display only.
     */
    fun cleanCitations(text: String, sourceCount: Int?): String {
        var out = text
        REF_LIST.find(out)?.let { if (it.range.first > 0) out = out.substring(0, it.range.first) }
        out = out.replace(LITERAL_N, "")
        if (sourceCount != null) {
            out = out.replace(NUMBER_CITE) { m ->
                // JavaScript's Number(): a number too long for a Long is still out of range.
                val i = m.groupValues[1].toBigInteger()
                if (i >= java.math.BigInteger.ONE && i <= sourceCount.toBigInteger()) m.value else ""
            }
        }
        // Spaces before punctuation go first, or "[1] . [1]" hides the repeat.
        out = out.replace(SPACE_PUNCT, "$1")
        // Repeats go first, or "[1]. [1]. [2]" keeps two full stops (CodeRabbit), and again after the move.
        while (REPEAT_CITE.containsMatchIn(out)) out = out.replace(REPEAT_CITE, "[$1]$2")
        // Markers after the last full stop belong to the sentence before it: they move inside ("menu [3][2]."). Only
        // when the sources are known, as the chat passes them: unknown leaves numbered citations alone.
        if (sourceCount != null) out = out.trimEnd().let { t ->
            t.replace(TRAILING_CITES) { m ->
                val gap = if (m.range.first > 0 && t[m.range.first - 1] == ']') "" else " "
                gap + m.groupValues[2].replace(Regex("[ \\t]+"), "") + m.groupValues[1]
            }
        }
        while (REPEAT_CITE.containsMatchIn(out)) out = out.replace(REPEAT_CITE, "[$1]$2")
        return Js.trim(out.replace(SPACE_PUNCT, "$1").replace(DOUBLE_SEP, "$1").replace(SPACES, " "))
    }
}
