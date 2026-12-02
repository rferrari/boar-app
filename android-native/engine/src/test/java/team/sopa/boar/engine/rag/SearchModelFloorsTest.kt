package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Each search model has its own similarity floors; bge-small's are today's, unchanged. */
class SearchModelFloorsTest {
    @Test fun `bge-small keeps today's floors`() {
        val f = SearchModelFloors.forModel(SearchModelFloors.BGE_SMALL_SHA256)
        assertEquals(0.55, f.minSemanticSimilarity, 0.0)
        assertEquals(0.7, f.answerMinSimilarity, 0.0)
        assertEquals(0.7, f.packSemanticKeep, 0.0)
        assertNull(f.packMeaningFloor)
        for (m in RetrievalMode.entries) {
            val p = m.params().withModelFloors(f)
            assertEquals(m.params().copy(minSemanticFloor = 0.55, answerMinFloor = 0.7), p)
            assertEquals(m.params().minSemanticSimilarity, p.minSemanticSimilarity, 0.0)
            assertEquals(m.params().answerMinSimilarity, p.answerMinSimilarity, 0.0)
        }
    }

    @Test fun `an unknown search model gets bge-small's floors`() {
        assertEquals(SearchModelFloors.BGE_SMALL, SearchModelFloors.forModel("0".repeat(64)))
        assertEquals(SearchModelFloors.BGE_SMALL, SearchModelFloors.forModel(null))
    }

    @Test fun `granite r2 has its own higher floors`() {
        val f = SearchModelFloors.forModel(SearchModelFloors.GRANITE_R2_SHA256)
        assertEquals(SearchModelFloors.GRANITE_R2, f)
        assertTrue(f.minSemanticSimilarity > 0.55 && f.answerMinSimilarity > 0.7 && f.packSemanticKeep > 0.7)
        assertTrue(f.packMeaningFloor != null && f.packMeaningFloor!! < f.packSemanticKeep)
        val p = RetrievalParams.DEFAULT.withModelFloors(f)
        assertEquals(f.minSemanticSimilarity, p.minSemanticSimilarity, 0.0)
        assertEquals(f.answerMinSimilarity, p.answerMinSimilarity, 0.0)
    }

    @Test fun `floors set by hand are kept`() {
        val custom = RetrievalParams(minSemanticFloor = 0.6, answerMinFloor = 0.75)
        assertEquals(custom, custom.withModelFloors(SearchModelFloors.GRANITE_R2))
    }

    @Test fun `floors set by hand to bge-small's values are kept too`() {
        val custom = RetrievalParams(minSemanticFloor = RagPure.MIN_SEMANTIC_SIMILARITY, answerMinFloor = RagPure.ANSWER_MIN_SIMILARITY)
        val p = custom.withModelFloors(SearchModelFloors.GRANITE_R2)
        assertEquals(RagPure.MIN_SEMANTIC_SIMILARITY, p.minSemanticSimilarity, 0.0)
        assertEquals(RagPure.ANSWER_MIN_SIMILARITY, p.answerMinSimilarity, 0.0)
    }

    @Test fun `with r2's floors a weak passage no longer reaches the model`() {
        // A knowledge-base hit at 0.8: over bge's 0.7 gate, under r2's.
        val weak = Chunk("c", "d", "T", "x", score = 0.8, similarity = 0.8, matchType = MatchType.SEMANTIC)
        val bge = RetrievalParams.DEFAULT.withModelFloors(SearchModelFloors.BGE_SMALL)
        val r2 = RetrievalParams.DEFAULT.withModelFloors(SearchModelFloors.GRANITE_R2)
        assertEquals(listOf("c"), RagPure.gateByRelevance(listOf(weak), bge.answerMinSimilarity).map { it.chunkId })
        assertEquals(emptyList<String>(), RagPure.gateByRelevance(listOf(weak), r2.answerMinSimilarity).map { it.chunkId })
    }
}
