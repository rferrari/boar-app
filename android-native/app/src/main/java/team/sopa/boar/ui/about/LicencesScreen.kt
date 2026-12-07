package team.sopa.boar.ui.about

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import team.sopa.boar.R
import team.sopa.boar.app.BoarServices
import team.sopa.boar.engine.rag.PackLicence
import team.sopa.boar.engine.rag.PackLicences
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/**
 * "Licence and sources" (licence audit, Dec 5; adam approved): each installed knowledge pack with its licence and links
 * to the licence texts, its sources, the day it was built and its own notice (meta.notice: where the text comes from, its
 * authors, what was changed), all read from the pack's meta. The law pack's disclaimer shows first, in the app's language.
 * [focus]: a pack id, from that pack's card on Knowledge: only that pack. Addresses copy, as on About; nothing opens.
 */
@Composable
fun LicencesScreen(services: BoarServices, focus: String?, onBack: () -> Unit) {
    val c = Boar.colors
    val pt = LocalContext.current.resources.configuration.locales[0]?.language == "pt"
    // Opening the packs reads their files: off the main thread.
    val packs by produceState<List<PackLicence>?>(null, focus, pt) {
        value = withContext(Dispatchers.IO) {
            runCatching { services.packs.filter { focus == null || it.id == focus }.map { PackLicences.of(it, pt) } }.getOrDefault(emptyList())
        }
    }
    Column(Modifier.fillMaxSize().background(c.bgSurface).statusBarsPadding().navigationBarsPadding()) {
        team.sopa.boar.ui.PageHeader(t("native.licences.title"), onBack, subtitle = packs?.singleOrNull()?.takeIf { focus != null }?.name)
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(t("native.licences.intro"), style = Boar.type.subtext, color = c.textMuted)
            when {
                packs == null -> {}
                packs!!.isEmpty() -> Text(t("native.licences.none"), style = Boar.type.body, color = c.textSecondary)
                else -> packs!!.forEach { PackCard(it) }
            }
        }
    }
}

/** One pack: licence and its links, sources, built day, the law disclaimer, then the notice as the pack wrote it. */
@Composable
private fun PackCard(l: PackLicence) {
    val c = Boar.colors
    team.sopa.boar.ui.BoarSection(l.name, icon = R.drawable.ic_settings_knowledge) {
        if (l.legal) Text(t("native.licences.legal"), style = Boar.type.body.copy(fontSize = 14.sp), color = c.textAccentAmber, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.fillMaxWidth().background(c.amberBgSubtle, RoundedCornerShape(8.dp)).border(1.dp, c.amberBorder, RoundedCornerShape(8.dp)).padding(10.dp))
        l.disclaimer?.let { Text(it, style = Boar.type.subtext, color = c.textSecondary) }
        Field(t("native.licences.licence")) {
            Text(l.license ?: "—", style = Boar.type.body.copy(fontSize = 14.sp), color = c.textPrimary)
            for ((name, url) in PackLicences.licenceLinks(l.license)) CopyLine(name, url)
        }
        if (l.sources.isNotEmpty()) Field(t("native.licences.sources")) {
            for (s in l.sources) {
                val count = s.documents?.let { " · " + t("native.licences.documents", "n" to "%,d".format(it)) }.orEmpty()
                Text(s.name + count, style = Boar.type.body.copy(fontSize = 14.sp), color = c.textPrimary)
                for (lic in s.licenses) Text(lic, style = Boar.type.subtext, color = c.textSecondary)
            }
        }
        l.builtAt?.let { Field(t("native.licences.built")) { Text(it, style = Boar.type["mono.sm"], color = c.textSecondary) } }
        if (l.creditLines.isNotEmpty()) Field(t("native.licences.credits")) {
            for (line in l.creditLines) Text(line, style = Boar.type.subtext, color = c.textSecondary)
        }
        Field(t("native.licences.notice")) {
            l.notice?.let { SelectionContainer { Text(it, style = Boar.type.subtext.copy(fontSize = 13.sp, lineHeight = 19.sp), color = c.textSecondary) } }
                ?: Text(t("native.licences.noNotice"), style = Boar.type.subtext, color = c.textMuted)
        }
    }
}

/** A small accent label over its lines. */
@Composable
private fun Field(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, style = Boar.type["mono.xs"], color = Boar.colors.textAccentEmerald, fontWeight = FontWeight.Bold)
        content()
    }
}

/** A licence's address: tap or press and hold copies it (About's rule: nothing opens a browser). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CopyLine(name: String, url: String) {
    val c = Boar.colors
    val ctx = LocalContext.current
    val copied = t("native.about.copied")
    val desc = t("native.about.copyAddress", "address" to url)
    val copy = remember(url) {
        {
            (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                .setPrimaryClip(android.content.ClipData.newPlainText("BOAR", url))
            team.sopa.boar.ui.Toasts.show(copied)
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).combinedClickable(onClickLabel = desc, onClick = copy, onLongClick = copy)
        .semantics(mergeDescendants = true) { contentDescription = desc }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f)) {
            Text(name, style = Boar.type.subtext, color = c.textSecondary)
            Text(url.removePrefix("https://"), style = Boar.type["mono.sm"], color = c.textAccentCyan)
        }
        team.sopa.boar.ui.PackIcon(R.drawable.ic_copy, 16.dp, c.textDim)
    }
}
