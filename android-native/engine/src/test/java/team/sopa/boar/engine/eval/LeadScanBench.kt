package team.sopa.boar.engine.eval

import org.junit.Assume.assumeTrue
import org.junit.Test
import team.sopa.boar.engine.db.NativeSqlite
import team.sopa.boar.engine.rag.WikiPack

/**
 * BOAR-159 on a computer: the lead scan of a real pack (the 1M Encyclopedia) in Kotlin and with the native two-stage scan,
 * on questions made from the pack's own leads with noise. Prints the times and how many of the top 30 agree. Skipped
 * unless BOAR_LEAD_BENCH_PACK names a pack; needs BOAR_DESKTOP_LIB_DIR (engine/desktop/build.sh).
 */
class LeadScanBench {
    @Test fun `lead scan times on a real pack`() {
        val path = System.getenv("BOAR_LEAD_BENCH_PACK")
        assumeTrue("BOAR_LEAD_BENCH_PACK not set", path != null)
        val questions = (System.getenv("BOAR_LEAD_BENCH_N") ?: "30").toInt()
        val cache = java.io.File(System.getProperty("java.io.tmpdir"), "boar-lead-bench").apply { mkdirs() }
        val db = NativeSqlite.open(path!!, readOnly = true)
        val plain = WikiPack.open(db, NativeSqlite.zstd, leadCacheDir = cache)
        // The native scan must really run: a library without it would fall back to Kotlin and time Kotlin twice.
        var nativeRuns = 0
        val counted = team.sopa.boar.engine.rag.LeadScan.LeadDots { mapped, array, rows, dims, q, out ->
            NativeSqlite.leadDots.dots(mapped, array, rows, dims, q, out).also { check(it) { "the native lead scan didn't run" }; nativeRuns++ }
        }
        val fast = WikiPack.open(db, NativeSqlite.zstd, leadCacheDir = cache, leadDots = counted)
        val t0 = System.nanoTime(); plain.warmUp(); fast.warmUp()
        println("leads loaded in ${(System.nanoTime() - t0) / 1_000_000} ms, mapped=${fast.leadsMapped}")
        val rnd = java.util.Random(11)
        val vecs = db.query("SELECT scale, vec FROM lead_vecs ORDER BY random() LIMIT ?", listOf(questions)) { r ->
            val scale = r.double(0).toFloat(); val v = r.blob(1)!!
            FloatArray(v.size) { v[it] * scale + (rnd.nextGaussian() * 0.04).toFloat() }
        }
        fun time(p: WikiPack, q: FloatArray): Pair<Double, List<Long>> {
            val ms = (1..3).map { p.forgetQueries(); val s = System.nanoTime(); p.nearestLeads(q, 0.0, WikiPack.MEANING_POOL); (System.nanoTime() - s) / 1e6 }
            p.forgetQueries()
            return ms.sorted()[1] to p.nearestLeads(q, 0.0, WikiPack.MEANING_POOL).map { it.first }
        }
        var same = 0; var overlap = 0; val tp = ArrayList<Double>(); val tf = ArrayList<Double>()
        for ((i, q) in vecs.withIndex()) {
            // Which scan runs first alternates, so cache and clock changes don't favour one of them.
            val first = if (i % 2 == 0) time(plain, q) else time(fast, q)
            val second = if (i % 2 == 0) time(fast, q) else time(plain, q)
            val (a, ra) = if (i % 2 == 0) first else second
            val (b, rb) = if (i % 2 == 0) second else first
            tp += a; tf += b
            if (ra == rb) same++
            overlap += ra.intersect(rb.toSet()).size
        }
        fun med(x: List<Double>) = x.sorted()[x.size / 2]
        println("kotlin median ${"%.1f".format(med(tp))} ms, native two-stage median ${"%.1f".format(med(tf))} ms, " +
            "same top-${WikiPack.MEANING_POOL} order $same/${vecs.size}, overlap $overlap/${vecs.size * WikiPack.MEANING_POOL}")
        check(nativeRuns > 0) { "the native lead scan never ran" }
        db.close()
    }
}
