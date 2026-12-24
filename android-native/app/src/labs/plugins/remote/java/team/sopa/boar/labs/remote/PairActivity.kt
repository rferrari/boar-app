package team.sopa.boar.labs.remote

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import team.sopa.boar.MainActivity
import team.sopa.boar.app.BoarServices
import team.sopa.boar.engine.desktop.DesktopClient
import team.sopa.boar.engine.desktop.PairLink
import team.sopa.boar.engine.desktop.Pins
import team.sopa.boar.labs.LabContext
import team.sopa.boar.labs.LabHooks
import team.sopa.boar.labs.LabPrefs
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar
import team.sopa.boar.ui.theme.BoarTheme
import java.io.IOException
import java.net.URI
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException

/**
 * Opens a boar://pair link (DeepDen's QR code, read by this plugin's scanner or any camera app) and pairs only after the
 * user confirms on this screen, which shows the computer's addresses and key. A link is never acted on silently: any app
 * or web page can send one. Its own activity, so a link doesn't stack a second chat on top of BOAR's.
 */
class PairActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val services = BoarServices.get(this)
        LabHooks.init(this)
        if (services.pinLock.isSet) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        val parsed = PairLink.parse(intent?.dataString ?: "")
        setContent {
            BoarTheme(services.settings.themeId, services.settings.fontScale) {
                // With a PIN, pairing waits for it, as the chat does.
                var unlocked by remember { mutableStateOf(!services.pinLock.isSet) }
                if (!unlocked) team.sopa.boar.ui.security.LockScreen(services.pinLock) { unlocked = true }
                else PairScreen(parsed, DesktopStore(this), ::openBoar, ::finish) { isFinishing }
            }
        }
    }

    // A second link while this one shows: the newer one, from the start.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recreate()
    }

    private fun openBoar() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }
}

private sealed interface Step {
    data object Confirm : Step
    data object Pairing : Step
    data class Paired(val label: String) : Step
    data class Failed(val key: String) : Step
}

@Composable
private fun PairScreen(parsed: PairLink.Parsed, store: DesktopStore, onOpenBoar: () -> Unit, onClose: () -> Unit, cancelled: () -> Boolean) {
    val c = Boar.colors
    val type = Boar.type
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Confirm) }
    val deviceName = remember { deviceName() }
    Column(
        Modifier.fillMaxSize().background(c.bgSurface).systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp), horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(t("native.labs.remote.pair.title"), style = type.title, color = c.textHeading, fontWeight = FontWeight.Bold)
            val link = (parsed as? PairLink.Parsed.Ok)?.link
            when {
                parsed is PairLink.Parsed.Rejected -> {
                    val newer = parsed.reason == PairLink.Reason.UNKNOWN_VERSION || parsed.reason == PairLink.Reason.UNKNOWN_TRANSPORT
                    Note(t(if (newer) "native.labs.remote.pair.newer" else "native.labs.remote.pair.invalid"))
                    team.sopa.boar.ui.setup.SecondaryButton(t("native.labs.remote.pair.close"), onClick = onClose)
                }
                !LabPrefs.labsOn -> {
                    Note(t("native.labs.remote.pair.pluginsOff"))
                    team.sopa.boar.ui.setup.SecondaryButton(t("native.labs.remote.pair.close"), onClick = onClose)
                }
                link == null -> Unit
                else -> when (val s = step) {
                    Step.Confirm, Step.Pairing -> {
                        Text(t("native.labs.remote.pair.body"), style = type.body, color = c.textPrimary)
                        // Amber, not red (red is for what can't be undone): pairing trusts this computer with the questions, and a
                        // link from anyone's QR code opens this same screen (adam, Oct 26).
                        Column(Modifier.fillMaxWidth().background(c.amberBgSubtle, RoundedCornerShape(10.dp))
                            .border(1.dp, c.amberBorder, RoundedCornerShape(10.dp)).padding(12.dp)) {
                            Text(t("native.labs.remote.pair.warnTitle"), style = type.body, color = c.textAccentAmber, fontWeight = FontWeight.Bold)
                            Text(t("native.labs.remote.pair.warnBody"), style = type.subtext, color = c.textPrimary)
                        }
                        Field(t("native.labs.remote.pair.addresses"), link.urls.joinToString("\n"))
                        Field(t("native.labs.remote.pair.key"), Pins.grouped(link.pin))
                        Text(t("native.labs.remote.pair.keyHint"), style = type.subtext, color = c.textMuted)
                        Text(t("native.labs.remote.pair.asName", "name" to deviceName), style = type.subtext, color = c.textMuted)
                        team.sopa.boar.ui.setup.PrimaryButton(t(if (s == Step.Pairing) "native.labs.remote.pair.pairing" else "native.labs.remote.pair.pair"), enabled = s == Step.Confirm) {
                            step = Step.Pairing
                            scope.launch { withContext(Dispatchers.IO) { pair(link, deviceName, store, cancelled) }?.let { step = it } }
                        }
                        team.sopa.boar.ui.setup.SecondaryButton(t("native.labs.remote.pair.cancel"), onClick = onClose)
                    }
                    is Step.Paired -> {
                        Note(t("native.labs.remote.pair.paired", "name" to s.label))
                        team.sopa.boar.ui.setup.PrimaryButton(t("native.labs.remote.pair.openBoar"), onClick = onOpenBoar)
                        team.sopa.boar.ui.setup.SecondaryButton(t("native.labs.remote.pair.close"), onClick = onClose)
                    }
                    is Step.Failed -> {
                        Note(t(s.key))
                        team.sopa.boar.ui.setup.SecondaryButton(t("native.labs.remote.pair.close"), onClick = onClose)
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    val c = Boar.colors
    Text(text, style = Boar.type.body, color = c.textPrimary,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bgCard).padding(14.dp))
}

@Composable
private fun Field(label: String, value: String) {
    val c = Boar.colors
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(c.bgCard).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label.uppercase(), style = Boar.type.micro, color = c.textSecondary, fontWeight = FontWeight.Bold)
        Text(value, style = Boar.type["mono.xs"], color = c.textPrimary)
    }
}

/** The phone's name as the user set it (Settings → About phone), else its model: how the desktop lists it. */
private fun deviceName(): String = runCatching {
    LabContext.app?.let { android.provider.Settings.Global.getString(it.contentResolver, android.provider.Settings.Global.DEVICE_NAME) }
}.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.MODEL

/**
 * Trades the code at the link's addresses, in order: the first that answers decides. A refusal (wrong or used code,
 * rate limited) or a key that isn't the link's ends it; an address that doesn't answer moves on to the next. Null when
 * [cancelled]: nothing is saved then, also when the computer had already said yes.
 */
private fun pair(link: PairLink, deviceName: String, store: DesktopStore, cancelled: () -> Boolean): Step? {
    val client = DesktopClient(link.pin)
    for (url in link.urls) {
        if (cancelled()) return null
        try {
            val p = client.pair(url, link.code, deviceName)
            if (cancelled()) return null
            val label = labelOf(link.urls)
            store.save(DesktopStore.Desktop(link.pin, label, link.urls, p.token, p.tokenId, System.currentTimeMillis(), p.expiresAt))
            LabPrefs.setEnabled(RemoteLab.id, true)
            RemoteLab.lookAgain()
            return Step.Paired(label)
        } catch (e: DesktopClient.DesktopException) {
            return Step.Failed(when (e.code) {
                "invalid_code", "pairing_closed" -> "native.labs.remote.pair.errorCode"
                else -> "native.labs.remote.pair.errorGeneric"
            })
        } catch (e: SSLHandshakeException) {
            if (generateSequence<Throwable>(e) { it.cause }.any { it is CertificateException }) return Step.Failed("native.labs.remote.pair.errorKey")
        } catch (_: IOException) {
            // Not at this address: the next one.
        }
    }
    return Step.Failed("native.labs.remote.pair.errorUnreachable")
}

/** "192.168.1.50": the first address, how the page names the computer. */
private fun labelOf(urls: List<String>): String = URI(urls.first()).host
