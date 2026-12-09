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
 * BOAR 2.3, item B: a named article's passages picked by meaning. With passage vectors (chunk_vecs) from the app's search
 * model, the lead plus the 3 passages closest to the question, any section; without them, the lead plus up to 2 by their
 * words, one per section, as before. The 2.2 measurement: the passage with the key facts was outside the word pick for 8 of
 * 40 held-out Portuguese questions and 7 of 26 in the test set, and among the 3 closest by meaning for all but 1 of each.
 *
 * Synthetic vectors, as PassageVectorRerankTest: every passage points along axis 0 except the target, along axis 1, and
 * the question points along axis 1.
 */
class ArticlePassageMeaningTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-b").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384
        private const val ARTICLE = 15L // "Quantum key distribution", 261 passages
        private const val QUESTION = "Quantum key distribution protocols"
        private val R2 = SearchModelFloors.GRANITE_R2_SHA256
        private fun axis(i: Int) = ByteArray(DIMS).also { it[i] = 127 }
        private val toward1 = FloatArray(DIMS).also { it[1] = 1f }
        private var n = 0

        /** mini.sqlite with chunk_vecs from [sha]; the [target] passage along axis 1. */
        private fun pack(sha: String, target: Long?): WikiPack {
            val copy = File(tmp, "p${n++}.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            db.execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('embeddingModelSha256', ?)", listOf(sha))
            db.exec("CREATE TABLE chunk_vecs (chunk_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
            for (c in db.query("SELECT id FROM chunks") { it.long(0) }) db.execute("INSERT INTO chunk_vecs VALUES (?, ?, ?)", listOf(c, 1.0 / 127, axis(if (c == target) 1 else 0)))
            return WikiPack.open(db, jvmZstd)
        }

        private val plain by lazy { pack(R2, null) }
        private fun byWords(p: WikiPack) = p.articlePassages(ARTICLE, p.stems(QUESTION)).map { it.chunkId }

        /** A passage of the article that the word pick leaves out: the last one. */
        private val target by lazy {
            val copy = File(tmp, "ids.sqlite").also { File("src/test/resources/golden/packs/mini.sqlite").copyTo(it, overwrite = true) }
            val ids = JdbcSqlite(copy.path).use { db -> db.query("SELECT id FROM chunks WHERE article_id = ? ORDER BY id", listOf(ARTICLE)) { it.long(0) } }
            ids.last().also { assertFalse("the fixture's target is outside the word pick", it in byWords(plain)) }
        }
    }

    @Test fun `with passage vectors the passage closest to the question is sent even when its words don't match`() {
        val p = pack(R2, target)
        val picked = p.articlePassages(ARTICLE, p.stems(QUESTION), passageVec = toward1)
        assertTrue("the target passage is picked: ${picked.map { it.chunkId }}", picked.any { it.chunkId == target })
        assertTrue("the lead still comes first", picked.first().lead)
    }

    @Test fun `with passage vectors the lead and three passages are sent`() {
        val p = pack(R2, target)
        assertEquals(4, p.articlePassages(ARTICLE, p.stems(QUESTION), passageVec = toward1).size)
    }

    @Test fun `without a question vector the pick is by words, as before`() {
        val p = pack(R2, target)
        assertEquals(byWords(plain), p.articlePassages(ARTICLE, p.stems(QUESTION)).map { it.chunkId })
    }

    @Test fun `the search picks a named article's passages by meaning only with vectors from its own search model`() {
        val question = "What is quantum key distribution?"
        fun sent(sha: String) = Retriever(
            KnowledgeBase(JdbcSqlite(File(tmp, "kb${n++}.sqlite").path)), { listOf(OpenPack.Format2("local-mini", pack(sha, target))) },
            { toward1 }, { emptyMap() }, SearchModelFloors.GRANITE_R2,
        ).apply { passageRerank = false }.retrieve(question, 24).map { it.chunkId }
        assertTrue("this search model's vectors: the target is found", "pack:local-mini:$target" in sent(R2))
        assertFalse("another model's vectors: the word pick", "pack:local-mini:$target" in sent(SearchModelFloors.BGE_SMALL_SHA256))
    }
}
