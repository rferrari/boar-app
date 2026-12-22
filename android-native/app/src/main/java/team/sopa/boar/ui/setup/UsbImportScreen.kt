package team.sopa.boar.ui.setup

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import team.sopa.boar.app.UsbImporter
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/**
 * Models and packs a computer pushed over USB (scripts/usb-setup.mjs): moved into the app and checked, with progress; then
 * [prepare] (on a first setup: the built-in articles and the guide indexed; false when that failed), then [onDone]. The
 * computer is told "done" only when [ready]: BOAR has what it needs to open on the chat.
 * The screen stays on while it works, as setup's downloads do.
 */
@Composable
fun UsbImportScreen(importer: UsbImporter, beforeImport: suspend () -> Unit, prepare: suspend () -> Boolean, ready: () -> Boolean, onNotNow: () -> Unit, onDone: () -> Unit) {
    val c = Boar.colors
    var done by remember { mutableStateOf(0L) }
    var total by remember { mutableStateOf(1L) }
    var error by remember { mutableStateOf<String?>(null) }
    var preparing by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(attempt) {
        error = null
        // Setup's downloads stop first and are waited for: none may write a file the import puts in place (PR 206 review).
        val failure = withContext(Dispatchers.IO) { runCatching { beforeImport(); importer.run { _, d, t -> done = d; total = t } }.exceptionOrNull() }
        when (failure) {
            // Without a search model and an answer model the app would fall back to setup, which downloads: nothing is
            // indexed then (PR 206 review).
            null -> if (!ready()) {
                importer.status("failed", error = "BOAR still needs the search model and at least one answer model"); importer.complete(); onDone()
            } else {
                preparing = true
                importer.status("indexing")
                val ok = withContext(Dispatchers.IO) { runCatching { prepare() }.getOrDefault(false) }
                preparing = false
                when {
                    !ok -> { importer.status("failed", error = "the library couldn't be indexed"); error = "index" }
                    // Refused or missing files make it "partial", never "done": the computer lists them (PR 206 review).
                    else -> { importer.status(if (importer.leftOut.isEmpty()) "done" else "partial", total = total, done = total); importer.complete(); onDone() }
                }
            }
            is UsbImporter.NotEnoughSpace -> error = "space:" + "%.1f".format(failure.neededBytes / 1e9)
            is UsbImporter.Corrupt -> error = "corrupt:" + failure.file
            else -> error = "failed"
        }
    }
    Column(
        Modifier.fillMaxSize().background(c.bgTerminal).statusBarsPadding().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        Text(t("native.usbImport.title"), style = Boar.type.titleLg, color = c.textHeading)
        Text(t("native.usbImport.body"), style = Boar.type.body, color = c.textSecondary)
        val e = error
        when {
            e == null && preparing -> {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = c.emerald500)
                Text(t("native.usbImport.indexing"), style = Boar.type.subtext, color = c.textMuted)
            }
            e == null -> {
                LinearProgressIndicator(progress = { if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth(), color = c.emerald500)
                Text(t("native.usbImport.progress", "done" to "%.1f".format(done / 1e9), "total" to "%.1f".format(total / 1e9)), style = Boar.type.subtext, color = c.textMuted)
            }
            else -> {
                Text(when {
                    e.startsWith("space:") -> t("native.usbImport.noSpace", "gb" to e.removePrefix("space:"))
                    e.startsWith("corrupt:") -> t("native.usbImport.corrupt", "file" to e.removePrefix("corrupt:"))
                    e == "index" -> t("native.usbImport.indexFailed")
                    else -> t("native.usbImport.failed")
                }, style = Boar.type.body, color = c.crimson400)
                TextButton({ attempt++ }) { Text(t("native.usbImport.retry"), color = c.textAccentCyan) }
                // A way out: the pushed files stay, and BOAR opens without them until the computer sends again.
                TextButton({ importer.defer(); onNotNow() }) { Text(t("native.usbImport.notNow"), color = c.textMuted) }
            }
        }
    }
}
