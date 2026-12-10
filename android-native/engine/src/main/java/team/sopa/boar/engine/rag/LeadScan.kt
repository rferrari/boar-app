package team.sopa.boar.engine.rag

/**
 * The meaning scan over a pack's lead vectors (WikiPack.nearestLeads), BOAR-159. A brute-force cosine over every lead:
 * about a million rows of 384 int8 for the Encyclopedia packs, about 85% of a search's time when done in Kotlin.
 *
 * Two ways, the same answer:
 * - [exact]: the float question against every int8 row, as before.
 * - [twoStage]: the question rounded to int8 and dotted with every row by [LeadDots] (native, SIMD), then the
 *   [shortlist] best by that rough cosine scored again exactly, then any other row whose rough cosine plus the
 *   rounding's proven error bound could still make the pool, and the [pool] best kept: the result matches [exact].
 */
object LeadScan {
    /** int8 dot products of [q] with every row of [array] or [mapped] (rows × dims, row-major) into [out]; false when it can't. */
    fun interface LeadDots {
        fun dots(mapped: java.nio.ByteBuffer?, array: ByteArray?, rows: Int, dims: Int, q: ByteArray, out: IntArray): Boolean
    }

    /** The lead rows: ids, norms (0 = skip), and the vectors in a heap [array] or a [mapped] buffer. */
    class Rows(val ids: LongArray, val norms: FloatArray, val dims: Int, val array: ByteArray?, val mapped: java.nio.ByteBuffer?) {
        val size get() = ids.size
        /** Row [i]'s vector into [dst]. */
        fun read(i: Int, dst: ByteArray) {
            if (array != null) System.arraycopy(array, i * dims, dst, 0, dims)
            else { val v = mapped!!.duplicate(); v.position(i * dims); v.get(dst, 0, dims) }
        }
    }

    private const val BLOCK_ROWS = 4096
    /** At least this many rows are scored again exactly, and at least 4 × the pool. */
    const val MIN_SHORTLIST = 512

    fun shortlist(pool: Int) = maxOf(MIN_SHORTLIST, pool * 4)

    private fun norm(v: FloatArray): Double { var n = 0.0; for (x in v) n += x * x; return kotlin.math.sqrt(n) }

    private fun cosine(q: FloatArray, qNorm: Double, v: ByteArray, off: Int, rowNorm: Float): Double {
        var dot = 0.0f
        for (d in q.indices) dot += q[d] * v[off + d]
        return dot / (rowNorm * qNorm)
    }

    private fun keep(best: java.util.PriorityQueue<Pair<Long, Double>>, pool: Int, id: Long, cos: Double) {
        if (best.size < pool) best.add(id to cos)
        else if (cos > best.peek().second) { best.poll(); best.add(id to cos) }
    }

    /** Every row against the float question: the [pool] closest at or above [floor], closest first. */
    fun exact(m: Rows, q: FloatArray, floor: Double, pool: Int): List<Pair<Long, Double>> {
        if (q.size != m.dims) return emptyList()
        val qNorm = norm(q)
        if (qNorm == 0.0) return emptyList()
        val best = java.util.PriorityQueue<Pair<Long, Double>>(pool + 1, compareBy { it.second })
        fun rows(vecs: ByteArray, first: Int, count: Int) {
            for (r in 0 until count) {
                val i = first + r
                if (m.norms[i] == 0f) continue
                val cos = cosine(q, qNorm, vecs, r * m.dims, m.norms[i])
                if (cos >= floor) keep(best, pool, m.ids[i], cos)
            }
        }
        if (m.array != null) rows(m.array, 0, m.size)
        else {
            // The mapped file, a block of rows at a time (its own view: searches can scan at the same time).
            val view = m.mapped!!.duplicate()
            val block = ByteArray(BLOCK_ROWS * m.dims)
            var first = 0
            while (first < m.size) {
                val count = minOf(BLOCK_ROWS, m.size - first)
                view.position(first * m.dims)
                view.get(block, 0, count * m.dims)
                rows(block, first, count)
                first += count
            }
        }
        return best.sortedByDescending { it.second }
    }

    /** The question rounded to int8 (largest magnitude → 127). */
    fun quantize(q: FloatArray): ByteArray {
        var max = 0f
        for (x in q) max = maxOf(max, kotlin.math.abs(x))
        if (max == 0f) return ByteArray(q.size)
        return ByteArray(q.size) { kotlin.math.round(q[it] * 127f / max).toInt().coerceIn(-127, 127).toByte() }
    }

    /** [dots] for every row, then the shortlist scored exactly; null when [dots] can't run (then use [exact]). */
    fun twoStage(m: Rows, q: FloatArray, floor: Double, pool: Int, dots: LeadDots): List<Pair<Long, Double>>? {
        if (q.size != m.dims) return emptyList()
        val qNorm = norm(q)
        if (qNorm == 0.0) return emptyList()
        val n = m.size
        if (n == 0) return emptyList()
        val qi = quantize(q)
        val raw = IntArray(n)
        if (!dots.dots(m.mapped, m.array, n, m.dims, qi, raw)) return null
        // The rough cosine: the int8 question's dot over the row's norm, scaled back to the float question. It differs
        // from the exact cosine by at most [slack]: with e = int8 question / scale - question, |e·v| <= |e| |v| (Cauchy-
        // Schwarz), so the error is at most |e| / |question|, plus a margin for float rounding.
        var maxAbs = 0.0
        for (x in q) maxAbs = maxOf(maxAbs, kotlin.math.abs(x.toDouble()))
        val scale = 127.0 / maxAbs
        var e2 = 0.0
        for (d in q.indices) { val e = qi[d] / scale - q[d]; e2 += e * e }
        val slack = kotlin.math.sqrt(e2) / qNorm + 1e-6
        val rough = DoubleArray(n) { i -> if (m.norms[i] == 0f) Double.NEGATIVE_INFINITY else raw[i] / (scale * qNorm * m.norms[i]) }
        val k = minOf(shortlist(pool), n)
        val cut = kthLargest(FloatArray(n) { rough[it].toFloat() }, k).toDouble()
        val best = java.util.PriorityQueue<Pair<Long, Double>>(pool + 1, compareBy { it.second })
        val row = ByteArray(m.dims)
        val scored = BooleanArray(n)
        fun score(i: Int) {
            scored[i] = true
            m.read(i, row)
            val cos = cosine(q, qNorm, row, 0, m.norms[i])
            if (cos >= floor) keep(best, pool, m.ids[i], cos)
        }
        // The shortlist first: the best by the rough cosine.
        for (i in 0 until n) if (rough[i] != Double.NEGATIVE_INFINITY && rough[i] >= cut) score(i)
        // Then any other row the bound can't rule out: its exact cosine could still reach the floor or beat the pool's
        // last. Usually none; a question whose small values round to 0 can have some.
        for (i in 0 until n) {
            if (scored[i] || rough[i] == Double.NEGATIVE_INFINITY) continue
            val bar = if (best.size < pool) floor else maxOf(floor, best.peek().second)
            if (rough[i] + slack >= bar) score(i)
        }
        return best.sortedByDescending { it.second }
    }

    /** The [k]-th largest value of [a] (1-based; [a] is reordered), by quickselect. */
    internal fun kthLargest(a: FloatArray, k: Int): Float {
        var lo = 0
        var hi = a.size - 1
        val target = k - 1
        val rnd = java.util.Random(7)
        while (lo < hi) {
            val p = a[lo + rnd.nextInt(hi - lo + 1)]
            var i = lo; var j = hi
            while (i <= j) {
                while (a[i] > p) i++
                while (a[j] < p) j--
                if (i <= j) { val t = a[i]; a[i] = a[j]; a[j] = t; i++; j-- }
            }
            if (target <= j) hi = j else if (target >= i) lo = i else return a[target]
        }
        return a[target]
    }

    /** Plain Kotlin [LeadDots] (tests; the app's is native). */
    val kotlinDots = LeadDots { mapped, array, rows, dims, q, out ->
        val row = ByteArray(dims)
        val view = mapped?.duplicate()
        for (i in 0 until rows) {
            if (array != null) System.arraycopy(array, i * dims, row, 0, dims) else { view!!.position(i * dims); view.get(row, 0, dims) }
            var s = 0
            for (d in 0 until dims) s += q[d] * row[d]
            out[i] = s
        }
        true
    }
}
