package team.sopa.boar.engine.models

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam on the F3, Dec 7: a pack that fails to download kept setup shut. Open BOAR stays off while files come in, and
 * turns on once something failed; the chat then shows the setup's progress in a banner and doesn't answer until setup
 * finishes.
 */
class SetupOpenOnFailureTest {
    private val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
    private val guide = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupGuide.kt").readText()
    private val setup = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
    private val main = File("../app/src/main/java/team/sopa/boar/MainActivity.kt").readText()
    private val chat = File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()

    @Test fun `Open BOAR turns on when finished or when a download or the index failed`() {
        assertTrue(vm.contains("val canOpen get() = finished || failed.isNotEmpty() || indexPhase == IndexPhase.ERROR"))
        assertTrue(guide.contains("PrimaryButton(t(\"flows.onboarding.open\"), enabled = state.canOpen, onClick = onDone)"))
        assertTrue(setup.contains("if (state.canOpen) {"))
    }

    @Test fun `opened early, setup is kept and survives a restart`() {
        assertTrue(vm.contains("fun openEarly()"))
        assertTrue(vm.contains(".put(\"openedEarly\", s.openedEarly)"))
        assertTrue(vm.contains("if (_state.value.openedEarly) install()"))
        assertTrue(main.contains("if (!setupState.finished) { setup.openEarly(); screen = \"chat\" }"))
        assertTrue(main.contains("setup.openedEarlyAtStart"))
    }

    @Test fun `the chat shows the banner and doesn't answer until setup finishes`() {
        assertTrue(chat.contains("setupBanner: (@Composable () -> Unit)? = null"))
        assertTrue(chat.contains("setupBanner?.invoke()"))
        assertTrue(main.contains("SetupPendingBanner(setupState"))
        assertTrue(main.contains("native.setup.pendingNoAnswer"))
        // Finished in the background: setup ends there and the chat takes the model.
        assertTrue(main.contains("if (setupState.openedEarly && setupState.finished)"))
        for (dir in listOf("values", "values-pt")) {
            val s = File("../app/src/main/res/$dir/strings_native.xml").readText()
            for (k in listOf("native_setup_pendingNoAnswer\"", "native_setup_pendingFailed\"", "native_setup_pendingRunning\""))
                assertTrue("$dir $k", s.contains(k))
        }
    }

    @Test fun `a failed file doesn't stop the others, unless the phone is out of space`() {
        // adam, Dec 7: "instead stoping on failed downloads, move to the next. maybe its rate limit".
        assertTrue(vm.contains("else if (!fetch(a) && _state.value.failed.any { it.storage }) return@launch"))
        // The index waits until nothing failed.
        assertTrue(vm.contains("if (_state.value.failed.isEmpty()) index()"))
    }

    @Test fun `a question sent while setup is pending stays in the box, and a new setup isn't opened early`() {
        assertTrue(main.contains("vm.prefillWith(q)"))
        val marker = "fun restart() {"
        assertTrue(vm.contains(marker))
        assertTrue(vm.substringAfter(marker).substringBefore("\n    }\n").contains("openedEarly = false"))
    }

    @Test fun `cancelling an update keeps the pack in use`() {
        val models = File("../app/src/main/java/team/sopa/boar/models/ModelsViewModel.kt").readText()
        assertTrue(models.contains("if (wasOutdated) store.discardPartial(a) else store.delete(a)"))
    }

    @Test fun `the topics line says one topic or several`() {
        for (dir in listOf("values", "values-pt")) {
            val s = File("../app/src/main/res/$dir/strings_native.xml").readText()
            assertTrue(dir, s.contains("native_setup_topicsAdded_one\"") && s.contains("native_setup_topicsAdded_other\""))
        }
    }

    @Test fun `a new install replaces one still running, and a ready index says so`() {
        assertTrue(vm.contains("job?.cancel() // a new choice replaces an install still running after a failure"))
        assertTrue(setup.contains("IndexPhase.READY -> \"flows.onboarding.ready\""))
        val models = File("../app/src/main/java/team/sopa/boar/models/ModelsViewModel.kt").readText()
        assertTrue(models.contains("store.status(a).let { st -> row(a.id) { Row(present = st.present, outdated = st.outdated) } }"))
    }
}
