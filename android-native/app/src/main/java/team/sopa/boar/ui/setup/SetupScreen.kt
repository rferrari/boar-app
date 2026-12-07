package team.sopa.boar.ui.setup

import team.sopa.boar.engine.models.PackTopic
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import team.sopa.boar.R
import team.sopa.boar.engine.models.AssetKind
import team.sopa.boar.engine.models.Units
import team.sopa.boar.setup.AssetProgress
import team.sopa.boar.setup.IndexPhase
import team.sopa.boar.setup.SetupPackage
import team.sopa.boar.setup.SetupState
import team.sopa.boar.setup.SetupViewModel
import team.sopa.boar.ui.PackDescriptionText
import team.sopa.boar.ui.assetDescription
import team.sopa.boar.ui.assetLabel
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar
import kotlin.math.ceil
import kotlin.math.roundToLong

/** Download speed the package cards' time estimate assumes (packages.ts REFERENCE_BYTES_PER_SEC). */
private const val REFERENCE_BYTES_PER_SEC = 5_000_000L
private const val LOADING_LINES = 12

/** The five stages the stepper names; the install step covers download and index. */
private val STAGES = listOf("start", "model", "knowledge", "download", "index")

/**
 * First-run setup (port of src/ui/SetupWizardScreen.tsx): welcome, answer model, knowledge, download and index,
 * then a summary. [onSkip] is set when setup was reopened from Settings and the app already works.
 */
@Composable
fun SetupScreen(state: SetupState, vm: SetupViewModel, language: String, onLanguage: (String) -> Unit, onSkip: (() -> Unit)?, onBrowse: () -> Unit = {},
    themeId: String? = null, onTheme: (String) -> Unit = {}, onFontScale: (String) -> Unit = {}, onDone: () -> Unit) {
    var backOpen by remember { mutableStateOf(false) }
    // Step 4: the guide's pages while it downloads (SetupGuide), with the download's details a tap away.
    val guide = state.step == 4 && !state.details
    // Leaving the download (the guide's first Back, the phone's back): asks first while something is still missing.
    val leave: () -> Unit = { if (state.allPresent) vm.back() else backOpen = true }
    BackHandler(state.step > 1 || onSkip != null) {
        when {
            state.step == 4 && state.details -> vm.showDetails(false)
            guide && state.guidePage > 0 -> vm.guideBack()
            state.step == 4 && state.indexPhase == IndexPhase.BUILDING -> Unit // the index keeps going: leaving would hide it
            state.step == 4 && state.finished -> Unit
            state.step == 4 -> leave()
            state.step > 1 -> vm.back()
            else -> onSkip?.invoke()
        }
    }
    when {
        state.step == 1 -> Welcome(state, language, onLanguage, onSkip) { vm.next() }
        state.step == 2 -> ModelStep(state, vm, onBrowse)
        state.step == 3 -> PackageStep(state, vm)
        state.details -> InstallStep(state, vm, onGuide = { vm.showDetails(false) }, onDone = onDone) { backOpen = true }
        else -> SetupGuidePage(state, vm, themeId, onTheme, onFontScale, onDone, onBack = leave)
    }
    if (backOpen) {
        AlertDialog(
            onDismissRequest = { backOpen = false },
            title = { Text(t("flows.onboarding.backTitle")) },
            text = { Text(t("flows.onboarding.backBody")) },
            confirmButton = { TextButton({ backOpen = false; vm.back() }) { Text(t("flows.onboarding.goBack")) } },
            dismissButton = { TextButton({ backOpen = false }) { Text(t("flows.onboarding.stay")) } },
            containerColor = Boar.colors.bgCardElevated,
            titleContentColor = Boar.colors.textHeading,
            textContentColor = Boar.colors.textSecondary,
        )
    }
}

// --- Layout ------------------------------------------------------------------------------------------------------

/** A step: its content scrolls, the actions stay at the bottom (the mockup's footer). */
@Composable
internal fun StepScreen(footer: @Composable ColumnScope.() -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxSize().background(Boar.colors.bgTerminal).statusBarsPadding().navigationBarsPadding()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally, content = footer)
    }
}

@Composable
private fun Stepper(stage: Int) =
    StepperBar(stage, STAGES.size, t("flows.onboarding.stageOf", "n" to stage + 1, "total" to STAGES.size, "name" to t("flows.onboarding.stage.${STAGES[stage]}")))

/** The bar of [total] steps, [stage] and those before it filled, and its label ("STEP 2 OF 4 · HOW"); also the Evaluation wizard's. */
@Composable
internal fun StepperBar(stage: Int, total: Int, label: String) {
    val c = Boar.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            (0 until total).forEach { i ->
                Box(Modifier.weight(1f).height(4.dp).background(if (i <= stage) c.emerald500 else c.bgSubtle, RoundedCornerShape(2.dp)))
            }
        }
        Text(label.uppercase(), style = Boar.type.micro, color = c.textAccentEmerald, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun StepHeader(stage: Int, title: String, subtitle: String?) {
    Stepper(stage)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = Boar.type.headline, color = Boar.colors.textHeading)
        subtitle?.let { Text(it, style = Boar.type.body, color = Boar.colors.textSecondary) }
    }
}

@Composable
internal fun Card(modifier: Modifier = Modifier, background: Color = Boar.colors.bgCard, border: Color = Boar.colors.borderSubtle, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().background(background, RoundedCornerShape(16.dp)).border(1.dp, border, RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
internal fun PrimaryButton(label: String, enabled: Boolean = true, leading: Int? = null, trailing: Int? = null, onClick: () -> Unit) {
    val c = Boar.colors
    val fg = if (enabled) c.textInverse else c.textDim
    // [leading]/[trailing]: the icon pack's drawings (an arrow on Next), in the label's color (Oct 24, were "→" in the text).
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (enabled) c.emerald500 else c.bgCard)
        .clickable(enabled = enabled, onClick = onClick).padding(vertical = 15.dp, horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        leading?.let { team.sopa.boar.ui.PackIcon(it, 20.dp, fg) }
        Text(label, style = Boar.type.title, color = fg, textAlign = TextAlign.Center)
        trailing?.let { team.sopa.boar.ui.PackIcon(it, 20.dp, fg) }
    }
}

@Composable
internal fun SecondaryButton(label: String, leading: Int? = null, trailing: Int? = null, onClick: () -> Unit) {
    val c = Boar.colors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(12.dp))
        .clickable(onClick = onClick).padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
        leading?.let { team.sopa.boar.ui.PackIcon(it, 18.dp, c.textPrimary) }
        Text(label, style = Boar.type.titleSm, color = c.textPrimary, textAlign = TextAlign.Center)
        trailing?.let { team.sopa.boar.ui.PackIcon(it, 18.dp, c.textPrimary) }
    }
}

@Composable
internal fun BackLink(label: String, onClick: () -> Unit) =
    Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_arrow_back, 16.dp, Boar.colors.textMuted)
        Text(label, style = Boar.type.body, color = Boar.colors.textMuted)
    }

@Composable
internal fun Badge(label: String) {
    val c = Boar.colors
    Text(label.uppercase(), style = Boar.type.micro, color = c.textInverse, fontWeight = FontWeight.Bold,
        modifier = Modifier.background(c.emerald500, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
}

/**
 * A selectable card (OptionCard): title, a badge, the number that decides on the right, then details. [checkbox]: one of
 * several that can be ticked (the Evaluation wizard's models), a checkbox instead of the radio.
 */
@Composable
internal fun OptionCard(title: String, selected: Boolean, trailing: String?, badge: String?, onClick: () -> Unit, checkbox: Boolean = false,
                        details: @Composable ColumnScope.() -> Unit) {
    val c = Boar.colors
    val mark = if (checkbox) { if (selected) team.sopa.boar.R.drawable.ic_checkbox_on else team.sopa.boar.R.drawable.ic_checkbox_off }
        else if (selected) team.sopa.boar.R.drawable.ic_radio_on else team.sopa.boar.R.drawable.ic_radio_off
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (selected) c.emeraldBgSubtle else c.bgCard)
        .border(if (selected) 2.dp else 1.dp, if (selected) c.emeraldBorder else c.borderSubtle, RoundedCornerShape(16.dp))
        .then(if (checkbox) Modifier.toggleable(selected, role = androidx.compose.ui.semantics.Role.Checkbox) { onClick() }
            else Modifier.selectable(selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick))
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            team.sopa.boar.ui.PackIcon(mark, 20.dp, if (selected) c.textAccentEmerald else c.textDim)
            Text(title, style = Boar.type.title, color = c.textHeading, modifier = Modifier.weight(1f))
            trailing?.let { Text(it, style = Boar.type["mono.sm"], color = c.textSecondary) }
        }
        badge?.let { Badge(it) }
        details()
    }
}

@Composable
internal fun Meta(text: String, color: Color = Boar.colors.textMuted) = Text(text, style = Boar.type.subtext, color = color)

@Composable
internal fun BrandDisc(size: Int) =
    Image(painterResource(R.drawable.brand_pfp), null, Modifier.size(size.dp).clip(CircleShape))

private fun formatRam(bytes: Long): String =
    if (bytes >= 999.5 * 1024 * 1024) String.format("%.1f GB", bytes / (1024.0 * 1024 * 1024)) else "${bytes / (1024 * 1024)} MB"

internal fun minutesLeft(seconds: Long) = maxOf(1, ceil(seconds / 60.0).toInt())
private fun minutesAbout(seconds: Long) = maxOf(1, (seconds / 60.0).roundToLong().toInt())

// --- Step 1: welcome -----------------------------------------------------------------------------------------------

@Composable
private fun Welcome(state: SetupState, language: String, onLanguage: (String) -> Unit, onSkip: (() -> Unit)?, onNext: () -> Unit) {
    val c = Boar.colors
    StepScreen(footer = {
        PrimaryButton(t("flows.onboarding.start"), trailing = team.sopa.boar.R.drawable.ic_arrow_forward, onClick = onNext)
        onSkip?.let { BackLink(t("flows.onboarding.backToApp"), it) }
    }) {
        Stepper(0)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BrandDisc(56)
            Column {
                Text("boar", style = Boar.type.headline, color = c.textHeading)
                Text(t("flows.onboarding.brandSub"), style = Boar.type.caption, color = c.textAccentAmber)
            }
        }
        Card {
            Text(t("flows.onboarding.introLabel").uppercase(), style = Boar.type.micro, color = c.textAccentAmber, fontWeight = FontWeight.Bold)
            Text(t("flows.onboarding.introBody"), style = Boar.type.body, color = c.textPrimary)
        }
        Text(t("modelSetupScreen.sections.language").uppercase(), style = Boar.type.micro, color = c.textSecondary, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("en" to "English", "pt" to "Português").forEach { (id, name) ->
                val on = language == id
                Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(if (on) c.emeraldBgSubtle else c.bgCard)
                    .border(if (on) 2.dp else 1.dp, if (on) c.emeraldBorder else c.borderSubtle, RoundedCornerShape(14.dp))
                    .clickable { if (!on) onLanguage(id) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(30.dp).background(if (on) c.emerald500 else c.bgSubtle, CircleShape), contentAlignment = Alignment.Center) {
                        Text(id.uppercase(), style = Boar.type.caption, color = if (on) c.textInverse else c.textPrimary, fontWeight = FontWeight.Bold)
                    }
                    Text(name, style = Boar.type.title, color = c.textHeading)
                }
            }
        }
        Card {
            Text(t("flows.onboarding.phoneLabel").uppercase(), style = Boar.type.micro, color = c.textSecondary, fontWeight = FontWeight.Bold)
            // Measured on this phone; a value the OS doesn't give is left out, never guessed.
            listOfNotNull(
                state.totalRamBytes.takeIf { it > 0 }?.let { "phoneMemory" to formatRam(it) },
                state.freeDiskBytes.takeIf { it > 0 }?.let { "phoneFree" to Units.formatBytes(it) },
                "phoneEngine" to t("flows.onboarding.phoneEngineValue"),
            ).forEach { (key, value) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    Text(t("flows.onboarding.$key"), style = Boar.type.body, color = c.textSecondary, modifier = Modifier.weight(1f))
                    Text(value, style = Boar.type["mono.sm"], color = c.textPrimary)
                }
            }
        }
    }
}

// --- Step 2: answer model ------------------------------------------------------------------------------------------

@Composable
private fun ModelStep(state: SetupState, vm: SetupViewModel, onBrowse: () -> Unit) {
    val c = Boar.colors
    StepScreen(footer = {
        PrimaryButton(t("flows.onboarding.continue"), enabled = state.chosenId != null, trailing = team.sopa.boar.R.drawable.ic_arrow_forward) { vm.continueFromModel() }
        BackLink(t("flows.onboarding.back")) { vm.back() }
    }) {
        StepHeader(1, t("flows.onboarding.modelTitle"), t("flows.onboarding.modelSub"))
        for (m in state.models) {
            OptionCard(m.shortName, m.id == state.chosenId, Units.formatBytes(m.sizeBytes),
                when {
                    m.id == state.recommendedId -> t("flows.onboarding.recommended.${vm.tierOf(m)}")
                    vm.isPicked(m) -> t("flows.onboarding.recommended.${m.pick}")
                    else -> null
                }, { vm.choose(m.id) }) {
                // The two answer tiers have translated lines; the other catalog models carry their manifest description.
                if (m.answerTier != null) {
                    val tier = vm.tierOf(m)
                    Meta(t("flows.onboarding.tierLine.$tier"), c.textSecondary)
                } else Meta(assetDescription(m), c.textSecondary)
                if (vm.isHeavy(m)) Meta(t("flows.row.fit.thrashing"), c.textAccentAmber)
            }
        }
        val rec = state.models.firstOrNull { it.id == state.recommendedId }
        if (rec != null && vm.tierOf(rec) == "compact") Meta(t("flows.onboarding.compactWhy"), c.textSecondary)
        // The same card as Models: a model added there comes back here, listed and chosen.
        team.sopa.boar.ui.models.DiscoverGgufCard(onBrowse)
    }
}

// --- Step 3: knowledge ---------------------------------------------------------------------------------------------

@Composable
private fun PackageStep(state: SetupState, vm: SetupViewModel) {
    val c = Boar.colors
    val chosen = state.plans.firstOrNull { it.pkg == state.packageId }
    StepScreen(footer = {
        val short = chosen?.shortfallBytes ?: 0
        PrimaryButton(
            if ((chosen?.downloadBytes ?: 0) > 0) t("flows.onboarding.install", "size" to Units.formatBytesFine(chosen!!.downloadBytes))
            else t("flows.onboarding.continue"),
            enabled = chosen != null && short == 0L, trailing = team.sopa.boar.R.drawable.ic_arrow_forward,
        ) { vm.install() }
        if (short > 0) Meta(t("flows.onboarding.noSpace", "size" to Units.formatBytes(short)), c.crimson400)
        BackLink(t("flows.onboarding.back")) { vm.back() }
    }) {
        StepHeader(2, t("flows.onboarding.knowledgeTitle"), t("flows.onboarding.step2Sub"))
        for (p in state.plans) {
            OptionCard(t("flows.onboarding.package.${p.pkg.id}.name"), p.pkg == state.packageId,
                p.downloadBytes.takeIf { it > 0 }?.let { Units.formatBytes(it) },
                if (p.pkg == state.recommendedPackage) t("flows.onboarding.recommended") else null, { vm.choosePackage(p.pkg) }) {
                Text(t("flows.onboarding.package.${p.pkg.id}.body"), style = Boar.type.body, color = c.textSecondary)
                val meta = listOfNotNull(
                    if (p.downloadBytes == 0L) t("flows.onboarding.alreadyDownloaded") else null,
                    if (Units.formatBytes(p.installedBytes) != Units.formatBytes(p.downloadBytes)) t("flows.onboarding.meta.onDisk", "size" to Units.formatBytes(p.installedBytes)) else null,
                    if (p.downloadBytes > 0) t("flows.onboarding.meta.time", "minutes" to minutesAbout(p.downloadBytes / REFERENCE_BYTES_PER_SEC),
                        "speed" to Units.formatBytes(REFERENCE_BYTES_PER_SEC)) else null,
                )
                if (meta.isNotEmpty()) Meta(meta.joinToString(" · "))
                // The choice shows only when space is short: say what the bigger one really adds (the models are the same).
                if (p.pkg == SetupPackage.ENCYCLOPEDIA) Meta(t("native.setup.encyclopediaExtra", "size" to Units.formatBytes(vm.encyclopediaExtraBytes())), c.textAccentEmerald)
                if (p.shortfallBytes > 0) Meta(t("flows.onboarding.noSpace", "size" to Units.formatBytes(p.shortfallBytes)), c.crimson400)
            }
        }
        if (state.topics.isNotEmpty()) TopicPills(state, vm)
    }
}

/**
 * Topic packs as pills, title only, in the setup language (adam, Dec 7, from the portal's mockup-knowledge-packs): pick
 * any; they download with the package, and the install button's size counts them.
 */
@Composable
private fun TopicPills(state: SetupState, vm: SetupViewModel) {
    val c = Boar.colors
    Text(t("native.setup.topicsTitle").uppercase(), style = Boar.type.micro, color = c.textSecondary, fontWeight = FontWeight.Bold)
    Meta(t("native.setup.topicsSub"))
    // What the picked topics add, so the change shows even when the total rounds the same (adam, Dec 7).
    val added = state.topics.filter { it.id in state.topicIds }
    if (added.isNotEmpty()) Meta(t("native.setup.topicsAdded", "count" to added.size, "size" to Units.formatBytes(added.sumOf { it.sizeBytes })), c.textAccentEmerald)
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (a in state.topics) {
            val on = a.id in state.topicIds
            Text((if (on) "✓ " else "") + PackTopic.shortTitle(assetLabel(a)), style = Boar.type.body, color = if (on) c.textInverse else c.textPrimary,
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).background(if (on) c.emerald600 else c.bgCard)
                    .border(1.dp, if (on) c.emerald600 else c.borderDefault, RoundedCornerShape(20.dp))
                    .clickable { vm.toggleTopic(a.id) }.padding(horizontal = 14.dp, vertical = 9.dp))
        }
    }
}

// --- Step 4: download and index ------------------------------------------------------------------------------------

private enum class Category(val key: String, val icon: Int) { ANSWER("answer", team.sopa.boar.R.drawable.ic_settings_models), SEARCH("search", team.sopa.boar.R.drawable.ic_search), KNOWLEDGE("knowledge", team.sopa.boar.R.drawable.ic_settings_knowledge) }

private fun categoryOf(d: AssetProgress) = when (d.asset.kind) {
    AssetKind.LLM -> Category.ANSWER
    AssetKind.EMBEDDING -> Category.SEARCH
    else -> Category.KNOWLEDGE
}

@Composable
internal fun InstallStep(state: SetupState, vm: SetupViewModel, onGuide: () -> Unit, onDone: () -> Unit = {}, onBack: () -> Unit) {
    val c = Boar.colors
    val indexing = state.indexPhase == IndexPhase.BUILDING || state.indexPhase == IndexPhase.ERROR
    StepScreen(footer = {
        // Everything on the phone and the packs organized: Open BOAR from here too, as the guide's last page offers
        // (adam on the F3, t9 0120: the downloads view was a dead end). It follows the state, so a download that finished
        // in the background shows it on return.
        if (state.canOpen) {
            PrimaryButton(t("flows.onboarding.open"), trailing = team.sopa.boar.R.drawable.ic_arrow_forward, onClick = onDone)
            SecondaryButton(t("native.setupGuide.backToGuide"), onClick = onGuide)
        // Back to the page the user was on; the download keeps going under it.
        } else PrimaryButton(t("native.setupGuide.backToGuide"), trailing = team.sopa.boar.R.drawable.ic_arrow_forward, onClick = onGuide)
        if (!state.transferring && state.indexPhase != IndexPhase.BUILDING && !state.finished) BackLink(t("flows.onboarding.back"), onBack)
    }) {
        StepHeader(if (state.indexPhase == IndexPhase.WAITING) 3 else 4,
            t(if (indexing) "flows.onboarding.indexTitle" else "flows.onboarding.step3Title"),
            t(if (indexing) "flows.onboarding.indexSub" else "flows.onboarding.step3Sub"))

        DownloadProgress(state, vm)
    }
}

/**
 * Where the download is: the hero, the categories with their files, and the problems to fix. The install step's page,
 * and the guide's last page while setup isn't finished (adam, Dec 7: follow it there, without a button to it).
 */
@Composable
internal fun DownloadProgress(state: SetupState, vm: SetupViewModel) {
    val c = Boar.colors
    val indexing = state.indexPhase == IndexPhase.BUILDING || state.indexPhase == IndexPhase.ERROR

    // One hero: the download while files arrive, then the search index.
    val showIndexHero = indexing && state.indexTotal > 0
    if (!state.allPresent || showIndexHero) {
        val fraction = if (!state.allPresent) (if (state.totalBytes > 0) state.doneBytes.toFloat() / state.totalBytes else 0f)
            else state.indexDone.toFloat() / state.indexTotal
        Card(background = c.bgCardElevated) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    // A failure says so here, at the top (adam, Dec 7: it sat at 99% and the reason was a scroll away).
                    val failedNow = !state.allPresent && state.failed.isNotEmpty()
                    Text(t(if (failedNow) "native.setup.totalFailed" else if (!state.allPresent) "flows.onboarding.totalLabel" else "flows.onboarding.indexRow").uppercase(),
                        style = Boar.type.micro, color = if (failedNow) c.crimson400 else c.textSecondary, fontWeight = FontWeight.Bold)
                    Text("${(fraction * 100).toInt()}%", style = Boar.type["mono.lg"], color = if (failedNow) c.crimson400 else c.textHeading)
                }
                BrandDisc(52)
            }
            LinearProgressIndicator(progress = { fraction.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = c.emerald500, trackColor = c.bgSubtle)
            if (!state.allPresent && state.failed.isNotEmpty()) {
                state.failed.forEach { f -> Text("${assetLabel(f.asset)}: ${f.error}", style = Boar.type.body, color = c.crimson400, maxLines = 3) }
                PrimaryButton(t("flows.row.retry")) { vm.retry() }
            } else if (!state.allPresent) {
                val i = state.downloads.indexOfFirst { it.moving }
                if (i >= 0) Text(t("flows.onboarding.currentItem", "n" to i + 1, "total" to state.downloads.size, "name" to assetLabel(state.downloads[i].asset)),
                    style = Boar.type.body, color = c.textPrimary, maxLines = 2)
            } else if (state.indexPhase == IndexPhase.BUILDING && state.indexTitle.isNotEmpty()) {
                Text(t("flows.onboarding.indexReading", "title" to state.indexTitle), style = Boar.type.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (state.transferring || state.indexPhase == IndexPhase.BUILDING)
                Meta(t("flows.onboarding.loadingLines.l${(state.tick / 18) % LOADING_LINES + 1}"), c.textDim)
            Row(Modifier.fillMaxWidth()) {
                Meta(if (!state.allPresent) t("flows.onboarding.totalValue", "done" to Units.formatBytes(state.doneBytes), "total" to Units.formatBytes(state.totalBytes))
                    else t("flows.onboarding.indexCounter", "done" to state.indexDone, "total" to state.indexTotal), c.textSecondary)
                Spacer(Modifier.weight(1f))
                val eta = if (!state.allPresent) state.etaSeconds else state.indexEtaSeconds
                eta?.let { Meta(t("flows.onboarding.minutesLeft", "count" to minutesLeft(it)), c.textSecondary) }
            }
        }
    }

    // One row per category; a tap shows its files and, for a failed one, Try again.
    val expanded = remember { mutableStateMapOf<Category, Boolean>() }
    Card(Modifier, c.bgCard) {
        Category.entries.forEach { cat ->
            val items = state.downloads.filter { categoryOf(it) == cat }
            if (items.isEmpty()) return@forEach
            val status = when {
                items.any { it.error != null } -> "failed"
                items.all { it.done } -> "ready"
                items.any { it.moving } -> "moving"
                else -> "queued"
            }
            val tone = when (status) { "failed" -> c.crimson400; "moving" -> c.textAccentEmerald; "ready" -> c.textAccentEmerald; else -> c.textSecondary }
            val open = expanded[cat] == true
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { expanded[cat] = !open }.padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                team.sopa.boar.ui.PackIcon(when (status) { "ready" -> team.sopa.boar.R.drawable.ic_check; "failed" -> team.sopa.boar.R.drawable.ic_settings_recovery; else -> cat.icon }, 22.dp, tone)
                Text(t("flows.onboarding.category.${cat.key}"), style = Boar.type.title, color = c.textPrimary, modifier = Modifier.weight(1f))
                Text(t("flows.onboarding.categoryStatus.$status").uppercase(), style = Boar.type.micro, color = tone, fontWeight = FontWeight.Bold)
                team.sopa.boar.ui.PackIcon(if (open) team.sopa.boar.R.drawable.ic_chevron_up else team.sopa.boar.R.drawable.ic_chevron_down, 18.dp, c.textMuted)
            }
            items.firstOrNull { it.error != null }?.error?.let { Meta(it, c.crimson400) }
            if (open) items.forEach { d ->
                Row(Modifier.fillMaxWidth().padding(start = 28.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(assetLabel(d.asset), style = Boar.type.subtext, color = c.textSecondary, modifier = Modifier.weight(1f), maxLines = 2)
                    if (d.error != null) Text(t("flows.row.retry"), style = Boar.type.caption, color = c.textAccentEmerald, fontWeight = FontWeight.Bold,
                        modifier = Modifier.minimumInteractiveComponentSize().clip(RoundedCornerShape(6.dp)).clickable { vm.retry() }.padding(6.dp))
                    else Text(when {
                        d.done -> t("flows.onboarding.ready")
                        d.verifying -> t("flows.onboarding.checking")
                        d.bytesDone > 0 -> "${(d.fraction * 100).toInt()}%"
                        else -> t("flows.onboarding.queued")
                    }, style = Boar.type["mono.xs"], color = if (d.moving) c.textAccentEmerald else c.textMuted)
                }
                // A pack's description under its name, cut at 120 characters with "… more" (adam, Dec 7).
                if (d.asset.kind == AssetKind.CORPUS)
                    PackDescriptionText(d.asset, Boar.type.caption, c.textMuted, Modifier.padding(start = 28.dp, bottom = 8.dp))
            }
        }
        // The index row; while the hero shows the index it would repeat it.
        if (!showIndexHero) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                team.sopa.boar.ui.PackIcon(if (state.indexPhase == IndexPhase.ERROR) team.sopa.boar.R.drawable.ic_settings_recovery else team.sopa.boar.R.drawable.ic_pending, 22.dp,
                    if (state.indexPhase == IndexPhase.ERROR) c.crimson400 else c.textSecondary)
                Column(Modifier.weight(1f)) {
                    Text(t("flows.onboarding.indexRow"), style = Boar.type.title, color = c.textPrimary)
                    Meta(t(when (state.indexPhase) {
                        IndexPhase.WAITING -> "flows.onboarding.waitingDownloads"
                        IndexPhase.BUILDING -> "flows.onboarding.indexStarting"
                        else -> "flows.onboarding.indexFailed"
                    }), if (state.indexPhase == IndexPhase.ERROR) c.crimson400 else c.textSecondary)
                }
            }
        }
    }

    if (state.transferring || state.indexPhase == IndexPhase.BUILDING) {
        val indexOnly = state.indexPhase == IndexPhase.BUILDING && !state.transferring
        Card(background = c.amberBgSubtle, border = c.amberBorder) {
            Text("ⓘ " + t(if (indexOnly) "flows.onboarding.canLeaveTitle" else "flows.onboarding.keepOpenTitle").uppercase(),
                style = Boar.type.micro, color = c.textAccentAmber, fontWeight = FontWeight.Bold)
            Text(t(if (indexOnly) "flows.onboarding.keepOpenIndex" else "flows.onboarding.keepOpen"), style = Boar.type.body, color = c.textPrimary)
        }
    }

    if (state.failed.isNotEmpty()) {
        Card(background = c.crimsonBgSubtle, border = c.crimsonBorder) {
            Text(t("flows.onboarding.downloadFailed"), style = Boar.type.title, color = c.crimson400)
            state.failed.forEach { f -> Text("${assetLabel(f.asset)}: ${f.error}", style = Boar.type.body, color = c.textPrimary) }
            PrimaryButton(t("flows.row.retry")) { vm.retry() }
            if (state.failed.any { it.storage }) SecondaryButton(t("flows.onboarding.smallerPackage")) { vm.back() }
        }
    }

    if (state.indexPhase == IndexPhase.ERROR) {
        Card(background = c.crimsonBgSubtle, border = c.crimsonBorder) {
            Text(t("flows.onboarding.indexFailed"), style = Boar.type.title, color = c.crimson400)
            state.indexError?.let { Text(it, style = Boar.type.subtext, color = c.textSecondary) }
            PrimaryButton(t("flows.row.retry")) { vm.retryIndex() }
        }
    }

    if (state.stalled) {
        Meta(t("flows.onboarding.restartHint"), c.textSecondary)
        SecondaryButton(t("flows.onboarding.restart"), leading = team.sopa.boar.R.drawable.ic_refresh) { vm.restartDownloads() }
    }
}

// --- Done ----------------------------------------------------------------------------------------------------------

/** The summary at the end of setup: in the guide's Ready page, under its header. */
@Composable
internal fun DoneSummary(state: SetupState) {
    val c = Boar.colors
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        BrandDisc(120)
        Text(t("flows.onboarding.doneTitle"), style = Boar.type.headline, color = c.textHeading, textAlign = TextAlign.Center)
        Text(t("flows.onboarding.doneBody"), style = Boar.type.body, color = c.textSecondary, textAlign = TextAlign.Center)
    }
    val answer = state.downloads.firstOrNull { it.asset.kind == AssetKind.LLM }?.asset
    val collections = state.downloads.count { it.asset.kind == AssetKind.CORPUS }
    val rows = listOfNotNull(
        answer?.let { "doneAnswer" to it.shortName },
        if (collections > 0) "doneKnowledge" to t("flows.onboarding.doneCollections", "count" to collections, "value" to collections) else null,
        if (state.indexTotal > 0) "doneIndex" to t("flows.onboarding.doneArticles", "count" to state.indexTotal, "value" to state.indexTotal) else null,
    )
    if (rows.isNotEmpty()) Card {
        Text(t("flows.onboarding.doneSummary").uppercase(), style = Boar.type.micro, color = c.textSecondary, fontWeight = FontWeight.Bold)
        rows.forEach { (key, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Text(t("flows.onboarding.$key"), style = Boar.type.body, color = c.textSecondary, modifier = Modifier.weight(1f))
                Text(value, style = Boar.type.body, color = c.textPrimary, textAlign = TextAlign.End)
            }
        }
    }
}

@Composable
fun currentLanguage(saved: String?): String = saved ?: LocalConfiguration.current.locales[0].language.let { if (it == "pt") "pt" else "en" }

/** The tour's top line, from the same numbers as the download screen: bytes while files arrive, then the index. */
@Composable
internal fun setupProgress(state: SetupState): SetupProgress {
    val downloading = !state.allPresent
    val fraction = if (downloading) (if (state.totalBytes > 0) state.doneBytes.toFloat() / state.totalBytes else 0f)
        else if (state.indexTotal > 0) state.indexDone.toFloat() / state.indexTotal else if (state.finished) 1f else 0f
    val eta = (if (downloading) state.etaSeconds else state.indexEtaSeconds)?.let { " · " + t("flows.onboarding.minutesLeft", "count" to minutesLeft(it)) } ?: ""
    val problem = state.stalled || state.failed.isNotEmpty() || state.indexPhase == IndexPhase.ERROR
    val line = when {
        state.finished -> t("native.tour.lineReady")
        problem -> t("native.tour.linePaused")
        !downloading && state.indexTotal == 0 -> t("native.tour.linePreparing")
        downloading -> t("native.tour.lineDownloading", "pct" to (fraction * 100).toInt()) + eta
        else -> t("native.tour.lineIndexing", "done" to state.indexDone, "total" to state.indexTotal) + eta
    }
    return SetupProgress(line, fraction, state.finished, problem)
}

/** The download's line under setup's guide pages: what it's doing, how far, done, or a problem. */
data class SetupProgress(val line: String, val fraction: Float, val ready: Boolean, val problem: Boolean = false)
