package team.sopa.boar.engine.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Nov 28, X6: "im trying to use speak, but cant, button goes on and after while off and dont record my voice (voice
 * input is on)". The recognizer's error was dropped, so the mic just went off. Now the reason shows, and a missing speech
 * pack for the app's language falls back to the phone's own language once.
 */
class VoiceStopTest {
    @Test fun `a missing language pack retries once in the phone's language`() {
        assertTrue(VoiceStop.retryInPhoneLanguage(VoiceStop.LANGUAGE_NOT_SUPPORTED, askedLanguage = true))
        assertTrue(VoiceStop.retryInPhoneLanguage(VoiceStop.LANGUAGE_UNAVAILABLE, askedLanguage = true))
        // Already in the phone's language, or another error: no retry.
        assertFalse(VoiceStop.retryInPhoneLanguage(VoiceStop.LANGUAGE_UNAVAILABLE, askedLanguage = false))
        assertFalse(VoiceStop.retryInPhoneLanguage(VoiceStop.SPEECH_TIMEOUT, askedLanguage = true))
    }

    // X6 log, Nov 28: the app asked en-US, the phone (en-GB) had no en-US pack (13); the retry 4 ms later got 11.
    @Test fun `English on an English phone listens in the phone's English`() {
        assertEquals("en-GB", VoiceStop.recognizerLanguage("en", "en-GB"))
        assertEquals("pt-PT", VoiceStop.recognizerLanguage("pt", "pt-PT"))
        assertEquals("en-US", VoiceStop.recognizerLanguage("en", "pt-BR"))
        assertEquals("pt-BR", VoiceStop.recognizerLanguage("pt", "en-GB"))
        assertNull(VoiceStop.recognizerLanguage(null, "en-GB"))
    }

    @Test fun `the retry waits for the first session to close`() {
        assertTrue(VoiceStop.RETRY_DELAY_MS >= 300)
        val voice = File("../app/src/main/java/team/sopa/boar/voice/VoiceInput.kt").readText()
        assertTrue(voice.contains("listen(null, onPartial, onResult, onEnd) }, team.sopa.boar.engine.chat.VoiceStop.RETRY_DELAY_MS)"))
        assertTrue(voice.contains("VoiceStop.recognizerLanguage("))
    }

    @Test fun `each stop says why, a normal end or a tap on stop says nothing`() {
        assertNull(VoiceStop.noteKey(null))
        assertNull(VoiceStop.noteKey(VoiceStop.CLIENT))
        assertEquals("native.voice.stop.heardNothing", VoiceStop.noteKey(VoiceStop.SPEECH_TIMEOUT))
        assertEquals("native.voice.stop.heardNothing", VoiceStop.noteKey(VoiceStop.NO_MATCH))
        assertEquals("native.voice.stop.permission", VoiceStop.noteKey(VoiceStop.INSUFFICIENT_PERMISSIONS))
        assertEquals("native.voice.stop.language", VoiceStop.noteKey(VoiceStop.LANGUAGE_UNAVAILABLE))
        assertEquals("native.voice.stop.audio", VoiceStop.noteKey(VoiceStop.AUDIO))
        assertEquals("native.voice.stop.busy", VoiceStop.noteKey(VoiceStop.RECOGNIZER_BUSY))
        assertEquals("native.voice.stop.other", VoiceStop.noteKey(4))
    }

    @Test fun `the mic shows the reason and the recognizer logs it`() {
        val bar = File("../app/src/main/java/team/sopa/boar/ui/chat/PromptBar.kt").readText()
        assertTrue(bar.contains("VoiceStop.noteKey(error)?.let { key -> team.sopa.boar.ui.Toasts.show(team.sopa.boar.ui.I18n.t(ctx, key, \"code\" to (error ?: 0))) }"))
        val voice = File("../app/src/main/java/team/sopa/boar/voice/VoiceInput.kt").readText()
        assertTrue(voice.contains("VoiceStop.retryInPhoneLanguage(error, language != null)"))
        assertTrue(voice.contains("android.util.Log.w(\"BOAR_VOICE\""))
        for (d in listOf("values", "values-pt")) {
            val s = File("../app/src/main/res/$d/strings_native.xml").readText()
            for (k in listOf("heardNothing", "permission", "language", "audio", "busy", "other")) assertTrue("$d $k", s.contains("name=\"native_voice_stop_$k\""))
        }
    }

    // CodeRabbit: the phone-language retry was posted 500 ms later and finish(r) had cleared the recognizer, so stop()
    // couldn't cancel it: listening came back after stop() (or the chat closed) or ran over a newer start().
    @Test fun `a retry queued before a stop or a new start doesn't listen`() {
        val sessions = VoiceStop.Sessions()
        sessions.next() // start
        val queued = sessions.current
        assertTrue(sessions.isCurrent(queued))
        sessions.next() // stop, or a new start (which stops first)
        assertFalse(sessions.isCurrent(queued))
        val voice = File("../app/src/main/java/team/sopa/boar/voice/VoiceInput.kt").readText()
        assertTrue(voice.contains("main.postDelayed({ if (sessions.isCurrent(session)) listen(null, onPartial, onResult, onEnd) }"))
        val marker = "fun stop() {"
        assertTrue(voice.contains(marker))
        assertTrue(voice.substringAfter(marker).substringBefore("}").contains("sessions.next()"))
        val start = voice.substringAfter("fun start(").substringBefore("\n    }\n")
        assertTrue(start.contains("stop()"))
    }
}
