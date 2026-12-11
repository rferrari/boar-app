package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * BOAR 2.3, item A: "Read more sources" (S1, MoreOfArticle) reads the Wikipedia packs too. Every Wikipedia pack in 2.2
 * is format 2, and S1 read only the knowledge base and the format-1 packs, so with them it added nothing. Now a format-2
 * pack's article gives all its passages, in article order, ranked by their stored vectors (chunk_vecs) when they are the
 * question's size, in the same shape the search sends them (Packs.packHitToChunk).
 *
 * Synthetic vectors, as ArticlePassageMeaningTest: every passage along axis 0 except the target, along axis 1, and the
 * question along axis 1.
 */
class ReadMoreWikiPackTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-s1w").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384
        private const val ARTICLE = 15L // "Quantum key distribution", 261 passages
        private const val QUESTION = "Quantum key distribution protocols"
        private val toward1 = FloatArray(DIMS).also { it[1] = 1f }
        private fun axis(i: Int) = ByteArray(DIMS).also { it[i] = 127 }

        private val ids: List<Long> by lazy {
            val copy = File(tmp, "ids.sqlite").also { File("src/test/resources/golden/packs/mini.sqlite").copyTo(it, overwrite = true) }
            JdbcSqlite(copy.path).use { db -> db.query("SELECT id FROM chunks WHERE article_id = ? ORDER BY id", listOf(ARTICLE)) { it.long(0) } }
        }
        private val target by lazy { ids.last() }

        private val pack: WikiPack by lazy {
            val copy = File(tmp, "p.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            db.execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('embeddingModelSha256', ?)", listOf(SearchModelFloors.GRANITE_R2_SHA256))
            db.exec("CREATE TABLE chunk_vecs (chunk_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
            for (c in db.query("SELECT id FROM chunks") { it.long(0) }) db.execute("INSERT INTO chunk_vecs VALUES (?, ?, ?)", listOf(c, 1.0 / 127, axis(if (c == target) 1 else 0)))
            WikiPack.open(db, jvmZstd)
        }

        private fun more(searchModel: String? = SearchModelFloors.GRANITE_R2_SHA256) = MoreOfArticle(KnowledgeBase(JdbcSqlite(File(tmp, "kb-${System.nanoTime()}.sqlite").path)),
            { listOf(OpenPack.Format2("local-mini", pack)) }, { toward1 }, { searchModel })

        /** The article's lead, as the search sends it. */
        private val lead by lazy { Packs.packHitToChunk("local-mini", pack.articlePassages(ARTICLE, pack.stems(QUESTION)).first()) }
    }

    @Test fun `a Wikipedia pack's article gives all its passages, in article order`() {
        val whole = more().articleOf(lead, toward1)
        assertEquals(ids.map { "pack:local-mini:$it" }, whole.sortedBy { it.order }.map { it.chunk.chunkId })
    }

    @Test fun `its passages are ranked by their stored vectors`() {
        val whole = more().articleOf(lead, toward1)
        assertEquals("pack:local-mini:$target", whole.maxByOrNull { it.sim }!!.chunk.chunkId)
    }

    @Test fun `stored vectors from another search model don't rank its passages`() {
        for (other in listOf("0".repeat(64), null)) {
            val whole = more(other).articleOf(lead, toward1)
            assertEquals(ids.size, whole.size)
            assertTrue(whole.all { it.sim == 0.0 })
        }
    }

    @Test fun `its passages have the same shape as the search's`() {
        val whole = more().articleOf(lead, toward1)
        val same = whole.first { it.chunk.chunkId == lead.chunkId }.chunk
        assertEquals(lead.copy(score = 0.0, matchType = MatchType.SEMANTIC), same.copy(score = 0.0))
    }

    @Test fun `the passage the pack marks as the lead is the one marked`() {
        val whole = more().articleOf(lead, toward1)
        assertEquals(listOf(lead.chunkId), whole.filter { it.lead }.map { it.chunk.chunkId })
    }

    @Test fun `read more sources adds the passage closest to the question from a Wikipedia pack`() {
        val base = Compress.Result(listOf(lead), listOf(0), 50, 50)
        val filled = more().extend(QUESTION, listOf(lead), base, budget = 1000)
        assertTrue("passages are added: ${filled.addedPerArticle}", filled.addedPerArticle.single() > 0)
        assertTrue("the target is among them", filled.result.chunks.any { it.chunkId == "pack:local-mini:$target" })
    }
}
