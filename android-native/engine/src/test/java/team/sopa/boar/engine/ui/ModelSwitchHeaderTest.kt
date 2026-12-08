package team.sopa.boar.engine.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam on the F3 (Dec 8): LFM3 1.7B BR picked in the header's sheet (checked there, and loaded: it answered), but the
 * header still said QWEN3-1.7B. The sheet's switch (ModelsViewModel.use) never refreshed the chat's model label; only
 * coming back from Models, Evaluation or Setup did. Now the switch refreshes the chat once the new model is in use.
 */
class ModelSwitchHeaderTest {
    private fun app(path: String) = File("../app/src/main/java/team/sopa/boar/$path").readText()

    @Test fun `use calls back once the new model is active`() {
        val vm = app("models/ModelsViewModel.kt")
        assertTrue(vm.contains("fun use(a: CatalogAsset, onDone: () -> Unit = {})"))
        val use = vm.substringAfter("fun use(a: CatalogAsset, onDone: () -> Unit = {})").substringBefore("\n    fun ")
        val set = use.indexOf("services.settings.setActiveModelId(")
        val done = use.indexOf("onDone()")
        assertTrue("setActiveModelId before onDone", set in 0 until done)
    }

    @Test fun `the header's sheet refreshes the chat's model label after a switch`() {
        val screen = app("ui/chat/ChatScreen.kt")
        assertTrue(screen.contains("private fun ConnectionSheet("))
        val sheet = screen.substringAfter("private fun ConnectionSheet(").substringBefore("\n}\n")
        assertTrue(sheet.contains("viewModel<team.sopa.boar.chat.ChatViewModel>()"))
        assertTrue(sheet.contains("models.use(a) { chat.refreshModel() }"))
    }
}
