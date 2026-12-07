package team.sopa.boar.engine.eval

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The Evaluation page's vitals while a run goes, and the saved runs' delete icon (adam, Dec 3). */
class EvalPageExtrasTest {
    private fun read(path: String) = File("../app/src/main/$path").readText()
    private val eval = "java/team/sopa/boar/ui/eval"

    @Test fun `a running evaluation shows the bench's vitals, in the user's language`() {
        val run = read("$eval/EvalRun.kt")
        assertTrue(run.contains("if (state.running) item {\n                team.sopa.boar.bench.BenchVitals(team.sopa.boar.bench.VitalsWords("))
        val vitals = read("java/team/sopa/boar/bench/BenchVitals.kt")
        assertTrue(vitals.contains("internal fun BenchVitals(words: VitalsWords = VitalsWords())"))
        assertTrue(!vitals.contains("\"RAM %s GB free of %s GB\""))
        for (res in listOf("res/values/strings_native.xml", "res/values-pt/strings_native.xml")) {
            val s = read(res)
            for (k in listOf("peak", "ram", "cool", "light", "moderate", "severe")) assertTrue("$res $k", s.contains("name=\"native_eval_vitals_$k\""))
        }
    }

    @Test fun `each saved run in the list has a delete icon that asks first`() {
        val home = read("$eval/EvalHome.kt")
        assertTrue(home.contains("onDelete = { confirmDelete = run.runId }"))
        assertTrue(home.contains("DeleteRunDialog(confirmDelete, vm) { confirmDelete = null }"))
        val screen = read("$eval/EvaluationScreen.kt")
        assertTrue(screen.contains("R.drawable.ic_delete") && screen.contains("clickable(enabled = enabled, onClick = onDelete)"))
        assertTrue(screen.contains("confirmButton = { androidx.compose.material3.TextButton({ vm.delete(id); onDone() })"))
        // The opened run's Delete asks with the same dialog.
        assertTrue(read("$eval/EvalRun.kt").contains("DeleteRunDialog(confirmDelete, vm) { confirmDelete = null }"))
    }
}
