package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * BOAR 2.3 item D: after the rerank keeps the best passage, its article's passage closest to the question comes second,
 * even when the search's pool didn't have it. Vectors as PassageVectorRerankTest: the question along axis 1, the best
 * passage along axis 1, its article's companion halfway between axes 0 and 1, every other passage along axis 0.
 */
class ArticleCompanionTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-d").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384
        private const val PACK_ID = "local-mini"
        private const val QUESTION = "post-quantum signature schemes based on hash functions"
        private val R2 = SearchModelFloors.GRANITE_R2_SHA256
        private val toward1: (String) -> FloatArray = { FloatArray(DIMS).also { it[1] = 1f } }
        private var n = 0

        private fun vec(a0: Int, a1: Int) = ByteArray(DIMS).also { it[0] = a0.toByte(); it[1] = a1.toByte() }

        /** mini.sqlite with chunk_vecs: [best] along axis 1, [companion] halfway, the rest along axis 0; or none. */
        private fun pack(best: Long? = null, companion: Long? = null, vectors: Boolean = true): OpenPack.Format2 {
            val copy = File(tmp, "p${n++}.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            db.execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('embeddingModelSha256', ?)", listOf(R2))
            if (vectors) {
                db.exec("CREATE TABLE chunk_vecs (chunk_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
                for (c in db.query("SELECT id FROM chunks") { it.long(0) }) {
                    val v = when (c) { best -> vec(0, 127); companion -> vec(90, 90); else -> vec(127, 0) }
                    db.execute("INSERT INTO chunk_vecs VALUES (?, ?, ?)", listOf(c, 1.0 / 127, v))
                }
            }
            return OpenPack.Format2(PACK_ID, WikiPack.open(db, jvmZstd))
        }

        private fun retriever(p: OpenPack, companion: Boolean = true) =
            Retriever(KnowledgeBase(JdbcSqlite(File(tmp, "kb${n++}.sqlite").path)), { listOf(p) }, toward1, { emptyMap() }, SearchModelFloors.GRANITE_R2)
                .apply { articleCompanion = companion }

        private fun ids(r: List<Chunk>) = r.map { it.chunkId }
        private fun packChunk(c: Chunk) = c.chunkId.substringAfterLast(':').toLong()
        private val pool by lazy { retriever(pack(vectors = false)).retrieve(QUESTION, 24) }

        /** The pool's last passage, and a passage of its article that the pool doesn't have. */
        private val best by lazy { pool.last() }
        private val companion by lazy {
            val articleId = best.docId.substringAfterLast(":a").toLong()
            val copy = File(tmp, "ids.sqlite").also { File("src/test/resources/golden/packs/mini.sqlite").copyTo(it, overwrite = true) }
            val all = JdbcSqlite(copy.path).use { db -> db.query("SELECT id FROM chunks WHERE article_id = ? ORDER BY id", listOf(articleId)) { it.long(0) } }
            all.last { id -> "pack:$PACK_ID:$id" !in ids(pool) }
        }
    }

    @Test fun `the best passage's article sends its passage closest to the question second, even from outside the pool`() {
        val got = retriever(pack(packChunk(best), companion)).retrieve(QUESTION, 4)
        assertEquals(best.chunkId, got[0].chunkId)
        assertEquals("pack:$PACK_ID:$companion", got[1].chunkId)
        assertFalse("the companion wasn't in the pool", "pack:$PACK_ID:$companion" in ids(pool))
        assertEquals(4, got.size)
    }

    @Test fun `the rest are the rerank's, in its order`() {
        val withIt = retriever(pack(packChunk(best), companion)).retrieve(QUESTION, 4)
        val without = retriever(pack(packChunk(best), companion), companion = false).retrieve(QUESTION, 4)
        assertEquals(ids(listOf(without[0])) + "pack:$PACK_ID:$companion" + ids(without.drop(1)).filter { it != "pack:$PACK_ID:$companion" }.take(2), ids(withIt))
    }

    @Test fun `switched off, the search keeps the rerank's passages only`() {
        val got = retriever(pack(packChunk(best), companion), companion = false).retrieve(QUESTION, 4)
        assertTrue(ids(got).toString(), ids(got).all { it in ids(pool) })
    }

    @Test fun `a pack without passage vectors keeps today's search`() {
        assertEquals(ids(pool).take(4), ids(retriever(pack(vectors = false)).retrieve(QUESTION, 4)))
    }
}
