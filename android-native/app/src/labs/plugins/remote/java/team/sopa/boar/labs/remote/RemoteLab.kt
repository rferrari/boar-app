package team.sopa.boar.labs.remote

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import team.sopa.boar.engine.desktop.DesktopClient
import team.sopa.boar.engine.desktop.Pins
import team.sopa.boar.engine.desktop.RemoteAsk
import team.sopa.boar.labs.LabContext
import team.sopa.boar.labs.LabPlugin
import team.sopa.boar.labs.LabStatus
import team.sopa.boar.plugins.RemoteAnswerer
import team.sopa.boar.plugins.UserData
import team.sopa.boar.ui.settings.RowButton
import team.sopa.boar.ui.settings.SettingRow
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar
import java.io.IOException
import java.text.DateFormat
import java.util.Date
import kotlin.concurrent.thread

/**
 * BOAR Remote: while DeepDen (BOAR's desktop app, boar-remote docs/PROTOCOL.md) is reachable on a computer the user
 * paired, it answers the chat's questions from its bigger model and library; otherwise the phone does. TLS pinned to that
 * computer's key, private-network addresses only (LocalNetwork), never the internet. What may be sent: RemoteRoute.
 */
object RemoteLab : LabPlugin, RemoteAnswerer {
    override val id = "remote"
    override val emoji = "🖥️"
    override val status = LabStatus.ALPHA
    override val remoteAnswer: RemoteAnswerer get() = this
    override val credits = listOf("ZXing (BOAR Remote's QR scanner)" to "Apache-2.0", "AndroidX CameraX (BOAR Remote's QR scanner)" to "Apache-2.0")

    /** After a look that found no computer, questions go straight to the phone this long: away from home each would wait. */
    private const val MISS_HOLD_NS = 20_000_000_000L
    @Volatile private var missedAt: Long? = null
    @Volatile private var asking: RemoteAsk? = null

    fun lookAgain() { missedAt = null }

    private fun store(context: Context? = LabContext.app) = context?.let(::DesktopStore)

    override val paired: Boolean get() = store()?.any() == true

    override fun answer(turns: List<DesktopClient.Turn>, stopped: () -> Boolean, onReached: (String) -> Unit, onPiece: (String) -> Unit): RemoteAsk.Outcome {
        val s = store() ?: return RemoteAsk.Outcome.Phone(null)
        missedAt?.let { if (System.nanoTime() - it < MISS_HOLD_NS) return RemoteAsk.Outcome.Phone(null) }
        val ask = RemoteAsk(stopped).also { asking = it }
        try {
            val r = ask.ask(s.all().map { RemoteAsk.Computer(it.pin, it.urls, it.token) }, turns, onReached, onPiece)
            missedAt = if (r == RemoteAsk.Outcome.Phone(null)) System.nanoTime() else null
            if (r is RemoteAsk.Outcome.Answered) s.updateUrls(r.pin, r.url, r.answer.urls)
            return r
        } finally {
            asking = null
        }
    }

    override fun reachable(stopped: () -> Boolean): String? {
        for (d in store()?.all().orEmpty()) {
            if (stopped()) return null
            // A refusal (unpaired, no model loaded) counts as not there: the phone answers then.
            val at = runCatching { DesktopClient(d.pin).reach(d.urls, d.token, stopped) }.getOrNull() ?: continue
            missedAt = null
            return at.model
        }
        return null
    }

    /** Closing the connection waits on the network, so on its own thread; which question to stop is read before. */
    override fun cancel() { val a = asking ?: return; thread(isDaemon = true, name = "remote-stop") { runCatching { a.cancel() } } }

    override fun eraseUserData(context: Context, scope: UserData.Scope) {
        if (scope == UserData.Scope.EVERYTHING) store(context)?.forgetAll()
    }

    private sealed interface Look {
        data object Checking : Look
        data class There(val model: String, val url: String) : Look
        data class Not(val key: String) : Look
    }

    @Composable
    override fun Content() {
        val ctx = LocalContext.current
        val c = Boar.colors
        var version by remember { mutableIntStateOf(0) }
        val computers = remember(version) { store(ctx)?.all().orEmpty() }
        var scanning by remember { mutableStateOf(false) }
        var note by remember { mutableStateOf<String?>(null) }
        val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
            scanning = ok
            if (!ok) note = "native.labs.remote.cameraDenied"
        }
        // Back from pairing: the list again.
        LifecycleResumeEffect(Unit) { lookAgain(); version++; onPauseOrDispose { } }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(t("native.labs.remote.summary"), style = Boar.type.bodyLg, color = c.textPrimary)
            for (d in computers) Computer(d, version) { store(ctx)?.forget(d.pin); version++ }
            if (scanning) {
                QrScanner(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)),
                    onFailed = { scanning = false; note = "native.labs.remote.cameraDenied" }) { text ->
                    scanning = false
                    // The same confirm screen as a link from any camera app; it explains a link it can't use.
                    if (!text.startsWith("boar://pair", ignoreCase = true)) note = "native.labs.remote.notACode"
                    else ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(text)).setClass(ctx, PairActivity::class.java))
                }
                team.sopa.boar.ui.setup.SecondaryButton(t("native.labs.remote.stopScan")) { scanning = false }
            } else team.sopa.boar.ui.setup.PrimaryButton(t(if (computers.isEmpty()) "native.labs.remote.scan" else "native.labs.remote.scanAnother")) {
                note = null
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true
                else askCamera.launch(Manifest.permission.CAMERA)
            }
            note?.let { Text(t(it), style = Boar.type.body, color = c.textAccentAmber) }
            team.sopa.boar.labs.PluginPage(null, null, null, emptyList(), t("native.labs.remote.how"))
        }
    }

    @Composable
    private fun Computer(d: DesktopStore.Desktop, version: Int, onForget: () -> Unit) {
        val c = Boar.colors
        var check by remember(d.pin) { mutableIntStateOf(0) }
        var look by remember(d.pin) { mutableStateOf<Look>(Look.Checking) }
        var sure by remember(d.pin) { mutableStateOf(false) }
        LaunchedEffect(d.pin, check, version) {
            look = Look.Checking
            look = withContext(Dispatchers.IO) {
                try {
                    DesktopClient(d.pin).reach(d.urls, d.token)?.let { lookAgain(); Look.There(it.model, it.url) } ?: Look.Not("missing")
                } catch (e: IOException) {
                    Look.Not(RemoteAsk.whyOf(e).key)
                }
            }
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bgCard).padding(horizontal = 14.dp, vertical = 6.dp)) {
            SettingRow(t("native.labs.remote.at", "host" to d.label), when (val l = look) {
                Look.Checking -> t("native.labs.remote.checking")
                is Look.There -> t("native.labs.remote.answering", "model" to l.model)
                is Look.Not -> t("native.labs.remote.status.${l.key}")
            }) { RowButton(t("native.labs.remote.check"), enabled = look != Look.Checking) { check++ } }
            SettingRow(t("native.labs.remote.pairedOn", "date" to DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(d.pairedAt))),
                t("native.labs.remote.key", "key" to Pins.grouped(d.pin))) {
                RowButton(t(if (sure) "native.labs.remote.forgetSure" else "native.labs.remote.forget"), danger = true) { if (sure) onForget() else sure = true }
            }
        }
        // Only while it answers; looked up again with Check (a pack it was still hashing).
        (look as? Look.There)?.let { ComputerPacks(d, it.url, check) }
    }
}
