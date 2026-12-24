package team.sopa.boar.labs.remote

import android.content.Context
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import team.sopa.boar.app.BoarServices
import team.sopa.boar.engine.UserErrors
import team.sopa.boar.engine.desktop.DesktopClient
import team.sopa.boar.engine.desktop.PackCopy
import team.sopa.boar.engine.labs.PluginModelJobs
import team.sopa.boar.engine.models.AssetStore
import team.sopa.boar.engine.models.CatalogAsset
import team.sopa.boar.engine.models.StorageBudget
import team.sopa.boar.ui.settings.RowButton
import team.sopa.boar.ui.settings.RowGroupTitle
import team.sopa.boar.ui.settings.SettingRow
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

/**
 * The knowledge packs copied from a paired computer. They run in this object's own scope, so leaving the page doesn't stop
 * them; a copy that loses the computer keeps its part and goes on from there at the next tap, Cancel deletes it.
 */
internal object PackCopies {
    data class Row(val bytes: Long? = null, val error: String? = null, val args: List<Pair<String, Any?>> = emptyList())

    private val _rows = MutableStateFlow<Map<String, Row>>(emptyMap())
    /** By file name: being copied ([Row.bytes]) or failed ([Row.error], a string key). */
    val rows: StateFlow<Map<String, Row>> = _rows

    private val jobs = PluginModelJobs(CoroutineScope(SupervisorJob() + Dispatchers.IO))
    /** What the running copies will take, so two at once don't both count the same free space. */
    private val reserved = ConcurrentHashMap<String, Long>()

    private fun set(file: String, row: Row?) = _rows.update { if (row == null) it - file else it + (file to row) }

    fun copy(context: Context, d: DesktopStore.Desktop, url: String, pack: DesktopClient.Pack, asset: CatalogAsset) {
        val services = BoarServices.get(context.applicationContext)
        val dest = services.fileOf(asset)
        val part = PackCopy.part(pack, dest)
        jobs.download(pack.file,
            onStart = { set(pack.file, Row(bytes = part.length())) },
            onFailed = { e ->
                Log.w("BOAR", "pack copy ${pack.file}: ${e.javaClass.simpleName}: ${e.message?.take(200)}")
                val shared = e is AssetStore.DownloadException.Storage || e is AssetStore.DownloadException.Checksum
                set(pack.file, Row(error = if (shared) UserErrors.downloadKey(e) else "native.labs.remote.packs.failed", args = UserErrors.downloadArgs(e).toList()))
            },
            onCancelled = { part.delete(); set(pack.file, null) },
        ) {
            val store = AssetStore(context.applicationContext.filesDir, services.catalog)
            // One at a time: two copies starting together would both see the space free.
            synchronized(reserved) {
                val others = reserved.filterKeys { it != pack.file }.values.sum()
                val check = StorageBudget.check(StorageBudget.Input(store.usedBytes(setOf(part)), others, pack.sizeBytes, part.length(),
                    context.applicationContext.filesDir.usableSpace.takeIf { it > 0 }?.let { maxOf(it - others, 0) }, StorageBudget.limit(services.catalog.storageBudgetBytes)))
                if (check is StorageBudget.Check.Refused) throw AssetStore.DownloadException.Storage(check.message, check)
                reserved[pack.file] = pack.sizeBytes
            }
            try {
                val ctx = coroutineContext
                var shown = 0L
                try {
                    PackCopy.copy(DesktopClient(d.pin), url, d.token, pack, asset, dest, { !ctx.isActive }) { b ->
                        if (b - shown >= STEP || b == pack.sizeBytes) { shown = b; set(pack.file, Row(bytes = b)) }
                    }
                } catch (e: IOException) {
                    // Cancelled reads as a stopped copy: end it as cancelled.
                    ctx.ensureActive()
                    throw e
                }
                // Known as checked, as a download is; one of the user's own packs has no record, like an imported one.
                if (services.catalog.byId(asset.id) != null) store.adoptVerified(asset)
                services.reloadPacks()
            } finally {
                reserved.remove(pack.file)
            }
            set(pack.file, null)
        }
    }

    fun cancel(file: String) = jobs.cancel(file)

    private const val STEP = 2L * 1024 * 1024
}

/** "Packs on this computer": what [d] has that this phone can search, each with Copy, Resume or Cancel. */
@Composable
internal fun ComputerPacks(d: DesktopStore.Desktop, url: String, version: Int) {
    val ctx = LocalContext.current
    val c = Boar.colors
    val services = remember { BoarServices.get(ctx.applicationContext) }
    var packs by remember(d.pin) { mutableStateOf<List<DesktopClient.Pack>?>(null) }
    LaunchedEffect(d.pin, url, version) {
        // A DeepDen without packs to share, or an older one without this list: nothing to show.
        packs = withContext(Dispatchers.IO) { runCatching { DesktopClient(d.pin).packs(url, d.token, services.embeddingSha) }.getOrNull() }
    }
    val list = packs?.takeIf { it.isNotEmpty() } ?: return
    val rows by PackCopies.rows.collectAsState()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bgCard).padding(horizontal = 14.dp, vertical = 6.dp)) {
        RowGroupTitle(t("native.labs.remote.packs.title"))
        for (p in list) {
            val asset = PackCopy.target(p, services.catalog.corpusCatalog)
            val row = rows[p.file]
            // Read again when this pack's copy starts or ends.
            val files = remember(p, row == null, row?.error) {
                val dest = asset?.let(services::fileOf)
                (dest?.length() == p.sizeBytes) to (dest?.let { PackCopy.part(p, it).length() } ?: 0L)
            }
            val size = listOfNotNull(p.language?.uppercase(), t("native.labs.remote.packs.articles", "count" to "%,d".format(p.articles)), team.sopa.boar.ui.models.formatMB(p.sizeBytes)).joinToString(" · ")
            val note = when {
                row?.bytes != null -> t("native.labs.remote.packs.copying", "done" to team.sopa.boar.ui.models.formatMB(row.bytes), "total" to team.sopa.boar.ui.models.formatMB(p.sizeBytes))
                row?.error != null -> t(row.error, *row.args.toTypedArray())
                files.first -> t("native.labs.remote.packs.here")
                p.sha256 == null -> t("native.labs.remote.packs.hashing")
                asset == null -> t("native.labs.remote.packs.otherEdition")
                else -> null
            }
            SettingRow(p.name, listOfNotNull(size, note).joinToString("\n")) {
                when {
                    row?.bytes != null -> RowButton(t("native.labs.remote.packs.cancel"), danger = true) { PackCopies.cancel(p.file) }
                    files.first || asset == null || p.sha256 == null -> Unit
                    else -> RowButton(t(if (files.second > 0) "native.labs.remote.packs.resume" else "native.labs.remote.packs.copy")) { PackCopies.copy(ctx, d, url, p, asset) }
                }
            }
        }
        Text(t("native.labs.remote.packs.note"), style = Boar.type.subtext, color = c.textMuted, modifier = Modifier.padding(vertical = 8.dp))
    }
}
