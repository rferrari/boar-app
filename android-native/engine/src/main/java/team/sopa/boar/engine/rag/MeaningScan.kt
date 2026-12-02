package team.sopa.boar.engine.rag

/**
 * Bench only (the embedding test, t9 0436 item 5): meaning only, by brute force. The question's vector against every
 * chunk's int8 vector of the given format-1 packs, the [k] best by cosine, with no keyword candidates, no English-names
 * second search and no similarity floor. The chat never calls this; a bench request reaches it with
 * "retrieval": "meaning-all" in a debug build. Format-2 packs have no per-chunk vectors and are not scanned.
 */
object MeaningScan {
    private class Hit(val pack: OpenPack.Format1, val id: Long, val score: Double)

    fun top(packs: List<OpenPack>, queryVec: FloatArray, k: Int = RagPure.ANSWER_CONTEXT_CHUNKS): List<Chunk> {
        if (queryVec.isEmpty() || k <= 0) return emptyList()
        val hits = packs.filterIsInstance<OpenPack.Format1>().flatMap { p ->
            p.db.query("SELECT id, vec FROM chunks") { r ->
                r.blob(1)?.takeIf { it.size == queryVec.size }?.let { Hit(p, r.long(0), RagPure.cosineInt8(queryVec, it)) }
            }.filterNotNull()
        }.sortedByDescending { it.score }.take(k)
        // Only the winners' text is read.
        return hits.mapNotNull { h ->
            h.pack.db.query("SELECT title, body, source FROM chunks WHERE id = ?", listOf(h.id)) { r ->
                val title = r.string(0)!!
                Chunk(
                    "pack:${h.pack.id}:${h.id}", "pack:${h.pack.id}:$title", title, r.string(1)!!, r.string(2)?.ifBlank { null },
                    score = h.score, matchType = MatchType.SEMANTIC, similarity = h.score,
                )
            }.firstOrNull()
        }
    }

    /** How many format-1 chunks [top] compares a question with (the work per question). */
    fun chunkCount(packs: List<OpenPack>): Long =
        packs.filterIsInstance<OpenPack.Format1>().sumOf { p -> runCatching { p.db.query("SELECT COUNT(*) FROM chunks") { it.long(0) }.first() }.getOrDefault(0L) }
}
