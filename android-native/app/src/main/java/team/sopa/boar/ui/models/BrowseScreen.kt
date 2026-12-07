package team.sopa.boar.ui.models

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import team.sopa.boar.engine.models.HfQuery
import team.sopa.boar.models.HfBrowser
import team.sopa.boar.models.ModelsState
import team.sopa.boar.models.ModelsViewModel
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/**
 * Hugging Face models on a page of their own, opened from the Models screen: a search with size and sort filters,
 * results that page in as the list ends, and a repo's whole GGUF files to add. Only text-generation GGUF repos BOAR
 * can run are listed (HfQuery). The network is used only while this page is open.
 */
@Composable
fun BrowseScreen(
    state: ModelsState,
    vm: ModelsViewModel,
    /** Download and Use on each added file; off in setup, which picks the added model itself. */
    rowActions: Boolean = true,
    onBack: () -> Unit,
) {
    val c = Boar.colors
    val keyboard = LocalSoftwareKeyboardController.current
    var query by rememberSaveable { mutableStateOf(state.hfQuery) }
    // Opening the page lists what's trending in the default bucket, without typing anything. A size picked on an earlier
    // visit goes back to Any: it hid a model searched by name (Mellum under 1–3B, Oct 18).
    LaunchedEffect(Unit) { if (!state.hfSearched || state.hfSize != HfQuery.Size.ANY) vm.hfBrowse(query, size = HfQuery.Size.ANY) }
    fun search() { keyboard?.hide(); vm.hfBrowse(query.trim()) }
    val list = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 3 } == true } }
    LaunchedEffect(nearEnd, state.hfNext, state.hfSearching) { if (nearEnd && state.hfNext != null && !state.hfSearching) vm.hfMore() }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(c.bgTerminal).statusBarsPadding().navigationBarsPadding().imePadding()) {
        team.sopa.boar.ui.PageHeader(t("native.browse.discoverTitle"), onBack)
        Column(Modifier.fillMaxWidth().background(c.bgSurface).padding(horizontal = 12.dp).padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BasicTextField(query, { query = it }, singleLine = true,
                    textStyle = Boar.type.body.copy(color = c.textPrimary), cursorBrush = SolidColor(c.textAccentEmerald),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { search() }),
                    modifier = Modifier.weight(1f).background(c.bgCard, RoundedCornerShape(8.dp)).padding(12.dp),
                    decorationBox = { inner -> if (query.isEmpty()) Text(t("modelBrowser.searchPlaceholder"), style = Boar.type.body, color = c.textDim); inner() })
                // Search: the pack's magnifier on the small button's own green.
                Box(Modifier.clip(RoundedCornerShape(6.dp)).background(c.emeraldBgSubtle).border(1.dp, c.emeraldBorder, RoundedCornerShape(6.dp))
                    .clickable(enabled = !state.hfSearching) { search() }.padding(horizontal = 12.dp, vertical = 7.dp)) { team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_search, 20.dp, c.textAccentEmerald) }
            }
            ChipRow(t("native.browse.size"), HfQuery.Size.entries.map { it to sizeLabel(it) }, state.hfSize) { vm.hfBrowse(query.trim(), size = it) }
            ChipRow(t("native.browse.sort"), listOf(
                HfQuery.Sort.TRENDING to t("native.browse.sortTrending"), HfQuery.Sort.DOWNLOADS to t("native.browse.sortDownloads"),
                HfQuery.Sort.LIKES to t("native.browse.sortLikes"), HfQuery.Sort.NEWEST to t("native.browse.sortNewest"),
            ), state.hfSort) { vm.hfBrowse(query.trim(), sort = it) }
            // Boar Labs' Big Boar runs a mixture of experts bigger than the phone's memory: only while it's on.
            if (team.sopa.boar.labs.LabHooks.moeFilter()) ChipRow(t("native.browse.kind"), listOf(
                false to t("native.browse.kindAll"), true to t("native.browse.kindMoe"),
            ), state.hfMoe) { vm.hfBrowse(query.trim(), moe = it) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(c.borderDefault))
        LazyColumn(state = list, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.weight(1f)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(t("native.browse.ctaNote"), style = Boar.type.subtext, color = c.textMuted)
                    state.hfError?.let { Text(t(it), style = Boar.type.subtext, color = c.crimson400) }
                    if (!state.hfSearching && state.hfError == null && state.hfSearched && state.hfResults.isEmpty() && state.hfNext == null)
                        Text(t("native.browse.empty"), style = Boar.type.body, color = c.textMuted)
                }
            }
            items(state.hfResults, key = { it.id }) { r -> RepoCard(r, state, vm, rowActions) }
            if (state.hfSearching) item { Busy(if (state.hfResults.isEmpty()) "…" else t("native.browse.more")) }
        }
    }
    if (rowActions) state.toast?.let { androidx.compose.runtime.LaunchedEffect(it) { team.sopa.boar.ui.Toasts.show(it); vm.toastShown() } }
    }
}

private fun sizeLabel(s: HfQuery.Size): String = when (s) {
    HfQuery.Size.ANY -> "≤20B"
    HfQuery.Size.UNDER_1B -> "<1B"
    HfQuery.Size.B1_3 -> "1–3B"
    HfQuery.Size.B3_6 -> "3–6B"
    HfQuery.Size.B6_9 -> "6–9B"
    HfQuery.Size.B9_20 -> "9–20B"
}

@Composable
internal fun <T> ChipRow(label: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) = ChipRow(label, options, selected, false, onSelect)

/**
 * [ChipRow] with several chips on at once (Knowledge's topics, adam Dec 7): a tap turns one on or off ([onToggle] with
 * its value); the leading [all] chip is on when none is, and a tap on it ([onToggle] null) clears them. The fill marks
 * a picked chip, with no check mark (adam, Dec 7).
 */
@Composable
internal fun <T : Any> MultiChipRow(label: String, all: String, options: List<Pair<T, String>>, selected: Set<T>, onToggle: (T?) -> Unit) {
    val c = Boar.colors
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = Boar.type.caption, color = c.textSecondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterVertically))
        for ((value, text) in listOf<Pair<T?, String>>(null to all) + options) {
            val on = if (value == null) selected.isEmpty() else value in selected
            Text(text, style = Boar.type.caption, color = if (on) c.textInverse else c.textPrimary,
                modifier = Modifier.background(if (on) c.emerald600 else c.bgCard, RoundedCornerShape(16.dp))
                    .border(1.dp, if (on) c.emerald600 else c.borderDefault, RoundedCornerShape(16.dp))
                    .selectable(on, role = androidx.compose.ui.semantics.Role.Checkbox) { onToggle(value) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

@Composable
internal fun <T> ChipRow(label: String, options: List<Pair<T, String>>, selected: T, sideways: Boolean, onSelect: (T) -> Unit) {
    val c = Boar.colors
    // [sideways] (Designer's sheet, adam Nov 11): the label above, the chips in one row that scrolls, with room at both
    // ends so the first and last chips aren't cut at the edge.
    if (sideways) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = Boar.type.caption, color = c.textSecondary, fontWeight = FontWeight.SemiBold)
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 2.dp)) {
                items(options.size) { i ->
                    val (value, text) = options[i]
                    val on = value == selected
                    Text(text, style = Boar.type.caption, color = if (on) c.textInverse else c.textPrimary, maxLines = 1,
                        modifier = Modifier.background(if (on) c.emerald600 else c.bgCard, RoundedCornerShape(16.dp))
                            .border(1.dp, if (on) c.emerald600 else c.borderDefault, RoundedCornerShape(16.dp))
                            .clickable { onSelect(value) }.padding(horizontal = 12.dp, vertical = 9.dp))
                }
            }
        }
        return
    }
    // Wraps: scrolling sideways cut the first and last chips at the edges (Large text, Oct 15).
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = Boar.type.caption, color = c.textSecondary, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.CenterVertically))
        for ((value, text) in options) {
            val on = value == selected
            Text(text, style = Boar.type.caption, color = if (on) c.textInverse else c.textPrimary,
                modifier = Modifier.background(if (on) c.emerald600 else c.bgCard, RoundedCornerShape(16.dp))
                    .border(1.dp, if (on) c.emerald600 else c.borderDefault, RoundedCornerShape(16.dp))
                    .clickable { onSelect(value) }.padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
}

@Composable
private fun RepoCard(r: HfBrowser.Repo, state: ModelsState, vm: ModelsViewModel, rowActions: Boolean) {
    val c = Boar.colors
    Column(Modifier.fillMaxWidth().background(c.bgCard, RoundedCornerShape(10.dp)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Only the header opens and closes the repo; tapping a file below doesn't collapse it.
        // A gated repo can't be downloaded without an account: it says so and doesn't open.
        Column(Modifier.fillMaxWidth().clickable(enabled = !r.gated) { vm.hfOpen(r.id) }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.id, style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.SemiBold)
            Text(listOfNotNull(r.params?.let(HfQuery::formatParams), r.architecture).joinToString(" · "), style = Boar.type.subtext, color = c.textSecondary)
            team.sopa.boar.labs.LabHooks.browseHint(r.id, r.architecture)?.let { Text(t(it), style = Boar.type.subtext, color = c.textAccentCyan) }
            if (r.gated) Text(t("native.browse.gated"), style = Boar.type.subtext, color = c.textAccentAmber)
            Text(t("modelBrowser.downloadsLikes", "downloads" to (r.downloads ?: 0), "likes" to (r.likes ?: 0)) + " · " + t("native.browse.unvetted"),
                style = Boar.type.micro, color = c.textDim)
        }
        if (state.hfOpenRepo == r.id) {
            if (state.hfBusy) Busy("…")
            else if (state.hfFiles.isEmpty()) Text(t("modelBrowser.noGgufFiles"), style = Boar.type.subtext, color = c.textMuted)
            val rec = HfQuery.recommended(state.hfFiles.map { it.filename })
            state.hfFiles.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(f.filename, style = Boar.type.subtext, color = c.textPrimary)
                        Text(listOfNotNull(formatMB(f.sizeBytes), if (f.filename == rec) t("flows.onboarding.recommended") else null,
                            if (f.sha256 == null) t("modelBrowser.noChecksum") else null).joinToString(" · "),
                            style = Boar.type.micro, color = if (f.filename == rec) c.textAccentEmerald else c.textDim)
                    }
                    FileAction(r.id, f, state, vm, rowActions)
                }
            }
        }
    }
}

/**
 * What a file row offers, following the model in Models: Add, then Download (with its progress and a cancel), then
 * Use now, then ✓ Active. A file already in the list (added before, or in BOAR's own catalog) is never added twice.
 */
@Composable
private fun FileAction(repo: String, f: HfBrowser.GgufFile, state: ModelsState, vm: ModelsViewModel, rowActions: Boolean) {
    val c = Boar.colors
    val asset = remember(repo, f) { runCatching { HfBrowser.toAsset(repo, f) }.getOrNull() }
    val item = asset?.let { a -> state.items.firstOrNull { it.id == a.id || it.filename == a.filename } }
    val row = item?.let { state.rows[it.id] }
    if (!rowActions || item == null) { SmallButton(t("modelBrowser.addButton")) { vm.hfAdd(repo, f) }; return }
    when {
        row?.downloading == true -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Busy("%.0f%%".format(row.progress * 100))
            team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_close, 18.dp, c.crimson400, Modifier.clickable { vm.cancelDownload(item) }.padding(4.dp))
        }
        row?.present != true -> Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SmallButton(t(if (row?.error != null) "catalogItemCard.retryDownload" else "catalogItemCard.downloadAsset")) { vm.download(item) }
            Text(row?.error ?: t("native.models.inYourModels"), style = Boar.type.micro, color = if (row?.error != null) c.crimson400 else c.textDim)
        }
        item.id == state.activeLlm -> Check(t("catalogItemCard.activeNote"))
        state.activating == item.id -> Busy(t("catalogItemCard.loadingModel"))
        else -> SmallButton(t("native.models.useNow"), enabled = state.activating == null) { vm.use(item) }
    }
}
