package team.sopa.boar.voice

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Dictation with Android's on-device speech recognizer only (Android 12+; modules/voice-input's "on-device" mode):
 * the audio stays on the phone. Phones without one (no recognition service, as on GrapheneOS) get no mic button; the
 * system recognizer, which may send audio to a server, isn't used.
 */
class VoiceInput(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    /** Moved on by every stop (start stops first): a queued retry from an older session doesn't run. */
    private val sessions = team.sopa.boar.engine.chat.VoiceStop.Sessions()

    val available: Boolean get() = Companion.available(context)

    fun start(onPartial: (String) -> Unit, onResult: (String) -> Unit, onEnd: (error: Int?) -> Unit) {
        stop()
        if (!available) { onEnd(SpeechRecognizer.ERROR_CLIENT); return }
        listen(languageTag(team.sopa.boar.app.BoarServices.get(context).settings.languageId), onPartial, onResult, onEnd)
    }

    /** One listening session in [language] (null: the phone's own). */
    private fun listen(language: String?, onPartial: (String) -> Unit, onResult: (String) -> Unit, onEnd: (error: Int?) -> Unit) {
        val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            // Stopped first, and destroyed after this callback returns, so a session onEnd starts isn't the one stopped.
            override fun onError(error: Int) {
                // In the log, so a mic that goes off can be read over adb (adam, Nov 28, X6).
                android.util.Log.w("BOAR_VOICE", "recognizer error $error (language ${language ?: "phone's"})")
                finish(r)
                // No on-device pack for the app's language: once more in the phone's own.
                // The retry runs only if no stop or start came in between: finish(r) already cleared the recognizer, so
                // stop() has nothing to cancel, and the session id is what keeps it from listening (CodeRabbit).
                if (team.sopa.boar.engine.chat.VoiceStop.retryInPhoneLanguage(error, language != null)) {
                    val session = sessions.current
                    main.postDelayed({ if (sessions.isCurrent(session)) listen(null, onPartial, onResult, onEnd) }, team.sopa.boar.engine.chat.VoiceStop.RETRY_DELAY_MS)
                }
                else onEnd(error)
            }
            override fun onResults(results: Bundle?) {
                results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let {
                    team.sopa.boar.app.BoarServices.get(context).vault.record { f -> f.copy(voice = true) }
                    onResult(it)
                }
                finish(r); onEnd(null)
            }
            override fun onPartialResults(partial: Bundle?) {
                partial?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        recognizer = r
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            // The app's language when the user picked one (rc3, adam: "voice follows the app language"); System leaves the
            // phone's own. A recognizer without that language falls back to its default.
            language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        })
    }

    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private fun finish(r: SpeechRecognizer) {
        if (recognizer === r) recognizer = null
        main.post { runCatching { r.destroy() } }
    }

    fun stop() {
        sessions.next()
        recognizer?.runCatching { cancel(); destroy() }
        recognizer = null
    }

    companion object {
        /** The recognizer's language for the app's: the phone's own variant when it speaks it, else pt-BR / en-US; null (System) leaves the phone's. */
        fun languageTag(languageId: String?): String? =
            team.sopa.boar.engine.chat.VoiceStop.recognizerLanguage(languageId, java.util.Locale.getDefault().toLanguageTag())

        fun available(context: Context): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    }
}
