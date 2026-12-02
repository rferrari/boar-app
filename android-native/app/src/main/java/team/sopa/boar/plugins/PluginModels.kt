package team.sopa.boar.plugins

import android.app.Application
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import team.sopa.boar.engine.UserErrors
import team.sopa.boar.engine.labs.PluginModelList
import team.sopa.boar.engine.models.AssetStore
import team.sopa.boar.engine.models.CatalogAsset
import team.sopa.boar.models.Row
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A model a plugin downloads for itself ([asset]); [noteKey]: the string key of its line in the Model Catalog. */
data class PluginModel(val asset: CatalogAsset, val noteKey: String? = null)

/**
 * The model slot (adam, Dec 2): models a Boar Labs plugin downloads for itself, such as Designer's drawing model, not
 * answer models. The plugin declares them (LabPlugin.catalogModels); the Model Catalog lists them in Plugin models, where
 * they download and go like any model, and a removed one stays listed with Download (PluginModelList.listed). They are
 * never in BoarServices' catalog: the chat, setup and Evaluation don't see them.
 *
 * One state for every screen: the plugin's own page downloads, cancels and removes through here too, so what the user does
 * in one place shows in the other. Downloads run in this object's own scope: closing the catalog or the plugin's page
 * doesn't stop them.
 */
object PluginModels {
    /** One plugin's model: [labId], its name's string key ([titleKey]), and whether the plugin is switched on now. */
    data class Declared(val labId: String, val titleKey: String, val model: PluginModel, val labOn: Boolean) {
        val asset: CatalogAsset get() = model.asset
    }

    /** Set by Boar Labs at start: the models the plugins in this build declare. Empty without Boar Labs. */
    @Volatile var declared: () -> List<Declared> = { emptyList() }

    /** Set by Boar Labs at start: its master switch. Off, only a plugin model still on the phone is listed. */
    @Volatile var labsOn: () -> Boolean = { false }

    private val _states = MutableStateFlow<Map<String, Row>>(emptyMap())
    /** Each plugin model's row, by catalog id: on the phone, downloading with progress, or failed. */
    val states: StateFlow<Map<String, Row>> = _states

    private val jobs = ConcurrentHashMap<String, Job>()
    /**
     * Each model's last operation, a download or a removal: the next one waits for it to end (even when it is cancelled
     * meanwhile), so one never deletes the other's file or ends the other's row.
     */
    private val tails = ConcurrentHashMap<String, Job>()
    @Volatile private var scope: CoroutineScope? = null

    private fun scope(app: Application): CoroutineScope = scope ?: synchronized(this) {
        scope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO + team.sopa.boar.app.Safe.handler(app)).also { scope = it }
    }

    fun file(context: Context, asset: CatalogAsset) = File(context.filesDir, asset.filename)

    /** Complete on the phone: the right size (the download checked its sha256 before keeping it). */
    fun present(context: Context, asset: CatalogAsset) = file(context, asset).length() == asset.sizeBytes

    /** Bytes of an interrupted download kept to resume from; 0 for none. */
    fun partialBytes(context: Context, asset: CatalogAsset) = file(context, asset).length().takeIf { it < asset.sizeBytes } ?: 0L

    /** How much more free space [asset]'s download needs; 0 when it fits (PluginModelList.shortBy). */
    fun shortBy(context: Context, asset: CatalogAsset): Long =
        PluginModelList.shortBy(asset.sizeBytes, partialBytes(context, asset), context.filesDir.usableSpace)

    /** What the Model Catalog lists now (PluginModelList.listed). */
    fun listed(context: Context): List<Declared> {
        val all = runCatching { declared() }.getOrDefault(emptyList())
        val onPhone = all.filter { present(context, it.asset) }.map { it.asset.id }.toSet()
        val on = runCatching { labsOn() }.getOrDefault(false)
        val keep = PluginModelList.listed(all.map { PluginModelList.Declared(it.labId, it.asset.id) }, on, onPhone).map { it.assetId }
        return keep.mapNotNull { id -> all.firstOrNull { it.asset.id == id } }
    }

    /** Reads the files again ([assets]; every declared model by default): a row that isn't downloading takes the disk's word. */
    fun refresh(context: Context, assets: List<CatalogAsset> = runCatching { declared() }.getOrDefault(emptyList()).map { it.asset }) {
        for (a in assets) set(a.id) { r -> if (r.downloading) r else r.copy(present = present(context, a)) }
    }

    private fun set(id: String, change: (Row) -> Row) = _states.update { it + (id to change(it[id] ?: Row())) }

    fun downloading(id: String) = jobs[id]?.isActive == true

    /** Returns when [id]'s download or removal, and any queued behind it, has ended. */
    suspend fun awaitIdle(id: String) {
        while (true) {
            val j = tails[id]
            if (j == null || j.isCompleted) return
            j.join()
        }
    }

    /** Downloads [asset] with the catalog's checks (AssetStore: storage, resume, sha256). A second tap while it runs does nothing. */
    fun download(context: Context, asset: CatalogAsset) {
        val app = context.applicationContext as Application
        synchronized(jobs) {
            if (downloading(asset.id)) return
            // A cancelled download or a removal may still be deleting the file: the new one waits for it (below).
            val previous = tails[asset.id]
            set(asset.id) { Row(downloading = true) }
            // Started at once, up to its first suspension: a Cancel can't come before the try, whose catch ends the row
            // (a queued job cancelled before it ran would leave Row(downloading = true) for good).
            scope(app).launch(start = CoroutineStart.UNDISPATCHED) {
                var store: AssetStore? = null
                var lastT = System.nanoTime()
                var lastB = 0L
                var speed: Double? = null
                try {
                    withContext(NonCancellable) { previous?.join() }
                    set(asset.id) { Row(downloading = true) }
                    val s = AssetStore(app.filesDir, team.sopa.boar.app.BoarServices.get(app).catalog).also { store = it }
                    team.sopa.boar.app.DebugLog.download(asset.id, asset.sizeBytes) {
                        s.download(asset) { p ->
                            val now = System.nanoTime()
                            val dt = (now - lastT) / 1e9
                            if (dt >= 1.0) {
                                val inst = (p.bytesDone - lastB) / dt
                                speed = speed?.let { it * 0.7 + inst * 0.3 } ?: inst
                                lastT = now
                                lastB = p.bytesDone
                            }
                            val eta = speed?.takeIf { it > 0 }?.let { (p.bytesTotal - p.bytesDone) / it }
                            set(asset.id) { it.copy(progress = if (p.bytesTotal > 0) p.bytesDone.toDouble() / p.bytesTotal else 0.0, bytesWritten = p.bytesDone,
                                speedBytesPerSec = speed, etaSeconds = eta) }
                        }
                    }
                    set(asset.id) { Row(present = true) }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    // Cancelled by the user: the partial file goes too, as in the catalog.
                    runCatching { (store ?: AssetStore(app.filesDir, team.sopa.boar.app.BoarServices.get(app).catalog)).delete(asset) }
                    set(asset.id) { Row() }
                    throw e
                } catch (e: Exception) {
                    set(asset.id) { Row(error = team.sopa.boar.ui.I18n.t(app, UserErrors.downloadKey(e), *UserErrors.downloadArgs(e))) }
                } finally {
                    coroutineContext[Job]?.let { jobs.remove(asset.id, it); tails.remove(asset.id, it) }
                }
            }.also { if (!it.isCompleted) { jobs[asset.id] = it; tails[asset.id] = it } }
        }
    }

    /** Stops [asset]'s download and deletes what it wrote. */
    fun cancel(asset: CatalogAsset) { jobs[asset.id]?.cancel() }

    /** Deletes [asset]'s file (after stopping its download): it stays listed, with Download. [onDone] runs after, off the main thread. */
    fun remove(context: Context, asset: CatalogAsset, onDone: () -> Unit = {}) {
        val app = context.applicationContext as Application
        synchronized(jobs) {
            val previous = tails[asset.id]
            jobs[asset.id]?.cancel()
            scope(app).launch {
                try {
                    withContext(NonCancellable) { previous?.join() }
                    AssetStore(app.filesDir, team.sopa.boar.app.BoarServices.get(app).catalog).delete(asset)
                    // An older Designer kept its partial download beside the model.
                    File(file(app, asset).path + ".part").delete()
                    set(asset.id) { Row() }
                    onDone()
                } finally {
                    coroutineContext[Job]?.let { tails.remove(asset.id, it) }
                }
            }.also { tails[asset.id] = it }
        }
    }
}
