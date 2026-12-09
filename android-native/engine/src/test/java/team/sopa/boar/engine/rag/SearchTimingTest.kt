package team.sopa.boar.engine.rag

import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/** Stage timing (BOAR 2.3 Phase 0): a measured search records its stages and finds the same passages as an unmeasured one. */
class SearchTimingTest {
    companion object {
        private val dir = File("src/test/resources/golden/packs")
        private val tmp = Files.createTempDirectory("boar-search-timing").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private var n = 0
        private fun copy(name: String) = File(tmp, "${n++}-$name").also { File(dir, name).copyTo(it, overwrite = true) }.path
        private const val DIMS = 384
        private fun axis(id: Long) = ByteArray(DIMS).also { it[(id % DIMS).toInt()] = 127 }

        /** The English fixture pack with lead vectors (article n along axis n), as SearchSpeedTest builds it. */
        private fun englishPack(): WikiPack {
            val path = copy("mini.sqlite")
            JdbcSqlite(path).apply {
                execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('language', 'en')")
                exec("CREATE TABLE lead_vecs (article_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
                for (id in query("SELECT id FROM articles") { it.long(0) }) execute("INSERT INTO lead_vecs VALUES (?, ?, ?)", listOf(id, 1.0 / 127, axis(id)))
                close()
            }
            return WikiPack.open(JdbcSqlite(path), jvmZstd)
        }
    }

    @After fun off() { SearchTiming.sink = null }

    private fun retriever(): Retriever {
        val pack = englishPack()
        val kb = KnowledgeBase(JdbcSqlite(copy("kb.sqlite")))
        val packs = listOf<OpenPack>(OpenPack.Format2("mini", pack))
        val floors = SearchModelFloors.forModel(SearchModelFloors.GRANITE_R2_SHA256)
        return Retriever(kb, { packs }, { t -> GoldenEmbedding.hashVec(t) }, { emptyMap() }, floors)
    }

    @Test fun `the app's search records no time`() {
        retriever().retrieve("photosynthesis in plants", 4)
        assertNull(SearchTiming.sink)
    }

    @Test fun `a measured search records each stage and finds the same passages`() {
        val r = retriever()
        val plain = r.retrieve("photosynthesis in plants", 4).map { it.chunkId }
        val times = HashMap<String, Double>()
        SearchTiming.sink = times
        val measured = retriever().retrieve("photosynthesis in plants", 4).map { it.chunkId }
        assertEquals("the same passages, in the same order", plain, measured)
        for (stage in listOf("embed", "kb", "pack.titles", "pack.bm25", "pack.leadScan", "pack.passages")) {
            assertTrue("stage $stage recorded (got ${times.keys.sorted()})", (times[stage] ?: -1.0) >= 0.0)
        }
    }
}
