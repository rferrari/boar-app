package team.sopa.boar.engine.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** adam, 16 Nov: the live tok/s while BOAR answers gets its own on/off, off by default; in Chats since Dec 3. */
class LiveSpeedSettingTest {
    @Test fun `off by default, kept when set, cleared by Reset settings, in every profile`() {
        val f = kotlin.io.path.createTempFile("settings", ".json").toFile().also { it.delete() }
        val s = AppSettings(f)
        assertEquals(false, s.showLiveSpeed)
        s.showLiveSpeed = true
        assertEquals(true, AppSettings(f).showLiveSpeed)
        s.resetPreferences()
        assertEquals(false, s.showLiveSpeed)
        f.delete()
    }

    @Test fun `the header's speed follows this switch, not the technical details, and the switch is in Chats`() {
        val chat = java.io.File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()
        assertTrue(chat.contains("state.activity == Activity.Generating && state.liveSpeed) state.liveTokPerSec"))
        // adam, Dec 3: haptics and the live speed move from Display & theme to Chats, same keys.
        val settings = java.io.File("../app/src/main/java/team/sopa/boar/ui/settings/SettingsScreen.kt").readText()
        val displayMark = "Section(t(\"modelSetupScreen.sections.displayTheme\")"
        val chatsMark = "Section(t(\"native.settings.chats\")"
        assertTrue(settings.contains(displayMark) && settings.contains(chatsMark))
        val display = settings.substringAfter(displayMark).substringBefore("Section(t(")
        val chats = settings.substringAfter(chatsMark).substringBefore("SecuritySection(")
        val speed = "SwitchRow(t(\"native.settings.liveSpeed\"), t(\"native.settings.liveSpeedNote\"), speed) { speed = it; s.showLiveSpeed = it }"
        val haptics = "SwitchRow(t(\"interfaceSettings.hapticFeedbackLabel\"), t(\"native.interfaceSettings.hapticFeedbackValue\"), haptics) { haptics = it; s.hapticsEnabled = it }"
        for (row in listOf(speed, haptics)) {
            assertTrue(row, chats.contains(row))
            assertFalse(row, display.contains(row))
            assertEquals(row, 1, settings.split(row).size - 1)
        }
        for (d in listOf("values", "values-pt")) {
            val x = java.io.File("../app/src/main/res/$d/strings_native.xml").readText()
            for (k in listOf("native_settings_liveSpeed", "native_settings_liveSpeedNote")) assertTrue("$d $k", x.contains("name=\"$k\""))
        }
    }
}
