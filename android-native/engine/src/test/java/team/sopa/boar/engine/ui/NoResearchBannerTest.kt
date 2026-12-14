package team.sopa.boar.engine.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.settings.AppSettings
import java.io.File

/**
 * adam, Dec 13: the "Mixture of agents: decompose, local embeddings, synthesis" line under the header is gone. The input's
 * border and the chat's tint still show Deep Research is on. Reset still clears a value an older build stored.
 */
class NoResearchBannerTest {
    private val main = "../app/src/main"

    @Test fun `no screen draws the Deep Research banner`() {
        val screen = File("$main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()
        assertTrue(screen.contains("fun ChatScreen("))
        assertFalse(screen.contains("DeepResearchBanner"))
        assertFalse(screen.contains("researchBannerHidden"))
        assertFalse(File("$main/java/team/sopa/boar/chat/ChatViewModel.kt").readText().contains("researchBanner"))
        assertFalse(File("$main/java/team/sopa/boar/MainActivity.kt").readText().contains("ResearchBanner"))
    }

    @Test fun `its text is gone in both languages`() {
        for (lang in listOf("", "-pt")) assertFalse(lang, File("$main/res/values$lang/strings.xml").readText().contains("chatScreen_deepResearchBanner"))
    }

    @Test fun `the setting is gone, reset still clears an old value`() {
        val src = File("src/main/java/team/sopa/boar/engine/settings/AppSettings.kt").readText()
        assertFalse(src.contains("var researchBannerHidden"))
        assertTrue("researchBannerHidden" in AppSettings.PREFERENCE_KEYS)
    }
}
