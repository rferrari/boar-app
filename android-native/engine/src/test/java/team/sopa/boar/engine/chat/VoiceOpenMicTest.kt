package team.sopa.boar.engine.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat's open mic (adam, Dec 3): "the mic closes and the input is not sent". Now the mic stays on, each pause sends
 * what was said (to the queue while BOAR answers), and fewer than three words wait for the next pause.
 */
class VoiceOpenMicTest {
    @Test fun `three words or more go at a pause, fewer wait`() {
        assertTrue(VoiceStop.readyToSend("what is photosynthesis"))
        assertTrue(VoiceStop.readyToSend("  qual a capital do Brasil  "))
        assertFalse(VoiceStop.readyToSend("ok"))
        assertFalse(VoiceStop.readyToSend("hum, so"))
        assertFalse(VoiceStop.readyToSend(""))
        // Punctuation alone isn't a word.
        assertFalse(VoiceStop.readyToSend("so - ok ..."))
    }

    @Test fun `erase and stop said alone are commands, in English and Portuguese`() {
        assertTrue(VoiceStop.command("erase") == VoiceStop.Command.ERASE)
        assertTrue(VoiceStop.command(" Erase. ") == VoiceStop.Command.ERASE)
        assertTrue(VoiceStop.command("apagar") == VoiceStop.Command.ERASE)
        assertTrue(VoiceStop.command("Stop") == VoiceStop.Command.STOP)
        assertTrue(VoiceStop.command("parar!") == VoiceStop.Command.STOP)
        // Inside a question they're words.
        assertTrue(VoiceStop.command("stop the war") == null)
        assertTrue(VoiceStop.command("how to erase a disk") == null)
        assertTrue(VoiceStop.command("") == null)
        // A number after it makes it text (CodeRabbit).
        assertTrue(VoiceStop.command("erase 123") == null)
    }

    @Test fun `the mic obeys the commands before anything is sent`() {
        val mic = bar.substringAfter("private fun MicButton(").substringBefore("\n}\n")
        assertTrue(mic.contains("VoiceStop.command(said)"))
        assertTrue(mic.contains("VoiceStop.Command.ERASE -> { handler.removeCallbacks(sendLater); pending[0] = false; before.value = \"\"; show(\"\")"))
        assertTrue(mic.contains("VoiceStop.Command.STOP -> { handler.removeCallbacks(sendLater); pending[0] = false; show(before.value); listening = false; voice.stop()"))
    }

    @Test fun `a minute without a word closes the open mic`() {
        assertFalse(VoiceStop.idleOff(lastHeardMs = 0L, nowMs = 59_999L))
        assertTrue(VoiceStop.idleOff(lastHeardMs = 0L, nowMs = 60_000L))
        val mic = bar.substringAfter("private fun MicButton(").substringBefore("\n}\n")
        assertTrue(mic.contains("val idle = team.sopa.boar.engine.chat.VoiceStop.idleOff(lastHeard[0], System.currentTimeMillis())"))
        assertTrue(mic.contains("!idle && team.sopa.boar.engine.chat.VoiceStop.keepListening(error)"))
    }

    @Test fun `a question sent with the button isn't sent again, a cancelled send comes back after silence`() {
        val mic = bar.substringAfter("private fun MicButton(").substringBefore("\n}\n")
        assertTrue(mic.contains("if (textNow.value.trim() != all.trim()) { before.value = textNow.value.trimEnd(); return@Runnable }"))
        // A session that ends with no final words (silence, or an empty result after a partial) restores the field and
        // restarts only a recognized question's timer; a result's own timer is left alone (CodeRabbit, PR #155).
        val end = mic.substringAfter("if (!gotResult[0]) {").substringBefore("}")
        assertTrue(end.contains("show(before.value)") && end.contains("if (pending[0]) schedule()"))
        assertTrue(mic.contains("fun schedule() { handler.removeCallbacks(sendLater); handler.postDelayed(sendLater, team.sopa.boar.engine.chat.VoiceStop.SEND_HOLD_MS); pending[0] = true }"))
    }

    @Test fun `a draft typed before the mic opened is never sent on its own, edits while listening are kept`() {
        val mic = bar.substringAfter("private fun MicButton(").substringBefore("\n}\n")
        val listen = mic.substringAfter("fun listen() {").substringBefore("session()")
        assertTrue(listen.contains("pending[0] = false"))
        // Only schedule() marks a question as waiting: its definition, a recognized result, and the restart of one already
        // waiting (if (pending[0]) schedule()).
        assertTrue(mic.split("schedule()").size - 1 == 3)
        assertTrue(mic.contains("if (send != null && team.sopa.boar.engine.chat.VoiceStop.readyToSend(all)) schedule()"))
        // An empty final result is no result.
        assertTrue(mic.contains("if (said.isBlank()) return@start"))
        // Typing reaches the mic from the field: it replaces what waits, cancels its send, and recognition starts over.
        assertTrue(bar.contains("BasicTextField(text, { onText(it); micEdit[0]?.invoke(it) }"))
        // Send with the button empties the field the same way, so a question already sent never joins the next words.
        assertTrue(bar.contains("onSend(); micEdit[0]?.invoke(\"\"); resting = true"))
        val typed = mic.substringAfter("edits[0] = { typed ->").substringBefore("fun listen()")
        assertTrue(typed.contains("pending[0] = false") && typed.contains("before.value = typed.trimEnd()") && typed.contains("voice.stop()"))
        assertTrue(typed.contains("handler.postDelayed(restart, team.sopa.boar.engine.chat.VoiceStop.RESTART_AFTER_TYPING_MS)"))
        // The pause's restart is the same callback, so typing cancels it instead of racing it (CodeRabbit, PR #155).
        assertTrue(mic.contains("restartRef[0]?.let { handler.removeCallbacks(it); handler.postDelayed(it, team.sopa.boar.engine.chat.VoiceStop.RELISTEN_DELAY_MS) }"))
        assertTrue(!mic.contains("handler.postDelayed({ if (listening && !disposed[0]) session() }"))
    }

    @Test fun `the send waits a while after a pause`() {
        assertTrue(VoiceStop.SEND_HOLD_MS >= 2000L)
    }

    @Test fun `silence keeps the mic on, real errors close it`() {
        assertTrue(VoiceStop.keepListening(null))
        assertTrue(VoiceStop.keepListening(VoiceStop.SPEECH_TIMEOUT))
        assertTrue(VoiceStop.keepListening(VoiceStop.NO_MATCH))
        assertFalse(VoiceStop.keepListening(VoiceStop.CLIENT))
        assertFalse(VoiceStop.keepListening(VoiceStop.INSUFFICIENT_PERMISSIONS))
        assertFalse(VoiceStop.keepListening(VoiceStop.AUDIO))
    }

    private val bar = java.io.File("../app/src/main/java/team/sopa/boar/ui/chat/PromptBar.kt").readText()
    private val chat = java.io.File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()

    @Test fun `the chat's mic sends at each pause and listens again`() {
        val marker = "private fun MicButton("
        assertTrue(bar.contains(marker))
        val mic = bar.substringAfter(marker).substringBefore("\n}\n")
        assertTrue(mic.contains("VoiceStop.readyToSend("))
        assertTrue(mic.contains("val sendNow = androidx.compose.runtime.rememberUpdatedState(onVoiceSend)") && mic.contains("send(all)"))
        // The send waits after a pause, and speaking again cancels it (adam, Dec 3: "wait more").
        assertTrue(mic.contains("handler.postDelayed(sendLater, team.sopa.boar.engine.chat.VoiceStop.SEND_HOLD_MS)"))
        assertTrue(mic.contains("if (partial.isNotBlank()) { handler.removeCallbacks(sendLater); lastHeard[0] = System.currentTimeMillis() }"))
        assertTrue(mic.contains("VoiceStop.keepListening("))
        assertTrue(mic.contains("VoiceStop.RELISTEN_DELAY_MS"))
    }

    @Test fun `the chat's mic stays usable while BOAR answers, questions go to the queue`() {
        assertTrue(bar.contains("onVoiceSend: ((String) -> Unit)? = null"))
        assertTrue(bar.contains("enabled = (!answering || onVoiceSend != null) && enabled"))
        assertTrue(chat.contains("onVoiceSend = { q -> send(q) }"))
    }
}
