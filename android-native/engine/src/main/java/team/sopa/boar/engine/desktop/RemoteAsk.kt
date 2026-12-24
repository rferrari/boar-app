package team.sopa.boar.engine.desktop

import java.io.IOException

/**
 * One question to the paired computers: the first that is there answers it whole. Anything else (none reachable, a
 * refusal, an answer that breaks off or has no words) is [Outcome.Phone], and the phone answers with no step for the
 * user. [stopped]: the user pressed Stop, read at every step; [cancel] also ends the connection in progress.
 */
class RemoteAsk(private val stopped: () -> Boolean = { false }) {
    data class Computer(val pin: String, val urls: List<String>, val token: String)

    /** Why a computer that is there didn't answer, worth a line under the phone's answer. */
    enum class Why(val key: String) { UNPAIRED("unpaired"), NOT_READY("notReady"), FAILED("failed") }

    sealed interface Outcome {
        data class Answered(val answer: DesktopClient.Answer, val model: String, val pin: String, val url: String) : Outcome
        /** What was streamed so far is the answer. [model]: null when no computer had been reached. */
        data class Stopped(val model: String?) : Outcome
        /** The phone answers; pieces already streamed are thrown away. [why]: null for a plain miss. */
        data class Phone(val why: Why?) : Outcome
    }

    @Volatile private var cancelled = false
    @Volatile private var client: DesktopClient? = null

    fun cancel() { cancelled = true; client?.cancel() }

    private fun over() = cancelled || stopped()

    /** Blocking (network). [onReached]: the model that will answer, before its first word. */
    fun ask(computers: List<Computer>, turns: List<DesktopClient.Turn>, onReached: (String) -> Unit, onPiece: (String) -> Unit): Outcome {
        var why: Why? = null
        for (computer in computers) {
            if (over()) return Outcome.Stopped(null)
            val c = DesktopClient(computer.pin).also { client = it }
            var streamed = false
            var model: String? = null
            try {
                val at = c.reach(computer.urls, computer.token, ::over)
                if (over()) return Outcome.Stopped(null)
                if (at == null) continue
                model = at.model
                onReached(at.model)
                val a = c.chat(at.url, computer.token, turns) { streamed = true; onPiece(it) }
                if (a.text.isNotBlank()) return Outcome.Answered(a, a.model ?: at.model, computer.pin, at.url)
                why = why ?: Why.FAILED
            } catch (e: IOException) {
                if (over()) return Outcome.Stopped(model)
                why = why ?: whyOf(e)
            } finally {
                client = null
            }
            // Part of an answer is on screen: the phone starts over, not a second computer after it.
            if (streamed) break
        }
        return if (over()) Outcome.Stopped(null) else Outcome.Phone(why)
    }

    companion object {
        fun whyOf(e: IOException): Why {
            val said = e as? DesktopClient.DesktopException
            return when {
                said?.unpaired == true -> Why.UNPAIRED
                said?.code == "not_ready" -> Why.NOT_READY
                else -> Why.FAILED
            }
        }
    }
}
