package team.sopa.boar.engine.eval

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.EngineTweaks
import java.io.File

/**
 * Wizard step 5 (adam, Nov 28: "ok"): a run with a Custom setup offers "Use this setup in chat", which makes it the
 * chat's engine setup. Auto runs, and runs whose setup the chat already has, offer nothing.
 */
class SetupForChatTest {
    private val custom = EngineTweaks(contextTokens = 2048)

    @Test fun `a Custom run the chat does not have yet is offered`() {
        assertEquals(custom, SetupForChat.offer(run = custom, chat = EngineTweaks()))
        assertNull(SetupForChat.offer(run = null, chat = EngineTweaks()))
        assertNull(SetupForChat.offer(run = custom, chat = custom))
    }

    @Test fun `the run page offers it and the button sets the chat's setup`() {
        val vm = File("../app/src/main/java/team/sopa/boar/eval/EvaluationViewModel.kt").readText()
        assertTrue(vm.contains("fun useSetupInChat()"))
        assertTrue(vm.contains("services.settings.engineTweaks = t"))
        assertTrue(vm.contains("services.reloadForTweaks()"))
        assertTrue(vm.contains("SetupForChat.offer("))
        val run = File("../app/src/main/java/team/sopa/boar/ui/eval/EvalRun.kt").readText()
        assertTrue(run.contains("state.setupOffer?.let"))
        assertTrue(run.contains("vm.useSetupInChat()"))
        for ((d, want) in listOf("values" to "Use this setup in chat", "values-pt" to "Usar esta configuração no chat")) {
            val s = File("../app/src/main/res/$d/strings_native.xml").readText()
            assertTrue(d, s.contains("name=\"native_eval_run_useSetup\" formatted=\"false\">$want<"))
            for (k in listOf("useSetupNote", "useSetupDone")) assertTrue("$d $k", s.contains("name=\"native_eval_run_$k\""))
        }
        assertFalse(run.contains("TODO"))
    }
}
