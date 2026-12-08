package team.sopa.boar.engine.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The note after a model closed the app (adam, Dec 8): one small "Try again", no "with less memory" choice. The banner's
 * text says what happened and that BOAR uses less memory if it closes again; LoadGuard.retry decides that on its own.
 */
class LoadRetryBannerTest {
    private val screen = File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()
    private val banner = run {
        val marker = "private fun LoadNoteBanner("
        assertTrue(screen.contains(marker))
        screen.substringAfter(marker).substringBefore("\n}\n")
    }
    private val en = File("../app/src/main/res/values/strings_native.xml").readText()
    private val pt = File("../app/src/main/res/values-pt/strings_native.xml").readText()
    private fun string(xml: String, name: String): String {
        val marker = "<string name=\"$name\" formatted=\"false\">"
        assertTrue("no $name", xml.contains(marker))
        return xml.substringAfter(marker).substringBefore("</string>")
    }

    @Test fun `the crash note offers Try again, not a less memory choice`() {
        assertTrue(banner.contains("t(\"native.chat.retry\")"))
        assertFalse(banner.contains("retryLessMemory"))
        assertFalse(en.contains("native_chat_retryLessMemory") || pt.contains("native_chat_retryLessMemory"))
        assertFalse(en.contains("Try again with less memory") || pt.contains("Tentar de novo com menos memória"))
        assertTrue(string(en, "native_chat_retry") == "Try again")
        assertTrue(string(pt, "native_chat_retry") == "Tentar de novo")
        val vm = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(vm.contains("services.loadGuard.retry(modelId)"))
    }

    @Test fun `the banner's buttons are small, not split across the width`() {
        assertFalse(banner.contains("Modifier.weight(1f).fillMaxHeight()"))
        assertTrue(banner.contains("Arrangement.spacedBy(8.dp, Alignment.End)"))
    }

    @Test fun `the banner says a second close loads with less memory`() {
        for (name in listOf("native_chat_loadCrashedNoFallback")) {
            assertTrue(string(en, name).contains("less memory"))
            assertTrue(string(pt, name).contains("menos memória"))
            assertFalse(string(en, name).contains("Try again with less memory"))
        }
        // The close may not be the model's fault (BOAR-39): the note says "probably".
        assertTrue(string(en, "native_chat_loadCrashed").contains("probably for lack of memory"))
        assertTrue(string(pt, "native_chat_loadCrashed").contains("provavelmente por falta de memória"))
    }
}
