package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Read more sources in the app (adam, 1 Dec; in the Detailed style, no switch, since 12 Dec): the chat and Deep Research, and the receipt. */
class ReadMoreSourcesWiringTest {
    private val app = "../app/src/main"
    private fun read(path: String) = File("$app/$path").readText()

    @Test fun `no switch in Settings - the Detailed style reads more on a phone that qualifies (adam, 12 Dec)`() {
        val settings = read("java/team/sopa/boar/ui/settings/SettingsScreen.kt")
        assertFalse(settings.contains("native.settings.readMoreSources"))
        assertFalse(settings.contains("readMoreSources"))
        for (lang in listOf("values", "values-pt")) {
            val strings = read("res/$lang/strings_native.xml")
            for (k in listOf("native_settings_readMoreSources\"", "native_settings_readMoreSourcesNote")) assertFalse("$lang $k", strings.contains("name=\"$k"))
        }
        assertTrue(SearchArm.READS_MORE_STYLE == "detailed")
        for (lang in listOf("en", "pt")) assertFalse(lang, read("assets/boar-guide/$lang.md").contains("Read more sources") || read("assets/boar-guide/$lang.md").contains("Ler mais fontes"))
        assertTrue(read("assets/boar-guide/en.md").contains("The Detailed style reads more of the top articles before it answers, on a phone with 12 GB of memory"))
        assertTrue(read("assets/boar-guide/pt.md").contains("O estilo Detalhado lê mais dos principais artigos antes de responder, num aparelho com 12 GB de memória"))
    }

    @Test fun `the chat's staged answer, its pipeline and Deep Research take the one builder, and the receipt says the arm`() {
        val chat = read("java/team/sopa/boar/chat/ChatViewModel.kt")
        assertTrue(chat.contains("SearchArm.forChat(style, totalRamBytes(), services.host.nextContext())"))
        assertTrue(chat.contains("SearchArm.forDeepResearch(totalRamBytes(), services.host.nextContext())"))
        assertTrue(chat.contains("context = services.moreOfArticle.contextFor(chatArm)"))
        assertTrue(chat.contains("moreSources = services.moreOfArticle.researchFor(deepArm)"))
        assertTrue(chat.contains("searchArm = searchArm"))
        val receipt = read("java/team/sopa/boar/chat/Receipt.kt")
        assertTrue(receipt.contains("searchArm?.let { \"searchArm\" to JsonPrimitive(it) }"))
        assertTrue(receipt.contains("s(\"searchArm\")"))
    }
}
