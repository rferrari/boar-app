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

    /**
     * The chat's open mic (adam, Dec 3): the mic stays on, and each pause sends what was said, or queues it while BOAR
     * answers. Fewer than [MIN_WORDS] words ("ok", "hum, so") don't go: they wait for the next pause and join it.
     */
    const val MIN_WORDS = 3

    /**
     * How long the open mic waits after the recognizer's own pause (about a second of silence) before it sends (adam,
     * Dec 3, F3: "wait more"). Speaking again within it cancels the send, and the new words join the question.
     */
    const val SEND_HOLD_MS = 2500L

    /** Typing while the open mic listens pauses it; it listens again this long after the last key. */
    const val RESTART_AFTER_TYPING_MS = 1_000L

    /** Gap before listening again after a pause: the speech service is still closing the session before (X6: error 11). */
    const val RELISTEN_DELAY_MS = 300L

    /** [said] is long enough to send at a pause. */
    fun readyToSend(said: String): Boolean = said.trim().split(Regex("""\s+""")).count { w -> w.any { it.isLetterOrDigit() } } >= MIN_WORDS

    /** A word said alone at a pause in the open mic (adam, Dec 3): not a question. */
    enum class Command { ERASE, STOP }

    private val COMMANDS = mapOf(
        "erase" to Command.ERASE, "apagar" to Command.ERASE, "apaga" to Command.ERASE, "apague" to Command.ERASE,
        "stop" to Command.STOP, "parar" to Command.STOP, "para" to Command.STOP, "pare" to Command.STOP,
    )

    /** [said] is only a command word, English or Portuguese ("Erase.", "parar"); null for anything else. */
    fun command(said: String): Command? = COMMANDS[said.trim().trim { !it.isLetterOrDigit() }.lowercase()]

    /** The open mic turns off after this long without a word (adam, Dec 3: "after 1 min no audio, turn off mic"). */
    const val IDLE_OFF_MS = 60_000L

    /** Nothing heard since [lastHeardMs]: time to close the open mic. */
    fun idleOff(lastHeardMs: Long, nowMs: Long): Boolean = nowMs - lastHeardMs >= IDLE_OFF_MS

    /** In the open mic, silence isn't an end: the mic listens again instead of closing. */
    fun keepListening(error: Int?): Boolean = error == null || error == SPEECH_TIMEOUT || error == NO_MATCH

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
