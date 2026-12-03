package team.sopa.boar.engine.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The menu's top row (adam, Dec 3): "BOAR - Settings | New chat", icons only. The tagline under BOAR and the
 * "+ New chat" row above the chat list are gone, so the list starts right under the top row. Read from the source.
 */
class DrawerHeaderTest {
    private val drawer = java.io.File("../app/src/main/java/team/sopa/boar/ui/drawer/BoarDrawer.kt").readText()
    private val top = run {
        val marker = "val aboutLabel = t(\"chatScreen.drawerItems.about\")"
        assertTrue("marker present", drawer.contains(marker))
        drawer.substringAfter(marker).substringBefore("Text(t(\"drawer.recentSessions\")")
    }

    @Test fun `BOAR alone, no tagline`() {
        assertTrue(top.contains("Text(\"BOAR\""))
        assertFalse(drawer.contains("drawer.subtitle"))
    }

    @Test fun `Settings and New chat are icons side by side, New chat after Settings`() {
        val settings = top.indexOf("onClick = onSettings")
        val newChat = top.indexOf("onClick = onNewChat")
        assertTrue("settings $settings, new chat $newChat", settings in 0 until newChat)
        assertTrue(top.contains("R.drawable.ic_add"))
    }

    @Test fun `no New chat row with its label above the chat list`() {
        assertFalse(drawer.contains("Text(t(\"drawer.newChat\")"))
    }
}
