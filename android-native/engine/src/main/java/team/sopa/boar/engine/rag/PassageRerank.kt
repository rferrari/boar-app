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
    fun rerank(pool: List<Chunk>, queryVec: FloatArray, topK: Int): List<Chunk> {
        val score = scores(pool, queryVec)
        // A stable sort: equal cosines keep the search's order.
        val scored = pool.filter { it.chunkId in score }.sortedByDescending { score.getValue(it.chunkId) }
        // At most MAX_PER_ARTICLE passages of one article, across packs (capPerArticle).
        return capPerArticle(scored + pool.filter { it.chunkId !in score }, topK)
    }

    /**
     * BOAR 2.3 item D: the first of [kept] (the best passage) and, second, its article's passage closest to the question
     * (WikiPack.articlePassages by meaning: any of the article's passages, not only the pool's), then the rest of [kept], as
     * many as [topK]. A key fact is often in the best article's other passage, and the 24→4 cut kept related articles'
     * passages instead. Measured on the desktop (phase1-20261209): every key fact in the prompt 12 → 14 of 26 (Portuguese,
     * Encyclopedia), 16 → 22 and 14 → 17 of 40 held-out Portuguese, +1 on each English set. [kept] as it is when the best
     * passage isn't a format-2 pack's, or its article has no other passage with a stored vector.
     */
    fun withArticleCompanion(kept: List<Chunk>, query: String, queryVec: FloatArray, topK: Int): List<Chunk> {
        val best = kept.firstOrNull() ?: return kept
        if (!best.chunkId.startsWith(PREFIX)) return kept
        val packId = best.chunkId.removePrefix(PREFIX).substringBeforeLast(':')
        val wp = (packs.firstOrNull { it.id == packId } as? OpenPack.Format2)?.pack ?: return kept
        val articleId = best.docId.substringAfterLast(":a").toLongOrNull() ?: return kept
        val own = runCatching { wp.articlePassages(articleId, wp.stems(query), passageVec = queryVec) }.getOrDefault(emptyList())
            .map { Packs.packHitToChunk(packId, it) }.filter { it.chunkId != best.chunkId }
        val score = scores(own, queryVec)
        // The first of the closest on a tie (the article's own order).
        val companion = own.filter { it.chunkId in score }.maxByOrNull { score.getValue(it.chunkId) } ?: return kept
        return (listOf(best, companion) + kept).distinctBy { it.chunkId }.take(topK)
    }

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
