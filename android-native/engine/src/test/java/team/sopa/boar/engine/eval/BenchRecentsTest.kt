package team.sopa.boar.engine.eval

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** F3, Dec 15: opened again from Recents, the runner ran the task's first request a second time, over the next run. */
class BenchRecentsTest {
    private val bench = File("../app/src/main/java/team/sopa/boar/bench/BenchActivity.kt").readText()

    @Test fun `a runner opened from Recents never runs the earlier request again`() {
        assertTrue(bench.contains("FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY"))
        val skip = bench.indexOf("intent.getStringExtra(\"run\") == \"eval\" && fromRecents()")
        val run = bench.indexOf("intent.getStringExtra(\"run\") == \"eval\") {")
        assertTrue(skip in 0 until run)
    }
}
