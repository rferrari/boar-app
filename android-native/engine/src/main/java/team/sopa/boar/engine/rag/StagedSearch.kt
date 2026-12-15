package team.sopa.boar.engine.rag

/**
 * Search with the plugins' search stages, as the chat and the benchmark both run it. With a stage on, the search
 * returns twice [topK] passages for the stages to choose from, the user's file part placed within the first [topK]
 * (F3, Dec 13); each stage keeps at most [topK] plus [EXTRA] table sources. A stage that fails is skipped. My imports
 * ([ownOnly]) answers only from the user's files: no stage runs there.
 */
object StagedSearch {
    /** How many sources the stages may add after the search's own [topK] (Facts' table line). */
    const val EXTRA = 1

    fun run(
        query: String, topK: Int, ownOnly: Boolean, stages: List<(String, List<Chunk>, Int) -> List<Chunk>>,
        retrieve: (k: Int, ownPlace: Int) -> List<Chunk>,
    ): List<Chunk> {
        if (stages.isEmpty() || ownOnly) return retrieve(topK, topK)
        var chunks = retrieve(topK * 2, topK)
        for (st in stages) chunks = runCatching { st(query, chunks, topK) }.getOrDefault(chunks)
        return chunks.take(topK + EXTRA)
    }
}
