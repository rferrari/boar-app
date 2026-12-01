package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * adam, 1 Dec: "we could add on context plugins available and on/off status, so it knows it can do it, but needs to turn
 * the plugin on". A question to BOAR about itself gets this phone's plugins in the prompt.
 */
class PluginsNoteTest {
    private val plugins = listOf(
        PluginsNote.Plugin("Designer", "Draws a picture from a description, offline.", on = false),
        PluginsNote.Plugin("Press", "Turns answers into a PDF.", on = true),
    )

    @Test fun `each plugin with what it does and whether it is on, and where to turn one on`() {
        val n = PluginsNote.of(plugins, pluginsOn = true, pt = false)!!
        assertTrue(n, n.contains("- Designer: OFF. Draws a picture from a description, offline."))
        assertTrue(n, n.contains("- Press: on. Turns answers into a PDF."))
        assertTrue(n, n.contains("Menu › Plugins"))
    }

    @Test fun `an off plugin's line tells the model to say it must be turned on first, not that BOAR can do it now`() {
        // Desktop runner, Qwen3 1.7B, 1 Dec: with "Designer (off)" it answered "Yes, I can draw" (0 of 3 said to turn it on).
        val n = PluginsNote.of(plugins, pluginsOn = true, pt = false)!!
        val designer = n.lines().single { it.startsWith("- Designer") }
        assertTrue(designer, designer.contains("turned on first") && designer.contains("Menu › Plugins"))
        assertTrue(n, n.lines().single { it.startsWith("- Press") }.let { !it.contains("turned on first") })
        assertTrue(n, n.contains("don't say you can do it now"))
        val pt = PluginsNote.of(plugins, pluginsOn = true, pt = true)!!
        assertTrue(pt, pt.lines().single { it.startsWith("- Designer") }.contains("precisa ser ligado antes"))
    }

    @Test fun `with plugins switched off in Settings every plugin is off and the note says where the switch is`() {
        val n = PluginsNote.of(plugins, pluginsOn = false, pt = false)!!
        assertTrue(n, n.contains("- Press: OFF."))
        assertTrue(n, n.contains("Settings › Plugins"))
    }

    @Test fun `in Portuguese, and nothing without plugins`() {
        val n = PluginsNote.of(plugins, pluginsOn = true, pt = true)!!
        assertTrue(n, n.contains("- Designer: DESLIGADO.") && n.contains("- Press: ligado.") && n.contains("Menu › Plugins"))
        assertNull(PluginsNote.of(emptyList(), pluginsOn = true, pt = false))
    }

    @Test fun `the plain list is kept short and in the order given`() {
        val n = PluginsNote.of(plugins, pluginsOn = true, pt = false)!!
        assertEquals(listOf("Designer", "Press"), Regex("""(?m)^- (\w+):""").findAll(n).map { it.groupValues[1] }.toList())
    }
}
