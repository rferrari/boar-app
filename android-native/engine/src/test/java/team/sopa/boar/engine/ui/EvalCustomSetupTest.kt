package team.sopa.boar.engine.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Nov 28, on the X6: "i selected custom on evaluation, but it started without asking me the options". Wizard spec
 * step 5 (BOAR-82): Custom opens the engine rows as a draft for this run only; the run loads its models with it; the
 * chat's own setup is not touched; the saved run records the setup it used.
 */
class EvalCustomSetupTest {
    private val app = "../app/src/main/java/team/sopa/boar"
    private fun src(p: String) = File("$app/$p").readText()

    @Test fun `Custom shows the engine rows as a draft`() {
        val w = src("ui/eval/EvalWizard.kt")
        assertTrue(w.contains("EngineRows(services, draft = d) { next -> vm.wizard { it.editDraft { next } } }"))
    }

    @Test fun `a draft never writes the chat's settings or reloads its model`() {
        val rows = src("ui/eval/DeviceSetup.kt").substringAfter("internal fun EngineRows(").substringBefore("val autoLabel")
        assertTrue(rows.contains("draft: EngineTweaks? = null, onDraft: ((EngineTweaks) -> Unit)? = null"))
        val save = rows.substringAfter("fun save(next: EngineTweaks) {")
        assertTrue(save.contains("if (onDraft != null) { tw = next; onDraft(next); return }"))
        assertTrue(save.indexOf("onDraft(next); return") < save.indexOf("s.engineTweaks = next"))
    }

    @Test fun `the run loads its models with the run's setup and records it`() {
        val vm = src("eval/EvaluationViewModel.kt")
        assertTrue(vm.contains("tweaks = s.wizard?.setup"))
        val runner = src("eval/DeviceEvalRunner.kt")
        assertTrue(runner.contains("val tweaks: EngineTweaks? = null"))
        assertTrue(runner.contains("runTweaks = info.tweaks ?: EngineTweaks()"))
        val load = runner.substringAfter("private suspend fun load(").substringBefore("\n    }\n")
        assertTrue(load.contains("runTweaks.resolve(topology, totalRam)"))
        assertFalse(load.contains("EngineTweaks().resolve"))
        assertTrue(runner.substringAfter("private suspend fun deepRow(").substringBefore("val peak").contains("val tweaks = runTweaks"))
        val meta = File("../engine/src/main/java/team/sopa/boar/engine/eval/SavedRuns.kt").readText()
        assertTrue(meta.contains("val tweaks: team.sopa.boar.engine.EngineTweaks? = null"))
    }
}
