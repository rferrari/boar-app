package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * BOAR-159: the meaning scan over a million lead vectors was about 85% of a search's time in Kotlin. With [LeadScan.LeadDots]
 * (native int8 dot products in the app) the question is rounded to int8 for a first pass over every lead, and only the
 * shortlist is scored again exactly: the same articles, in the same order, with the same cosines as the exact scan.
 */
class LeadScanTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-lead-scan").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384

        /** [n] leads around a few topics (like real leads: many close neighbours), with noise. */
        private fun rows(n: Int, seed: Long): LeadScan.Rows {
            val rnd = java.util.Random(seed)
            val topics = Array(12) { FloatArray(DIMS) { rnd.nextGaussian().toFloat() } }
            val vecs = ByteArray(n * DIMS)
            val norms = FloatArray(n)
            for (i in 0 until n) {
                val t = topics[rnd.nextInt(topics.size)]
                var s = 0.0
                for (d in 0 until DIMS) {
                    val v = (t[d] * 30 + rnd.nextGaussian() * 25).toInt().coerceIn(-127, 127)
                    vecs[i * DIMS + d] = v.toByte(); s += v * v
                }
                norms[i] = kotlin.math.sqrt(s).toFloat()
            }
            return LeadScan.Rows(LongArray(n) { it + 1L }, norms, DIMS, vecs, null)
        }

        private fun question(m: LeadScan.Rows, seed: Long): FloatArray {
            val rnd = java.util.Random(seed)
            val row = ByteArray(DIMS).also { m.read(rnd.nextInt(m.size), it) }
            return FloatArray(DIMS) { (row[it] + rnd.nextGaussian() * 20).toFloat() / 100f }
        }
    }

    @Test fun `the two-stage scan finds the same articles in the same order as the exact scan`() {
        val m = rows(20_000, 1)
        for (seed in 1L..5L) {
            val q = question(m, seed)
            val exact = LeadScan.exact(m, q, 0.0, 200)
            val fast = LeadScan.twoStage(m, q, 0.0, 200, LeadScan.kotlinDots)!!
            assertEquals("question $seed", exact.map { it.first }, fast.map { it.first })
            for ((a, b) in exact.zip(fast)) assertEquals(a.second, b.second, 1e-9)
        }
    }

    @Test fun `the floor still applies after the first pass`() {
        val m = rows(5_000, 2)
        val q = question(m, 9)
        val exact = LeadScan.exact(m, q, 0.6, 200)
        assertEquals(exact.map { it.first }, LeadScan.twoStage(m, q, 0.6, 200, LeadScan.kotlinDots)!!.map { it.first })
        assertTrue("every cosine at or above the floor", exact.all { it.second >= 0.6 })
    }

    @Test fun `a first pass that can't run gives nothing, so the exact scan runs instead`() {
        val m = rows(1_000, 3)
        assertNull(LeadScan.twoStage(m, question(m, 1), 0.0, 50) { _, _, _, _, _, _ -> false })
    }

    @Test fun `an article the int8 question can't see is still found when it is the closest`() {
        // The question: one large value and 383 small ones that round to 0 in int8. The article that matches the small
        // ones has a rough score of 0, below 600 look-alikes that match only the large value and point away from the
        // rest (a negative cosine). The exact scan finds that article; so must the two-stage scan.
        val q = FloatArray(DIMS) { if (it == 0) 1f else 0.003f }
        val n = 601
        val vecs = ByteArray(n * DIMS)
        for (i in 0 until 600) { vecs[i * DIMS] = 10; for (d in 1 until DIMS) vecs[i * DIMS + d] = -127 }
        for (d in 1 until DIMS) vecs[600 * DIMS + d] = 127
        val norms = FloatArray(n) { i -> kotlin.math.sqrt((0 until DIMS).sumOf { d -> vecs[i * DIMS + d].toDouble().let { it * it } }).toFloat() }
        val m = LeadScan.Rows(LongArray(n) { it + 1L }, norms, DIMS, vecs, null)
        val exact = LeadScan.exact(m, q, 0.0, 30)
        assertEquals(listOf(601L), exact.map { it.first })
        assertEquals(exact.map { it.first }, LeadScan.twoStage(m, q, 0.0, 30, LeadScan.kotlinDots)!!.map { it.first })
    }

    @Test fun `no leads give no articles`() {
        val m = LeadScan.Rows(LongArray(0), FloatArray(0), DIMS, ByteArray(0), null)
        assertEquals(emptyList<Pair<Long, Double>>(), LeadScan.twoStage(m, FloatArray(DIMS) { 1f }, 0.0, 30, LeadScan.kotlinDots))
    }

    @Test fun `the k-th largest value is found`() {
        val rnd = java.util.Random(4)
        val a = FloatArray(10_001) { rnd.nextFloat() }
        val sorted = a.sortedArrayDescending()
        for (k in listOf(1, 2, 512, 5_000, 10_001)) assertEquals(sorted[k - 1], LeadScan.kthLargest(a.copyOf(), k))
    }

    @Test fun `a pack given native dot products uses them and finds what the exact scan finds`() {
        val copy = File(tmp, "p.sqlite")
        File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
        JdbcSqlite(copy.path).use { db ->
            db.exec("CREATE TABLE lead_vecs (article_id INTEGER PRIMARY KEY, scale REAL NOT NULL, vec BLOB NOT NULL)")
            val rnd = java.util.Random(5)
            for (id in db.query("SELECT id FROM articles") { it.long(0) }) {
                db.execute("INSERT INTO lead_vecs VALUES (?, ?, ?)", listOf(id, 1.0 / 127, ByteArray(DIMS) { (rnd.nextGaussian() * 40).toInt().coerceIn(-127, 127).toByte() }))
            }
        }
        val q = FloatArray(DIMS) { d -> if (d % 3 == 0) 1f else 0.2f * (d % 7) }
        var calls = 0
        val counted = LeadScan.LeadDots { mapped, array, rows, dims, qq, out -> calls++; LeadScan.kotlinDots.dots(mapped, array, rows, dims, qq, out) }
        val plain = WikiPack.open(JdbcSqlite(copy.path), jvmZstd).nearestLeads(q, 0.0, 25)
        val fast = WikiPack.open(JdbcSqlite(copy.path), jvmZstd, leadDots = counted).nearestLeads(q, 0.0, 25)
        assertEquals(1, calls)
        assertEquals(plain.map { it.first }, fast.map { it.first })
    }
}
