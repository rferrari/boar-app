package team.sopa.boar.ui.eval

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import team.sopa.boar.engine.eval.BenchDepth
import team.sopa.boar.engine.eval.EvalWizard
import team.sopa.boar.engine.models.Units
import team.sopa.boar.eval.EvaluationState
import team.sopa.boar.eval.EvaluationViewModel
import team.sopa.boar.ui.setup.BackLink
import team.sopa.boar.ui.setup.Meta
import team.sopa.boar.ui.setup.OptionCard
import team.sopa.boar.ui.setup.PrimaryButton
import team.sopa.boar.ui.setup.StepScreen
import team.sopa.boar.ui.setup.StepperBar
import team.sopa.boar.ui.t
import team.sopa.boar.ui.theme.Boar

/**
 * A new evaluation as a wizard (2.2.0, BOAR-97; vaipraonde, 27 Nov: "first which models, looking like the setup's model
 * picker, then how to evaluate, then go"): Models → How → Phone setup → Ready, in setup's layout, stepper and cards.
 * The state is the engine's [EvalWizard]; Back steps back, and from Models leaves the wizard.
 */
@Composable
internal fun EvalWizardScreen(state: EvaluationState, w: EvalWizard, vm: EvaluationViewModel, chatBusy: Boolean, onBrowse: () -> Unit, onExit: (() -> Unit)? = null) {
    BackHandler { vm.wizard { it.back() } }
    val stepName = t("native.eval.wizard.step.${w.step.name.lowercase()}")
    val n = w.step.ordinal
    val total = EvalWizard.Step.entries.size
    StepScreen(footer = {
        if (w.step == EvalWizard.Step.READY) {
            PrimaryButton(t("native.eval.wizard.start"), enabled = !chatBusy && state.plan != null) { vm.run() }
        } else {
            PrimaryButton(t("flows.onboarding.continue"), enabled = w.canNext, trailing = team.sopa.boar.R.drawable.ic_arrow_forward) { vm.wizard { it.next() } }
        }
        BackLink(t("flows.onboarding.back")) { vm.wizard { it.back() } }
    }) {
        // ✕ at the top of every step: out to the chat at once, not step by step (adam, 2 Dec).
        if (onExit != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { team.sopa.boar.ui.CloseButton(onExit) }
        StepperBar(n, total, t("native.eval.wizard.stepOf", "n" to n + 1, "total" to total, "name" to stepName))
        Text(t("native.eval.wizard.${w.step.name.lowercase()}.title"), style = Boar.type.headline, color = Boar.colors.textHeading)
        Text(t("native.eval.wizard.${w.step.name.lowercase()}.sub"), style = Boar.type.body, color = Boar.colors.textSecondary)
        when (w.step) {
            EvalWizard.Step.MODELS -> ModelsStep(state, w, vm, onBrowse)
            EvalWizard.Step.HOW -> HowStep(state, w, vm)
            EvalWizard.Step.SETUP -> SetupStep(w, vm)
            EvalWizard.Step.READY -> ReadyStep(state, w, chatBusy)
        }
    }
}

/** Step 1: one card per downloaded model, several can be ticked; setup's size, "recommended" and "too heavy". */
@Composable
private fun ModelsStep(state: EvaluationState, w: EvalWizard, vm: EvaluationViewModel, onBrowse: () -> Unit) {
    val c = Boar.colors
    if (state.wizardModels.isEmpty()) Meta(t("evaluation.noModels"), c.textSecondary)
    for (m in state.wizardModels) {
        OptionCard(m.label, m.id in w.models, m.sizeBytes.takeIf { it > 0 }?.let { Units.formatBytes(it) },
            if (m.recommended) t("flows.onboarding.recommended") else null, { vm.wizard { it.toggleModel(m.id) } }, checkbox = true) {
            if (m.heavy) Meta(t("flows.row.fit.thrashing"), c.textAccentAmber)
        }
    }
    team.sopa.boar.ui.models.DiscoverGgufCard(onBrowse)
}

/** Step 2: the depth as three cards with each one's expected time, then the topics as chips ("All" by default). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun HowStep(state: EvaluationState, w: EvalWizard, vm: EvaluationViewModel) {
    val c = Boar.colors
    val pt = LocalContext.current.resources.configuration.locales[0]?.language == "pt"
    BenchDepth.entries.forEach { d ->
        val planned = state.depthPlans[d]
        // Untimed Deep Research says so next to the time, so Complete doesn't read as Medium (t9 0405, item 2).
        OptionCard(t("native.eval.depth.${d.id}"), w.depth == d, planned?.let { (_, e) -> "~" + duration(e.seconds) + (if (e.untimed > 0) " " + t("native.eval.wizard.plusDeep") else "") }, null, { vm.wizard { it.setDepth(d) } }) {
            Meta(t("native.eval.depth.${d.id}.note"), c.textSecondary)
            planned?.let { (answers, e) ->
                Meta(t("native.eval.wizard.answers", "count" to answers) + (if (e.untimed > 0) ", " + t("native.eval.expected.untimed", "count" to e.untimed) else ""))
            }
        }
    }
    Text(t("native.eval.topic.title"), style = Boar.type.subtext, color = c.textHeading, fontWeight = FontWeight.Bold)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip(t("native.eval.wizard.allTopics"), w.topics.isEmpty(), true) { vm.wizard { it.allTopics() } }
        state.topics.forEach { tp -> Chip(tp.titleFor(pt), tp.id in w.topics, true) { vm.wizard { it.toggleTopic(tp.id) } } }
    }
}

/** Step 3 (BOAR-82): Auto, the chat's own setup, or Custom, a setup for this run only; the chat stays as it is. */
@Composable
private fun SetupStep(w: EvalWizard, vm: EvaluationViewModel) {
    val c = Boar.colors
    val ctx = LocalContext.current
    val services = androidx.compose.runtime.remember { team.sopa.boar.app.BoarServices.get(ctx) }
    OptionCard(t("native.eval.wizard.setup.auto"), !w.customSetup, null, t("flows.onboarding.recommended"), { vm.wizard { it.auto() } }) {
        Meta(t("native.eval.wizard.setup.autoNote"), c.textSecondary)
    }
    OptionCard(t("native.eval.wizard.setup.custom"), w.customSetup, null, null, { vm.wizardCustom() }) {
        Meta(t("native.eval.wizard.setup.customNote"), c.textSecondary)
    }
    // Custom: the engine rows, editing this run's draft (adam, Nov 28: "it started without asking me the options").
    if (w.customSetup) w.draft?.let { d ->
        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            EngineRows(services, draft = d) { next -> vm.wizard { it.editDraft { next } } }
        }
    }
}

/** Step 4: what runs (models × questions = answers), how long, keep the screen on; Start. */
@Composable
private fun ReadyStep(state: EvaluationState, w: EvalWizard, chatBusy: Boolean) {
    val c = Boar.colors
    // Topics in the app's language, as the How step shows them (CodeRabbit).
    val pt = LocalContext.current.resources.configuration.locales[0]?.language == "pt"
    val plan = state.plan
    if (plan == null) { state.error?.let { Meta(it, c.crimson400) }; return }
    Meta(t("native.eval.wizard.ready.models", "models" to plan.models.joinToString(", ") { it.label }), c.textPrimary)
    Meta(t("native.eval.wizard.ready.depth", "depth" to t("native.eval.depth.${w.depth.id}"),
        "topics" to if (w.topics.isEmpty()) t("native.eval.wizard.allTopics") else state.topics.filter { it.id in w.topics }.joinToString(", ") { it.titleFor(pt) }), c.textPrimary)
    Text(t(if (plan.models.size == 1) "native.eval.wizard.ready.sumOne" else "native.eval.wizard.ready.sum", "models" to plan.models.size, "questions" to plan.queries.size, "answers" to plan.answers),
        style = Boar.type.title, color = c.textHeading, fontWeight = FontWeight.Bold)
    state.estimate?.let { e ->
        val from = if (e.fromPrevious) t("native.eval.expected.fromPrevious", "level" to t("native.eval.depth.${w.depth.id}")) else t("native.eval.expected.fromSeed")
        Meta(t("native.eval.expected", "time" to duration(e.seconds), "answers" to plan.answers) +
            (if (e.untimed > 0) ", " + t("native.eval.expected.untimed", "count" to e.untimed) else "") + " ($from)", c.textAccentCyan)
    }
    // Custom names its preset when it is one ("Battery saver"), so Ready says what will run.
    val preset = w.setup?.let { team.sopa.boar.engine.TweakPreset.of(it) }?.let { " · " + t("native.tweaks.preset.${it.key}") } ?: ""
    Meta(t("native.eval.wizard.ready.setup." + if (w.customSetup) "custom" else "auto") + preset)
    Meta(if (chatBusy) t("evaluation.chatBusy") else t("native.eval.keepScreenOn"), if (chatBusy) c.textAccentAmber else c.textMuted)
}
