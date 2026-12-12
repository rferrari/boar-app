package team.sopa.boar.engine.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Settings (adam, 12 Dec): Chats' two choices first, then its switches, Delete last; Plugins' Open row; themes in a row. */
class SettingsChatsOrderTest {
    private val app = "../app/src/main"
    private val settings = File("$app/java/team/sopa/boar/ui/settings/SettingsScreen.kt").readText()

    @Test fun `Chats - Creativity, Chats to keep, the switches, then the history's Delete`() {
        val mark = "Section(t(\"native.settings.chats\")"
        assertTrue(settings.contains(mark) && settings.contains("SecuritySection(services, onPin)"))
        val chats = settings.substringAfter(mark).substringBefore("SecuritySection(services, onPin)")
        val order = listOf("t(\"native.settings.creativity\")", "t(\"native.settings.chatsToKeep\")", "t(\"interfaceSettings.hapticFeedbackLabel\")",
            "t(\"native.settings.liveSpeed\")", "t(\"memorySettings.autoSummarizeLabel\")", "t(\"memorySettings.autoTitlesLabel\")", "ClearChats(services)")
        val at = order.map { k -> chats.indexOf(k).also { assertTrue(k, it >= 0) } }
        assertEquals(at.sorted(), at)
        assertTrue(chats.trimEnd().removeSuffix("}").trimEnd().endsWith("ClearChats(services)"))
    }

    @Test fun `Plugins - a row with Open, in both languages`() {
        val plugins = settings.substringAfter("private fun PluginsSection(").substringBefore("\n}\n")
        assertTrue(plugins.contains("SettingRow(t(\"native.labs.manage\")) { RowButton(t(\"native.settings.open\")) { onOpen(\"labs\") } }"))
        assertTrue(!plugins.contains("LinkButton("))
        assertTrue(File("$app/res/values/strings_native.xml").readText().contains("name=\"native_settings_open\" formatted=\"false\">Open<"))
        assertTrue(File("$app/res/values-pt/strings_native.xml").readText().contains("name=\"native_settings_open\" formatted=\"false\">Abrir<"))
    }

    @Test fun `Plugins' waiting animation and storage limit are value rows, as the other choices`() {
        val hooks = File("../app/src/labs/java/team/sopa/boar/labs/LabHooks.kt").readText()
        assertTrue(hooks.contains("fun SettingsRow()"))
        val rows = hooks.substringAfter("fun SettingsRow()").substringBefore("\n    }\n")
        assertTrue(rows.contains("ValueRow(team.sopa.boar.ui.t(\"native.labs.wait.setting\")"))
        assertTrue(rows.contains("ValueRow(team.sopa.boar.ui.t(\"native.labs.storage.setting\"), team.sopa.boar.ui.t(\"native.labs.storage.settingNote\")"))
        assertTrue(!rows.contains("ChipRow("))
    }

    @Test fun `voice - the switch only, its note says when the phone has no recognizer`() {
        val voice = settings.substringAfter("private fun VoiceRows(").substringBefore("\n}\n")
        assertTrue(!voice.contains("voiceSettings.speechEngineLabel"))
        assertTrue(voice.contains("SwitchRow(t(\"voiceSettings.enabledLabel\"), t(if (available) \"voiceSettings.enabledValue\" else \"voiceSettings.unavailableNote\"), on)"))
    }

    @Test fun `themes scroll sideways, as the avatars do`() {
        val picker = File("$app/java/team/sopa/boar/ui/appearance/VaultScreen.kt").readText().substringAfter("fun ThemePicker(").substringBefore("\n}\n")
        assertTrue(picker.contains("LazyRow(state = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemIndex = start)"))
        assertTrue(picker.contains("val start = maxOf(0, Themes.all.indexOfFirst { it.id == selected } - 1)"))
        assertTrue(!picker.contains("FlowRow"))
    }

    // CodeRabbit, PR 193: Manage plugins shows only while Plugins is on, and the guides say so.
    @Test fun `the guides say Manage plugins shows once Plugins is on`() {
        assertTrue(File("$app/assets/boar-guide/en.md").readText().contains("and Manage plugins with Open, once Plugins is on)"))
        assertTrue(File("$app/assets/boar-guide/pt.md").readText().contains("e Gerenciar plugins com Abrir, com os Plugins ligados)"))
    }

    // CodeRabbit, PR 193: the search runs before the model loads, so the arm reads the context the next answer runs with,
    // not the one the last load opened (an engine change in Evaluation reloads the model with another one).
    @Test fun `the chat picks its sources by the context the next answer runs with`() {
        val vm = File("$app/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(vm.contains("SearchArm.forChat(style, totalRamBytes(), services.host.nextContext())"))
        assertTrue(vm.contains("SearchArm.forDeepResearch(totalRamBytes(), services.host.nextContext())"))
        val host = File("$app/java/team/sopa/boar/app/BoarServices.kt").readText()
        assertTrue(host.contains("fun nextContext(): Int ="))
        val next = host.substringAfter("fun nextContext(): Int =").substringBefore("\n\n")
        assertTrue(next, next.contains("staleSettings") && next.contains("settings.engineTweaks.resolve(topology, totalRamBytes).params.nCtx"))
    }

    @Test fun `USING says format-2 packs read more of their articles too`() {
        val using = File("../../docs/USING.md").readText()
        assertTrue(using.contains("**Read more sources**") || using.contains("Detailed"))
        assertTrue(!using.contains("aren't extended yet"))
    }
}
