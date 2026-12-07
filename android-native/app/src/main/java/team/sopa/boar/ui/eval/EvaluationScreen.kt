package team.sopa.boar.ui.eval

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import androidx.compose.foundation.lazy.itemsIndexed
import team.sopa.boar.engine.eval.BenchLevel
import team.sopa.boar.engine.eval.BenchPresets
import team.sopa.boar.engine.eval.RunMeta
import team.sopa.boar.engine.eval.Scorecard
import team.sopa.boar.eval.EvaluationState
import team.sopa.boar.eval.EvaluationViewModel
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar
import java.util.Locale
import team.sopa.boar.ui.theme.wash

internal fun formatMs(ms: Double?): String = when {
    ms == null -> "—"
    ms < 1000 -> String.format(Locale.US, "%.0fms", ms)
    else -> String.format(Locale.US, "%.1fs", ms / 1000)
}

internal fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
internal fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull == true
internal fun JsonObject.list(k: String) = (this[k] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

/**
 * The Evaluation (2.2.0, BOAR-97; vaipraonde, 27 Nov: "start a new evaluation or see saved runs ... first which models,
 * then how to evaluate, then go"): the entry (EvalHome), the wizard (EvalWizard), a run and its result (EvalRun).
 * Results save as they come.
 */
@Composable
fun EvaluationScreen(state: EvaluationState, vm: EvaluationViewModel, chatBusy: Boolean, deviceSetup: (@Composable () -> Unit)? = null,
                     onBrowse: () -> Unit = {},
                     /** ✕ on every Evaluation page: leave for the chat at once, not page by page (adam, 2 Dec). Hidden while a run goes. */
                     onExit: (() -> Unit)? = null, onClose: () -> Unit) {
    // Runs started over adb since the page was last open show up too.
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshSaved() }
    when {
        state.wizard != null -> EvalWizardScreen(state, state.wizard, vm, chatBusy, onBrowse, onExit)
        state.running || state.opened != null || state.runId != null -> EvalRunScreen(state, vm, onExit.takeIf { !state.running })
        else -> EvalHome(state, vm, onClose, deviceSetup, onExit)
    }
    ShareDialog(state, vm)
}

internal fun runDate(ms: Long): String =
    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(ms))

/** A saved run in the list: date and build, models, level and topic, how it ended. */
@Composable
internal fun SavedRunRow(run: RunMeta, current: Boolean, enabled: Boolean, score: Scorecard.RunScore? = null,
                         topics: Map<String, team.sopa.boar.engine.eval.BenchTopic> = emptyMap(),
                         /** The row's 🗑 (adam, Dec 3: "bring the delete icon to saved runs"): asks first ([DeleteRunDialog]); null: none. */
                         onDelete: (() -> Unit)? = null, onOpen: () -> Unit) {
    val pt = androidx.compose.ui.platform.LocalContext.current.resources.configuration.locales[0]?.language == "pt"
    val c = Boar.colors
    val meta = Boar.type["mono.xs"].copy(fontSize = 10.sp)
    val stateColor = when (run.state) {
        RunMeta.STATE_DONE -> c.textAccentEmerald
        RunMeta.STATE_FAILED, RunMeta.STATE_INTERRUPTED -> c.crimson400
        else -> c.amber400
    }
    Column(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f).clip(RoundedCornerShape(8.dp)).background(c.bgCardElevated)
        .border(1.dp, if (current) c.textAccentEmerald else c.borderDefault, RoundedCornerShape(8.dp))
        .clickable(enabled = enabled, onClick = onOpen).padding(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(runDate(run.createdAt), style = Boar.type.subtext, color = c.textHeading, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            // Its score, passed over checked, with the trend against the run before it (adam, Nov 28: "i miss the saved runs
            // score card"); a run that checked nothing, or didn't finish, shows its state.
            val s = score?.takeIf { it.checked > 0 && run.state == RunMeta.STATE_DONE }
            if (s != null) {
                val (arrow, color) = when (s.trend) { Scorecard.Trend.UP -> " ↑" to c.textAccentEmerald; Scorecard.Trend.DOWN -> " ↓" to c.crimson400
                    Scorecard.Trend.SAME -> " =" to c.textMuted; null -> "" to c.textAccentEmerald }
                Text(t("native.eval.saved.score", "passed" to s.passed, "checked" to s.checked) + arrow, style = Boar.type["mono.xs"], color = color, fontWeight = FontWeight.Bold,
                    modifier = Modifier.background(c.bgCard, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp))
            } else Text(t("native.eval.saved.state.${run.state}").uppercase(), style = meta.copy(fontSize = 9.sp), color = stateColor, fontWeight = FontWeight.SemiBold)
            if (onDelete != null) team.sopa.boar.ui.PackIcon(team.sopa.boar.R.drawable.ic_delete, 18.dp, c.textMuted,
                Modifier.padding(start = 6.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = enabled, onClick = onDelete).padding(4.dp),
                description = t("native.eval.saved.delete"))
        }
        // The wizard's depth names (Quick, Medium, Complete) for the level a run is recorded with.
        val preset = run.level?.let { l -> (team.sopa.boar.engine.eval.BenchDepth.entries.firstOrNull { it.level.id == l }?.let { d -> t("native.eval.depth.${d.id}") } ?: t("native.eval.level.$l")) + (BenchPresets.topicTitles(run.topics, topics, pt)?.let { " · $it" } ?: "") }
            ?: t("native.eval.saved.byHand")
        Text(listOfNotNull(preset, t("native.eval.saved.answers", "count" to run.rows), run.appVersion?.let { "BOAR $it" },
            if (run.source == "adb") t("native.eval.saved.adb") else null).joinToString(" · "), style = meta, color = c.textMuted)
        if (run.models.isNotEmpty()) Text(run.models.joinToString(", "), style = meta, color = c.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** On top of an opened saved run: which one it is, Close and Delete. */
@Composable
internal fun OpenedBar(run: RunMeta, onClose: () -> Unit, onDelete: () -> Unit) {
    val c = Boar.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t("native.eval.saved.opened", "date" to runDate(run.createdAt)), style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.Bold)
        Text(run.runId, style = Boar.type["mono.xs"].copy(fontSize = 10.sp), color = c.textDim)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Action(t("native.eval.saved.close"), onClick = onClose)
            Action(t("native.eval.saved.delete"), danger = true, onClick = onDelete)
        }
    }
}

@Composable
internal fun Chip(text: String, on: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val c = Boar.colors
    Text(text, style = Boar.type.caption, color = if (on) c.textInverse else c.textPrimary,
        modifier = Modifier.alpha(if (enabled || on) 1f else 0.5f).background(if (on) c.emerald600 else c.bgCard, RoundedCornerShape(16.dp))
            .border(1.dp, if (on) c.emerald600 else c.borderDefault, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
}

internal fun duration(seconds: Double): String {
    val s = seconds.toLong()
    return when {
        s < 60 -> "$s s"
        s < 3600 -> "${(s + 30) / 60} min"
        else -> "${s / 3600} h ${(s % 3600 + 30) / 60} min"
    }
}

/** One line per topic, passed over checked, against the previous run of the same preset; one line per model and pass. */
@Composable
internal fun ScorecardSection(card: Scorecard.Card) {
    val pt = LocalContext.current.resources.configuration.locales[0]?.language == "pt"
    val c = Boar.colors
    val meta = Boar.type["mono.xs"].copy(fontSize = 10.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(8.dp)).background(c.bgCardElevated).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t("native.eval.scorecard.title"), style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.Bold)
        card.topics.forEach { line ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // Its title (2.2.0); a topic the app no longer has (an old run's) reads "Older questions".
                Text((if (pt) line.titlePt else null) ?: line.title ?: t("native.eval.olderQuestions"), style = Boar.type.subtext, color = c.textPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(t("native.eval.scorecard.passed", "passed" to line.passed, "checked" to line.checked), style = meta, color = c.textPrimary)
                line.trend?.let { tr ->
                    val (arrow, color) = when (tr) { Scorecard.Trend.UP -> "↑" to c.textAccentEmerald; Scorecard.Trend.DOWN -> "↓" to c.crimson400; else -> "=" to c.textMuted }
                    Text("$arrow " + t("native.eval.scorecard.${tr.name.lowercase()}"), style = meta, color = color, fontWeight = FontWeight.SemiBold)
                }
            }
            Text(listOfNotNull(
                line.previousChecked?.let { t("native.eval.scorecard.was", "passed" to line.previousPassed, "checked" to it) },
                t("native.eval.scorecard.toRead", "count" to line.toRead),
            ).joinToString(" · "), style = meta, color = c.textDim)
        }
        card.models.forEach { m ->
            Text("${m.modelId} · ${m.pass}", style = Boar.type.subtext, color = c.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(t("native.eval.scorecard.model", "first" to formatMs(m.firstWordMs), "whole" to formatMs(m.wholeAnswerMs),
                "peak" to (m.peakRssBytes?.let { String.format(Locale.US, "%.2f GB", it / 1e9) } ?: "—")), style = meta, color = c.textDim)
        }
        Note(t("native.eval.scorecard.note"))
    }
}

/** SharePreview.tsx + ShareProgress.tsx: what will be sent, then each step and the outcome. */
@Composable
internal fun ShareDialog(state: EvaluationState, vm: EvaluationViewModel) {
    val d = state.sharePreview ?: return
    val c = Boar.colors
    val outcome = state.shareOutcome
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { if (!state.shareSending) vm.closeShare() },
        containerColor = c.bgCardElevated,
        title = {
            Text(when {
                outcome != null -> t("evaluation.shareProgress.title.${outcome.result.key}")
                state.shareSending -> t("evaluation.shareProgress.sendingTitle")
                else -> t("evaluation.shareTitle")
            }, style = Boar.type.title, color = c.textHeading)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!state.shareSending && outcome == null) {
                    val ram = d.ramBytes?.let { String.format(Locale.US, "%.1f GB RAM", it / 1073741824.0) }
                    listOfNotNull(
                        listOfNotNull(d.brand, d.model).joinToString(" ").ifEmpty { null },
                        "Android ${d.osVersion} (API ${d.apiLevel})",
                        team.sopa.boar.engine.eval.ShareResults.describeChipset(d),
                        team.sopa.boar.engine.eval.ShareResults.describeCores(d.coreMaxFreqKHz),
                        ram,
                        "BOAR ${vm.sharing.appVersion()}",
                        t("evaluation.shareProgress.log.prepare", "count" to state.rows.size),
                    ).forEach { Text("• $it", style = Boar.type.subtext, color = c.textPrimary) }
                }
                state.shareLog.forEach { s ->
                    val line = when {
                        s.challenge != null -> t("evaluation.shareProgress.log.challengeGot", "code" to s.challenge)
                        s.key != null -> t("evaluation.shareProgress.log.key-${s.key}")
                        s.step == team.sopa.boar.share.ResultsSharing.Step.SEND -> t("evaluation.shareProgress.log.send",
                            "size" to "${maxOf(1, (s.bytes ?: 0) / 1024)} KB", "count" to (s.rows ?: 0))
                        else -> t("evaluation.shareProgress.log.${s.step.name.lowercase()}", "count" to (s.rows ?: 0))
                    }
                    Text("› $line", style = Boar.type["mono.xs"], color = c.textSecondary)
                }
                if (outcome != null) {
                    outcome.status?.let { Text("› " + t("evaluation.shareProgress.log.status", "status" to it), style = Boar.type["mono.xs"], color = c.textSecondary) }
                    Text(t("evaluation.shareProgress.why.${outcome.result.key}"), style = Boar.type.body, color = c.textPrimary)
                    outcome.detail?.let { Text(t("evaluation.shareProgress.detail", "detail" to it), style = Boar.type["mono.xs"], color = c.textDim) }
                }
            }
        },
        confirmButton = {
            when {
                outcome != null && outcome.result.canRetry -> androidx.compose.material3.TextButton({ vm.confirmShare() }) { Text(t("evaluation.shareProgress.retry"), color = c.textAccentCyan) }
                outcome != null -> androidx.compose.material3.TextButton({ vm.closeShare() }) { Text(t("common.done"), color = c.textAccentCyan) }
                !state.shareSending -> androidx.compose.material3.TextButton({ vm.confirmShare() }) { Text(t("evaluation.shareConfirm"), color = c.textAccentCyan) }
                else -> CircularProgressIndicator(color = c.textAccentEmerald, modifier = Modifier.size(20.dp))
            }
        },
        dismissButton = {
            if (!state.shareSending && (outcome == null || outcome.result.canRetry)) androidx.compose.material3.TextButton({ vm.closeShare() }) { Text(t("common.cancel"), color = c.textSecondary) }
        },
    )
}

/** A section heading that opens and closes what follows (▸ closed, ▾ open). */
@Composable
internal fun SectionToggle(title: String, open: Boolean, onToggle: () -> Unit) {
    val c = Boar.colors
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).clickable(onClick = onToggle).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = Boar.type.subtext, color = c.textHeading, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        team.sopa.boar.ui.PackIcon(if (open) team.sopa.boar.R.drawable.ic_chevron_down else team.sopa.boar.R.drawable.ic_chevron_right, 16.dp, c.textMuted)
    }
}

/**
 * The run's progress and each model's score v1 (EvalScore: speed 60 %, reliability 25 %, sources found 15 %) from the
 * answers so far: a ring with the score and a bar per part. Speed and reliability on this phone, not correctness.
 */
@Composable
internal fun ScoreSection(state: EvaluationState, total: Int) {
    val c = Boar.colors
    val scores = remember(state.rows) { team.sopa.boar.engine.eval.EvalScore.scoreRunJson(state.rows) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(8.dp)).background(c.bgCardElevated).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(t("native.eval.score.title"), style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            val done = state.rows.size
            Text(t(if (state.running) "native.eval.score.running" else "native.eval.score.finished", "done" to done, "total" to total),
                style = Boar.type["mono.xs"], color = if (state.running) c.textAccentCyan else c.textMuted, fontWeight = FontWeight.SemiBold)
        }
        scores.forEach { ScoreRow(it) }
        if (scores.isNotEmpty()) Note(t("native.eval.score.note"))
    }
}

@Composable
internal fun ScoreRow(s: team.sopa.boar.engine.eval.EvalScore.ModelScore) {
    val c = Boar.colors
    // Real traffic-light colors for the ring only: the theme's "emerald" is gold in some themes, so a 96 looked like a warning.
    val tone = when { s.score >= 70 -> Color(0xFF22C55E); s.score >= 40 -> Color(0xFFF59E0B); else -> Color(0xFFEF4444) }
    val track = c.borderDefault
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Canvas(Modifier.size(64.dp)) {
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 6.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val inset = 3.dp.toPx()
                val arc = androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset)
                val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                drawArc(track, 0f, 360f, false, topLeft, arc, style = stroke)
                if (s.score > 0) drawArc(tone, -90f, 360f * s.score / 100f, false, topLeft, arc, style = stroke)
            }
            Text("${s.score}", color = c.textHeading, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(s.modelLabel ?: s.configId, style = Boar.type.subtext, color = c.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            PartBar(t("native.eval.score.speed"), s.speed, s.medianTokPerSec?.let { String.format(Locale.US, "%.1f tok/s", it) } ?: "—", c.cyan400)
            PartBar(t("native.eval.score.reliability"), s.reliability, t("native.eval.score.answered", "done" to s.completed, "total" to s.answers), c.emerald400)
            PartBar(t("native.eval.score.sources"), s.retrieval ?: 0.0,
                if (s.retrieval == null) t("native.eval.score.noneExpected") else t("native.eval.score.found", "hits" to s.retrievalHits, "total" to s.retrievalQuestions), c.amber400)
        }
    }
}

@Composable
internal fun PartBar(label: String, fraction: Double, value: String, color: Color) {
    val c = Boar.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, style = Boar.type["mono.xs"].copy(fontSize = 10.sp), color = c.textMuted, modifier = Modifier.weight(1f))
            Text(value, style = Boar.type["mono.xs"].copy(fontSize = 10.sp), color = c.textPrimary)
        }
        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(c.borderDefault)) {
            Box(Modifier.fillMaxWidth(fraction.toFloat().coerceIn(0f, 1f)).height(5.dp).clip(RoundedCornerShape(3.dp)).background(color))
        }
    }
}

@Composable
internal fun Note(text: String) = Text(text, style = Boar.type["mono.xs"].copy(fontSize = 10.sp), color = Boar.colors.textDim)

@Composable
internal fun RowScope.Action(label: String, enabled: Boolean = true, danger: Boolean = false, onClick: () -> Unit) {
    val c = Boar.colors
    Box(Modifier.weight(1f).alpha(if (enabled) 1f else 0.4f).clip(RoundedCornerShape(6.dp))
        .background(if (danger) c.crimsonBgSubtle else c.bgCardElevated).border(1.dp, if (danger) c.crimsonBorder else c.borderDefault, RoundedCornerShape(6.dp))
        .clickable(enabled = enabled, onClick = onClick).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(label, style = Boar.type["mono.xs"], color = if (danger) c.crimson400 else c.textAccentCyan, fontWeight = FontWeight.SemiBold)
    }
}

/** Delete a saved run? Asked from the list's 🗑 and from an opened run's Delete. */
@Composable
internal fun DeleteRunDialog(runId: String?, vm: EvaluationViewModel, onDone: () -> Unit) {
    val id = runId ?: return
    val c = Boar.colors
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDone,
        containerColor = c.bgCardElevated,
        title = { Text(t("native.eval.saved.deleteTitle"), style = Boar.type.title, color = c.textHeading) },
        text = { Text(t("native.eval.saved.deleteBody"), style = Boar.type.body, color = c.textPrimary) },
        confirmButton = { androidx.compose.material3.TextButton({ vm.delete(id); onDone() }) { Text(t("native.eval.saved.delete"), color = c.crimson400) } },
        dismissButton = { androidx.compose.material3.TextButton(onDone) { Text(t("common.cancel"), color = c.textSecondary) } },
    )
}
