package team.sopa.boar.plugins

import team.sopa.boar.engine.rag.Chunk

/**
 * A step a Boar Labs plugin can add to the answer pipeline right after search: it reorders or filters the passages
 * (a reranker), given the question. Every answer path uses it (the chat, Deep Research, adaptive routing), through
 * BoarServices.search. With no stage, search is exactly the built-in one.
 */
fun interface SearchStage {
    /**
     * [chunks] in search order (twice [topK] when a stage is on, for it to choose from); return at most [topK], plus at
     * most [EXTRA] dated table sources after them (Facts' country figures, t9 0110 item 5).
     */
    fun process(query: String, chunks: List<Chunk>, topK: Int): List<Chunk>
}

/** How many sources a search stage may add after the search's own [topK]. */
const val EXTRA = team.sopa.boar.engine.rag.StagedSearch.EXTRA

object PipelineStages {
    /** Set by Boar Labs at start: the search stages of the labs switched on now, in grid order. */
    @Volatile var search: () -> List<SearchStage> = { emptyList() }

    /** The chat's earlier user turns, set before each answer: a stage that must skip a health conversation reads them. */
    @Volatile var userTurns: List<String> = emptyList()
}
