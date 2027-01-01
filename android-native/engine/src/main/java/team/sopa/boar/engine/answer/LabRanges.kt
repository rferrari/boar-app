package team.sopa.boar.engine.answer

/**
 * Results against their reference ranges, decided in code (t9 2330 b; adam: "send blood test fix"). On the F3 the 1.7B
 * summarized a blood test as "Total cholesterol and LDL levels are below the target thresholds" (231 against "below 190",
 * 162 against "below 130") and HDL 48 as "below … above 40". The model is given these marks with the passage, so it
 * doesn't compare numbers itself. A row the code can't read (no number, no range it knows, units that differ) is left
 * unmarked, never guessed. Pure: text in, marks out.
 */
object LabRanges {
    enum class Mark { WITHIN, ABOVE, BELOW }

    /** One result: its name, value and range as the file writes them, and the mark. */
    data class Row(val name: String, val value: String, val range: String, val mark: Mark)

    private const val NUM = """\d+(?:[.,]\d+)?"""
    private const val UNIT = """[\p{L}µ%/]+(?:/[\p{L}]+)?"""

    /** "| Test | Result | Reference |" rows, or "Test: Result (Reference)" lines. */
    private val TABLE_ROW = Regex("""^\s*\|\s*([^|]+?)\s*\|\s*([^|]+?)\s*\|\s*([^|]+?)\s*\|""")
    private val LINE_ROW = Regex("""^\s*[-*•]?\s*([\p{L}][^:\n]{0,40}?)\s*:\s*($NUM\s*$UNIT?)\s*\(([^)\n]{2,40})\)""")
    private val VALUE = Regex("""^\s*($NUM)\s*($UNIT)?\s*$""")

    // The ranges, EN and PT, each with its unit (optional).
    private val BETWEEN = Regex("""^\s*(?:de\s+|entre\s+|from\s+)?($NUM)\s*($UNIT)?\s*(?:to|-|–|a|até|e|and)\s*($NUM)\s*($UNIT)?\s*$""", RegexOption.IGNORE_CASE)
    // "Up to 190", "até 190", "≤ 190" include 190; "below 190" doesn't (validator P-C2: 190 against "até 190" read ABOVE).
    private val UNDER = Regex("""^\s*(below|under|less than|lower than|up to|no more than|<=|≤|<|abaixo de|menor que|menos de|até|no máximo|inferior a)\s*($NUM)\s*($UNIT)?\s*$""", RegexOption.IGNORE_CASE)
    private val OVER = Regex("""^\s*(above|over|more than|greater than|at least|no less than|>=|≥|>|acima de|maior que|mais de|superior a|pelo menos|no mínimo)\s*($NUM)\s*($UNIT)?\s*$""", RegexOption.IGNORE_CASE)
    private val INCLUSIVE = Regex("""^(?:up to|no more than|<=|≤|até|no máximo|at least|no less than|>=|≥|pelo menos|no mínimo)$""", RegexOption.IGNORE_CASE)

    /**
     * "1.250" or "1,250": a thousands mark or a decimal one, the file doesn't say (validator P-C1: 1.250 mg/dL against
     * "abaixo de 150" read WITHIN, a false comfort). One separator, three digits after it, a non-zero whole part.
     */
    private val AMBIGUOUS = Regex("""(?<![\d.,])[1-9]\d{0,2}[.,]\d{3}(?![\d.,])""")

    private fun num(s: String) = s.replace(',', '.').toDoubleOrNull()
    /**
     * The range's unit agrees with the value's. A value with a unit against a range without one is compared only when the
     * table's header names that unit (validator P-C3: 6,5 mmol/L against "abaixo de 190" read WITHIN).
     */
    private fun sameUnit(value: String?, range: String?, context: String) = when {
        value.isNullOrBlank() -> true
        range.isNullOrBlank() -> Regex("(?<![\\p{L}])${Regex.escape(value)}(?![\\p{L}])", RegexOption.IGNORE_CASE).containsMatchIn(context)
        else -> value.equals(range, ignoreCase = true)
    }

    /**
     * The mark for a value against a range written as the file writes it; null when it can't tell. [context]: the table's
     * header row, where a unit for the whole column may be written.
     */
    fun mark(value: String, range: String, context: String = ""): Mark? {
        // Units or magnitudes that don't line up: never guess a direction (t9 0435).
        if (AMBIGUOUS.containsMatchIn(value) || AMBIGUOUS.containsMatchIn(range)) return null
        val v = VALUE.matchEntire(value.trim()) ?: return null
        val x = num(v.groupValues[1]) ?: return null
        val unit = v.groupValues[2].ifBlank { null }
        BETWEEN.matchEntire(range.trim())?.let { m ->
            val lo = num(m.groupValues[1]) ?: return null; val hi = num(m.groupValues[3]) ?: return null
            if (lo > hi || !sameUnit(unit, m.groupValues[4].ifBlank { m.groupValues[2] }, context)) return null
            return when { x < lo -> Mark.BELOW; x > hi -> Mark.ABOVE; else -> Mark.WITHIN }
        }
        UNDER.matchEntire(range.trim())?.let { m ->
            val lim = num(m.groupValues[2]) ?: return null
            if (!sameUnit(unit, m.groupValues[3], context)) return null
            val within = if (INCLUSIVE.matches(m.groupValues[1])) x <= lim else x < lim
            return if (within) Mark.WITHIN else Mark.ABOVE
        }
        OVER.matchEntire(range.trim())?.let { m ->
            val lim = num(m.groupValues[2]) ?: return null
            if (!sameUnit(unit, m.groupValues[3], context)) return null
            val within = if (INCLUSIVE.matches(m.groupValues[1])) x >= lim else x > lim
            return if (within) Mark.WITHIN else Mark.BELOW
        }
        return null
    }

    /** Every result row in [text] the code can mark. */
    fun rows(text: String): List<Row> = marks(text).map { it.second }

    /** Each marked row's own words in [text], as shortening keeps them (single spaces), with its mark. */
    private fun rowTexts(text: String): List<Pair<String, Mark>> = marks(text).map { (row, r) -> row.trim().replace(Regex(" {2,}"), " ") to r.mark }

    private fun marks(text: String): List<Pair<String, Row>> {
        val lines = text.lines()
        // A table's header: the row right above its "|---|" line; its words can give a column's unit.
        val sep = Regex("""^\s*\|?\s*:?-{3,}""")
        return lines.withIndex().mapNotNull { (i, l) ->
            if (sep.containsMatchIn(l)) return@mapNotNull null
            val m = TABLE_ROW.find(l) ?: LINE_ROW.find(l) ?: return@mapNotNull null
            val header = if (m.value.trimStart().startsWith("|")) lines.subList(0, i).withIndex().lastOrNull { (k, _) -> k + 1 < lines.size && sep.containsMatchIn(lines[k + 1]) }?.value.orEmpty() else ""
            val (name, value, range) = Triple(m.groupValues[1].trim(), m.groupValues[2].trim(), m.groupValues[3].trim())
            mark(value, range, header)?.let { m.value to Row(name, value, range, it) }
        }
    }

    /** [c] with its marks after its text, when it is a part of the user's files that has results: what the chat and the test runners give the model. */
    fun marked(c: team.sopa.boar.engine.rag.Chunk, pt: Boolean): team.sopa.boar.engine.rag.Chunk =
        if (c.collectionId == null) c else note(c.body, pt)?.let { c.copy(body = c.body + "\n\n" + it) } ?: c

    private fun word(m: Mark, pt: Boolean) = when (m) {
        Mark.WITHIN -> if (pt) "DENTRO da faixa" else "WITHIN its range"
        Mark.ABOVE -> if (pt) "ACIMA da faixa" else "ABOVE its range"
        Mark.BELOW -> if (pt) "ABAIXO da faixa" else "BELOW its range"
    }

    private fun tag(m: Mark, pt: Boolean) = " (BOAR: ${word(m, pt)})"
    private val TAG = Regex(""" \(BOAR: (?:WITHIN its range|ABOVE its range|BELOW its range|DENTRO da faixa|ACIMA da faixa|ABAIXO da faixa)\)""")

    /**
     * [shorten] (Compress, MoreOfArticle) on what the search [found], then BOAR's mark beside each result still in a
     * file's shortened text. Marked before it, a long file's marks were cut. Beside each result, not [note]'s block: with
     * the block a 4B answered "not listed" to a question on another file (desktop, 1 Jan).
     */
    fun shortened(found: List<team.sopa.boar.engine.rag.Chunk>, pt: Boolean, shorten: (List<team.sopa.boar.engine.rag.Chunk>) -> team.sopa.boar.engine.rag.Compress.Result): team.sopa.boar.engine.rag.Compress.Result {
        val files = found.map { if (it.collectionId == null) it else it.copy(body = fileText(it.body)) }
        val r = shorten(files)
        val results = files.filter { it.collectionId != null }.associate { it.chunkId to rowTexts(it.body) }
        var added = 0
        val chunks = r.chunks.map { c ->
            // A part [shorten] added itself (MoreOfArticle) comes whole, so its own rows are read.
            val rows = if (c.collectionId == null) emptyMap() else (results[c.chunkId] ?: rowTexts(c.body)).toMap()
            // Each time the file writes it, in one pass: "- Zinc: 90 (…)" holds "Zinc: 90 (…)", the longer one first.
            val body = if (rows.isEmpty()) c.body else Regex(rows.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) })
                .replace(c.body) { m -> m.value + tag(rows.getValue(m.value), pt) }
            added += team.sopa.boar.engine.rag.Compress.approxTokens(body) - team.sopa.boar.engine.rag.Compress.approxTokens(c.body)
            c.copy(body = body)
        }
        return r.copy(chunks = chunks, tokensAfter = r.tokensAfter + added)
    }

    // What the model is told about the marks. It is not the user's to read, nor the file's to be quoted ([shown], [fileText]).
    private const val TELL_EN = " Say each mark exactly; never compare numbers yourself"
    private const val TELL_PT = " Diga cada marcação exatamente; nunca compare números você mesmo"
    private val BLOCK = Regex("""\n*(?:Computed by BOAR from this file's own numbers|Calculado pelo BOAR com os números deste arquivo)[^\n]*(?:\n- [^\n]*\(ref\. [^\n]*)*""")

    /** [body] as the Sources view shows it: the marks stay, the instruction to the model goes. */
    fun shown(body: String): String = body.replace(TELL_EN, "").replace(TELL_PT, "")

    /** [body] without BOAR's block: only what the file says, for the quote cards. */
    fun fileText(body: String): String = TAG.replace(BLOCK.replace(body, ""), "")

    /**
     * The marks as one block for the model, in [pt] Portuguese or English; null when no row could be marked. Each row
     * names the result, its value and range as written, and the mark in capitals.
     */
    fun note(text: String, pt: Boolean): String? {
        val rs = rows(text).takeIf { it.isNotEmpty() } ?: return null
        // Said as BOAR's, not the file's: it shows in the Sources view with the passage.
        val head = if (pt) "Calculado pelo BOAR com os números deste arquivo (não está escrito no arquivo); cada resultado e a sua faixa.$TELL_PT:" else
            "Computed by BOAR from this file's own numbers (not written in the file); each result against its range.$TELL_EN:"
        // The range as a reference, "(ref. below 190 mg/dL)": "ACIMA da faixa (abaixo de 190)" came back from the model as
        // "ACIMA da faixa de abaixo de 190" (t9 0115 item 5).
        return head + "\n" + rs.joinToString("\n") { "- ${it.name}: ${it.value}, ${word(it.mark, pt)} (ref. ${it.range})" }
    }
}
