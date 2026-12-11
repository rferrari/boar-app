package team.sopa.boar.engine.rag

/**
 * S1, "more of the right article" (SearchArm.S1_1000; adam, 1 Dec): the sources as they are sent today, then whole
 * passages of the top [ARTICLES] articles until the sources reach the budget (about [DEFAULT_BUDGET] tokens). Each
 * article's lead goes first, then its passages closest in meaning to the question, one article at a time in turn; a
 * passage that doesn't fit is skipped and a smaller one may still go in. Moved from the desktop runner's
 * SearchArms.s1Context (measure/search-arms), same rules.
 *
 * One implementation for every answer that reads more: the chat's (StagedAnswer and AnswerPipeline take [contextFor])
 * and Deep Research's, per sub-question ([researchFor]). Reads the stores the search already has open: the knowledge
 * base (its parts and their float embeddings) and the packs: format 1 (their passages and int8 vectors) and format 2, every
 * Wikipedia pack since 2.2 (their passages and stored chunk_vecs; BOAR 2.3 item A: before it, S1 added nothing with them).
 * [embed] is the search model.
 */
class MoreOfArticle(
    private val kb: KnowledgeBase,
    private val packs: () -> List<OpenPack>,
    private val embed: (String) -> FloatArray,
    /** The app's search model's SHA-256: a format-2 pack's stored vectors rank passages only when they're from it. */
    private val searchModelSha256: () -> String? = { null },
) {
    /** One passage of an article, with its place in the article and its similarity to the question. */
    /** [lead]: the pack marked it as the article's lead (a Wikipedia article can open with its Key facts box). */
    data class Passage(val chunk: Chunk, val order: Long, val sim: Double, val lead: Boolean = false)

    /** The sources, and what S1 did: the articles, how many passages each had and how many it added. */
    data class Filled(
        val result: Compress.Result,
        val articles: List<String> = emptyList(),
        val articlePassages: List<Int> = emptyList(),
        val addedPerArticle: List<Int> = emptyList(),
        val leadsAdded: Int = 0,
        val leadsAlreadyInD: Int = 0,
    )

    /** What the last [extend] call did; null before the first. */
    @Volatile var last: Filled? = null
        private set

    /** Forgets [last], before a question whose answer may not search (so its row doesn't show the previous one's). */
    fun clear() { last = null }

    /**
     * The chat's context builder (StagedAnswer's and AnswerPipeline's `context`) for [arm]: today's sources
     * ([Compress.forAnswer]) and then more of the top articles. Null for D, so the answer runs exactly as before.
     */
    fun contextFor(arm: String?): ((String, List<Chunk>, String) -> Compress.Result)? {
        val budget = team.sopa.boar.engine.answer.SearchArm.budget(arm) ?: return null
        return { query, found, task -> extend(query, found, Compress.forAnswer(query, found, task), budget).result }
    }

    /**
     * Deep Research's builder (DeepResearch's `moreSources`) for [arm]: a sub-question's sources as Deep Research keeps
     * them (compressed to its own budget, off-topic ones dropped), then more of the top articles among those kept, to
     * the same budget. Null for D.
     */
    fun researchFor(arm: String?): ((String, List<Chunk>, List<Chunk>) -> List<Chunk>)? {
        val budget = team.sopa.boar.engine.answer.SearchArm.budget(arm) ?: return null
        return { sub, found, kept ->
            val docs = kept.map { it.docId }.toSet()
            val tokens = kept.sumOf { Compress.approxTokens("${it.title}\n${it.body}") }
            extend(sub, found.filter { it.docId in docs }, Compress.Result(kept, kept.indices.toList(), tokens, tokens), budget).result.chunks
        }
    }

    /** [base] (the sources as sent today) and more of the top articles of [found] up to [budget] tokens; kept in [last]. */
    fun extend(query: String, found: List<Chunk>, base: Compress.Result, budget: Int = DEFAULT_BUDGET): Filled {
        val articles = topArticles(found)
        if (articles.isEmpty() || base.tokensAfter >= budget) return Filled(base, articles.map { it.title }).also { last = it }
        // No search model to rank with (it failed): today's sources, never a failed answer.
        val q = runCatching { embed(query) }.getOrNull() ?: return Filled(base, articles.map { it.title }).also { last = it }
        val whole = articles.map { runCatching { articleOf(it, q) }.getOrDefault(emptyList()) }
        val filled = fill(base, found.map { it.chunkId }.toHashSet(), whole, budget).copy(articles = articles.map { it.title })
        last = filled
        return filled
    }

    /**
     * Every passage of [c]'s article, in article order (the lead first): a format-1 pack's by title, a format-2 pack's by
     * article id (in the shape the search sends them, ranked by their stored vectors when those are the question's size),
     * else the knowledge base's document.
     */
    fun articleOf(c: Chunk, q: FloatArray): List<Passage> {
        val pack = packOf(c)
        if (pack != null) {
            val open = packs().firstOrNull { it.id == pack.first } ?: return emptyList()
            if (open is OpenPack.Format2) {
                val articleId = c.docId.substringAfterLast(":a", "").toLongOrNull() ?: return emptyList()
                // Vectors from another search model (or an unknown one) rank nothing: every passage at 0, article order kept (CodeRabbit).
                val ours = open.pack.hasChunkVectorsFrom(searchModelSha256())
                return open.pack.allPassages(articleId, MAX_PASSAGES).map { (h, vec) ->
                    Passage(Packs.packHitToChunk(open.id, h).copy(matchType = MatchType.SEMANTIC), h.chunkId,
                        vec?.takeIf { ours && it.size == q.size }?.let { RagPure.cosineInt8(q, it) } ?: 0.0, lead = h.lead)
                }
            }
            val db = (open as OpenPack.Format1).db
            return db.query(
                """SELECT c.id, c.body, c.source, c.vec FROM chunks_fts f JOIN chunks c ON c.id = f.rowid
                   WHERE chunks_fts MATCH ? AND c.title = ? ORDER BY c.id LIMIT $MAX_PASSAGES""",
                listOf("title:\"${c.title.replace("\"", "\"\"")}\"", c.title),
            ) {
                val id = it.long(0)
                Passage(Chunk("pack:${pack.first}:$id", c.docId, c.title, it.string(1)!!, it.string(2)?.ifBlank { null },
                    matchType = MatchType.SEMANTIC), id, RagPure.cosineInt8(q, it.blob(3)!!))
            }
        }
        return kb.docPartsWithEmbeddings(c.docId).mapIndexed { n, part ->
            Passage(Chunk(part.chunkId, c.docId, c.title, part.body, part.source, collectionId = c.collectionId), n.toLong(),
                part.embedding?.let { RagPure.cosine(q, it) } ?: 0.0)
        }
    }

    companion object {
        const val DEFAULT_BUDGET = team.sopa.boar.engine.answer.SearchArm.S1_BUDGET
        const val ARTICLES = 3
        /** At most this many passages of one pack article are read. */
        const val MAX_PASSAGES = 400

        /** "pack:<pack id>:<row id>" of a pack passage (either format), else null. */
        fun packOf(c: Chunk): Pair<String, Long>? {
            if (!c.chunkId.startsWith("pack:")) return null
            val rest = c.chunkId.removePrefix("pack:")
            val id = rest.substringAfterLast(':').toLongOrNull() ?: return null
            return rest.substringBeforeLast(':') to id
        }

        /** The first passage of each of the first [ARTICLES] different documents, in the order the search found them. */
        fun topArticles(found: List<Chunk>): List<Chunk> =
            found.map { it.docId }.distinct().take(ARTICLES).map { doc -> found.first { it.docId == doc } }

        /**
         * [base] plus passages of [whole] (each article's passages, in article order) until the sources reach [budget]
         * tokens. [sent]: the passages the search found (D may send them), never added again.
         */
        fun fill(base: Compress.Result, sent: Set<String>, whole: List<List<Passage>>, budget: Int): Filled {
            // Each article's queue: its lead, then the rest by similarity to the question; what D found is already in.
            val leads = whole.map { all -> all.firstOrNull { it.lead } ?: all.minByOrNull { it.order } }
            val queues = whole.mapIndexed { i, all ->
                val rest = all.filter { it.chunk.chunkId !in sent }
                val lead = leads[i]?.takeIf { it in rest }
                ArrayDeque(listOfNotNull(lead) + rest.filter { it != lead }.sortedByDescending { it.sim })
            }
            fun cost(p: Passage) = Compress.approxTokens("${p.chunk.title}\n${p.chunk.body}")
            var used = base.tokensAfter
            val extra = ArrayList<Pair<Int, Passage>>()
            // Article by article in turn; a passage that doesn't fit is skipped, a smaller one may still fit.
            while (queues.any { it.isNotEmpty() }) {
                for ((ai, qu) in queues.withIndex()) {
                    val p = qu.removeFirstOrNull() ?: continue
                    if (used + cost(p) <= budget) { extra += ai to p; used += cost(p) }
                }
            }
            // In the prompt: D's sources, then each article's added passages in article order.
            val added = extra.sortedWith(compareBy({ it.first }, { it.second.order })).map { it.second.chunk }
            val chunks = base.chunks + added
            return Filled(
                Compress.Result(chunks, base.keptIndices, base.tokensBefore, chunks.sumOf { Compress.approxTokens("${it.title}\n${it.body}") }),
                articlePassages = whole.map { it.size },
                addedPerArticle = whole.indices.map { i -> extra.count { it.first == i } },
                leadsAdded = extra.count { (ai, p) -> p == leads[ai] },
                leadsAlreadyInD = leads.count { it != null && it.chunk.chunkId in sent },
            )
        }
    }
}
