package team.sopa.boar.engine.labs

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * The plugin models' downloads and removals (the app's PluginModels keeps the rows around them): one model's operations
 * run one after the other, a second Download while one runs does nothing, and every download ends in exactly one of
 * finished, failed or cancelled, even when it is cancelled before it starts.
 */
class PluginModelJobs(private val scope: CoroutineScope) {
    private val jobs = ConcurrentHashMap<String, Job>()

    /**
     * Each model's last operation, a download or a removal: the next one waits for it to end (even when it is cancelled
     * meanwhile), so one never deletes the other's file or ends the other's row.
     */
    private val tails = ConcurrentHashMap<String, Job>()

    fun downloading(id: String) = jobs[id]?.isActive == true

    /** Returns when [id]'s download or removal, and any queued behind it, has ended. */
    suspend fun awaitIdle(id: String) {
        while (true) {
            val j = tails[id]
            if (j == null || j.isCompleted) return
            j.join()
        }
    }

    /**
     * Starts [work] (the store's download, which ends the row as finished) unless [id] is downloading already: false then.
     * [onStart] marks the row downloading, at once and again when the previous operation has ended; [onFailed] gets the
     * store's exception; [onCancelled] deletes the partial file and clears the row.
     */
    fun download(
        id: String,
        onStart: () -> Unit,
        onFailed: (Exception) -> Unit,
        onCancelled: () -> Unit,
        work: suspend () -> Unit,
    ): Boolean = synchronized(jobs) {
        if (downloading(id)) return false
        val previous = tails[id]
        onStart()
        // Dispatched to the scope's threads, never run on the caller's: the tap comes from the main thread, where Android
        // refuses the network (NetworkOnMainThreadException, read as "The download stopped"; X6, Dec 2). An undispatched
        // start ran the whole store there, because the store's withContext(Dispatchers.IO) is the scope's own dispatcher and
        // doesn't switch. ATOMIC: the body starts even when cancelled first, so its catch always ends the row.
        scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                withContext(NonCancellable) { previous?.join() }
                onStart()
                coroutineContext.ensureActive()
                work()
            } catch (e: CancellationException) {
                onCancelled()
                throw e
            } catch (e: Exception) {
                onFailed(e)
            } finally {
                // Under the lock: after the launch below has registered this job, so a stale entry is never left.
                coroutineContext[Job]?.let { synchronized(jobs) { jobs.remove(id, it); tails.remove(id, it) } }
            }
        }.also { jobs[id] = it; tails[id] = it }
        true
    }

    /** Stops [id]'s download; its own catch deletes what it wrote. */
    fun cancel(id: String) { jobs[id]?.cancel() }

    /** Stops [id]'s download and runs [work] (the deletion) after the model's last operation has ended. */
    fun remove(id: String, work: suspend () -> Unit) {
        synchronized(jobs) {
            val previous = tails[id]
            jobs[id]?.cancel()
            scope.launch {
                try {
                    withContext(NonCancellable) { previous?.join() }
                    work()
                } finally {
                    coroutineContext[Job]?.let { synchronized(jobs) { tails.remove(id, it) } }
                }
            }.also { tails[id] = it }
        }
    }
}
