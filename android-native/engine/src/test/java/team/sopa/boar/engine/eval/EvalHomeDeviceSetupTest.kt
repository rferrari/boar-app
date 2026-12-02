package team.sopa.boar.engine.eval

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The wizard's screen split (70c67f46) left Device setup out of the evaluation's home page, so the advanced settings
 * (Max output tokens, Adaptive routing, Free memory, Debug log) had no way in. It is back, folded, under the saved runs.
 */
class EvalHomeDeviceSetupTest {
    @Test fun `the home page has Device setup, folded`() {
        val screen = File("../app/src/main/java/team/sopa/boar/ui/eval/EvaluationScreen.kt").readText()
        assertTrue(screen.contains("else -> EvalHome(state, vm, onClose, deviceSetup, onExit)"))
        val home = File("../app/src/main/java/team/sopa/boar/ui/eval/EvalHome.kt").readText()
        assertTrue(home.contains("deviceSetup: (@Composable () -> Unit)?"))
        assertTrue(home.contains("SectionToggle(t(\"native.eval.deviceSetup\"), setupOpen)"))
        assertTrue(home.contains("if (setupOpen) item { deviceSetup() }"))
    }
}
