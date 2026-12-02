package team.sopa.boar.eval

import team.sopa.boar.app.safeScope

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import team.sopa.boar.app.BoarServices
import team.sopa.boar.engine.eval.BenchLevel
import team.sopa.boar.engine.eval.BenchPass
import team.sopa.boar.engine.eval.BenchPlan
import team.sopa.boar.engine.eval.BenchPreset
import team.sopa.boar.engine.eval.BenchPresets
import team.sopa.boar.engine.eval.BenchTopic
import team.sopa.boar.engine.eval.EvalConfig
import team.sopa.boar.engine.eval.EvalExport
import team.sopa.boar.engine.eval.EvalQuery
import team.sopa.boar.engine.eval.EvalSets
import team.sopa.boar.engine.eval.ModelRef
import team.sopa.boar.engine.eval.RunMeta
import team.sopa.boar.engine.eval.RunScoreCache
import team.sopa.boar.engine.eval.Scorecard
import team.sopa.boar.engine.routing.Classify
import team.sopa.boar.engine.routing.TaskType
import java.io.File

data class EvaluationState(
    val configs: List<EvalConfig.Model>? = null,
    val selected: Set<String> = emptySet(),
    val queries: List<EvalQuery> = emptyList(),
    val setVersion: String = "",
    val running: Boolean = false,
    val stopping: Boolean = false,
    val progress: DeviceEvalRunner.Progress? = null,
    val rows: List<JsonObject> = emptyList(),
    val runId: String? = null,
    val savedPath: String? = null,
    val stopped: Boolean = false,
    val error: String? = null,
    /** The share preview is open (what will be sent is listed before anything leaves the phone). */
    val sharePreview: team.sopa.boar.engine.eval.ShareResults.Device? = null,
    val shareLog: List<team.sopa.boar.share.ResultsSharing.StepInfo> = emptyList(),
    val shareSending: Boolean = false,
    val shareOutcome: team.sopa.boar.engine.eval.ShareResults.Outcome? = null,
    /** The run already shared (its button shows "Shared"). */
    val sharedRunId: String? = null,
    /** The preset's level; null: by hand (the ticked models, the default style), as before. */
    val level: BenchLevel? = null,
    /** The preset's topic ("core": the fixed 17). */
    val topic: String = BenchPresets.CORE,
    val topics: List<BenchTopic> = emptyList(),
    /** What the chosen preset runs, and how long it should take. */
    val plan: BenchPlan? = null,
    val estimate: BenchPresets.Estimate? = null,
    /** The answers expected in the run going now (or the one just made). */
    val total: Int = 0,
    val scorecard: Scorecard.Card? = null,
    /** Every run kept on the phone, newest first. */
    val saved: List<RunMeta> = emptyList(),
    /** The saved run shown, when one was opened from the list. */
    val opened: RunMeta? = null,
    /** A new evaluation's wizard while it is open (2.2.0, BOAR-97); its [plan] and [estimate] above follow it. */
    val wizard: team.sopa.boar.engine.eval.EvalWizard? = null,
    /** The wizard's model cards: the installed models, downloaded ones only (a run needs the file). */
    val wizardModels: List<WizardModel> = emptyList(),
    /** Each depth's answers and expected time for the wizard's models and topics (the How step's three cards). */
    val depthPlans: Map<team.sopa.boar.engine.eval.BenchDepth, Pair<Int, BenchPresets.Estimate>> = emptyMap(),
    /** A run made from the wizard can run again as it was. */
    val canRunAgain: Boolean = false,
    /** Each saved run's score (passed/checked) and trend against the run before it, for the entry's list (adam, Nov 28). */
    val savedScores: Map<String, Scorecard.RunScore> = emptyMap(),
    /** The run's Custom engine setup, when the chat doesn't have it yet: "Use this setup in chat" (BOAR-82). */
    val setupOffer: team.sopa.boar.engine.EngineTweaks? = null,
)

/** One model card in the wizard: its size on disk, and setup's "recommended" and "too heavy for this phone". */
data class WizardModel(val id: String, val label: String, val sizeBytes: Long, val recommended: Boolean, val heavy: Boolean)

/**
 * The Evaluation screen (EvaluationScreen.tsx): presets by level and topic or the fixed set against the chosen models,
 * saved, listed and exportable. adam, Nov 14: "i run, closed, and now, cant review? ... i could load it from
 * evaluations (for builders) page": every run is listed from files/eval, opened with its rows and scorecard, deleted.
 */
class EvaluationViewModel(app: Application) : AndroidViewModel(app) {
    private val services = BoarServices.get(app)
    private val runner = DeviceEvalRunner(app, { q -> Classify.classifyTask(q).value }, { t -> Classify.isRetrievalIrrelevant(TaskType.of(t)) })
    private val _state = MutableStateFlow(EvaluationState())
    val state: StateFlow<EvaluationState> = _state
    private var sets: EvalSets? = null
    private var installed: List<ModelRef> = emptyList()
    private var installedSizes: Map<String, Long> = emptyMap()
    /** The wizard a run was started from, for Run again. */
    private var lastWizard: team.sopa.boar.engine.eval.EvalWizard? = null
    private var topicsById: Map<String, BenchTopic> = emptyMap()
    /** Bumped by leave(): a wizard or saved run still loading when ✕ closes Evaluation is dropped, not shown on the next visit. */
    private val pageLoad = java.util.concurrent.atomic.AtomicInteger()

    init {
        safeScope.launch(Dispatchers.IO) {
            val found = runner.installedModels()
            installed = found.map { it.first }
            installedSizes = found.associate { it.first.id to it.second.length() }
            val configs = installed.map { EvalConfig.Model(it.id, it.label) }
            val s = runner.evalSets().also { sets = it }
            topicsById = runCatching { runner.topics() }.getOrDefault(emptyMap())
            val ordered = topicsById.values.sortedWith(compareBy({ if (it.id == BenchPresets.CORE) 0 else 1 }, { TOPIC_ORDER.indexOf(it.id).let { i -> if (i < 0) 99 else i } }))
            _state.update { it.copy(configs = configs, selected = configs.map { c -> c.id }.toSet(), queries = s.evalSet,
                setVersion = s.evalSet.firstOrNull()?.setVersion ?: "", topics = ordered) }
            refreshSaved()
        }
    }

    fun toggle(id: String) = _state.update { s ->
        if (s.running) s else s.copy(selected = if (id in s.selected) s.selected - id else s.selected + id)
    }

    fun setLevel(level: BenchLevel?) { if (!_state.value.running) { _state.update { it.copy(level = level) }; replan() } }
    fun setTopic(topic: String) { if (!_state.value.running) { _state.update { it.copy(topic = topic) }; replan() } }

    /** The chosen preset's plan and expected time: the last run of the same level on this phone, else the F3's medians. */
    private fun replan() {
        safeScope.launch(Dispatchers.IO) {
            val s = _state.value
            val level = s.level
            val sets = sets ?: return@launch
            if (level == null) {
                val q = topicsById[s.topic]?.let { t -> runCatching { t.queries(sets) }.getOrNull() } ?: sets.evalSet
                _state.update { it.copy(plan = null, estimate = null, queries = q) }
                return@launch
            }
            val planned = BenchPresets.plan(BenchPreset(level, listOf(s.topic)), installed, topicsById, sets)
            val plan = (planned as? BenchPresets.Planned.Ok)?.plan
            val last = runner.store.lastOfLevel(level.id)?.let { runner.store.rows(it.runId) }
            val deep = lastDeepRows()
            _state.update { it.copy(plan = plan, estimate = plan?.let { p -> BenchPresets.estimate(p, last, deepRows = deep) }, queries = plan?.queries ?: it.queries,
                error = (planned as? BenchPresets.Planned.Err)?.error) }
        }
    }

    /** New evaluation: the wizard over the installed models, the phone's recommended one ticked (as setup picks it). */
    fun newEvaluation() {
        if (_state.value.running) return
        val load = pageLoad.get()
        safeScope.launch(Dispatchers.IO) {
            val ram = runCatching { android.app.ActivityManager.MemoryInfo().also { getApplication<Application>().getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem }.getOrDefault(0L)
            val rec = team.sopa.boar.engine.models.SetupModel.recommended(services.catalog.answerModels, ram)?.id
            val catalog = services.catalog.answerModels.associateBy { it.id }
            val cards = installed.map { m ->
                val size = installedSizes[m.id] ?: 0L
                // A model setup doesn't know (bench-only, discovered) is heavy past a quarter of the RAM, as setup's rule.
                val heavy = catalog[m.id]?.let { team.sopa.boar.engine.models.SetupModel.heavyForPhone(it, ram) } ?: (ram > 0 && size > ram / 4)
                WizardModel(m.id, m.label, size, m.id == rec, heavy)
            }.sortedBy { if (it.recommended) 0 else 1 }
            _state.update { if (pageLoad.get() != load) it else it.copy(wizard = team.sopa.boar.engine.eval.EvalWizard.start(cards.map { c -> ModelRef(c.id, c.label) }, rec),
                wizardModels = cards, level = null, plan = null, estimate = null, opened = null, rows = emptyList(), runId = null, scorecard = null, error = null) }
            replanWizard()
        }
    }

    /** One change to the wizard; a change to null (Back on Models) closes it. */
    fun wizard(change: (team.sopa.boar.engine.eval.EvalWizard) -> team.sopa.boar.engine.eval.EvalWizard?) {
        val before = _state.value.wizard ?: return
        if (_state.value.running) return
        val after = change(before)
        // A change to what runs drops the plan until replanWizard() makes the new one: Start (and run()) need a plan, so
        // the old selection's plan can't run while the new one is on screen (CodeRabbit).
        val same = after != null && after.plansSameAs(before)
        _state.update { it.copy(wizard = after, plan = if (same) it.plan else null, estimate = if (same) it.estimate else null) }
        if (after != null && !same) replanWizard()
    }

    /** Phone setup › Custom: a draft that starts from the chat's setup (BOAR-82); the chat's own is not changed. */
    fun wizardCustom() = wizard { it.custom(services.settings.engineTweaks) }

    /** The wizard's plan and expected time: the last run at the same level on this phone, else typical timings. */
    private fun replanWizard() {
        safeScope.launch(Dispatchers.IO) {
            val w = _state.value.wizard ?: return@launch
            val sets = sets ?: return@launch
            val order = _state.value.wizardModels.map { ModelRef(it.id, it.label) }
            val planned = w.plan(order, topicsById, sets)
            val plan = (planned as? BenchPresets.Planned.Ok)?.plan
            val last = runner.store.lastOfLevel(w.depth.level.id)?.let { runner.store.rows(it.runId) }
            val deep = lastDeepRows()
            val depths = team.sopa.boar.engine.eval.BenchDepth.entries.mapNotNull { d ->
                val p = (w.setDepth(d).plan(order, topicsById, sets) as? BenchPresets.Planned.Ok)?.plan ?: return@mapNotNull null
                val prev = if (d == w.depth) last else runner.store.lastOfLevel(d.level.id)?.let { runner.store.rows(it.runId) }
                d to (p.answers to BenchPresets.estimate(p, prev, deepRows = deep))
            }.toMap()
            // A later change replans again: a plan for a choice no longer on screen is dropped.
            _state.update { val now = it.wizard
                if (!w.plansSameAs(now)) it
                else it.copy(plan = plan, estimate = plan?.let { p -> BenchPresets.estimate(p, last, deepRows = deep) }, depthPlans = depths,
                    error = (planned as? BenchPresets.Planned.Err)?.error?.takeIf { w.models.isNotEmpty() }) }
        }
    }

    /** The Deep Research rows of the newest saved run that has any: they time Complete's Deep Research (t9 0405, item 2). */
    private fun lastDeepRows(): List<JsonObject>? = runCatching {
        runner.store.list(active = runner.activeRunId).firstOrNull { it.state == RunMeta.STATE_DONE && BenchPass.PATH_DEEP in it.passes }
            ?.let { run -> runner.store.rows(run.runId).filter { BenchPresets.passKey(it) == BenchPass.PATH_DEEP } }
    }.getOrNull()

    fun refreshSaved() {
        safeScope.launch(Dispatchers.IO) {
            val list = runCatching { runner.store.list(active = runner.activeRunId) }.getOrDefault(emptyList())
            _state.update { it.copy(saved = list) }
            // Then each run's score, read once per run and its row count (a finished run doesn't change).
            val scores = list.filter { it.state != RunMeta.STATE_RUNNING }.mapNotNull { run ->
                runCatching { run.runId to scoreOf(run, list) }.getOrNull()
            }.toMap()
            _state.update { it.copy(savedScores = scores) }
        }
    }

    /** Keyed on the run's rows and the run it is compared with: deleting that one computes the trend again (CodeRabbit). */
    private val scoreCache = RunScoreCache<Scorecard.RunScore>()

    private fun scoreOf(run: RunMeta, all: List<RunMeta>): Scorecard.RunScore {
        val previous = runner.store.previous(run, all)
        return scoreCache.get(run, previous) {
            val prev = previous?.let { p -> Scorecard.of(runner.store.rows(p.runId), topicsById) }
            Scorecard.runScore(Scorecard.of(runner.store.rows(run.runId), topicsById), prev)
        }
    }

    fun run() {
        val s = _state.value
        val planned = s.level != null || s.wizard != null
        val plan = if (planned) s.plan else null
        if (planned && plan == null) return
        val chosen: List<EvalConfig> = plan?.models?.map { EvalConfig.Model(it.id, it.label) } ?: s.configs.orEmpty().filter { it.id in s.selected }
        if (s.running || chosen.isEmpty()) return
        val total = plan?.answers ?: (s.queries.size * chosen.size)
        // Started from the wizard: it closes, and is kept for Run again.
        s.wizard?.let { lastWizard = it }
        val runSetup = s.wizard?.setup
        _state.update { it.copy(wizard = null, canRunAgain = s.wizard != null || it.canRunAgain, setupOffer = null, running = true, stopping = false, rows = emptyList(), runId = null, savedPath = null, stopped = false, error = null,
            opened = null, scorecard = null, total = total) }
        safeScope.launch(Dispatchers.IO) {
            try {
                // One model in memory at a time: the chat's is reloaded on its next message.
                // The chat's answer and its queue stop first (validator Q-5).
                // Still answering after the wait: the run doesn't start, and says why (validator).
                check(services.stopAnswersAndWait()) { "an answer is still being written" }
                services.host.unload()
                // A topic's labs answer for this run (the plugins topic); by hand, the app's.
                runner.setLabs(plan?.labs)
                val result = runner.runConfigs(chosen, plan?.queries ?: s.queries, object : DeviceEvalRunner.Listener {
                    override fun onStart(runId: String) { refreshSaved() }
                    override fun onProgress(p: DeviceEvalRunner.Progress) = _state.update { it.copy(progress = p) }
                    override fun onRow(row: JsonObject) = _state.update { it.copy(rows = it.rows + row) }
                }, info = DeviceEvalRunner.RunInfo(plan = plan, topics = topicsById, tweaks = s.wizard?.setup))
                val card = result.scorecard ?: Scorecard.of(result.rows, topicsById)
                _state.update { it.copy(runId = result.runId, savedPath = result.file.path, stopped = result.stopped, scorecard = card,
                    setupOffer = team.sopa.boar.engine.eval.SetupForChat.offer(runSetup, services.settings.engineTweaks)) }
                if (!result.stopped) services.vault.record { f -> f.copy(evalRuns = f.evalRuns + 1) }
            } catch (e: Throwable) {
                _state.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                runner.setLabs(null)
            }
            _state.update { it.copy(running = false, stopping = false, progress = null) }
            refreshSaved()
            replan()
        }
    }

    /** Run again: the wizard as it was started, on its Ready step. */
    fun runAgain() {
        val w = lastWizard ?: return
        if (_state.value.running) return
        _state.update { it.copy(wizard = w.copy(step = team.sopa.boar.engine.eval.EvalWizard.Step.READY), plan = null, estimate = null, opened = null) }
        replanWizard()
    }

    /** Shows a saved run as right after it ran: its rows and its scorecard against the run before it. */
    fun open(runId: String) {
        if (_state.value.running) return
        val load = pageLoad.get()
        safeScope.launch(Dispatchers.IO) {
            val all = runner.store.list(active = runner.activeRunId)
            val meta = all.firstOrNull { it.runId == runId } ?: return@launch
            val rows = runner.store.rows(runId)
            val previous = runner.store.previous(meta, all)?.let { runner.store.rows(it.runId) }
            val card = Scorecard.of(rows, topicsById, previous)
            _state.update { if (pageLoad.get() != load) it else it.copy(canRunAgain = false, opened = meta, rows = rows, runId = runId, savedPath = runner.store.rowsFile(runId).path, stopped = meta.state == RunMeta.STATE_STOPPED,
                scorecard = card, total = rows.size, error = null, saved = all,
                setupOffer = team.sopa.boar.engine.eval.SetupForChat.offer(meta.tweaks, services.settings.engineTweaks)) }
        }
    }

    /** ✕: out of Evaluation from any page (adam, 2 Dec). The wizard and an opened run close, so it opens on its home next time; never while a run goes. */
    fun leave() {
        if (_state.value.running) return
        pageLoad.incrementAndGet()
        _state.update { it.copy(wizard = null) }
        closeOpened()
    }

    fun closeOpened() = _state.update { it.copy(opened = null, rows = emptyList(), runId = null, savedPath = null, scorecard = null, stopped = false, setupOffer = null) }

    /** "Use this setup in chat": the run's Custom setup becomes the chat's; the model reloads with it on the next answer. */
    fun useSetupInChat() {
        val t = _state.value.setupOffer ?: return
        services.settings.engineTweaks = t
        if (!t.isAuto) services.vault.record { f -> f.copy(tweaksChanged = true) }
        services.reloadForTweaks()
        _state.update { it.copy(setupOffer = null) }
    }

    fun delete(runId: String) {
        if (runner.activeRunId == runId) return
        safeScope.launch(Dispatchers.IO) {
            runner.store.delete(runId)
            if (_state.value.runId == runId) closeOpened()
            refreshSaved()
        }
    }

    val sharing = team.sopa.boar.share.ResultsSharing(app, services.settings)

    /** Opens the preview: nothing is sent until the user presses Share there. */
    fun previewShare() {
        if (_state.value.rows.isEmpty() || _state.value.running) return
        safeScope.launch(Dispatchers.IO) { val d = sharing.device(); _state.update { it.copy(sharePreview = d, shareLog = emptyList(), shareOutcome = null) } }
    }

    fun closeShare() = _state.update { it.copy(sharePreview = null, shareLog = emptyList(), shareOutcome = null) }

    fun confirmShare() {
        val s = _state.value
        if (s.shareSending || s.rows.isEmpty()) return
        _state.update { it.copy(shareSending = true, shareLog = emptyList(), shareOutcome = null) }
        safeScope.launch {
            val started = System.currentTimeMillis()
            val outcome = sharing.share(s.rows) { info ->
                _state.update { it.copy(shareLog = it.shareLog + info) }
                Thread.sleep(STEP_MIN_MS) // each step stays readable on a fast network (STEP_MIN_MS in the TS)
            }
            kotlinx.coroutines.delay((SHARE_MIN_MS - (System.currentTimeMillis() - started)).coerceAtLeast(0))
            _state.update { it.copy(shareSending = false, shareOutcome = outcome, sharedRunId = if (outcome.result.succeeded) s.runId else it.sharedRunId) }
            if (outcome.result.succeeded) services.vault.record { f -> f.copy(evalShares = f.evalShares + 1) }
        }
    }

    private companion object {
        const val STEP_MIN_MS = 350L
        const val SHARE_MIN_MS = 1500L
        /** The topics in t9's order (0521 item 3), after the fixed 17. */
        val TOPIC_ORDER = listOf("plugins", "problems", "howto", "research", "quick", "cards", "portuguese")
    }

    fun stop() {
        _state.update { it.copy(stopping = true) }
        runner.stop()
    }

    /**
     * Writes the results as JSONL or CSV to [uri], a file the user picked with Save as: kept on the phone, never handed
     * to the share sheet (adam, 27 Nov). A run just made or one opened. False when there is no run or the write fails.
     */
    suspend fun saveTo(format: String, uri: android.net.Uri): Boolean = withContext(Dispatchers.IO) {
        val rows = _state.value.takeIf { it.runId != null }?.rows ?: return@withContext false
        val text = if (format == "jsonl") EvalExport.jsonl(rows) else EvalExport.csv(rows)
        runCatching { getApplication<Application>().contentResolver.openOutputStream(uri)!!.use { it.write(text.toByteArray()) } }.isSuccess
    }

    override fun onCleared() {
        runner.stop()
    }
}
