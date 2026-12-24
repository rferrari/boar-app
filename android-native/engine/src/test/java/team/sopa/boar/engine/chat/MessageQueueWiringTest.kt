package team.sopa.boar.engine.chat

import org.junit.Assert.assertTrue
import org.junit.Test

/** The chat's side of PromptQueue (t9, Nov 10): read from the source, as the other app-wiring tests do. */
class MessageQueueWiringTest {
    private val vm = java.io.File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
    private val screen = java.io.File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()
    /** The input bar, shared with Designer since Nov 12 (adam): the chat calls it with the queue on (queues = true by default). */
    private val bar = java.io.File("../app/src/main/java/team/sopa/boar/ui/chat/PromptBar.kt").readText()

    @Test fun `a question sent while answering waits, at most five`() {
        // Behind the prune note too (BOAR-68).
        assertTrue(vm.contains("if (job?.isActive == true || (!fromQueue && (handoff || !queue.isEmpty() || prunedQuestion != null || loadHeld != null))) {\n            if (queue.add(q)) publishQueue() else showToast(\"native.chat.queueFull\")"))
        assertTrue(vm.contains("private val queue = team.sopa.boar.engine.chat.PromptQueue()"))
    }

    @Test fun `the next one starts however the answer ended, stopped or failed included`() {
        // invokeOnCompletion runs on done, Stop (cancel) and failure alike; Stop doesn't touch the queue.
        val done = vm.substringAfter("job?.invokeOnCompletion {").substringBefore("private val queue")
        assertTrue(done.contains("runNext(fresh = false)"))
        val next = vm.substringAfter("private fun runNext(").substringBefore("\n    }\n")
        assertTrue(next.contains("val next = queue.next()") && next.contains("send(next.text, null, fromQueue = true, serviceUp = !fresh)"))
        assertTrue(!vm.substringAfter("fun stop() {").substringBefore("\n    }").contains("queue"))
    }

    @Test fun `the notification stays up between queued answers and goes with the last`() {
        assertTrue(vm.contains("if (next == null) { if (!fresh) team.sopa.boar.app.AnswerService.stop(getApplication()); return }"))
        assertTrue(vm.contains("if (!serviceUp) team.sopa.boar.app.AnswerService.start(getApplication())"))
    }

    @Test fun `deleting the open chat, or the PIN's erase, drops its queue`() {
        assertTrue(vm.contains("if (_state.value.sessionId == id) { queue.clear(); publishQueue(); newChat() }"))
        assertTrue(vm.contains("queue.clear(); publishQueue()\n                // Forgot PIN erased every chat"))
    }

    @Test fun `a closed app says what it dropped`() {
        assertTrue(vm.contains("\"native.chat.queueDropped\""))
    }

    @Test fun `one button that stops or queues, resting after a send, the strip has remove and Clear queue`() {
        // One button: Stop while answering with nothing typed, Send (to the queue) while something is typed; after a send it
        // rests, dimmed, so a second tap can't stop the answer (adam, Nov 12).
        assertTrue(bar.contains("val stops = answering && (!canSend || !queues)") && bar.contains("queues: Boolean = true"))
        assertTrue(!screen.contains("queues = false") && screen.contains("PromptBar(text, onText, answering, onSend, onStop, voiceEnabled,"))
        assertTrue(!bar.contains("if (answering && canSend) Box("))
        assertTrue(bar.contains("clickable(enabled = (answering || canSend) && !resting) { if (stops) onStop() else { onSend(); micEdit[0]?.invoke(\"\"); resting = true } }"))
        assertTrue(bar.contains("private const val SEND_REST_MS = 500L"))
        assertTrue(screen.contains("if (state.queued.isNotEmpty()) QueueStrip(state.queued, onRemoveQueued, onClearQueue, onMergeQueue)"))
    }

    @Test fun `strings in English and Portuguese`() {
        for (d in listOf("values", "values-pt")) {
            val s = java.io.File("../app/src/main/res/$d/strings_native.xml").readText()
            for (k in listOf("queueFull", "queueDropped", "queueDroppedNote", "mergeQueue", "clearQueue", "queueNote")) assertTrue("$d $k", s.contains("name=\"native_chat_$k\""))
        }
    }

    @Test fun `Close BOAR, a model switch or delete, and leaving during a Labs engine answer clear the queue (Q-1)`() {
        assertTrue(vm.contains("private val stopper: () -> Unit = { stopAll() }"))
        assertTrue(vm.substringAfter("suspend fun closeAndFreeMemory(").substringBefore("onStage(\"saving\")").contains("stopAll()"))
        assertTrue(vm.substringAfter("fun stopAll() {").substringBefore("\n    }").contains("queue.clear()"))
        // stopAnswersAndWait and onBackground call the stoppers, so they clear it too.
        val services = java.io.File("../app/src/main/java/team/sopa/boar/app/BoarServices.kt").readText()
        assertTrue(services.substringAfter("fun stopAnswersAndWait(").substringBefore("\n    }").contains("stoppers.forEach"))
    }

    @Test fun `a question sent between an answer's end and the next start waits its turn (Q-2)`() {
        val done = vm.substringAfter("job?.invokeOnCompletion {").substringBefore("private val queue")
        assertTrue(done.indexOf("handoff = true") in 0 until done.indexOf("safeScope.launch(Dispatchers.Main)"))
        assertTrue(vm.contains("if (job?.isActive == true) { queue.pushFront(next); publishQueue(); return }"))
    }

    @Test fun `a queue behind the load note starts when the model loads, or goes with the note (Q-3)`() {
        assertTrue(vm.contains("else if (loaded) runNext(fresh = true)"))
        for (f in listOf("fun dismissLoadNote()", "fun openedCatalog()")) assertTrue(f, vm.substringAfter(f).substringBefore("\n    }").contains("dropQueueWithNote()"))
        assertTrue(vm.contains("if (loaded && held != null) send(held, null, fromQueue = true, serviceUp = false)"))
    }

    @Test fun `the queue is a card, each row a number badge and an x, Merge a word, clear the bin, no emoji`() {
        val strip = screen.substringAfter("private fun QueueStrip(").substringBefore("\n}\n")
        assertTrue(strip.contains("Text(\"\${i + 1}\""))
        assertTrue(strip.contains("onClickLabel = t(\"native.chat.mergeQueue\"), onClick = onMerge") && strip.contains("if (queued.size >= 2) Text(t(\"native.chat.mergeShort\")"))
        assertTrue(strip.contains("R.drawable.ic_close") && strip.contains("R.drawable.ic_delete"))
        for (glyph in listOf("⏳", "⇉", "✕")) assertTrue(glyph, !strip.contains(glyph))
        assertTrue(vm.contains("fun mergeQueue() { if (queue.merge { team.sopa.boar.engine.routing.LabTools.coHazard(it) != null }) publishQueue() }"))
    }

    @Test fun `a question typed while the model loads waits behind the one the load was for (BOAR-250)`() {
        // The waiting branch starts nothing while the load holds a question, nor does a queue start; the held one goes first.
        assertTrue(vm.contains("if (job?.isActive != true && !handoff && _state.value.loadNote == null && prunedQuestion == null && loadHeld == null) runNext(fresh = true)"))
        assertTrue(vm.substringAfter("private fun runNext(", "").substringBefore("val next = queue.next()").contains("if (loadHeld != null) return"))
        // The hold ends before the held question is sent, so it isn't queued behind itself.
        val load = vm.substringAfter("private fun userLoad(", "").substringBefore("\n    }\n")
        assertTrue(load.indexOf("loadHeld = null") in 0 until load.indexOf("send(held, null, fromQueue = true"))
    }

    @Test fun `a step or a redo tapped during the load does nothing, so its options never reach the held question (CodeRabbit)`() {
        for (f in listOf("fun keepGoing(", "fun askModel(", "fun redoWithLimit(")) {
            assertTrue(f, vm.contains(f))
            assertTrue(f, vm.substringAfter(f).substringBefore("val messages").contains("loadHeld != null"))
        }
    }
}
