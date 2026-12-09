package team.sopa.boar.engine.rag

/**
 * Where a search spends its time, stage by stage, for measurement only (RetrievalProbe, BOAR 2.3 / BOAR-159). Off in the
 * app: [sink] stays null and each stage costs one null check. A measurement sets it to an empty map before a search and
 * reads it after: milliseconds per stage (and "#stage", how many times it ran), summed over the search (a stage that runs twice, as in the English-names pass,
 * adds up). Stages nest: "englishNames" includes the pack stages its second pass runs. Not thread-safe across concurrent
 * searches: one measured search at a time.
 */
object SearchTiming {
    @Volatile var sink: MutableMap<String, Double>? = null

    inline fun <T> time(stage: String, block: () -> T): T {
        val s = sink ?: return block()
        val t = System.nanoTime()
        try {
            return block()
        } finally {
            val ms = (System.nanoTime() - t) / 1e6
            synchronized(s) { s[stage] = (s[stage] ?: 0.0) + ms; s["#$stage"] = (s["#$stage"] ?: 0.0) + 1 }
        }
    }
}
