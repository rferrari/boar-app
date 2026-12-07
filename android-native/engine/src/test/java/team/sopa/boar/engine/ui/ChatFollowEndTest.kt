package team.sopa.boar.engine.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * adam, Nov 28: "after hitting send the auto scroll to end on chat page do not work very well, maybe due the instant
 * cards". The chat followed only when the message count or the text length changed. What grows after the text (a
 * plugin's card, the receipt row, the Keep going step, a picture) or a change of the screen's height (the keyboard)
 * left the end below the screen. Now it follows whenever the list can scroll further while following.
 */
class ChatFollowEndTest {
    private val chat = java.io.File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()

    @Test fun `the chat follows any growth below the end, not only the text`() {
        // Following, room below and no scroll running, all read in the flow: room that appears during a scroll is caught
        // when the scroll ends (Dec 3, F3).
        val marker = "snapshotFlow { follow && list.canScrollForward && !list.isScrollInProgress }"
        assertTrue("ChatScreen follows canScrollForward", chat.contains(marker))
        val block = chat.substringAfter(marker).take(400)
        // The effect outlives the composition it started in: the count is read fresh, not the first state's.
        assertTrue(chat.contains("val count by androidx.compose.runtime.rememberUpdatedState(state.messages.size)"))
        assertTrue(block.contains("list.scrollToItem(count - 1, Int.MAX_VALUE / 2)"))
    }

    @Test fun `a drag up still stops following`() {
        assertTrue(chat.contains("snapshotFlow { list.isScrollInProgress }.collect { moving -> if (!moving) follow = !list.canScrollForward }"))
    }
}
