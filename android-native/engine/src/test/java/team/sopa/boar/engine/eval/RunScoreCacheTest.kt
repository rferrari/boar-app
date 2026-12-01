package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** CodeRabbit (EvaluationViewModel.scoreOf): the score cache checked only the run's rows, so deleting the run before it kept a stale trend. */
class RunScoreCacheTest {
    private fun run(id: String, rows: Int, at: Long) = RunMeta(id, at, level = "fast", state = RunMeta.STATE_DONE, rows = rows)

    @Test fun `a score is read once while the run and the one before it stay`() {
        val cache = RunScoreCache<String>()
        var computed = 0
        val a = run("a", 10, 1); val b = run("b", 12, 2)
        repeat(3) { cache.get(b, a) { computed++; "b vs a" } }
        assertEquals(1, computed)
    }

    @Test fun `deleting or replacing the run before it computes the trend again`() {
        val cache = RunScoreCache<String>()
        val a = run("a", 10, 1); val b = run("b", 12, 2); val z = run("z", 8, 0)
        assertEquals("b vs a", cache.get(b, a) { "b vs a" })
        assertEquals("b alone", cache.get(b, null) { "b alone" })
        assertEquals("b vs z", cache.get(b, z) { "b vs z" })
        // More rows in the run itself, as before.
        assertEquals("b grew", cache.get(b.copy(rows = 13), z) { "b grew" })
    }

    @Test fun `the Evaluations list keys each score on the run before it`() {
        val vm = File("../app/src/main/java/team/sopa/boar/eval/EvaluationViewModel.kt").readText()
        val marker = "private fun scoreOf(run: RunMeta, all: List<RunMeta>): Scorecard.RunScore {"
        assertTrue(vm.contains(marker))
        val body = vm.substringAfter(marker).substringBefore("\n    }\n")
        assertTrue(body.contains("scoreCache.get(run, previous)"))
        assertTrue(vm.contains("private val scoreCache = RunScoreCache<Scorecard.RunScore>()"))
    }
}
