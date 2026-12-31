package team.sopa.boar.engine.rag

/**
 * The knobs of [Retriever.retrieve]: how keyword and meaning results are weighed in [RagPure.fuse], and the similarity
 * floors a hit must clear. [DEFAULT] is today's retrieval exactly.
 */
data class RetrievalParams(
    /** Weight of the keyword (BM25) results in the fusion. */
    val lexicalWeight: Double = 0.5,
    /** Weight of the meaning (embedding) results in the fusion. */
    val semanticWeight: Double = 0.5,
    /**
     * Cosine floor for a semantic hit from the knowledge base or a format-1 pack to count, set by hand. Null: the search
     * model's own (SearchModelFloors, applied by [withModelFloors]); read it through [minSemanticSimilarity].
     */
    val minSemanticFloor: Double? = null,
    /** Real similarity a knowledge-base or format-1 hit needs before it can reach the model, set by hand; null as above. */
    val answerMinFloor: Double? = null,
    /**
     * The user's own files only (a question about them, FileQuestion): no library, no packs, and a meaning hit passes at
     * [minSemanticSimilarity] instead of [answerMinSimilarity], since nothing else can come back.
     */
    val ownOnly: Boolean = false,
    /** With [ownOnly]: this file alone, the one the question names (FileQuestion.Named). */
    val ownFile: OwnFiles.File? = null,
    /** With [ownFile]: the question asks for a summary, so the file's opening comes first. */
    val opening: Boolean = false,
) {
    /** The floor in use: the one set by hand or by the search model, else bge-small's. */
    val minSemanticSimilarity: Double get() = minSemanticFloor ?: RagPure.MIN_SEMANTIC_SIMILARITY
    /** The answer floor in use, likewise. */
    val answerMinSimilarity: Double get() = answerMinFloor ?: RagPure.ANSWER_MIN_SIMILARITY

    companion object {
        val DEFAULT = RetrievalParams()
    }
}

/** How retrieval ranks what it finds; CUSTOM keeps whatever weights and floors were set by hand. */
enum class RetrievalMode {
    BALANCED, KEYWORD, MEANING, CUSTOM;

    /** This mode's parameters; [custom] is used for CUSTOM only. */
    fun params(custom: RetrievalParams = RetrievalParams.DEFAULT): RetrievalParams = when (this) {
        BALANCED -> RetrievalParams.DEFAULT
        KEYWORD -> RetrievalParams.DEFAULT.copy(semanticWeight = 0.0)
        MEANING -> RetrievalParams.DEFAULT.copy(lexicalWeight = 0.0)
        CUSTOM -> custom
    }
}
