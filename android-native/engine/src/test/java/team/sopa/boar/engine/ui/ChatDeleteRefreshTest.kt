package team.sopa.boar.engine.ui

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A chat deleted from the open menu came back after the Undo window (F3, adam, Dec 22): the menu kept the list it read
 * when it opened, and only the chat still waiting for its delete was hidden. Read from the source.
 */
class ChatDeleteRefreshTest {
    private val vm = java.io.File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
    private val main = java.io.File("../app/src/main/java/team/sopa/boar/MainActivity.kt").readText()

    @Test fun `the view model counts each chat really deleted, after the database delete succeeds`() {
        assertTrue(vm.contains("val chatsChanged: Int = 0"))
        val marker = "fun deleteSession(id: String)"
        assertTrue(vm.contains(marker))
        val body = vm.substringAfter(marker).substringBefore("\n    }\n")
        assertTrue(body.contains("services.chats.deleteSession(id)"))
        // In the success block itself, not anywhere after the delete (CodeRabbit, PR 209).
        val success = body.substringAfter(".onSuccess").substringBefore(".onFailure")
        assertTrue(body.contains(".onSuccess") && success.contains("chatsChanged = it.chatsChanged + 1"))
        assertTrue(!body.substringAfter(".onFailure").contains("chatsChanged"))
    }

    @Test fun `the open menu reads the chats again when one is really deleted`() {
        val marker = "var sessions by remember"
        assertTrue(main.contains(marker))
        val effect = main.substringAfter(marker).substringAfter("LaunchedEffect(").substringBefore(")")
        assertTrue(effect.contains("drawer.isOpen") && effect.contains("state.chatsChanged"))
    }

    @Test fun `a chat whose Undo ran out stays hidden until the menu reads the list again`() {
        // It flickered back for a moment after the 5 seconds (F3, adam, Dec 22): pendingDelete cleared before the delete ran.
        assertTrue(vm.contains("val deletedChats: Set<String> = emptySet()"))
        val finish = vm.substringAfter("private fun finishPendingDelete()").substringBefore("\n    }\n")
        assertTrue(finish.contains("deletedChats = it.deletedChats + id"))
        val delete = vm.substringAfter("fun deleteSession(id: String)").substringBefore("\n    }\n")
        // A failed delete shows the chat again: the restore is in the failure block, not only in the guard (CodeRabbit, PR 209).
        assertTrue(delete.substringAfter(".onFailure").contains("deletedChats = it.deletedChats - id"))
        // A chat that is answering when its Undo runs out isn't deleted: it must not stay hidden (CodeRabbit).
        val guard = delete.lines().first { it.contains("job?.isActive == true") }
        assertTrue(guard.contains("deletedChats - id"))
        assertTrue(main.contains("deleted = state.deletedChats"))
        val drawerSrc = java.io.File("../app/src/main/java/team/sopa/boar/ui/drawer/BoarDrawer.kt").readText()
        assertTrue(drawerSrc.contains("it.id !in deleted"))
    }
}
