package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/**
 * The knowledge base's meaning search ranks on ids and embeddings alone and reads only the kept passages whole (F3
 * pack measure: reading every passage's text on each search was a large part of the scan). Its results are the same
 * as ranking the full rows.
 */
class KbSemanticSearchTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-kb-semantic").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private val path by lazy { File(tmp, "kb.sqlite").also { File("src/test/resources/golden/packs/kb.sqlite").copyTo(it, overwrite = true) }.path }
        private val kb by lazy { KnowledgeBase(JdbcSqlite(path)) }

        /** The search as it was: every row read whole, then ranked. */
        private fun reference(vec: FloatArray, limit: Int, floor: Double): List<Chunk> {
            val db = JdbcSqlite(path)
            return db.query(
                """SELECT c.chunk_id, c.doc_id, c.title, c.body, e.embedding FROM chunk_embeddings e JOIN chunks c ON c.chunk_id = e.chunk_id
                   LEFT JOIN custom_collections cc ON cc.id = c.collection_id WHERE (c.collection_id IS NULL OR cc.active = 1) AND c.chunk_id NOT GLOB 'boar-*'""",
            ) {
                val b = it.blob(4)!!
                val v = FloatArray(b.size / 4).also { f -> ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(f) }
                val sim = RagPure.cosine(vec, v)
                Chunk(it.string(0)!!, it.string(1)!!, it.string(2) ?: "", it.string(3) ?: "", score = sim, similarity = sim, matchType = MatchType.SEMANTIC)
            }.sortedByDescending { it.score }.filter { it.score >= floor }.take(limit).also { db.close() }
        }
    }

    @Test fun `the meaning search returns the same passages, scores and text as ranking the full rows`() {
        var compared = 0
        for (q in listOf("What is a black hole made of", "How do vaccines work", "photosynthesis in plants", "history of the Roman Empire")) {
            val vec = GoldenEmbedding.hashVec(q)
            for (floor in listOf(0.0, 0.2)) {
                val expected = reference(vec, 12, floor)
                assertEquals(q, expected, kb.semanticSearch(vec, 12, floor))
                compared += expected.size
            }
        }
        assertTrue("the fixture must have hits to compare", compared > 0)
    }

    @Test fun `nothing over the floor returns nothing`() {
        assertEquals(emptyList<Chunk>(), kb.semanticSearch(GoldenEmbedding.hashVec("black hole"), 6, 1.01))
    }
}
