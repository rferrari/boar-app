package team.sopa.boar.engine.chat

/**
 * Why dictation stopped, from Android's SpeechRecognizer error codes (the same numbers, so the engine stays free of
 * Android). adam, Nov 28: the mic went off without a word; now each stop says why, and a missing speech pack for the app's
 * language falls back to the phone's own language once.
 */
object VoiceStop {
    const val AUDIO = 3
    const val CLIENT = 5
    const val SPEECH_TIMEOUT = 6
    const val NO_MATCH = 7
    const val RECOGNIZER_BUSY = 8
    const val INSUFFICIENT_PERMISSIONS = 9
    const val LANGUAGE_NOT_SUPPORTED = 12
    const val LANGUAGE_UNAVAILABLE = 13

    /** How long the fallback waits: retried at once, the speech service was still closing the first session (X6: error 11). */
    const val RETRY_DELAY_MS = 500L

    /**
     * The recognizer's language for the app's ("en", "pt"; null is System, the phone's own). When the phone already speaks
     * that language, its own variant (an en-GB phone has the en-GB pack, not en-US); otherwise en-US or pt-BR.
     */
    fun recognizerLanguage(appLanguage: String?, phoneTag: String): String? = when {
        appLanguage == null -> null
        phoneTag.substringBefore('-').equals(appLanguage, ignoreCase = true) -> phoneTag
        appLanguage == "pt" -> "pt-BR"
        appLanguage == "en" -> "en-US"
        else -> null
    }

    /** The app's language has no on-device speech pack: listen once more in the phone's own language. */
    fun retryInPhoneLanguage(error: Int, askedLanguage: Boolean): Boolean =
        askedLanguage && (error == LANGUAGE_NOT_SUPPORTED || error == LANGUAGE_UNAVAILABLE)

    /**
     * Which listening session is current: every start and stop moves it on, so the phone-language retry an older session
     * queued (after [RETRY_DELAY_MS]) sees it is stale and doesn't listen after a stop or over a newer start (CodeRabbit).
     * Used on the main thread.
     */
    class Sessions {
        var current = 0L
            private set

        fun next(): Long = ++current

        fun isCurrent(id: Long) = id == current
    }

    /** The line to show, or null: a normal end, or [CLIENT] (what a tap on stop gives). */
    fun noteKey(error: Int?): String? = when (error) {
        null, CLIENT -> null
        SPEECH_TIMEOUT, NO_MATCH -> "native.voice.stop.heardNothing"
        INSUFFICIENT_PERMISSIONS -> "native.voice.stop.permission"
        LANGUAGE_NOT_SUPPORTED, LANGUAGE_UNAVAILABLE -> "native.voice.stop.language"
        AUDIO -> "native.voice.stop.audio"
        RECOGNIZER_BUSY -> "native.voice.stop.busy"
        else -> "native.voice.stop.other"
    }
}
