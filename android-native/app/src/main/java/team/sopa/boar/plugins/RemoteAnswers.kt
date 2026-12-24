package team.sopa.boar.plugins

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import team.sopa.boar.engine.desktop.DesktopClient
import team.sopa.boar.engine.desktop.RemoteAsk

/**
 * The remote slot: a plugin hands the whole question to a computer the user paired and streams its answer, or says the
 * phone answers (docs/PLUGINS.md, "How a question flows"). Which questions may go is RemoteRoute's. Empty with no plugin.
 */
interface RemoteAnswerer {
    /** A computer is paired: the chat then says under each answer who wrote it. Cheap, read for every answer. */
    val paired: Boolean

    /** Blocking (network). [stopped]: the user pressed Stop; [onReached]: the computer's model, before its first word. */
    fun answer(turns: List<DesktopClient.Turn>, stopped: () -> Boolean, onReached: (String) -> Unit, onPiece: (String) -> Unit): RemoteAsk.Outcome

    /** Blocking (network). The model of the paired computer that is there now, or null: none is, or it can't answer. */
    fun reachable(stopped: () -> Boolean): String?

    /** Ends the answer in progress. Not on the main thread: it closes a connection. */
    fun cancel()
}

object RemoteAnswers {
    /** Set by Labs at start: the plugin that is switched on and fills the slot, or null. */
    @Volatile var answerer: () -> RemoteAnswerer? = { null }

    /** The answerer when a computer is paired; null leaves the chat exactly as without the plugin. */
    fun current(): RemoteAnswerer? = runCatching { answerer()?.takeIf { it.paired } }.getOrNull()

    /** The model of the paired computer that is there, for the chat's header; null: the phone answers. */
    val here = MutableStateFlow<String?>(null)

    private const val LOOK_MS = 15_000L

    /** Keeps [here] true while the chat is on screen; looks at nothing unless a computer is paired. */
    suspend fun watch(): Nothing {
        while (true) {
            val a = current()
            here.value = if (a == null) null else withContext(Dispatchers.IO) { val job = coroutineContext; runCatching { a.reachable { !job.isActive } }.getOrNull() }
            delay(LOOK_MS)
        }
    }

    fun cancel() { val a = current() ?: return; kotlin.concurrent.thread(isDaemon = true, name = "remote-stop") { runCatching { a.cancel() } } }
}
