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

    /** The app's language has no on-device speech pack: listen once more in the phone's own language. */
    fun retryInPhoneLanguage(error: Int, askedLanguage: Boolean): Boolean =
        askedLanguage && (error == LANGUAGE_NOT_SUPPORTED || error == LANGUAGE_UNAVAILABLE)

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
