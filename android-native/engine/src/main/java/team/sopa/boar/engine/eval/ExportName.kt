package team.sopa.boar.engine.eval

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * A saved run's file name (adam, 30 Nov): "boar-eval-2026-11-30-1939.jsonl", the run's start in the phone's own time,
 * as the debug log's "boar-debug-2026-11-30-1939.log", instead of the run id ("eval-2026-11-30T22-39-50-280Z", UTC).
 */
object ExportName {
    private val RUN_ID = Regex("""^eval-(\d{4}-\d{2}-\d{2})T(\d{2})-(\d{2})-(\d{2})-(\d{3})Z$""")

    fun of(runId: String?, extension: String, zone: TimeZone = TimeZone.getDefault()): String {
        val m = runId?.let { RUN_ID.matchEntire(it) } ?: return "boar-eval" + (runId?.let { "-$it" } ?: "") + ".$extension"
        val (day, h, min, s, ms) = m.destructured
        val utc = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse("$day $h:$min:$s.$ms")
        val local = SimpleDateFormat("yyyy-MM-dd-HHmm", Locale.US).apply { timeZone = zone }.format(utc!!)
        return "boar-eval-$local.$extension"
    }
}
