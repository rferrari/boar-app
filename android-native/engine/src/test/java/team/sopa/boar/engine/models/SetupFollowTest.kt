package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam on the F3, Dec 7: picking a topic didn't change the install button's size (1.6 GB stayed 1.6 GB), and the
 * guide's last page should show the download itself, not a button to it.
 */
class SetupFollowTest {
    private val setup = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
    private val guide = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupGuide.kt").readText()

    @Test fun `the fine size moves with a small pack over a gigabyte`() {
        assertEquals("1.63 GB", Units.formatBytesFine(1_630_000_000))
        assertEquals("1.64 GB", Units.formatBytesFine(1_643_000_000))
        assertEquals("986 MB", Units.formatBytesFine(986_000_000))
        assertEquals("1,63 GB", Units.formatBytesFine(1_630_000_000, java.util.Locale.forLanguageTag("pt")))
    }

    @Test fun `the install button is the one place with the total of the picks, the pills carry no size`() {
        assertTrue(setup.contains("\"size\" to Units.formatBytesFine(vm.chosenPacksBytes())"))
        assertTrue(!setup.contains("formatBytesFine(chosen!!.downloadBytes)"))
        val marker = "private fun TopicPills("
        assertTrue(setup.contains(marker))
        val pills = setup.substringAfter(marker).substringBefore("\n}\n")
        assertTrue(!pills.contains("topicsAdded") && !pills.contains("formatBytes"))
    }

    @Test fun `a failure is told once, in the hero, with Try again and the smaller package when space ran out`() {
        val marker = "internal fun DownloadProgress("
        assertTrue(setup.contains(marker))
        val body = setup.substringAfter(marker).substringBefore("\n}\n")
        // adam, Dec 7: the second "Download failed" card at the bottom is gone.
        assertFalse(body.contains("flows.onboarding.downloadFailed"))
        assertEquals(1, Regex("""vm\.retry\(\) }""").findAll(body.substringBefore("// One row per category")).count())
        assertTrue(body.contains("if (state.failed.any { it.storage }) SecondaryButton(t(\"flows.onboarding.smallerPackage\")) { vm.back() }"))
    }

    @Test fun `the last guide page shows the download progress itself`() {
        assertTrue(setup.contains("internal fun DownloadProgress(state: SetupState, vm: SetupViewModel)"))
        val marker = "private fun ReadyPage("
        assertTrue(guide.contains(marker))
        val page = guide.substringAfter(marker).substringBefore("\n}\n")
        assertTrue(page.contains("else DownloadProgress(state, vm)"))
        assertFalse(page.contains("seeDownload"))
    }
}
