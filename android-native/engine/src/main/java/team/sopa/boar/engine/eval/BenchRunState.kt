package team.sopa.boar.engine.eval

/**
 * The adb run as the Engine bench's Log header shows it (t9 1425, adam: "we need a finished on engine bench page"):
 * after a run ended, "last line 612 min ago" read like a stalled run. Built from the runner's own status
 * (requests/<id>.status.json: state, completed, total), no timers of its own.
 */
data class BenchRunState(
    /** The status file's state: accepted, running, done or failed. */
    val state: String,
    val completed: Int = 0,
    val total: Int = 0,
    /** Rows whose outcome isn't success. */
    val failures: Int = 0,
    /** The run was stopped before its last question (status "stopped"). */
    val stopped: Boolean = false,
    val error: String? = null,
    /** When the run ended, as the phone's local time ("14:02"); null while it runs. */
    val endedAt: String? = null,
    /** The model the run answers with (its id), shown read-only on the Bench runner (adam, 1 Dec). */
    val model: String? = null,
    /** The run's engine setup as [setupLine] writes it. */
    val setup: String? = null,
) {
    /** Done or failed: the header stops counting "last line N ago". */
    val ended: Boolean get() = state == DONE || state == FAILED

    /** Finished: all answers in and no error or stop. Else, an ended run is stopped. */
    val finished: Boolean get() = state == DONE && !stopped

    /** Answers done of the run, 0..1, for the progress bar (adam, 30 Nov); null before the total is known. */
    val progress: Float? get() = if (total > 0) (completed.toFloat() / total).coerceIn(0f, 1f) else null

    /** "12/60 · 20%" beside the bar; null without a total. */
    fun progressLine(): String? = progress?.let { "$completed/$total · ${(it * 100).toInt()}%" }

    /** The header line, or null while the run goes (the header then shows "last line N ago"). */
    fun header(): String? {
        if (!ended) return null
        val count = "$completed/$total"
        val time = endedAt?.let { " · $it" }.orEmpty()
        return if (finished) {
            "● Finished · $count$time" + if (failures > 0) " · $failures failed" else ""
        } else {
            val reason = error?.takeIf { it.isNotBlank() }?.lineSequence()?.first()?.take(80) ?: if (stopped) "stopped" else "error"
            "● Stopped · $count · $reason" + (if (failures > 0) " · $failures failed" else "") + time
        }
    }

    companion object {
        /** The engine setup a run loads models with, in words: Auto or Custom, then threads, cores, context, batch, KV cache, flash attention. */
        fun setupLine(p: team.sopa.boar.engine.EngineParams, auto: Boolean): String =
            (if (auto) "Auto" else "Custom") + " · ${p.threads} threads on " + (if (p.cpus.isBlank()) "any core" else "cores ${p.cpus}") +
                " · context ${p.nCtx} · prompt batch ${p.nBatch} · KV cache ${p.typeK.name} · flash attention ${p.flashAttn.name}"

        const val DONE = "done"
        const val FAILED = "failed"
    }
}
