package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Read more sources in the app (adam, 1 Dec): the switch in Settings › Chats, the chat and Deep Research, and the receipt. */
class ReadMoreSourcesWiringTest {
    private val app = "../app/src/main"
    private fun read(path: String) = File("$app/$path").readText()

    @Test fun `Settings shows the switch in Chats, only on a phone that qualifies, with its note`() {
        val settings = read("java/team/sopa/boar/ui/settings/SettingsScreen.kt")
        val marker = "t(\"native.settings.readMoreSources\")"
        assertTrue(settings.contains(marker))
        val before = settings.substringBefore(marker).takeLast(600)
        assertTrue(before, before.contains("SearchArm.qualifies("))
        val row = "SwitchRow(t(\"native.settings.readMoreSources\"), t(\"native.settings.readMoreSourcesNote\"), readMore) { readMore = it; s.readMoreSources = it }"
        assertEquals(1, settings.split(row).size - 1)
        // adam, Dec 6: the row moves from its own Answers section into Chats, still only on a 12 GB phone.
        val chatsMark = "Section(t(\"native.settings.chats\")"
        assertTrue(settings.contains(chatsMark) && settings.contains("SecuritySection("))
        val chats = settings.substringAfter(chatsMark).substringBefore("SecuritySection(")
        assertTrue(chats.contains(row))
        val gated = chats.substringBefore(row).takeLast(300)
        assertTrue(gated, gated.contains("if (team.sopa.boar.engine.answer.SearchArm.qualifies(services.totalRamBytes))"))
        assertFalse(settings.contains("native.settings.answers"))
        assertFalse(settings.contains("native.settings.summary.readMore"))
        for (lang in listOf("values", "values-pt")) {
            val strings = read("res/$lang/strings_native.xml")
            for (k in listOf("native_settings_readMoreSources\"", "native_settings_readMoreSourcesNote"))
                assertTrue("$lang $k", strings.contains("name=\"$k"))
            for (k in listOf("native_settings_answers\"", "native_settings_summary_readMore\""))
                assertFalse("$lang $k", strings.contains("name=\"$k"))
        }
        for (lang in listOf("en", "pt")) {
            val guide = read("assets/boar-guide/$lang.md")
            assertFalse(lang, guide.contains("Answers (only on") || guide.contains("Respostas (só"))
        }
        assertTrue(read("assets/boar-guide/en.md").contains("Chats (Haptic feedback, Show speed while answering, Read more sources on a phone with 12 GB of memory,"))
        assertTrue(read("assets/boar-guide/pt.md").contains("Conversas (Feedback tátil, Mostrar a velocidade ao responder, Ler mais fontes num aparelho com 12 GB de memória,"))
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
