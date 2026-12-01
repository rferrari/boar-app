package team.sopa.boar.engine.eval

/**
 * Each saved run's score for the Evaluations list, read once: a finished run doesn't change, but its trend is against the
 * run before it, so the key is the run's row count and that run's id and row count. Deleting (or adding) the run it
 * compares with computes it again instead of keeping a stale trend (CodeRabbit). Thread-safe.
 */
class RunScoreCache<T : Any> {
    private data class Key(val rows: Int, val previous: String?, val previousRows: Int?)
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Key, T>>()

    fun get(run: RunMeta, previous: RunMeta?, compute: () -> T): T {
        val key = Key(run.rows, previous?.runId, previous?.rows)
        cache[run.runId]?.takeIf { it.first == key }?.let { return it.second }
        return compute().also { cache[run.runId] = key to it }
    }
}
