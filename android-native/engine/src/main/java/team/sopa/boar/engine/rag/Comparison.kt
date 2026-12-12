package team.sopa.boar.engine.rag

/**
 * The two sides of an obvious comparison question, in English or Portuguese (adam, X6, Dec 3: "Brasil e Rússia
 * comparados" quoted Russia twice and Brazil never). The search looks each side up by name and compression keeps both
 * sides' passages, so neither drops out. Only plain patterns: a question that doesn't match one is searched as before.
 */
object Comparison {
    private const val END = """\s*(?:[,;:?.!]|\s+(?:and|e)\s+(?:by|por)\b|$)"""
    // A side is a name, not a clause: at most five words.
    private const val SIDE = """((?:[^\s,;:?.!]+\s+){0,4}?[^\s,;:?.!]+)"""
    private val PATTERNS = listOf(
        // English
        Regex("""(?i)\bdifferences?\s+between\s+$SIDE\s+and\s+$SIDE$END"""),
        Regex("""(?i)\bcompare\s+$SIDE\s+(?:and|with|to)\s+$SIDE$END"""),
        Regex("""(?i)^(?:compare\s+)?$SIDE\s+(?:vs\.?|versus)\s+$SIDE$END"""),
        Regex("""(?i)^which\b[^,]*,\s*$SIDE\s+or\s+$SIDE$END"""),
        Regex("""(?i)^(?:is|are|does|do|was|were|did)\s+$SIDE\s+(?:have\s+|has\s+)?(?:more|less|fewer|\w{2,}er)\b(?:\s+\w+)?\s+than\s+$SIDE$END"""),
        Regex("""(?i)\bhow\s+(?:did|does|do)\s+$SIDE\s+differ\s+from\s+$SIDE$END"""),
        // Portuguese
        Regex("""(?iu)\bdiferen[çc]as?\s+entre\s+$SIDE\s+e\s+$SIDE$END"""),
        Regex("""(?iu)\bcompar(?:e|ar|ando)\s+$SIDE\s+(?:e|com)\s+$SIDE$END"""),
        Regex("""(?iu)^$SIDE\s+(?:e|x|vs\.?|versus)\s+$SIDE\s+comparad[oa]s\b"""),
        Regex("""(?iu)^$SIDE\s+(?:x|vs\.?|versus)\s+$SIDE$END"""),
        Regex("""(?iu)^(?:qual|quem)\b[^,]*,\s*$SIDE\s+ou\s+$SIDE$END"""),
        Regex("""(?iu)^$SIDE\s+(?:é|e|são|tem|têm|possui)\s+(?:mais|menos|maior|menor)\b(?:\s+\p{L}+)?\s+(?:que|do\s+que)\s+$SIDE$END"""),
    )
    private val ARTICLE = Regex("""(?iu)^(?:the|a|an|o|a|os|as|um|uma)\s+""")

    fun sides(query: String): Pair<String, String>? {
        val q = query.trim()
        for (p in PATTERNS) {
            val m = p.find(q) ?: continue
            val a = m.groupValues[1].replace(ARTICLE, "").trim()
            val b = m.groupValues[2].replace(ARTICLE, "").trim()
            if (a.isNotEmpty() && b.isNotEmpty() && !a.equals(b, ignoreCase = true)) return a to b
        }
        return null
    }

    /**
     * The English article names of a Portuguese comparison's sides, each side read on its own: a one-word side is a name
     * there ("Brasil", "leão"), where the whole question's names pass skips short words that aren't capitalized mid-sentence.
     */
    fun englishSideNames(query: String, lexicon: Map<String, String>): List<String> {
        val (a, b) = sides(query) ?: return emptyList()
        return listOf(a, b).mapNotNull { PtLexicon.englishNamesIn(it, lexicon, max = 1).firstOrNull() }.distinct()
    }

    /**
     * The passages compression keeps for a comparison, one per side, so a side whose text shares no word with the question
     * (an English article for a Portuguese question) isn't cut. A side is the first passage whose title has its words;
     * a side no title matches (a Portuguese name, "Brasil") takes the first other article among the search's first two,
     * never a disambiguation list. Empty for any other question.
     */
    fun pinnedSides(query: String, chunks: List<Chunk>): Set<String> {
        val (a, b) = sides(query) ?: return emptySet()
        val usable = chunks.filter { !Retriever.isDisambiguation(it) }
        fun titleMatches(side: String, c: Chunk): Boolean {
            val want = Compress.tokenizeTerms(side).toSet()
            val have = Compress.tokenizeTerms(c.title).toSet()
            return want.isNotEmpty() && have.isNotEmpty() && (have.containsAll(want) || want.containsAll(have))
        }
        val picks = arrayOfNulls<Chunk>(2)
        listOf(a, b).forEachIndexed { i, side -> picks[i] = usable.firstOrNull { c -> titleMatches(side, c) && picks.none { it?.title == c.title } } }
        val leading = usable.distinctBy { it.title.trim().lowercase() }.take(2)
        for (i in picks.indices) if (picks[i] == null) picks[i] = leading.firstOrNull { c -> picks.none { it?.title == c.title } }
        return picks.filterNotNull().map { it.chunkId }.toSet()
    }

    /**
     * BOAR-168: each side of a comparison keeps a passage when the search found one. A side the cut dropped (Tigre, behind
     * three passages of Leão) takes the place of the last second passage of an article already kept; the order and the
     * count stay. Any other question, or a side no found passage is titled for, is unchanged.
     */
    fun keepBothSides(query: String, kept: List<Chunk>, pool: List<Chunk>): List<Chunk> {
        val (a, b) = sides(query) ?: return kept
        val out = kept.toMutableList()
        for (side in listOf(a, b)) {
            if (out.any { sideTitled(side, it) }) continue
            val add = pool.firstOrNull { sideTitled(side, it) && !Retriever.isDisambiguation(it) && out.none { o -> o.chunkId == it.chunkId } } ?: continue
            val titles = out.map { it.title.trim().lowercase() }
            val spare = out.indices.lastOrNull { i -> titles.subList(0, i).contains(titles[i]) } ?: continue
            out.removeAt(spare)
            out += add
        }
        return out
    }

    private fun sideTitled(side: String, c: Chunk): Boolean {
        val want = Compress.tokenizeTerms(side).toSet()
        val have = Compress.tokenizeTerms(c.title).toSet()
        return want.isNotEmpty() && have.isNotEmpty() && (have.containsAll(want) || want.containsAll(have))
    }
}
