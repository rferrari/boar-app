package team.sopa.boar.engine.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Dec 7 on the F3: the guide's first page (1 of 8, Look) had no Back, so after choosing the package there was no
 * way back on screen. Its Back goes where the phone's back goes: the "go back?" dialog while the download runs.
 */
class SetupGuideFirstBackTest {
    private val guide = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupGuide.kt").readText()
    private val screen = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()

    @Test fun `the first guide page has a Back that leaves the guide`() {
        assertTrue(guide.contains("onBack: () -> Unit"))
        val marker = "if (state.guidePage > 0) BackLink(t(\"flows.onboarding.back\")) { vm.guideBack() }"
        assertTrue(guide.contains(marker))
        val footer = guide.substringAfter(marker).substringBefore("}) {")
        assertTrue(footer, footer.contains("else if ((!state.transferring || state.stalled) && state.indexPhase != IndexPhase.BUILDING && !state.finished) BackLink(t(\"flows.onboarding.back\"), onBack)"))
    }

    @Test fun `the download view's Back to the packages shows only when the download is paused or failed`() {
        // adam, Dec 7: back to the packages only when the download stopped (failed, or stalled), not while it runs.
        val install = screen.substringAfter("internal fun InstallStep(")
        assertTrue(install.contains("if ((!state.transferring || state.stalled) && state.indexPhase != IndexPhase.BUILDING && !state.finished) BackLink(t(\"flows.onboarding.back\"), onBack)"))
    }

    @Test fun `setup gives the guide the same leave as the phone's back`() {
        assertTrue(screen.contains("val leave: () -> Unit = { if (state.allPresent) vm.back() else backOpen = true }"))
        assertTrue(screen.contains("state.step == 4 -> leave()"))
        assertTrue(screen.contains("SetupGuidePage(state, vm, themeId, onTheme, onFontScale, onDone, onBack = leave)"))
    }
}
