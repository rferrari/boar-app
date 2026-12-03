package team.sopa.boar.engine.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** adam, 2 Dec: "add a close button on evaluation, so we do not need to go back back back". */
class EvalCloseButtonTest {
    private val app = File("../app/src/main/java/team/sopa/boar")
    private fun src(path: String) = File(app, path).also { assertTrue("$path exists", it.isFile) }.readText()

    @Test fun `every Evaluation page gets the close button, the run only when it isn't running`() {
        val screen = src("ui/eval/EvaluationScreen.kt")
        assertTrue(screen.contains("EvalWizardScreen(state, state.wizard, vm, chatBusy, onBrowse, onExit)"))
        assertTrue(screen.contains("EvalRunScreen(state, vm, onExit.takeIf { !state.running })"))
        assertTrue(screen.contains("EvalHome(state, vm, onClose, deviceSetup, onExit)"))
        assertTrue(src("ui/eval/EvalHome.kt").contains("PageHeader(t(\"evaluation.title\"), onClose, onClose = onExit)"))
        assertTrue(src("ui/eval/EvalRun.kt").contains("onClose = onExit)"))
        assertTrue(src("ui/eval/EvalWizard.kt").contains("team.sopa.boar.ui.CloseButton(onExit)"))
    }

    @Test fun `closing leaves for the chat and resets Evaluation to its home`() {
        val main = src("MainActivity.kt")
        assertTrue(main.contains("onExit = { eval.leave(); vm.refreshModel(); screen = \"chat\" }"))
        val vmSrc = src("eval/EvaluationViewModel.kt")
        val marker = "fun leave()"
        assertTrue(vmSrc.contains(marker))
        val leave = vmSrc.substringAfter(marker).substringBefore("fun closeOpened()")
        assertTrue(leave, leave.contains("if (_state.value.running) return") && leave.contains("wizard = null") && leave.contains("closeOpened()"))
    }

    @Test fun `the header's close button is one shared composable`() {
        val header = src("ui/PageHeader.kt")
        assertTrue(header.contains("fun CloseButton(onClose: () -> Unit)"))
        assertTrue(header.contains("if (onClose != null) CloseButton(onClose)"))
    }

    @Test fun `closing drops a wizard or saved run still loading, so it can't come back after`() {
        val vmSrc = src("eval/EvaluationViewModel.kt")
        for (marker in listOf("fun leave()", "fun newEvaluation()", "fun open(runId: String)")) assertTrue(marker, vmSrc.contains(marker))
        val leave = vmSrc.substringAfter("fun leave()").substringBefore("fun closeOpened()")
        assertTrue(leave, leave.contains("pageLoad.incrementAndGet()"))
        // Each load takes the generation when asked and publishes only if no close came in between.
        val newEval = vmSrc.substringAfter("fun newEvaluation()").substringBefore("fun wizard(")
        val open = vmSrc.substringAfter("fun open(runId: String)").substringBefore("fun leave()")
        for ((name, body) in listOf("newEvaluation" to newEval, "open" to open)) {
            assertTrue(name, body.contains("val load = pageLoad.get()"))
            assertTrue(name, body.contains("if (pageLoad.get() != load) it else"))
        }
    }
}
