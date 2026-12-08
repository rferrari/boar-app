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
 * The 1M packs (adam, Dec 8): a million lead vectors are 380 MB, more than the app's whole Java heap (256 MB), and the
 * app died at launch reading them (F3, OutOfMemoryError in WikiPack.leadMatrix). A pack whose leads are over the heap
 * limit keeps them in a file the app maps instead, built once from the pack in pages and reused while the pack is the
 * same; a small pack keeps them in memory as before. Both find the same articles.
 */
class PackLeadCacheTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-lead-cache").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384

        private fun packFile(name: String): File {
            val copy = File(tmp, "$name.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            JdbcSqlite(copy.path).use { db ->
                db.exec("CREATE TABLE lead_vecs (article_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
                for (id in db.query("SELECT id FROM articles") { it.long(0) }) {
                    db.execute("INSERT INTO lead_vecs VALUES (?, ?, ?)", listOf(id, 1.0 / 127, mixed(id)))
                }
            }
            return copy
        }

        /** Each article mostly along its own axis, a little along the next: distinct cosines, a stable order. */
        private fun mixed(id: Long) = ByteArray(DIMS).also {
            it[(id % DIMS).toInt()] = 120
            it[((id + 1) % DIMS).toInt()] = (id % 50).toByte()
        }

        private fun query(): FloatArray = FloatArray(DIMS) { d -> if (d % 3 == 0) 1f else 0.2f * (d % 7) }

        private fun open(f: File, cacheDir: File?, heapMax: Long, page: Int = 20_000) =
            WikiPack.open(JdbcSqlite(f.path), jvmZstd, leadCacheDir = cacheDir, leadHeapMax = heapMax, leadPage = page)
    }

    @Test fun `leads over the heap limit are mapped from a cache file and find what the heap finds`() {
        val f = packFile("big")
        val heap = open(f, null, Long.MAX_VALUE).nearestLeads(query(), 0.0, 25)
        val dir = File(tmp, "cache-big")
        val mapped = open(f, dir, heapMax = 0, page = 7)
        val found = mapped.nearestLeads(query(), 0.0, 25)
        assertEquals(heap.map { it.first }, found.map { it.first })
        for ((a, b) in heap.zip(found)) assertEquals(a.second, b.second, 1e-9)
        assertTrue(mapped.leadsMapped)
        assertEquals(1, dir.listFiles().orEmpty().count { it.name.endsWith(".leads") })
    }

    @Test fun `a small pack keeps its leads in memory and writes no file`() {
        val dir = File(tmp, "cache-small")
        val pack = open(packFile("small"), dir, heapMax = Long.MAX_VALUE)
        pack.warmUp()
        assertTrue(!pack.leadsMapped)
        assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".leads") })
    }

    @Test fun `the cache file is written once and reused by the next open of the same pack`() {
        val f = packFile("reuse")
        val dir = File(tmp, "cache-reuse")
        open(f, dir, heapMax = 0).warmUp()
        val file = dir.listFiles()!!.single { it.name.endsWith(".leads") }
        val stamp = file.lastModified() - 10_000
        file.setLastModified(stamp)
        val again = open(f, dir, heapMax = 0)
        again.warmUp()
        assertEquals(0, again.leadCacheWrites)
        assertEquals(stamp, file.lastModified())
    }

    @Test fun `a cache file cut short is rebuilt, not read`() {
        val f = packFile("broken")
        val dir = File(tmp, "cache-broken")
        val first = open(f, dir, heapMax = 0)
        val expected = first.nearestLeads(query(), 0.0, 10)
        val file = dir.listFiles()!!.single { it.name.endsWith(".leads") }
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOf(bytes.size / 2))
        val again = open(f, dir, heapMax = 0)
        assertEquals(expected, again.nearestLeads(query(), 0.0, 10))
        assertEquals(1, again.leadCacheWrites)
        assertEquals(bytes.size.toLong(), file.length())
    }
}
