package team.sopa.boar.ui.eval

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import team.sopa.boar.engine.eval.AnswerCards
import team.sopa.boar.engine.eval.Scorecard
import team.sopa.boar.eval.EvaluationState
import team.sopa.boar.eval.EvaluationViewModel
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar
import java.util.Locale

/**
 * A run going, then its result (2.2.0, BOAR-97): while it runs, a ring with "answer N of M", the model and question now
 * running, a dot per answer so far, and Stop; leaving is blocked, as before. Done (or a saved run opened from the
 * entry): the scorecard, each model's score, the answers folded, Export and Share, and Run again for a wizard's run.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun EvalRunScreen(state: EvaluationState, vm: EvaluationViewModel, onExit: (() -> Unit)? = null) {
    val c = Boar.colors
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf<String?>(null) }
    var answersOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<String?>(null) }
    // ⬇ JSONL and ⬇ CSV: the system's Save as, so the file stays on the phone (adam, fix/small-ui 4cb86f21).
    val saved: (Boolean) -> Unit = { ok -> android.widget.Toast.makeText(ctx, team.sopa.boar.ui.I18n.t(ctx, if (ok) "native.eval.fileSaved" else "native.eval.fileSaveFailed"), android.widget.Toast.LENGTH_SHORT).show() }
    val saveJsonl = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch { saved(vm.saveTo("jsonl", uri)) }
    }
    val saveCsv = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch { saved(vm.saveTo("csv", uri)) }
    }
    // "boar-eval-2026-11-30-1939.jsonl": the run's start in the phone's time, not the UTC run id (adam, 30 Nov).
    val export: (String) -> Unit = { format -> (if (format == "jsonl") saveJsonl else saveCsv).launch(team.sopa.boar.engine.eval.ExportName.of(state.runId, format)) }
    // While a run goes, Back (arrow and system back) stays and says to stop first; it used to do nothing (adam, 30 Nov).
    val stopFirst = t("native.eval.stopFirst")
    val close = {
        when (team.sopa.boar.engine.eval.RunBack.onBack(state.running)) {
            team.sopa.boar.engine.eval.RunBack.Action.STOP_FIRST -> team.sopa.boar.ui.Toasts.show(stopFirst)
            team.sopa.boar.engine.eval.RunBack.Action.LEAVE -> vm.closeOpened()
        }
    }
    // While running, the scorecard so far (adam, Nov 28: "the details when running"); done, the one with the trend.
    val live = remember(state.rows.size, state.topics) { Scorecard.of(state.rows, state.topics.associateBy { it.id }) }
    val card = state.scorecard?.takeIf { !state.running } ?: live
    BackHandler { close() }

    Column(Modifier.fillMaxSize().background(c.bgSurface).statusBarsPadding().navigationBarsPadding()) {
        team.sopa.boar.ui.PageHeader(t("evaluation.title"), { close() }, backEnabled = !state.running, onClose = onExit)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 40.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.opened?.let { run -> item { OpenedBar(run, onClose = { vm.closeOpened() }, onDelete = { confirmDelete = run.runId }) } }
            if (state.running) item { RunningCard(state, live) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.running) {
                        Action(if (state.stopping) t("evaluation.stopping") else t("evaluation.stop"), enabled = !state.stopping, danger = true) { vm.stop() }
                    } else {
                        if (state.canRunAgain && state.opened == null) Action(t("native.eval.run.again")) { vm.runAgain() }
                        if (state.runId != null) {
                            Action(t("evaluation.exportJsonl")) { export("jsonl") }
                            Action(t("evaluation.exportCsv")) { export("csv") }
                            if (vm.sharing.available) Action(if (state.sharedRunId == state.runId) t("evaluation.shared") else t("evaluation.share"),
                                enabled = state.sharedRunId != state.runId) { vm.previewShare() }
                        }
                    }
                }
            }
            if (state.running) item { Note(t("native.eval.keepScreenOn")) }
            // A Custom setup the chat doesn't have yet (wizard step 5, BOAR-82): one tap makes it the chat's.
            if (!state.running) state.setupOffer?.let { setup ->
                item {
                    val preset = team.sopa.boar.engine.TweakPreset.of(setup)?.let { " (" + t("native.tweaks.preset.${it.key}") + ")" } ?: ""
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Note(t("native.eval.run.useSetupNote", "preset" to preset))
                        Row {
                            Action(t("native.eval.run.useSetup")) {
                                // Said first: the change can unlock an avatar, whose toast then waits for this one (t9 0405).
                                team.sopa.boar.ui.Toasts.show(team.sopa.boar.ui.I18n.t(ctx, "native.eval.run.useSetupDone"))
                                vm.useSetupInChat()
                            }
                        }
                    }
                }
            }
            state.scorecard?.takeIf { !state.running }?.let { card -> item { ScorecardSection(card) } }
            if (state.running || state.rows.isNotEmpty()) item { ScoreSection(state, total = state.total) }
            state.error?.let { item { Text(t("evaluation.runFailedTitle") + ": " + it, style = Boar.type["mono.xs"], color = c.crimson400) } }
            state.savedPath?.let { path ->
                item { Note((if (state.stopped) t("evaluation.stoppedEarly") + " " else "") + t("evaluation.savedTo", "path" to path)) }
            }
            if (state.rows.isNotEmpty()) item {
                SectionToggle(t("native.eval.answersTitle", "count" to state.rows.size), answersOpen) { answersOpen = !answersOpen }
            }
            // One group per model and style, its header saying them once (adam's answer cards, 30 Nov); inside, by topic in
            // the scorecard's order (adam, Nov 28: "grouped by theme"), each card with its topic. Keyed by place: a run
            // answers the same question once per pass (Succinct, Detailed, Deep Research).
            if (answersOpen) {
                val topicLines = card.topics.associateBy { it.topic }
                AnswerCards.groups(card).forEach { g ->
                    val first = g.places.firstOrNull()?.let { state.rows.getOrNull(it) }
                    item(key = "group/${g.modelId}/${g.pass}") { GroupHeader(g, first?.str("configLabel") ?: g.modelId ?: "—") }
                    g.places.forEach { i ->
                        val r = state.rows.getOrNull(i) ?: return@forEach
                        val key = "$i/${r.str("configId")}/${r.str("queryId")}"
                        item(key = key) { AnswerRow(card, topicLines, i, r, open = expanded == key) { expanded = if (expanded == key) null else key } }
                    }
                }
            }
        }
    }
    confirmDelete?.let { id ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = c.bgCardElevated,
            title = { Text(t("native.eval.saved.deleteTitle"), style = Boar.type.title, color = c.textHeading) },
            text = { Text(t("native.eval.saved.deleteBody"), style = Boar.type.body, color = c.textPrimary) },
            confirmButton = { androidx.compose.material3.TextButton({ vm.delete(id); confirmDelete = null }) { Text(t("native.eval.saved.delete"), color = c.crimson400) } },
            dismissButton = { androidx.compose.material3.TextButton({ confirmDelete = null }) { Text(t("common.cancel"), color = c.textSecondary) } },
        )
    }
}

/**
 * The run going: a ring with "answer N of M", the model and question now, a tick per answer (passed, failed, to read),
 * and each topic's score so far (adam, Nov 28: "the details when running").
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RunningCard(state: EvaluationState, live: Scorecard.Card) {
    val c = Boar.colors
    val done = state.rows.size
    val total = state.total.coerceAtLeast(1)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.bgCardElevated).border(1.dp, c.borderDefault, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val label = t("native.eval.run.answerOf", "n" to (done + 1).coerceAtMost(total), "total" to state.total)
        Box(Modifier.size(132.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
            val track = c.borderDefault
            val tone = c.textAccentEmerald
            androidx.compose.foundation.Canvas(Modifier.size(132.dp)) {
                val stroke = androidx.compose.ui.graphics.drawscope.Stroke(width = 10.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                val inset = 5.dp.toPx()
                val arc = androidx.compose.ui.geometry.Size(size.width - 2 * inset, size.height - 2 * inset)
                val topLeft = androidx.compose.ui.geometry.Offset(inset, inset)
                drawArc(track, 0f, 360f, false, topLeft, arc, style = stroke)
                if (done > 0) drawArc(tone, -90f, 360f * done / total, false, topLeft, arc, style = stroke)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("$done", color = c.textHeading, fontWeight = FontWeight.Bold, fontSize = 30.sp)
                Text(t("native.eval.run.of", "total" to state.total), style = Boar.type["mono.xs"], color = c.textMuted)
            }
        }
        Text(label, style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.SemiBold)
        state.progress?.let { p ->
            // The topic the run picked for it: a question can be in several (t9 0405, item 1).
            val topic = team.sopa.boar.engine.eval.BenchPresets.topicFor(p.query.id, state.plan, state.topics)
            Text(listOfNotNull(p.config.label, topic?.let { topicTitle(it.title, it.titlePt) }).joinToString(" · "),
                style = Boar.type.subtext, color = c.textAccentCyan, fontWeight = FontWeight.SemiBold)
            Text(p.query.query, style = Boar.type.subtext, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (state.rows.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            state.rows.forEachIndexed { i, r ->
                val v = live.rows.getOrNull(i)?.verdict
                // Real green and red, as the score ring: the theme's "emerald" is gold in some themes.
                val color = when {
                    r.str("outcome") == "failure" -> TICK_FAIL
                    else -> when (v) {
                        Scorecard.Verdict.PASS -> TICK_PASS
                        Scorecard.Verdict.FAIL -> TICK_FAIL
                        Scorecard.Verdict.KNOWN -> c.textAccentAmber
                        else -> c.textDim
                    }
                }
                Box(Modifier.size(9.dp).clip(RoundedCornerShape(2.dp)).background(color))
            }
        }
        if (live.topics.isNotEmpty()) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            live.topics.forEach { TopicLiveLine(it) }
            Note(t("native.eval.run.ticks"))
        }
    }
}

private val TICK_PASS = androidx.compose.ui.graphics.Color(0xFF22C55E)
private val TICK_FAIL = androidx.compose.ui.graphics.Color(0xFFEF4444)

@Composable
private fun topicTitle(title: String?, titlePt: String?): String {
    val pt = LocalContext.current.resources.configuration.locales[0]?.language == "pt"
    return (if (pt) titlePt else null) ?: title ?: t("native.eval.olderQuestions")
}

/** One topic's score so far: its title, passed/checked, and how many are to read. */
@Composable
private fun TopicLiveLine(line: Scorecard.TopicLine) {
    val c = Boar.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(topicTitle(line.title, line.titlePt), style = Boar.type.subtext, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t("native.eval.scorecard.passed", "passed" to line.passed, "checked" to line.checked) +
            (if (line.toRead > 0) " · " + t("native.eval.scorecard.toRead", "count" to line.toRead) else ""), style = Boar.type["mono.xs"], color = c.textMuted)
    }
}

/** A model and style, once over its answers, with their counts: "Qwen3 1.7B · Detailed   1 passed · 1 failed · 1 known". */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun GroupHeader(g: AnswerCards.Group, model: String) {
    val c = Boar.colors
    // Wraps at Large text instead of squeezing the model's name.
    FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text("$model · ${passName(g.pass)}", style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.Bold)
        Text(t("native.eval.card.counts", "passed" to g.passed, "failed" to g.failed, "known" to g.known), style = Boar.type.subtext, color = c.textMuted,
            modifier = Modifier.align(Alignment.CenterVertically))
    }
}

@Composable
private fun passName(pass: String) = when (pass) {
    "succinct", "detailed", "deep" -> t("native.eval.card.pass.$pass")
    else -> pass
}

/**
 * One answer (adam's approved mock-up, 30 Nov: files/settings-mockup/eval-answer-cards.html): its topic small, the
 * question as the title, the answer (4 lines folded), its sources as chips, then one footer line: the verdict, first
 * word · whole answer · speed. Open: the failed checks in red, then the builder's details.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AnswerRow(card: Scorecard.Card, topics: Map<String, Scorecard.TopicLine>, i: Int, r: kotlinx.serialization.json.JsonObject, open: Boolean, onToggle: () -> Unit) {
    val c = Boar.colors
    val outcome = r.str("outcome")
    val verdict = card.rows.getOrNull(i)?.takeIf { it.queryId == r.str("queryId") }
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(c.bgCardElevated).border(1.dp, c.borderDefault, shape).clickable(onClick = onToggle)) {
        Column(Modifier.fillMaxWidth().padding(12.dp, 12.dp, 12.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            verdict?.let { v ->
                val line = topics[v.topic]
                Text(topicTitle(line?.title, line?.titlePt).uppercase(), style = Boar.type.micro, color = c.textMuted, letterSpacing = 0.6.sp)
            }
            r.str("query")?.let { q -> Text(q, style = Boar.type.body, color = c.textHeading, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            val failed = outcome == "failure" && r.str("errorMessage") != null
            Text(if (failed) r.str("errorMessage")!! else r.str("answer").orEmpty(), style = Boar.type.body, color = if (failed) c.crimson400 else c.textPrimary,
                maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis)
            val chips = if (r.bool("retrievalUsed")) AnswerCards.chips(r.list("retrievedTitles")) else emptyList()
            if (chips.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                chips.forEach { s ->
                    Text(s, style = Boar.type.micro, color = c.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.border(1.dp, c.borderDefault, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp))
                }
            }
        }
        // The footer: the verdict, then the timings. Wraps at Large text rather than cutting the badge.
        FlowRow(Modifier.fillMaxWidth().background(c.bgCard).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            verdict?.let { v -> VerdictBadge(v.verdict) }
            Text(t("native.eval.card.footer", "first" to formatMs(r.num("ttftMs")), "whole" to formatMs(r.num("totalLatencyMs")),
                "tps" to (r.num("tokPerSec")?.let { String.format(Locale.US, "%.1f", it) } ?: "—")),
                style = Boar.type.subtext, color = c.textMuted, modifier = Modifier.align(Alignment.CenterVertically))
        }
        if (open) Column(Modifier.fillMaxWidth().padding(12.dp, 8.dp, 12.dp, 10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val meta = Boar.type["mono.xs"]
            verdict?.checks?.filter { it.ok == false }?.forEach { ch -> Text("✗ ${ch.rule}: ${ch.detail}", style = meta, color = c.crimson400) }
            verdict?.toRead?.takeIf { it.isNotEmpty() }?.let { Text(it, style = meta, color = c.textMuted) }
            Text(t("native.eval.card.details", "id" to (r.str("queryId") ?: "—"), "task" to (r.str("taskType") ?: "—"),
                "residency" to (r.str("modelResidency") ?: "—"), "load" to formatMs(r.num("modelLoadMs"))) +
                (if (outcome != null && outcome != "success") " · $outcome" else ""), style = meta, color = c.textMuted)
        }
    }
}

/** "✓ Passed", "✗ Failed", "! Known issue": real green and red, as the ticks. */
@Composable
private fun VerdictBadge(v: Scorecard.Verdict) {
    val c = Boar.colors
    val color = when (v) {
        Scorecard.Verdict.PASS -> TICK_PASS
        Scorecard.Verdict.FAIL -> TICK_FAIL
        Scorecard.Verdict.KNOWN -> c.textAccentAmber
        else -> c.textMuted
    }
    Text(t("native.eval.card.badge.${v.name}"), style = Boar.type.subtext, color = color, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 2.dp))
}
