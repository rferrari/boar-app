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
}
