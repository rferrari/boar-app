package team.sopa.boar.engine.labs

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.UserErrors
import team.sopa.boar.engine.models.AssetStore
import team.sopa.boar.engine.models.StorageBudget
import java.io.IOException
import java.net.UnknownHostException
import java.util.Collections

/**
 * The owner's sequence on the X6 (Dec 2): the drawing model removed in the Model Catalog, Designer opened, Not now, then
 * Download: "The download stopped. Retry." at once, and Retry changed nothing. The download ran on the thread that tapped
 * (the main thread): Android refuses the network there (NetworkOnMainThreadException, not an IOException), so the store
 * never got to try and the user read the generic line. Here the scope is the app's (SupervisorJob + Dispatchers.IO) and
 * the fake store refuses the network on the tapping thread, as Android does.
 */
class PluginModelJobsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = PluginModelJobs(scope)
    private val id = "lab-sdxs-512-q8"

    @After fun tearDown() = scope.cancel()

    /** Android's NetworkOnMainThreadException is a RuntimeException: UserErrors reads it as the generic line. */
    private class NetworkOnMainThread : RuntimeException("network on the main thread")

    /** A row as PluginModels keeps it: downloading, or the failure's text key. */
    private class Rows {
        val events: MutableList<String> = Collections.synchronizedList(mutableListOf())
        @Volatile var error: String? = null
        @Volatile var downloading = false
    }

    /** Download as Designer's button does: from [caller]'s thread, with a store that is offline (Wi-Fi on, host unknown). */
    private fun tapDownload(rows: Rows, attempts: MutableList<Thread>, caller: Thread = Thread.currentThread()) =
        jobs.download(
            id,
            onStart = { rows.downloading = true; rows.error = null },
            onFailed = { e -> rows.downloading = false; rows.error = UserErrors.downloadKey(e); rows.events += "failed ${e.javaClass.simpleName}" },
            onCancelled = { rows.downloading = false; rows.events += "cancelled" },
        ) {
            attempts += Thread.currentThread()
            if (Thread.currentThread() === caller) throw NetworkOnMainThread()
            throw UnknownHostException("Unable to resolve host")
        }

    @Test fun `removed in the catalog, then Download and Retry in Designer - each tap tries the store off the tapping thread`() = runBlocking {
        val rows = Rows()
        val removed = CompletableDeferred<Unit>()
        // The Model Catalog's Remove: its deletion ends before Designer is even opened.
        jobs.remove(id) { removed.complete(Unit) }
        withTimeout(5_000) { removed.await(); jobs.awaitIdle(id) }

        // Not now, then Download in the frame.
        val attempts = Collections.synchronizedList(mutableListOf<Thread>())
        assertTrue(tapDownload(rows, attempts))
        withTimeout(5_000) { jobs.awaitIdle(id) }
        assertEquals(1, attempts.size)
        assertNotEquals("the store ran on the thread that tapped Download", Thread.currentThread(), attempts[0])
        // The store's own reason (no connection), the catalog's text, not "The download stopped".
        assertEquals("native.download.errorNetwork", rows.error)
        assertTrue(!rows.downloading)

        // Retry: a new attempt, which reaches the store again.
        assertTrue("Retry after a failure starts a download", tapDownload(rows, attempts))
        withTimeout(5_000) { jobs.awaitIdle(id) }
        assertEquals(2, attempts.size)
        assertEquals("native.download.errorNetwork", rows.error)
        assertEquals(listOf("failed UnknownHostException", "failed UnknownHostException"), rows.events.toList())
    }

    @Test fun `a download cancelled before it starts still ends its row, after the removal it waits for`() = runBlocking {
        val rows = Rows()
        val gate = CompletableDeferred<Unit>()
        jobs.remove(id) { gate.await() }
        val attempts = Collections.synchronizedList(mutableListOf<Thread>())
        assertTrue(tapDownload(rows, attempts))
        assertTrue(jobs.downloading(id))
        // A second tap while it waits does nothing.
        assertTrue(!tapDownload(rows, attempts))
        jobs.cancel(id)
        gate.complete(Unit)
        withTimeout(5_000) { jobs.awaitIdle(id) }
        assertEquals(listOf("cancelled"), rows.events.toList())
        assertTrue(!rows.downloading)
        assertEquals(0, attempts.size)
    }

    @Test fun `Stop during a download, then Download again - the first ends as cancelled, the second reaches the store`() = runBlocking {
        val rows = Rows()
        val started = CompletableDeferred<Unit>()
        val attempts = Collections.synchronizedList(mutableListOf<Int>())
        fun tap(n: Int, work: suspend () -> Unit) = jobs.download(
            id,
            onStart = { rows.downloading = true; rows.error = null },
            onFailed = { e -> rows.downloading = false; rows.events += "failed ${e.javaClass.simpleName}" },
            onCancelled = { rows.downloading = false; rows.events += "cancelled" },
        ) { attempts += n; work() }

        // The first download hangs on the network until it is stopped.
        assertTrue(tap(1) { started.complete(Unit); kotlinx.coroutines.awaitCancellation() })
        withTimeout(5_000) { started.await() }
        jobs.cancel(id)
        withTimeout(5_000) { jobs.awaitIdle(id) }
        assertTrue(!jobs.downloading(id))

        // Download again: a new attempt, which runs to its own end.
        assertTrue(tap(2) { throw IOException("connection reset") })
        withTimeout(5_000) { jobs.awaitIdle(id) }
        assertEquals(listOf(1, 2), attempts.toList())
        assertEquals(listOf("cancelled", "failed IOException"), rows.events.toList())
        assertTrue(!rows.downloading)
    }

    @Test fun `BOAR's storage limit refusing the download reaches Designer as the limit's own line`() = runBlocking {
        val rows = Rows()
        // AssetStore checks the limit before any network, on whatever thread it runs: a refusal is a Storage error.
        val refused = StorageBudget.check(StorageBudget.Input(usedBytes = 20_000_000_000L, reservedBytes = 0, downloadBytes = 682_847_200,
            alreadyDownloadedBytes = 0, freeDiskBytes = 100_000_000_000L, budgetBytes = 20_000_000_000L)) as StorageBudget.Check.Refused
        jobs.download(id, onStart = {}, onFailed = { e -> rows.error = UserErrors.downloadKey(e) }, onCancelled = {}) {
            throw AssetStore.DownloadException.Storage(refused.message, refused)
        }
        withTimeout(5_000) { jobs.awaitIdle(id) }
        assertEquals("native.download.errorBudget", rows.error)
    }

    @Test fun `a failed download that the store reports is never the generic line`() {
        // What AssetStore throws is an IOException; only something else (a refused network) reads as generic.
        assertEquals("native.download.errorNetwork", UserErrors.downloadKey(IOException("reset")))
        assertEquals("native.download.errorGeneric", UserErrors.downloadKey(NetworkOnMainThread()))
    }
}
