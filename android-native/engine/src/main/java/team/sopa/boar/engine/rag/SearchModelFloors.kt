package team.sopa.boar.engine.rag

/**
 * The similarity floors of one search (embedding) model. Cosines are on each model's own scale: bge-small's unrelated
 * passages score ~0.3–0.5, granite-embedding-97m-multilingual-r2's ~0.67, so a floor set for one model doesn't filter
 * for the other. A model is named by its GGUF's SHA-256, the same key a pack records in meta.embeddingModelSha256.
 */
data class SearchModelFloors(
    /** A knowledge-base or format-1 meaning hit counts at all (RetrievalParams.minSemanticSimilarity). */
    val minSemanticSimilarity: Double,
    /** A knowledge-base or format-1 hit can reach the model (RetrievalParams.answerMinSimilarity). */
    val answerMinSimilarity: Double,
    /** A format-2 pack's keyword hit is kept on its article's lead similarity alone (WikiPackText.SEMANTIC_KEEP). */
    val packSemanticKeep: Double,
    /**
     * A format-2 pack's meaning path: articles whose lead vector is at least this close to the question are candidates,
     * and a keyword hit under it is dropped. Null: no meaning path, keyword hits kept as before (bge-small: never
     * calibrated for pack leads).
     */
    val packMeaningFloor: Double?,
    /**
     * The model's GGUF SHA-256, as packs record it in meta.embeddingModelSha256: a pack's passage vectors (chunk_vecs) are
     * compared with the question's only when they come from this model (Retriever, V24).
     */
    val modelSha256: String? = null,
    /**
     * The best part of the user's imported files at this meaning similarity or more takes one of an answer's places in
     * every style (Retriever), next to the library. Null: no place kept (a model it was never measured for).
     */
    val ownFilePlace: Double? = null,
    /**
     * The same for a fact about the user (OwnFiles.asksOwnFact) when no part reaches [ownFilePlace]. Questions the files
     * have nothing on score this high too, so never for the others.
     */
    val ownFactPlace: Double? = null,
) {
    companion object {
        /** bge-small-en-v1.5 Q8_0, the app's search model: today's floors, unchanged. */
        const val BGE_SMALL_SHA256 = "ec38e8da142596baa913124ae50550de284b6916bf59577ef2f0cb9660c2f514"
        /** granite-embedding-97m-multilingual-r2 Q8_0 (the topic packs' model). */
        const val GRANITE_R2_SHA256 = "bf3cc11131dffc2b0b60aa5cfbbba02e025ca084361e92d5d246cbe1f4ba0947"

        val BGE_SMALL = SearchModelFloors(
            minSemanticSimilarity = RagPure.MIN_SEMANTIC_SIMILARITY,
            answerMinSimilarity = RagPure.ANSWER_MIN_SIMILARITY,
            packSemanticKeep = WikiPackText.SEMANTIC_KEEP,
            packMeaningFloor = null,
            modelSha256 = BGE_SMALL_SHA256,
        )

        /**
         * Measured 2 Dec 2026 on the desktop (EN 60 + PT 30, the built-in knowledge base, the Encyclopedia core pair):
         * - knowledge base: 0.77 and 0.84 let through as many question-passage pairs as bge's 0.55 and 0.7 do (90
         *   questions × 5,378 passages);
         * - packs: the questions' best lead cosine is mostly 0.86–0.95 when the pack holds the answer and 0.79–0.88 when
         *   it can't (crypto specs, restaurants, arithmetic). Swept 0.84–0.87: 0.84 keeps the most right articles (EN
         *   35/48, PT 21/25) with 12 of 16 unanswerable questions getting no pack text; higher floors lose answerable
         *   questions (0.87: 29/48) for 2 more "no source".
         */
        val GRANITE_R2 = SearchModelFloors(
            minSemanticSimilarity = 0.77,
            answerMinSimilarity = 0.84,
            packSemanticKeep = 0.88,
            packMeaningFloor = 0.84,
            modelSha256 = GRANITE_R2_SHA256,
            // 12 Dec 2026 (OwnFilesProbe, desktop, 6 synthetic files, 17 questions about them): the part holding the
            // answer scored 0.826 to 0.930. Library questions' best file part: 2 of the 60 English ones and none of the
            // 60 ENEM ones reach 0.82; questions on the files' own topics reached 0.858, so the ranges overlap.
            ownFilePlace = 0.82,
            // 31 Dec 2026 (desktop, 13 files): "What am I allergic to?" 0.785 with the record that says it, "When was I born?" 0.795.
            ownFactPlace = 0.78,
        )

        private val BY_SHA = mapOf(BGE_SMALL_SHA256 to BGE_SMALL, GRANITE_R2_SHA256 to GRANITE_R2)

        /**
         * The floors of the model with this GGUF SHA-256; an unknown model keeps bge-small's (today's behaviour). Their
         * modelSha256 is then bge-small's, which no pack of the unknown model records: its passage vectors are never used.
         */
        fun forModel(sha256: String?): SearchModelFloors = BY_SHA[sha256] ?: BGE_SMALL
    }
}

/**
 * These params with the model's knowledge-base floors where none was set. Floors set by hand (a CUSTOM mode) are kept
 * as they are, even when they equal bge-small's.
 */
fun RetrievalParams.withModelFloors(floors: SearchModelFloors): RetrievalParams = copy(
    minSemanticFloor = minSemanticFloor ?: floors.minSemanticSimilarity,
    answerMinFloor = answerMinFloor ?: floors.answerMinSimilarity,
)
