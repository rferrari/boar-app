package team.sopa.boar.engine.answer

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Read more sources in the app (adam, 1 Dec): the switch in Settings, the chat and Deep Research, and the receipt. */
class ReadMoreSourcesWiringTest {
    private val app = "../app/src/main"
    private fun read(path: String) = File("$app/$path").readText()

    @Test fun `Settings shows the switch only on a phone that qualifies, with its note`() {
        val settings = read("java/team/sopa/boar/ui/settings/SettingsScreen.kt")
        val marker = "t(\"native.settings.readMoreSources\")"
        assertTrue(settings.contains(marker))
        val before = settings.substringBefore(marker).takeLast(600)
        assertTrue(before, before.contains("SearchArm.qualifies("))
        assertTrue(settings.contains("SwitchRow(t(\"native.settings.readMoreSources\"), t(\"native.settings.readMoreSourcesNote\"), readMore)"))
        assertTrue(settings.contains("s.readMoreSources = it"))
        for (lang in listOf("values", "values-pt")) {
            val strings = read("res/$lang/strings_native.xml")
            for (k in listOf("native_settings_answers", "native_settings_readMoreSources\"", "native_settings_readMoreSourcesNote"))
                assertTrue("$lang $k", strings.contains("name=\"$k"))
        }
    }

    @Test fun `the chat's staged answer, its pipeline and Deep Research take the one builder, and the receipt says the arm`() {
        val chat = read("java/team/sopa/boar/chat/ChatViewModel.kt")
        assertTrue(chat.contains("SearchArm.forChat(settings.readMoreSources, totalRamBytes(), services.host.openedContext)"))
        assertTrue(chat.contains("SearchArm.forDeepResearch(totalRamBytes(), services.host.openedContext)"))
        assertTrue(chat.contains("context = services.moreOfArticle.contextFor(chatArm)"))
        assertTrue(chat.contains("moreSources = services.moreOfArticle.researchFor(deepArm)"))
        assertTrue(chat.contains("searchArm = searchArm"))
        val receipt = read("java/team/sopa/boar/chat/Receipt.kt")
        assertTrue(receipt.contains("searchArm?.let { \"searchArm\" to JsonPrimitive(it) }"))
        assertTrue(receipt.contains("s(\"searchArm\")"))
    }
}
