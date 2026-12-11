package team.sopa.boar.engine.rag

/**
 * V24 (rag-search step 1, Dec 4 2026): the search's passages ranked by each passage's own stored vector. The search takes
 * [POOL] passages instead of the answer's few, orders them by the cosine of each one's vector to the question and keeps
 * the best. Measured on the full Portuguese pack (6.5 M passages, all with a vector), every key fact in the prompt went
 * from 8 to 13 of 26 questions, 25 to 32 of 66 with the held-out set, at the same prompt size.
 *
 * Only when every installed format-2 pack stores its passages' vectors (chunk_vecs) from the app's own search model:
 * the question is the only text embedded, the rest are primary-key reads. A pack without them would need every passage
 * embedded at question time (about 8 to 10 s on an 8 GB phone), so the search stays as it was ([of] gives null).
 * The other sources keep the vectors they already store: the knowledge base's float embeddings, a format-1 pack's int8.
 * A passage without one (none stored, or another size) goes after the scored ones, in the search's order.
 *
 * [PassageRerank] itself (internal) scores whatever packs it is given: RetrievalProbe's V24ref arm gives it only the
 * packs whose vectors are the search model's, the rest are embedded there.
 */
class PassageRerank internal constructor(private val packs: List<OpenPack>, private val kb: KnowledgeBase) {

    /** The [topK] passages of [pool] closest to [queryVec] by their stored vectors. */
    fun rerank(pool: List<Chunk>, queryVec: FloatArray, topK: Int, query: String? = null): List<Chunk> {
        val score = scores(pool, queryVec)
        // A stable sort: equal cosines keep the search's order. The question's rare words' passages first (order).
        // At most MAX_PER_ARTICLE passages of one article, across packs (capPerArticle).
        return capPerArticle(order(pool, score, query?.let(::rareWordsOf).orEmpty()), topK)
    }

    /** [query]'s content words that are rare across the installed format-2 packs (rareWords). A failing pack: none. */
    fun rareWordsOf(query: String): List<String> = runCatching {
        val wiki = packs.filterIsInstance<OpenPack.Format2>()
        if (wiki.isEmpty()) return emptyList()
        val words = queryWords(query)
        val counts = words.associateWith { w -> wiki.sumOf { it.pack.passageCount(w) } }
        rareWords(words, counts, wiki.sumOf { it.pack.indexedPassages })
    }.getOrDefault(emptyList())

    /** The cosine of each passage's stored vector to the question, for the passages that have one of the question's size. */
    fun scores(pool: List<Chunk>, queryVec: FloatArray): Map<String, Double> {
        val out = HashMap<String, Double>()
        val byId = packs.associateBy { it.id }
        val fromKb = ArrayList<String>()
        // Pack passages are "pack:<pack id>:<chunks.id>" (Packs.packHitToChunk, Packs.searchFormat1).
        val perPack = LinkedHashMap<OpenPack, MutableList<Pair<String, Long>>>()
        for (c in pool) {
            val id = c.chunkId
            val pack = if (id.startsWith(PREFIX)) byId[id.removePrefix(PREFIX).substringBeforeLast(':')] else null
            val n = id.substringAfterLast(':').toLongOrNull()
            if (pack != null && n != null) perPack.getOrPut(pack) { ArrayList() } += id to n else fromKb += id
        }
        for ((pack, ids) in perPack) {
            val vecs = runCatching {
                when (pack) {
                    is OpenPack.Format2 -> pack.pack.chunkVectors(ids.map { it.second })
                    is OpenPack.Format1 -> Packs.format1Vectors(pack.db, ids.map { it.second })
                }
            }.getOrDefault(emptyMap())
            for ((chunkId, n) in ids) vecs[n]?.takeIf { it.size == queryVec.size }?.let { out[chunkId] = RagPure.cosineInt8(queryVec, it) }
        }
        if (fromKb.isNotEmpty()) {
            val vecs = runCatching { kb.embeddings(fromKb) }.getOrDefault(emptyMap())
            for (id in fromKb) vecs[id]?.takeIf { it.size == queryVec.size }?.let { out[id] = RagPure.cosine(queryVec, it) }
        }
        return out
    }

    companion object {
        /** Passages the search takes before the rerank keeps the answer's: "V24", 24 for the chat's 4. */
        const val POOL = 24
        private const val PREFIX = "pack:"

        /** Passages of one article (by title) among the sources, across packs: as each pack's own search keeps. */
        const val MAX_PER_ARTICLE = 2

        /**
         * The first [topK] of [ordered] with at most [max] passages of one article (same title, case and spaces
         * ignored): the same article in several packs filled the sources and pushed out the one with the answer
         * ("capital de Minas Gerais" with the 11 Portuguese packs, Dec 8). Passages over the cap fill places nothing
         * else takes. A passage [later] says is in another language goes after every passage in the question's.
         */
        fun capPerArticle(ordered: List<Chunk>, topK: Int, max: Int = MAX_PER_ARTICLE, later: (Chunk) -> Boolean = { false }): List<Chunk> {
            val count = HashMap<String, Int>()
            val (kept, over) = ordered.partition { c ->
                val key = c.title.trim().lowercase()
                (count[key] ?: 0).let { n -> count[key] = n + 1; n < max }
            }
            // [later]: another language's passages (PackLanguageOrder) only fill what the question's language leaves, its
            // passages over the cap included (CodeRabbit, PR 167).
            val (keptLater, keptFirst) = kept.partition(later)
            val (overLater, overFirst) = over.partition(later)
            return (keptFirst + overFirst + keptLater + overLater).take(topK)
        }

        /**
         * [pool] by cosine ([score]; a passage without one after, in the search's order), except that each of the
         * question's [rare] words moves its best [RARE_LIFT] passages first, each group in that order. The search model
         * reads a rare name as a common one it resembles ("Glamsterdam" as Amsterdam, Dec 10); the passages that spell it
         * are the answer.
         */
        fun order(pool: List<Chunk>, score: Map<String, Double>, rare: List<String>): List<Chunk> {
            val ranked = pool.filter { it.chunkId in score }.sortedByDescending { score.getValue(it.chunkId) } + pool.filter { it.chunkId !in score }
            if (rare.isEmpty()) return ranked
            // Each rare word moves up only its best RARE_LIFT passages, so one word can't fill the top K and push the
            // question's other subject out ("Burj Khalifa … Lake Baikal", Dec 10).
            val lifted = LinkedHashSet<String>()
            // Each word picks its own best, overlaps counted once: two rare words of one name ("burj", "khalifa") pick the
            // same passages instead of four of that name (CodeRabbit).
            for (word in rare) ranked.filter { hasWord(it, word) }.take(RARE_LIFT).forEach { lifted += it.chunkId }
            val (up, rest) = ranked.partition { it.chunkId in lifted }
            return up + rest
        }

        /** [query]'s content words for the rarity check: folded first (lower case, no accents, composed or not: CodeRabbit), 4 letters or more, not a stopword. */
        fun queryWords(query: String): List<String> = Regex("[\\p{L}\\p{N}]+").findAll(NothingRelevant.fold(query)).map { it.value }
            .filter { it.length >= 4 && it !in WikiPackText.STOPWORDS }.distinct().toList()

        /** How many passages each rare word moves up, its best by cosine. */
        const val RARE_LIFT = 2

        /** [c]'s title or text has [word] as a whole word (any case, accents ignored, a plural "s" allowed either way). */
        fun hasWord(c: Chunk, word: String): Boolean {
            // A plural question word ("crocodiles") also matches its singular ("crocodile"): the "s" is optional (CodeRabbit).
            val stem = NothingRelevant.fold(word).let { if (it.length > 4 && it.endsWith("s") && !it.endsWith("ss")) it.dropLast(1) else it }
            val w = Regex("(?<![\\p{L}\\p{N}])${Regex.escape(stem)}s?(?![\\p{L}\\p{N}])")
            return w.containsMatchIn(NothingRelevant.fold(c.title)) || w.containsMatchIn(NothingRelevant.fold(c.body))
        }

        /** A word is rare in at most this many passages of every installed pack together, */
        const val RARE_MAX = 500L
        /** and in at most one in this many of them, so a small library calls fewer words rare. */
        const val RARE_SHARE = 1000L

        /**
         * The question's [words] that are rare across the installed packs: in at least one passage ([counts], summed over
         * the packs) and in no more than [RARE_MAX] nor one in [RARE_SHARE] of the [indexed] passages. A word no pack has
         * is NothingRelevant's case, not this one.
         */
        fun rareWords(words: List<String>, counts: Map<String, Long>, indexed: Long): List<String> {
            val cap = minOf(RARE_MAX, indexed / RARE_SHARE)
            return words.filter { (counts[it] ?: 0L) in 1..cap }
        }

        /**
         * The rerank over these sources, or null when the search stays as it was: no format-2 pack installed, one without
         * chunk_vecs, or one whose vectors aren't from the search model named [searchModelSha256].
         */
        fun of(packs: List<OpenPack>, kb: KnowledgeBase, searchModelSha256: String?): PassageRerank? {
            val wiki = packs.filterIsInstance<OpenPack.Format2>()
            if (wiki.isEmpty() || !wiki.all { it.pack.hasChunkVectorsFrom(searchModelSha256) }) return null
            return PassageRerank(packs, kb)
        }
    }
}
