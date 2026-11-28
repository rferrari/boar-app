package team.sopa.boar.engine.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Evaluation as an entry, a wizard and a run (2.2.0, BOAR-97, spec step 4; vaipraonde, 27 Nov: "start a new
 * evaluation or see saved runs ... first which models, then how to evaluate, then go").
 */
class EvalWizardScreensTest {
    private val dir = File("../app/src/main/java/team/sopa/boar/ui/eval")
    private fun src(name: String) = File(dir, name).also { assertTrue("$name exists", it.isFile) }.readText()

    @Test fun `the page routes to the wizard, a run or its result, else the entry`() {
        val s = src("EvaluationScreen.kt")
        assertTrue(s.contains("state.wizard != null -> EvalWizardScreen("))
        assertTrue(s.contains("state.running || state.opened != null || state.runId != null -> EvalRunScreen("))
        assertTrue(s.contains("else -> EvalHome("))
        // Device setup left the top of the page for the wizard's Phone setup step.
        assertFalse(s.contains("native.eval.deviceSetup"))
    }

    @Test fun `the entry has New evaluation and the saved runs`() {
        val s = src("EvalHome.kt")
        assertTrue(s.contains("t(\"native.eval.home.new\")"))
        assertTrue(s.contains("vm.newEvaluation()"))
        assertTrue(s.contains("SavedRunRow("))
    }

    @Test fun `the wizard walks four steps with setup's stepper and cards, models ticked as checkboxes`() {
        val s = src("EvalWizard.kt")
        for (step in listOf("MODELS", "HOW", "SETUP", "READY")) assertTrue(step, s.contains("EvalWizard.Step.$step ->"))
        assertTrue(s.contains("StepperBar("))
        assertTrue(s.contains("checkbox = true"))
        assertTrue(s.contains("DiscoverGgufCard("))
        assertTrue(s.contains("BenchDepth.entries.forEach"))
        assertTrue(s.contains("vm.run()"))
        // Back steps back; from Models it leaves the wizard (EvalWizard.back() is null there).
        assertTrue(s.contains("BackHandler { vm.wizard { it.back() } }"))
    }

    @Test fun `the run shows progress and Stop, its result Run again`() {
        val s = src("EvalRun.kt")
        assertTrue(s.contains("vm.stop()"))
        assertTrue(s.contains("vm.runAgain()"))
        assertTrue(s.contains("ScorecardSection("))
    }
}
