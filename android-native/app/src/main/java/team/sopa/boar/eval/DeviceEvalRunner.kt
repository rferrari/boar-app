package team.sopa.boar.eval

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import team.sopa.boar.engine.CpuTopology
import team.sopa.boar.engine.EngineParams
import team.sopa.boar.engine.EngineTweaks
import team.sopa.boar.engine.LlamaSession
import team.sopa.boar.engine.answer.AnswerEvent
import team.sopa.boar.engine.answer.AnswerPipeline
import team.sopa.boar.engine.answer.AnswerRequest
import team.sopa.boar.engine.answer.Personalities
import team.sopa.boar.engine.answer.PersonalFiles
import team.sopa.boar.engine.db.NativeSqlite
import team.sopa.boar.engine.eval.BenchModels
import team.sopa.boar.engine.eval.BenchPass
import team.sopa.boar.engine.eval.BenchPlan
import team.sopa.boar.engine.eval.BenchPresets
import team.sopa.boar.engine.eval.BenchRunState
import team.sopa.boar.engine.eval.BenchTopic
import team.sopa.boar.engine.eval.DeviceEval
import team.sopa.boar.engine.eval.EmbedBench
import team.sopa.boar.engine.eval.RunManifest
import team.sopa.boar.engine.eval.RunMeta
import team.sopa.boar.engine.eval.SavedRunStore
import team.sopa.boar.engine.eval.Scorecard
import team.sopa.boar.engine.eval.EvalConfig
import team.sopa.boar.engine.eval.EvalQuery
import team.sopa.boar.engine.eval.EvalRequest
import team.sopa.boar.engine.eval.EvalRequestException
import team.sopa.boar.engine.eval.EvalSets
import team.sopa.boar.engine.eval.ModelRef
import team.sopa.boar.engine.eval.Resolved
import team.sopa.boar.engine.rag.KnowledgeBase
import team.sopa.boar.engine.rag.MeaningScan
import team.sopa.boar.engine.rag.RagPure
import team.sopa.boar.engine.rag.OpenPack
import team.sopa.boar.engine.rag.Packs
import team.sopa.boar.engine.rag.Retriever
import team.sopa.boar.engine.rag.WikiPack
import team.sopa.boar.plugins.AnswerTools
import team.sopa.boar.plugins.ToolResult
import java.io.File

/**
 * The native app's side of scripts/eval-device.mjs, byte-compatible with the Expo app's (src/eval/deviceEvalRequest.ts):
 * takes files/eval/requests/pending.json, reports in <requestId>.status.json, writes eval/<runId>.jsonl and
 * .run.json. Runs the legacy pipeline (the fixed-model answer path); adaptive routing and the "answer" pipeline
 * are reported as not supported yet. Request polling is for debug builds only (the caller checks); [runConfigs]
 * also backs the Evaluation screen.
 */
class DeviceEvalRunner(
    private val context: Context,
    /** classifyTask and isRetrievalIrrelevant, as task type names. */
    private val classify: (String) -> String,
    private val retrievalIrrelevant: (String) -> Boolean,
    private val log: (String) -> Unit = { Log.i(TAG, it) },
) {
    private val files = context.filesDir
    private val evalDir = File(files, "eval")
    private val requestsDir = File(evalDir, "requests")
    private val json = Json { prettyPrint = false }
    /** The app version on every row, so a saved or exported run says which build answered. */
    /** Tools and checks of the running request's labs; null: the app's (AnswerTools, AnswerChecks). */
    /** The run's search stages (its labs'); null: the stages of the labs switched on in the app, as the chat. */
    @Volatile private var runStages: List<team.sopa.boar.plugins.SearchStage>? = null
    @Volatile private var runLabs: Pair<List<team.sopa.boar.plugins.AnswerTool>, List<team.sopa.boar.plugins.AnswerCheck>>? = null
    /** The ids of the labs a run switched on (rows say them: a question that needs one is skipped when it's off). */
    @Volatile private var runLabIds: List<String>? = null
    /** The request's labs ask for staged answers (Boar Staged Answers); null: the app's (AnswerModes). */
    @Volatile private var runStagedRequested: Boolean? = null
    @Volatile private var runStaged: Boolean? = null
    private val appVersion: String = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?" 

    private fun asset(name: String) = context.assets.open("boar-data/$name").bufferedReader().readText()

    /** Every run kept on the phone, listed on the Evaluations page (adam, Nov 14: "i run, closed, and now, cant review?"). */
    val store = SavedRunStore(evalDir)

    /**
     * Shared storage the adb runs copy to (Android/data/<pkg>/files/eval-out): the status after every row, not only at
     * the end (t9 0521 item 6: over adb a run showed no progress). Null: nothing copied.
     */
    @Volatile var mirrorDir: File? = null

    private fun mirror(f: File) {
        val out = mirrorDir ?: return
        runCatching { if (f.isFile) f.copyTo(File(out, f.relativeTo(evalDir).path), overwrite = true) }
    }

    /**
     * Each status written, as the Engine bench's Log header reads it (t9 1425): "Finished" or "Stopped" once the run
     * ends, in place of "last line N ago". Null: nobody listens.
     */
    @Volatile var onStatus: ((BenchRunState) -> Unit)? = null
    /** Rows of the running request whose outcome isn't success. */
    @Volatile private var runFailures = 0

    private fun writeStatus(requestId: String, vararg fields: Pair<String, Any?>) {
        onStatus?.let { listen ->
            val m = fields.toMap()
            val state = m["state"] as? String ?: return@let
            val ended = state == BenchRunState.DONE || state == BenchRunState.FAILED
            val model = (m["configs"] as? List<*>)?.joinToString(", ") { it.toString().removePrefix("model:") }
            listen(BenchRunState(state, (m["completed"] as? Number)?.toInt() ?: 0, (m["total"] as? Number)?.toInt() ?: 0,
                runFailures, m["stopped"] as? Boolean ?: false, m["error"] as? String,
                if (ended) java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date()) else null,
                model = model, setup = runSetup))
        }
        requestsDir.mkdirs()
        val all = listOf<Pair<String, Any?>>("requestId" to requestId) + fields.toList() + listOf("updatedAt" to System.currentTimeMillis())
        val o = json(*all.toTypedArray())
        val f = File(requestsDir, "$requestId.status.json")
        atomicWrite(f, o.toString())
        mirror(f)
    }

    /**
     * The labs that answer and check in the next run started from the Evaluations page (a topic's, like the plugins
     * topic's); null: the labs switched on in the app. Labs this build leaves out are skipped.
     */
    fun setLabs(ids: List<String>?) {
        if (ids != null) {
            team.sopa.boar.labs.LabPrefs.init(context)
            if (team.sopa.boar.labs.LabContext.app == null) team.sopa.boar.labs.LabContext.app = context.applicationContext
        }
        val labs = ids?.filter { it != "staged" }?.mapNotNull { team.sopa.boar.labs.LabRegistry.byId(it) }
        runLabs = labs?.let { l -> l.sortedBy { team.sopa.boar.engine.routing.LabTools.slotRank(it.id) }.mapNotNull { it.answerTool } to l.mapNotNull { it.answerCheck } }
        runStages = labs?.mapNotNull { it.searchStage }
        runLabIds = labs?.map { it.id }
        runStaged = ids?.contains("staged")
    }

    /** The topic files (assets/boar-data/topics), the newest version of each, by id. */
    fun topics(): Map<String, BenchTopic> {
        val names = context.assets.list("boar-data/topics").orEmpty().toList()
        return BenchTopic.newest(names).mapNotNull { n -> runCatching { BenchTopic.parse(asset("topics/$n")) }.getOrNull() }.associateBy { it.id }
    }

    /** Waits up to [waitMs] for a request and runs it. Returns true when one ran. */
    suspend fun pollOnce(waitMs: Long): Boolean = withContext(Dispatchers.IO) {
        val pending = File(requestsDir, "pending.json")
        val until = System.currentTimeMillis() + waitMs
        while (!pending.exists()) {
            if (System.currentTimeMillis() > until) return@withContext false
            delay(1000)
        }
        val text = pending.readText()
        pending.delete()
        val request = try {
            DeviceEval.parseRequest(text)
        } catch (e: EvalRequestException) {
            writeStatus(DeviceEval.requestIdOf(text), "state" to "failed", "error" to "invalid request: ${e.message}")
            return@withContext true
        }
        run(request)
        true
    }

    /**
     * Installed language models from the catalog, in catalog order: complete files only, the app's own rule
     * (StartLoad.complete, the size the catalog names). A partial download (Qwen3-4B, X6, Nov 10) was listed and failed
     * to load as "corrupted or incomplete".
     */
    fun installedModels(): List<Pair<ModelRef, File>> {
        val catalog = team.sopa.boar.engine.models.Catalog.parse(asset("catalog.json"))
        // Then the bench-only models (bench-models.json, t9 0443): read here and nowhere else, so no user list has them.
        // distinctBy: a catalog model with a hand-added id (Llama 3.2 3B, the same file as Discover's) is listed once.
        return (BenchModels.llms(catalog, benchOnlyModels()).mapNotNull { m ->
            val f = if (m.testOnly) benchFileOf(m) else File(files, m.filename)
            if (team.sopa.boar.engine.models.StartLoad.complete(f.isFile, f.length(), m.sizeBytes)) ModelRef(m.id, m.label) to f else null
        } + discoveredModels() + labEngineModels()).distinctBy { it.first.id }
    }

    private fun benchOnlyModels() = runCatching { BenchModels.parse(asset(BenchModels.ASSET)) }
        .onFailure { log("[EVAL] ${BenchModels.ASSET}: $it") }.getOrDefault(emptyList())

    /**
     * A bench-only model's file, copied over USB: files/<filename> (run-as, a debuggable build), else the app's shared
     * folder Android/data/<pkg>/files/<filename>, which adb can write on a release build too.
     */
    private fun benchFileOf(m: team.sopa.boar.engine.models.CatalogAsset): File {
        val own = File(files, m.filename)
        if (own.isFile) return own
        return context.getExternalFilesDir(null)?.let { File(it, m.filename) } ?: own
    }

    /** Models the user added from Hugging Face (Discover GGUF models) and downloaded: evaluated like the catalog's. */
    private fun discoveredModels(): List<Pair<ModelRef, File>> = runCatching {
        val services = team.sopa.boar.app.BoarServices.get(context)
        services.catalog.models.filter { it.kind == team.sopa.boar.engine.models.AssetKind.LLM && it.id.startsWith("hf-") }.mapNotNull { a ->
            val f = services.fileOf(a)
            if (team.sopa.boar.engine.models.StartLoad.complete(f.isFile, f.length(), a.sizeBytes)) ModelRef(a.id, a.shortName) to f else null
        }
    }.getOrDefault(emptyList())

    /** Models a Labs engine brings (Big Boar's 35B), when BOAR has its own copy or one copied over USB (externalPath). */
    private fun labEngineModels(): List<Pair<ModelRef, File>> {
        // Started from BenchActivity, Boar Labs wasn't set up: without the app context Big Boar can't see its USB copy.
        if (team.sopa.boar.labs.LabContext.app == null) team.sopa.boar.labs.LabContext.app = context.applicationContext
        return team.sopa.boar.labs.LabRegistry.ALL.flatMap { it.engine?.models().orEmpty() }.mapNotNull { a ->
            val f = a.externalPath?.let(::File) ?: File(files, a.filename)
            if (team.sopa.boar.engine.models.StartLoad.complete(f.isFile, f.length(), a.sizeBytes)) ModelRef(a.id, a.label) to f else null
        }
    }

    fun evalSets(): EvalSets = EvalSets.parse(asset("eval-set.json"))

    private suspend fun run(request: EvalRequest) {
        // The language arm for this run only (t9 0420), back to what users get when it ends.
        team.sopa.boar.engine.answer.AnswerLanguage.arm = request.languageArm ?: 1
        try { runRequest(request) } finally { team.sopa.boar.engine.answer.AnswerLanguage.arm = 1 }
    }

    private suspend fun runRequest(request: EvalRequest) {
        // Every evaluation answers at the default creativity, whatever the chat's setting, so runs stay comparable.
        team.sopa.boar.engine.answer.AnswerTemperature.use(null)
        // The debug bench tools (DeviceEval.debugOnlyFields): a release build refuses them before anything runs, so none
        // is reachable there, even over adb; a request without them runs exactly as before.
        val debugOnly = DeviceEval.debugOnlyFields(request)
        if (debugOnly.isNotEmpty() && !team.sopa.boar.BuildConfig.DEBUG) {
            writeStatus(request.requestId, "state" to "failed", "error" to "${debugOnly.joinToString(", ") { "\"$it\"" }} are for debug builds only")
            return
        }
        request.embedBench?.let { cfg ->
            runCatching { runEmbedBench(request.requestId, cfg) }.onFailure { e ->
                log("[EVAL] embedBench failed: $e")
                writeStatus(request.requestId, "state" to "failed", "error" to "embedBench: ${e.message ?: e}")
            }
            return
        }
        val installed = installedModels()
        val installedIds = installed.map { it.first.id }
        if (request.pipeline == "answer") {
            writeStatus(request.requestId, "state" to "failed", "error" to "this native build runs the legacy pipeline only", "installedModels" to installedIds)
            return
        }
        val sets = evalSets()
        val resolved = DeviceEval.resolve(request, installed.map { it.first }, sets.evalSet, "Adaptive routing", sets.extraSets)
        if (resolved is Resolved.Err) {
            writeStatus(request.requestId, "state" to "failed", "error" to resolved.error, "installedModels" to installedIds)
            return
        }
        resolved as Resolved.Ok
        // A preset (adam, Nov 14): its level's models (or the request's), styles and passes, its topics' questions and labs.
        val topics = if (request.preset != null) topics() else emptyMap()
        val plan = request.preset?.let { preset ->
            val own = request.models?.takeIf { it.isNotEmpty() }?.let { resolved.configs.filterIsInstance<EvalConfig.Model>().map { c -> ModelRef(c.modelId, c.label) } }
            when (val p = BenchPresets.plan(preset, installed.map { it.first }, topics, sets, own, request.labs)) {
                is BenchPresets.Planned.Err -> { writeStatus(request.requestId, "state" to "failed", "error" to p.error, "installedModels" to installedIds); return }
                is BenchPresets.Planned.Ok -> p.plan
            }
        }
        val runConfigsList: List<EvalConfig> = plan?.models?.map { m ->
            resolved.configs.filterIsInstance<EvalConfig.Model>().firstOrNull { it.modelId == m.id } ?: EvalConfig.Model(m.id, m.label, request.engine ?: EvalConfig.BUILTIN)
        } ?: resolved.configs
        val runQueries = plan?.queries ?: resolved.queries
        val requestLabs = plan?.labs ?: request.labs
        // The request's labs: their tools and checks for this run only, whatever is switched on in the app.
        if (requestLabs != null) {
            team.sopa.boar.labs.LabPrefs.init(context)
            if (team.sopa.boar.labs.LabContext.app == null) team.sopa.boar.labs.LabContext.app = context.applicationContext
        }
        // "staged" in a request's labs still asks for Staged answers (core since Nov 12, no longer a lab).
        runStagedRequested = requestLabs?.contains("staged")
        val labs = requestLabs?.filter { it != "staged" }?.mapNotNull { id -> team.sopa.boar.labs.LabRegistry.byId(id) ?: run {
            // A topic's lab this build leaves out is skipped (its questions then fail their rule); a request's own fails the run.
            if (request.labs == null) { log("[EVAL] lab \"$id\" is not in this build: skipped"); return@mapNotNull null }
            writeStatus(request.requestId, "state" to "failed", "error" to "unknown lab \"$id\"", "installedModels" to installedIds); return
        } }
        runLabs = labs?.let { l -> l.sortedBy { team.sopa.boar.engine.routing.LabTools.slotRank(it.id) }.mapNotNull { it.answerTool } to l.mapNotNull { it.answerCheck } }
        runStages = labs?.mapNotNull { it.searchStage }
        runLabIds = labs?.map { it.id }
        runStaged = runStagedRequested
        // How search ranks: the request's "retrieval", else BALANCED (today's search). Per run, never kept on the runner.
        // "meaning-all" (debug builds) isn't a RetrievalMode: its rows say "meaning" there and "meaning-all" in searchMode.
        val retrievalMode = request.retrieval?.let { m -> team.sopa.boar.engine.rag.RetrievalMode.entries.firstOrNull { it.name.lowercase() == m } }
            ?: if (request.retrieval == DeviceEval.MEANING_ALL) team.sopa.boar.engine.rag.RetrievalMode.MEANING else team.sopa.boar.engine.rag.RetrievalMode.BALANCED
        // The debug search options (refused above in a release build); the default is the search as before.
        val search = BenchSearch(scanAll = request.retrieval == DeviceEval.MEANING_ALL, packs = request.packs, knowledgeBase = request.knowledgeBase != false)
        packProblem(request.packs)?.let { writeStatus(request.requestId, "state" to "failed", "error" to it, "installedModels" to installedIds); return }
        // The request's answer style, else the default; an unknown id fails the run.
        if (request.style != null && Personalities.parse(asset("personalities.json")).personalities.none { it.id == request.style }) {
            writeStatus(request.requestId, "state" to "failed", "error" to "unknown style \"${request.style}\"", "installedModels" to installedIds)
            return
        }
        val configs = runConfigsList.map { it.id }
        val total = plan?.answers ?: (runConfigsList.size * runQueries.size)
        writeStatus(request.requestId, "state" to "accepted", "configs" to configs, "total" to total, "completed" to 0, "installedModels" to installedIds,
            "preset" to plan?.preset?.name)
        log("[EVAL] device request ${request.requestId}: ${configs.joinToString(", ")} x ${runQueries.size} queries" + (plan?.let { " (preset ${it.preset.name})" } ?: ""))
        var completed = 0
        runFailures = 0
        var runId: String? = null
        try {
            val info = RunInfo(source = "adb", requestId = request.requestId, plan = plan, topics = topics)
            val result = runConfigs(runConfigsList, runQueries, object : Listener {
                override fun onStart(id: String) { runId = id }
                override fun onProgress(p: Progress) = writeStatus(request.requestId, "state" to "running", "configs" to configs, "total" to total,
                    "completed" to completed, "current" to "${p.config.id} / ${p.query.id}", "installedModels" to installedIds, "runId" to runId)
                override fun onRow(row: JsonObject) {
                    completed++
                    if ((row["outcome"] as? JsonPrimitive)?.content != "success") runFailures++
                    writeStatus(request.requestId, "state" to "running", "configs" to configs, "total" to total, "completed" to completed,
                        "installedModels" to installedIds, "runId" to runId)
                }
            }, retrievalMode, request.style, info, searchOnly = request.searchOnly == true, search = search, searchArm = request.searchArm)
            writeStatus(request.requestId, "state" to "done", "configs" to configs, "total" to total, "completed" to result.rows.size, "runId" to result.runId,
                "resultPath" to "files/eval/${result.runId}.jsonl", "stopped" to result.stopped, "installedModels" to installedIds,
                "scorecardPath" to "files/eval/${result.runId}.scorecard.txt", "preset" to plan?.preset?.name)
        } catch (e: Throwable) {
            writeStatus(request.requestId, "state" to "failed", "configs" to configs, "total" to total, "completed" to completed, "error" to (e.message ?: e.toString()), "installedModels" to installedIds)
            throw e
        }
    }

    class Progress(val configIndex: Int, val configCount: Int, val queryIndex: Int, val queryCount: Int, val config: EvalConfig, val query: EvalQuery)
    class RunResult(val runId: String, val rows: List<JsonObject>, val file: File, val stopped: Boolean, val scorecard: Scorecard.Card? = null)
    interface Listener {
        /** The run's id, before its first answer. */
        fun onStart(runId: String) {}
        fun onProgress(p: Progress) {}
        fun onRow(row: JsonObject) {}
    }

    /**
     * Who started a run and, for a preset, its plan: kept in <runId>.meta.json for the saved list, and on every row
     * (level, topic) so the scorecard can tell topics apart.
     */
    class RunInfo(
        val source: String = "app",
        val requestId: String? = null,
        val plan: BenchPlan? = null,
        /** The topic files, for the scorecard; empty: read them here. */
        val topics: Map<String, BenchTopic> = emptyMap(),
        /** The wizard's Custom setup for this run (BOAR-82); null: Auto, as before. The chat's own is not touched. */
        val tweaks: EngineTweaks? = null,
    )

    /** The engine setup models load with in the run going now. */
    @Volatile private var runTweaks = EngineTweaks()
    /** The run's engine setup in words (BenchRunState.setupLine), for the Bench runner. */
    @Volatile private var runSetup: String? = null

    @Volatile private var stopRequested = false
    @Volatile private var running: team.sopa.boar.engine.TextModel? = null

    /** The run going now, so the saved list doesn't call it interrupted. */
    @Volatile var activeRunId: String? = null
        private set

    /** Stops after the current answer, which is cut short and recorded as cancelled; the rows so far stay saved. */
    fun stop() {
        stopRequested = true
        running?.cancel()
    }

    /**
     * Answers every query with every configuration, one model loaded at a time, saving eval/<runId>.jsonl after each
     * row (evalHarness.runEvaluation). Used by device requests and the Evaluation screen. A preset ([RunInfo.plan]) runs
     * each of its passes (Succinct, Detailed, Deep Research) per model; otherwise one pass in [style].
     */
    suspend fun runConfigs(
        configs: List<EvalConfig>, queries: List<EvalQuery>, listener: Listener,
        retrievalMode: team.sopa.boar.engine.rag.RetrievalMode = team.sopa.boar.engine.rag.RetrievalMode.BALANCED,
        /** The answer style for every row; null is the default style, as before. Ignored by a preset. */
        style: String? = null,
        info: RunInfo = RunInfo(),
        /** Only each question's search, its sources with their scores; no answer (a device request's "searchOnly"). */
        searchOnly: Boolean = false,
        /**
         * The sources every answer reads (a device request's "searchArm", SearchArm: "D" or "S1-1000"). Null: as the
         * chat would on this phone (Settings › Read more sources on a 12 GB phone; Deep Research there).
         */
        searchArm: String? = null,
        /** The debug search options (a device request's "retrieval": "meaning-all", "packs", "knowledgeBase"); default: as before. */
        search: BenchSearch = BenchSearch(),
    ): RunResult = withContext(Dispatchers.IO) {
        stopRequested = false
        // Every run, from adb or the Evaluations page, answers at the default creativity: runs stay comparable.
        team.sopa.boar.engine.answer.AnswerTemperature.use(null)
        val runId = DeviceEval.newRunId()
        activeRunId = runId
        evalDir.mkdirs()
        val rowsFile = File(evalDir, "$runId.jsonl")
        val rows = ArrayList<JsonObject>()
        val installed = installedModels()
        val personalities = Personalities.parse(asset("personalities.json"))
        // As the chat answers by default: the default style's prompt and reminder (the small-model variant below 2 GB),
        // at that style's Auto length (Detailed 1,024); or the run's style, at its own (Personal Files 768).
        val plan = info.plan
        val passes = plan?.passes ?: listOf(BenchPass(style ?: personalities.defaultId))
        val idsOf: (BenchPass) -> Set<String>? = { p -> plan?.passQueries?.get(p.key)?.toSet() }
        val perConfig = passes.sumOf { p -> idsOf(p)?.size ?: queries.size }
        val topology = CpuTopology.read()
        // The same Auto context as the chat (contextSizeForRam).
        val totalRam = runCatching {
            android.app.ActivityManager.MemoryInfo().also { context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem
        }.getOrDefault(0L)
        // The context every model is opened with here (Auto), which Personal Files' whole parts must fit.
        runTweaks = info.tweaks ?: EngineTweaks()
        // What the Bench runner shows, read-only: an adb run loads Auto unless the request brings a setup (adam, 1 Dec).
        runSetup = BenchRunState.setupLine(runTweaks.resolve(topology, totalRam).params, runTweaks.isAuto)
        val contextSize = runTweaks.resolve(topology, totalRam).params.nCtx
        val topics = plan?.let { _ -> info.topics.ifEmpty { this@DeviceEvalRunner.topics() } }
        var meta = RunMeta(runId, System.currentTimeMillis(), appVersion, configs.mapNotNull { (it as? EvalConfig.Model)?.modelId ?: it.id },
            plan?.preset?.level?.id, plan?.preset?.topics.orEmpty(), plan?.preset?.topics.orEmpty().mapNotNull { t -> topics?.get(t)?.let { t to it.version } }.toMap(),
            passes.map { it.key }, info.source, info.requestId, tweaks = info.tweaks)
        fun saveMeta(m: RunMeta) { meta = m; store.writeMeta(m); mirror(store.metaFile(runId)) }
        // Opened only now, after the run's setup, so a failure there has nothing to close.
        val retrieval = openRetrieval(topology, search)
        // Each question is a new conversation: no earlier chat turn reaches the stages.
        team.sopa.boar.plugins.PipelineStages.userTurns = emptyList()
        retrieval?.stages = { (runStages ?: team.sopa.boar.plugins.PipelineStages.search()).map { st -> { q, c, k -> st.process(q, c, k) } } }
        // The search (and the app's packs it holds) closes even when the run fails before its own try below.
        try {
            saveMeta(meta)
            // What the run ran on (RunManifest): eval-index.mjs compares only runs that match, and the conditions travel with the rows.
            runCatching {
                writeManifest(runId, configs, installed, passes.map { it.key }, queries.map { it.setVersion }.distinct(), retrieval, totalRam).also(::mirror)
            }.onFailure { log("[EVAL] manifest not written: ${it.message}") }
            listener.onStart(runId)
        } catch (e: Throwable) {
            retrieval?.close()
            throw e
        }
        try {
            run@ for ((ci, config) in configs.withIndex()) {
                var session: team.sopa.boar.engine.TextModel? = null
                var loadMs = 0.0
                var residency = "cold"
                var qi = 0
                try {
                    for (pass in passes) for (q in queries) {
                        if (idsOf(pass)?.contains(q.id) == false) continue
                        if (stopRequested) break@run
                        val runStyle = pass.style
                        // A question about the imported files is answered from them alone, as in the chat (FileQuestion).
                        val fileQuestion = runCatching { retrieval?.retriever?.ownFiles()?.let { team.sopa.boar.engine.rag.FileQuestion.of(q.query, it) } }.getOrNull() ?: team.sopa.boar.engine.rag.FileQuestion.None
                        val personal = fileQuestion.readsFiles
                        val maxTokens = team.sopa.boar.engine.settings.AppSettings.autoMaxTokens(runStyle).let { if (personal) minOf(it, team.sopa.boar.engine.settings.AppSettings.AUTO_MAX_TOKENS_FILES) else it }
                        val current = "${config.id} / ${pass.key} / ${q.id}"
                        listener.onProgress(Progress(ci, configs.size, qi++, perConfig, config, q))
                        atomicWrite(File(evalDir, "$runId.run.json"), json(
                            "runId" to runId, "configs" to configs.map { it.id }, "queries" to queries.map { it.id }, "current" to current,
                        ).toString())
                        retrieval?.probe?.reset()
                        val startReading = screenAndHeat()
                        val row = when (config) {
                            is EvalConfig.Adaptive -> failureRow(runId, config, q, runStyle, maxTokens, "adaptive routing is not in the native build yet")
                            is EvalConfig.Model -> {
                                if (session == null) {
                                    val file = installed.firstOrNull { it.first.id == config.modelId }?.second
                                    val t0 = System.nanoTime()
                                    session = file?.let { load(config, it, topology, totalRam) }
                                    loadMs = (System.nanoTime() - t0) / 1e6
                                } else {
                                    residency = "resident"
                                    loadMs = 0.0
                                }
                                val s = session
                                if (s == null) failureRow(runId, config, q, runStyle, maxTokens, "model failed to load")
                                else if (searchOnly) searchRow(retrieval, runId, config, q, runStyle, maxTokens, residency, loadMs, retrievalMode)
                                else {
                                    running = s
                                    // Said before the answer, so the bench screen shows what it's doing during a long one (adam, Nov 12).
                                    log("[EVAL] ${q.id}: answering on ${config.modelId} (${pass.key})…")
                                    val small = (installed.firstOrNull { it.first.id == config.modelId }?.second?.length() ?: Long.MAX_VALUE) < team.sopa.boar.engine.answer.Personalities.SMALL_MODEL_BYTES
                                    // The chat's short-answer rules too: small talk, health and seed-phrase questions answer in
                                    // Succinct, and small talk at Succinct's length (ShortAnswer, ChatViewModel).
                                    val style = if (team.sopa.boar.engine.routing.ShortAnswer.reason(runStyle, q.query, null) != null) "succinct" else runStyle
                                    val (systemPrompt, styleReminder) = personalities.promptFor(style, null, small)
                                    val limit = if (team.sopa.boar.engine.routing.ShortAnswer.isSmallTalk(q.query)) minOf(maxTokens, team.sopa.boar.engine.settings.AppSettings.AUTO_MAX_TOKENS) else maxTokens
                                    val r = if (pass.deep && fileQuestion == team.sopa.boar.engine.rag.FileQuestion.None) deepRow(s, retrieval, runId, config, q, style, systemPrompt, limit, residency, loadMs, retrievalMode,
                                        searchArm ?: team.sopa.boar.engine.answer.SearchArm.forDeepResearch(totalRam, contextSize))
                                    else answerRow(s, retrieval, runId, config, q, style, systemPrompt, styleReminder, limit, residency, loadMs, retrievalMode,
                                        if (personal) contextSize else null, fileQuestion,
                                        // A question about the files sends the user's parts whole: no arm.
                                        // Read more sources as the chat decides it (the Detailed style), unless the request names the arm; every row says it.
                                        if (personal) null else searchArm ?: team.sopa.boar.engine.answer.SearchArm.forChat(style, totalRam, contextSize))
                                    running = null
                                    if (stopRequested) JsonObject(r + ("outcome" to JsonPrimitive("cancelled"))) else r
                                }
                            }
                        }
                        // Every row says the pass's style, whatever the question answered in (personalityId); a preset's
                        // rows also say its level and the question's topic.
                        val extra = listOfNotNull(
                            "style" to JsonPrimitive(runStyle),
                            plan?.let { "level" to JsonPrimitive(it.preset.level.id) },
                            plan?.topicOf?.get(q.id)?.let { "topic" to JsonPrimitive(it) },
                            plan?.topicOf?.get(q.id)?.let { t -> topics?.get(t)?.let { "topicVersion" to JsonPrimitive(it.version) } },
                            runLabIds?.let { ids -> "labsOn" to kotlinx.serialization.json.JsonArray(ids.map { JsonPrimitive(it) }) },
                        ) + validityFields(startReading) + retrieval?.probeFields().orEmpty()
                        val styled = JsonObject(row + extra)
                        rows += styled
                        atomicWrite(rowsFile, rows.joinToString("") { it.toString() + "\n" })
                        mirror(rowsFile)
                        saveMeta(meta.copy(rows = rows.size))
                        listener.onRow(styled)
                        log("[EVAL] ${q.id}: ${styled["outcome"]} ${styled["tokPerSec"] ?: ""}")
                    }
                } finally {
                    running = null
                    session?.close()
                }
            }
            File(evalDir, "$runId.run.json").delete()
            // The scorecard (t9 0521 item 4), against the last run of the same level and topics; kept as text for adb.
            val all = store.list(active = runId)
            val previous = store.previous(meta, all)?.let { store.rows(it.runId) }
            val card = runCatching { Scorecard.of(rows, topics ?: info.topics.ifEmpty { this@DeviceEvalRunner.topics() }, previous) }.getOrNull()
            card?.let { c ->
                val f = File(evalDir, "$runId.scorecard.txt")
                atomicWrite(f, Scorecard.text(c))
                mirror(f)
                Scorecard.text(c).lines().filter { it.isNotBlank() }.forEach { log("[EVAL] score $it") }
            }
            saveMeta(meta.copy(state = if (stopRequested) RunMeta.STATE_STOPPED else RunMeta.STATE_DONE, rows = rows.size, finishedAt = System.currentTimeMillis()))
            RunResult(runId, rows, rowsFile, stopRequested, card)
        } catch (e: Throwable) {
            runCatching { saveMeta(meta.copy(state = RunMeta.STATE_FAILED, rows = rows.size, finishedAt = System.currentTimeMillis(), error = e.message ?: e.toString())) }
            throw e
        } finally {
            activeRunId = null
            retrieval?.close()
        }
    }

    /**
     * A Deep Research row (the complete level's research topic; adam, Nov 14): DeepResearch as the chat runs it, the
     * write-up in the question's language. Same fields as [answerRow], path "deep"; ttftMs is the write-up's first word.
     */
    private suspend fun deepRow(
        s: team.sopa.boar.engine.TextModel, retrieval: Retrieval?, runId: String, config: EvalConfig.Model, q: EvalQuery, personalityId: String,
        systemPrompt: String, maxTokens: Int, residency: String, loadMs: Double, mode: team.sopa.boar.engine.rag.RetrievalMode,
        /** The sources each sub-question reads (SearchArm): S1-1000 on a 12 GB phone, as the chat's Deep Research. */
        arm: String,
    ): JsonObject {
        val params = mode.params()
        val tweaks = runTweaks
        val peak = PeakRss().apply { start() }
        val start = System.nanoTime()
        var firstToken = 0L
        var tokens = 0
        var result: team.sopa.boar.engine.answer.ResearchResult? = null
        var error: String? = null
        try {
            result = team.sopa.boar.engine.answer.DeepResearch(team.sopa.boar.engine.answer.SessionEngine(s),
                { query, k -> retrieval?.search(query, k, params) ?: emptyList() }, tweaks::stageTimeoutMs, tweaks::writeUpTimeoutMs,
                moreSources = retrieval?.moreOfArticle?.researchFor(arm))
                .run(q.query, systemPrompt, null, maxTokens,
                    onToken = { tokens++; if (firstToken == 0L) firstToken = System.nanoTime() },
                    shouldStop = { stopRequested },
                    answerLanguage = team.sopa.boar.engine.answer.AnswerLanguage.line(team.sopa.boar.engine.answer.AnswerLanguage.of(q.query), withSources = true))
        } catch (e: Throwable) {
            error = e.message ?: e.toString()
        }
        val end = System.nanoTime()
        val peakRss = peak.stop()
        val r = result
        val answer = r?.answer.orEmpty()
        val outcome = if (error == null && answer.isNotBlank()) "success" else "failure"
        val ttftMs = if (firstToken > 0) (firstToken - start) / 1e6 else null
        val genLatency = if (firstToken > 0) (end - firstToken) / 1e6 else null
        val titles = r?.citations?.map { it.title } ?: emptyList()
        val taskType = classify(q.query)
        val m = r?.metrics
        return json(
            "modelId" to config.modelId, "taskType" to taskType, "adaptiveRoutingUsed" to false,
            "reasonCodes" to DeviceEval.fixedPlanReasonCodes(!retrievalIrrelevant(taskType), config.modelId),
            "retrievalUsed" to titles.isNotEmpty(), "modelSwitches" to 0, "crossMessageModelSwitch" to false,
            "modelResidency" to residency, "modelLoadMs" to loadMs, "ttftMs" to ttftMs, "generationLatencyMs" to genLatency,
            "totalLatencyMs" to (end - start) / 1e6, "tokensGenerated" to tokens, "tokPerSec" to DeviceEval.tokensPerSecond(tokens, genLatency),
            "peakRssBytes" to peakRss, "outcome" to outcome, "errorMessage" to (error ?: if (outcome == "failure") "empty answer" else null),
            "runId" to runId, "evalSetVersion" to q.setVersion,
            "promptTokens" to m?.promptTokensDecoded, "promptMs" to m?.prefillMs, "predictedTokens" to m?.generatedTokens, "predictedMs" to m?.decodeMs,
            "configId" to config.id, "configLabel" to config.label, "personalityId" to personalityId, "maxTokens" to maxTokens,
            "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to answer, "promptFormat" to if (s.hasChatTemplate) "chat-template" else "plain",
            "retrievedTitles" to titles, "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, titles),
            "fileSources" to r?.citations.orEmpty().filter { it.collectionId != null }.map { it.title },
            "timedOut" to (r?.timedOut == true), "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion,
            "inferenceEngine" to config.engine, "retrievalMode" to mode.name.lowercase(),
            "path" to BenchPass.PATH_DEEP, "subQuestions" to r?.subQuestions,
            "searchArm" to arm,
        )
    }

    /**
     * The debug search options for one run (a device request's "retrieval": "meaning-all", "packs", "knowledgeBase";
     * debug builds only, runRequest refuses them in a release build). The default is the search as before.
     */
    class BenchSearch(
        /** "retrieval": "meaning-all": brute force over every chunk of the loaded format-1 packs ([MeaningScan]). */
        val scanAll: Boolean = false,
        /** Only these corpus packs load (file names without ".sqlite"); null: all of them. */
        val packs: List<String>? = null,
        /** False: an empty knowledge base, so the packs are the only library. */
        val knowledgeBase: Boolean = true,
    )

    /**
     * One row's search timings and free memory (debug builds only): the question's embedding, every embedding and
     * search call, and MemAvailable right before each search. Reset before each row; the calls run one at a time.
     */
    private class SearchProbe {
        var questionEmbedMs: Double? = null
        var embedMs = 0.0
        var embedCalls = 0
        /** Embedding time spent inside a search call, so searchExEmbedMs is the search's own work. */
        var embedInSearchMs = 0.0
        var inSearch = false
        var firstSearchMs: Double? = null
        var searchMs = 0.0
        var searchCalls = 0
        var memBefore: Long? = null
        var memBeforeMin: Long? = null
        /** Each search stage's time over the row's searches (SearchTiming; stages nest, see there). */
        val stageMs = HashMap<String, Double>()
        fun reset() {
            questionEmbedMs = null; embedMs = 0.0; embedCalls = 0; embedInSearchMs = 0.0; inSearch = false
            firstSearchMs = null; searchMs = 0.0; searchCalls = 0; memBefore = null; memBeforeMin = null; stageMs.clear()
        }
        fun embedded(ms: Double) {
            if (embedCalls == 0) questionEmbedMs = ms
            embedMs += ms; embedCalls++
            if (inSearch) embedInSearchMs += ms
        }
        fun searching(memAvailable: Long?) {
            if (searchCalls == 0) memBefore = memAvailable
            if (memAvailable != null) memBeforeMin = minOf(memBeforeMin ?: memAvailable, memAvailable)
            inSearch = true
        }
        fun searched(ms: Double) { inSearch = false; if (searchCalls == 0) firstSearchMs = ms; searchMs += ms; searchCalls++ }
    }

    /** The knowledge base, embedder and packs at the Expo app's paths; null when the knowledge base is missing. */
    private class Retrieval(
        val retriever: Retriever, val embedder: LlamaSession, val closeables: List<AutoCloseable>,
        /** Read more sources (S1), over the same knowledge base, packs and search model as [retriever]. */
        val moreOfArticle: team.sopa.boar.engine.rag.MoreOfArticle,
        val packs: List<OpenPack> = emptyList(),
        /** Debug builds only: timings per row. Null in a release build, where the search runs exactly as before. */
        val probe: SearchProbe? = null,
        val search: BenchSearch = BenchSearch(),
        val embedderLoadMs: Double = 0.0,
        val embedderFile: String = "",
        val embedderSha256: String = "",
        val embed: (String) -> FloatArray = { FloatArray(0) },
        val after: () -> Unit = {},
    ) : AutoCloseable {
        /** Format-1 chunks a "meaning-all" search compares the question with, counted once. */
        val scannedChunks: Long by lazy { MeaningScan.chunkCount(packs) }

        /**
         * The search every row runs. Release builds (no [probe]): the retriever, as before. Debug builds: timed, and the
         * brute-force scan for "meaning-all".
         */
        /** The plugins' search stages for this run, as BoarServices.search runs them; none until the run sets them. */
        var stages: () -> List<(String, List<team.sopa.boar.engine.rag.Chunk>, Int) -> List<team.sopa.boar.engine.rag.Chunk>> = { emptyList() }

        /** The search every row runs: the retrieval below, then the run's search stages (Facts' table line), as the chat. */
        fun search(query: String, k: Int, params: team.sopa.boar.engine.rag.RetrievalParams): List<team.sopa.boar.engine.rag.Chunk> =
            team.sopa.boar.engine.rag.StagedSearch.run(query, k, params.ownOnly, runCatching { stages() }.getOrDefault(emptyList())) { kk, own -> raw(query, kk, params, own) }

        private fun raw(query: String, k: Int, params: team.sopa.boar.engine.rag.RetrievalParams, ownPlace: Int): List<team.sopa.boar.engine.rag.Chunk> {
            val p = probe ?: return retriever.retrieve(query, k, params = params, ownPlace = ownPlace)
            p.searching(memAvailableBytes())
            team.sopa.boar.engine.rag.SearchTiming.sink = p.stageMs
            val t0 = System.nanoTime()
            try {
                return if (search.scanAll) MeaningScan.top(packs, embed(query), k) else retriever.retrieve(query, k, params = params, ownPlace = ownPlace)
            } finally {
                p.searched((System.nanoTime() - t0) / 1e6)
                team.sopa.boar.engine.rag.SearchTiming.sink = null
            }
        }

        /** The row's search fields (debug builds); empty in a release build. */
        fun probeFields(): List<Pair<String, kotlinx.serialization.json.JsonElement>> {
            val p = probe ?: return emptyList()
            return json(
                "embedderLoadMs" to embedderLoadMs, "embedderFile" to embedderFile, "embedderSha256" to embedderSha256,
                "searchMode" to if (search.scanAll) DeviceEval.MEANING_ALL else "retriever",
                "searchPacks" to packs.map { it.id }, "searchKnowledgeBase" to search.knowledgeBase,
                "scannedChunks" to if (search.scanAll) scannedChunks else null,
                "questionEmbedMs" to p.questionEmbedMs, "embedCalls" to p.embedCalls, "embedMs" to p.embedMs,
                "searchCalls" to p.searchCalls, "firstSearchMs" to p.firstSearchMs, "searchMs" to p.searchMs.takeIf { p.searchCalls > 0 },
                "searchExEmbedMs" to (p.searchMs - p.embedInSearchMs).takeIf { p.searchCalls > 0 },
                "searchStageMs" to p.stageMs.toSortedMap().takeIf { p.searchCalls > 0 },
                "memAvailableBeforeSearchBytes" to p.memBefore, "memAvailableBeforeSearchMinBytes" to p.memBeforeMin,
            ).entries.map { it.key to it.value }
        }

        override fun close() { closeables.forEach { runCatching { it.close() } }; embedder.close(); after() }
    }

    /** The catalog's required search model's SHA-256: packs built with it open. */
    private fun catalogEmbeddingSha(): String = Json.parseToJsonElement(asset("catalog.json")).jsonObject["models"]!!.jsonArray.map { it.jsonObject }
        .first { it["kind"]!!.jsonPrimitive.content == "embedding" && it["required"]?.jsonPrimitive?.content == "true" }["sha256"]!!.jsonPrimitive.content

    /**
     * The search model the bench loads, with its SHA-256: in a debug build the embedding test's file when pushed
     * (EmbeddingTestSwitch, null in a release build whatever is on disk), else the app's, as before.
     */
    private val searchModel: Pair<File, String> by lazy {
        team.sopa.boar.app.EmbeddingTestSwitch.file(files)?.let { f -> f to team.sopa.boar.app.EmbeddingTestSwitch.sha256(f) }
            ?: (File(files, "models/embedding.gguf") to catalogEmbeddingSha())
    }

    /**
     * The row's screen and heat when it ended, and whether its timing counts (RowValidity): two Nov 29 X6 answers ran
     * behind the lock screen (1,045 s and 1,130 s) and their medians were read as speed.
     */
    private fun screenAndHeat(): Pair<Boolean?, Int?> {
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        return runCatching { pm.isInteractive }.getOrNull() to runCatching { pm.currentThermalStatus }.getOrNull()
    }

    /** [start]: the reading when the row began; the row keeps the worse of it and the one now (RowValidity.worst). */
    private fun validityFields(start: Pair<Boolean?, Int?>): List<Pair<String, JsonElement>> {
        val (screenOn, thermal) = team.sopa.boar.engine.eval.RowValidity.worst(start, screenAndHeat())
        return listOfNotNull(
            screenOn?.let { "screenOn" to JsonPrimitive(it) },
            thermal?.let { "thermalStatus" to JsonPrimitive(it) },
            "timingValid" to JsonPrimitive(team.sopa.boar.engine.eval.RowValidity.timingValid(screenOn, thermal)),
            team.sopa.boar.engine.eval.RowValidity.reason(screenOn, thermal)?.let { "timingInvalidReason" to JsonPrimitive(it) },
        )
    }

    /** `<runId>.manifest.json` beside the rows: the build, the phone, the models and packs (catalog hashes; others by size). */
    private fun writeManifest(
        runId: String, configs: List<EvalConfig>, installed: List<Pair<ModelRef, File>>, styles: List<String>, sets: List<String>,
        retrieval: Retrieval?, totalRam: Long,
    ): File {
        val catalog = team.sopa.boar.engine.models.Catalog.parse(asset("catalog.json"))
        val byFile = catalog.models.associateBy { it.filename }
        fun item(id: String, f: File) = RunManifest.Item(id, f.relativeTo(files).path, f.length(),
            byFile[f.relativeTo(files).path]?.sha256)
        val models = configs.mapNotNull { c -> (c as? EvalConfig.Model)?.modelId?.let { id -> installed.firstOrNull { it.first.id == id }?.let { item(id, it.second) } } }
        // Only the packs the search opened (one built for another search model is skipped there, so not listed here).
        val packs = retrieval?.packs.orEmpty().map { p -> item(p.id, File(files, "corpus/${p.id.removePrefix("local-")}.sqlite")) }
        return RunManifest(
            runId = runId, kind = RunManifest.PHONE, createdAt = System.currentTimeMillis(), appVersion = appVersion,
            buildCommit = team.sopa.boar.BuildConfig.GIT_SHA.ifEmpty { null }, device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            totalRamBytes = totalRam, models = models, packs = packs,
            searchModel = searchModel.let { (f, sha) -> RunManifest.Item("search", f.relativeTo(files).path, f.length(), sha) },
            knowledgeBase = retrieval?.search?.knowledgeBase ?: false,
            styles = styles, questionSets = sets,
            creativity = team.sopa.boar.engine.answer.AnswerTemperature.levelInUse.id,
            temperature = team.sopa.boar.engine.answer.AnswerTemperature.current,
        ).write(evalDir)
    }

    /** Why a request's "packs" can't load (missing, or built with another search model); null: they can, or none named. */
    private fun packProblem(names: List<String>?, model: Pair<File, String> = searchModel): String? {
        if (names == null) return null
        val sha = model.second
        for (n in names) {
            if (!EmbedBench.safeRelativePath(n) || '/' in n) return "pack \"$n\" must be a file name in files/corpus, without .sqlite"
            val f = File(files, "corpus/$n.sqlite")
            if (!f.isFile) return "pack \"$n\" is not in files/corpus"
            val ok = runCatching {
                NativeSqlite.open(f.absolutePath, readOnly = true).use { db ->
                    Packs.packFormat(db.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap(), sha) != null
                }
            }.getOrDefault(false)
            if (!ok) return "pack \"$n\" was not built with the loaded search model (${model.first.name}, sha256 ${sha.take(12)}…)"
        }
        return null
    }

    private suspend fun openRetrieval(topology: CpuTopology, search: BenchSearch = BenchSearch(), model: Pair<File, String>? = null,
        /** The search model's threads: embedBench's own ("threads"), else 2 as for every evaluation. */
        threads: Int = EmbedBench.DEFAULT_THREADS): Retrieval? {
        // The app's own open packs and Portuguese names, not a second copy (the F3's heap, Dec 11), taken until this
        // search closes (BoarServices.takePacksForEval).
        val services = team.sopa.boar.app.BoarServices.get(context)
        services.takePacksForEval()
        var handedOver = false
        // What this search opened, closed below if it fails before the run gets it.
        var embedderOpened: LlamaSession? = null
        val closeables = mutableListOf<AutoCloseable>()
        try {
        val dbFile = File(files, "SQLite/aoair_knowledge.db")
        // Release builds: the app's search model and the catalog's hash, as before (searchModel's switch is debug-only).
        val (embFile, sha) = model ?: searchModel
        if ((search.knowledgeBase && !dbFile.isFile) || !embFile.isFile) { log("[EVAL] no knowledge base or embedding model: answers without retrieval"); return null }
        val loadStart = System.nanoTime()
        val embedder = LlamaSession.load(embFile.absolutePath, EngineParams(nCtx = EmbedBench.N_CTX, threads = threads, embeddings = true))?.also { embedderOpened = it } ?: return null
        val embedderLoadMs = (System.nanoTime() - loadStart) / 1e6
        // Debug, "knowledgeBase": false: an empty knowledge base in the cache (its schema only), deleted after the run.
        val emptyKb = if (search.knowledgeBase) null else File(context.cacheDir, "bench-empty-kb.sqlite").also { it.delete() }
        val kbDb = NativeSqlite.open((emptyKb ?: dbFile).absolutePath).also { closeables += it }
        // Local pack files in name order (knowledgePacks lists catalog packs first; same files, by name).
        val packs = File(files, "corpus").listFiles { f -> f.name.endsWith(".sqlite") }.orEmpty().sortedBy { it.name }
            .filter { f -> search.packs == null || f.name.removeSuffix(".sqlite") in search.packs }.mapNotNull { f ->
            val id = "local-${f.name.removeSuffix(".sqlite")}"
            // The app's open copy; a failed lookup opens the pack here instead.
            runCatching { services.sharedWikiPack(f, sha) }.getOrNull()?.let { return@mapNotNull OpenPack.Format2(id, it) }
            runCatching {
                val db = NativeSqlite.open(f.absolutePath, readOnly = true)
                val meta = db.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap()
                when (Packs.packFormat(meta, sha)) {
                    1 -> OpenPack.Format1(id, db).also { closeables += db }
                    2 -> OpenPack.Format2(id, WikiPack.open(db, NativeSqlite.zstd, leadCacheDir = java.io.File(context.cacheDir, "pack-leads"), leadDots = NativeSqlite.leadDots)).also { closeables += db }
                    else -> { db.close(); null }
                }
            }.getOrNull()
        }
        // The Portuguese article names ship in the APK (assets/lexicon/pt-en.json): the chat's own copy.
        val lexicon: Map<String, String> = services.lexicon
        val kb = KnowledgeBase(kbDb)
        // Debug builds: every embedding is timed for the row's fields. Release: as before, no probe.
        val probe = if (team.sopa.boar.BuildConfig.DEBUG) SearchProbe() else null
        val embed: (String) -> FloatArray = if (probe == null) { text -> runBlocking { embedder.embed(text) } } else { text ->
            val t0 = System.nanoTime()
            runBlocking { embedder.embed(text) }.also { probe.embedded((System.nanoTime() - t0) / 1e6) }
        }
        val retriever = Retriever(kb, { packs }, embed, { lexicon }, team.sopa.boar.engine.rag.SearchModelFloors.forModel(sha))
        log("[EVAL] retrieval: ${if (emptyKb != null) "empty knowledge base" else "knowledge base"} + ${packs.size} packs, lexicon ${lexicon.size} names" +
            (if (probe != null) ", search model ${embFile.name} loaded in ${"%.0f".format(embedderLoadMs)} ms" else "") + (if (search.scanAll) ", meaning-all" else ""))
        // As the app does when it opens (BoarServices.warmUpSearch): the first question's search doesn't build the
        // Portuguese names' index or read the vectors. Timed here, apart from the searches.
        val warm = System.nanoTime()
        retriever.warmUp()
        log("[EVAL] search warm-up ${"%.0f".format((System.nanoTime() - warm) / 1e6)} ms")
        return Retrieval(retriever, embedder, closeables, team.sopa.boar.engine.rag.MoreOfArticle(kb, { packs }, embed, { sha }),
            packs, probe, search, embedderLoadMs, embFile.relativeTo(files).path, sha, embed, after = { emptyKb?.delete(); services.returnPacksFromEval() })
            .also { handedOver = true }
        } finally {
            if (!handedOver) {
                closeables.forEach { runCatching { it.close() } }
                embedderOpened?.let { runCatching { it.close() } }
                services.returnPacksFromEval()
            }
        }
    }

    /**
     * The search model bench (a device request's "embedBench", [EmbedBench]; debug builds only, runRequest refuses it in
     * a release build): loads one search model the way the app does (nCtx 512, 2 threads unless asked), measures load
     * time and memory, times the test questions' embeddings and the library's passages (setup's exact texts,
     * "title\nbody": the built-in corpus, then the standard and full corpora), then, with a "pack", searches that pack
     * alone with that model (the app's retriever and the brute-force scan) for recall at 4. No answer model loads.
     * Writes eval/embedbench-<requestId>.json.
     */
    private suspend fun runEmbedBench(requestId: String, cfg: EmbedBench.Config) = withContext(Dispatchers.IO) {
        check(team.sopa.boar.BuildConfig.DEBUG) { "embedBench is for debug builds only" }
        val model = File(files, cfg.model)
        require(model.canonicalPath.startsWith(files.canonicalPath + File.separator)) { "${cfg.model} is not under files/" }
        require(model.isFile) { "files/${cfg.model} is not a file" }
        val pm = context.getSystemService(android.os.PowerManager::class.java)
        fun thermal(): Int? = runCatching { pm.currentThermalStatus }.getOrNull()
        fun battery(): List<Any?> = runCatching {
            val i = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))!!
            listOf(i.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1), i.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0)
        }.getOrDefault(listOf(null, null))
        fun ms(t0: Long) = (System.nanoTime() - t0) / 1e6
        val out = LinkedHashMap<String, Any?>()
        out["requestId"] = requestId; out["model"] = cfg.model; out["modelBytes"] = model.length()
        out["threads"] = cfg.threads; out["nCtx"] = EmbedBench.N_CTX
        out["device"] = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}"
        out["thermalStart"] = thermal(); out["batteryStart"] = battery()
        val sha = team.sopa.boar.app.EmbeddingTestSwitch.sha256(model); out["sha256"] = sha
        // The test questions (pushed to files/embedding-test/), each in English then Portuguese; none: no query timings.
        // Read before the model loads, so a bad file fails with nothing to close.
        val qFile = File(files, cfg.questions)
        require(qFile.canonicalPath.startsWith(files.canonicalPath + File.separator)) { "${cfg.questions} is not under files/" }
        val qs = if (qFile.isFile) EmbedBench.questions(qFile.readText()) else emptyList<EmbedBench.Question>().also { log("[EVAL] embedBench: no ${qFile.path}, no questions") }
        writeStatus(requestId, "state" to "running", "phase" to "load")
        System.gc(); delay(500)
        out["rssBeforeLoad"] = rssBytes(); out["memAvailableBeforeLoad"] = memAvailableBytes()
        var t = System.nanoTime()
        val emb = LlamaSession.load(model.absolutePath, EngineParams(nCtx = EmbedBench.N_CTX, threads = cfg.threads, embeddings = true)) ?: error("model failed to load")
        out["loadMs"] = ms(t)
        out["rssAfterLoad"] = rssBytes(); out["memAvailableAfterLoad"] = memAvailableBytes()
        var queryMs: List<Double> = emptyList()
        val passageMs = ArrayList<Double>()
        try {
            queryMs = qs.map { q -> t = System.nanoTime(); emb.embed(q.text); ms(t) }
            out["dims"] = emb.embed("dimension probe").size
            out["queryEmbedMs"] = queryMs
            out["rssAfterQueries"] = rssBytes()
            // The library's passages, as setup embeds them.
            val docs = buildList {
                addAll(team.sopa.boar.engine.rag.SeedCorpus.docs("builtin", context.assets.open("corpus/corpus.json").bufferedReader().use { it.readText() }))
                for (n in listOf("corpus-standard", "corpus-full")) File(files, "corpus/$n.json").takeIf { it.isFile }?.let {
                    addAll(team.sopa.boar.engine.rag.SeedCorpus.docs(n, it.readText()))
                }
            }.let { all -> cfg.limit?.let { all.take(it) } ?: all }
            val peak = PeakRss().apply { start() }
            val chars = ArrayList<Int>(docs.size)
            val pStart = System.nanoTime()
            try {
                docs.forEachIndexed { i, d ->
                    val text = "${d.title}\n${d.body}"
                    t = System.nanoTime(); emb.embed(text); passageMs += ms(t); chars += text.length
                    if (i % 250 == 0) writeStatus(requestId, "state" to "running", "phase" to "passages", "completed" to i, "total" to docs.size)
                }
            } finally { out["peakRssPassages"] = peak.stop() }
            out["passages"] = docs.size; out["passagesWallMs"] = ms(pStart)
            out["passageMs"] = passageMs; out["passageChars"] = chars
            out["memAvailableAfterPassages"] = memAvailableBytes()
            out["thermalAfterPassages"] = thermal()
        } finally { emb.close() }
        // Search over one pack built with this model, the pack alone (an empty knowledge base).
        val searchRows = ArrayList<EmbedBench.SearchRow>()
        cfg.pack?.let { pack ->
            writeStatus(requestId, "state" to "running", "phase" to "search")
            packProblem(listOf(pack), model to sha)?.let { error(it) }
            val r = openRetrieval(CpuTopology.read(), BenchSearch(packs = listOf(pack), knowledgeBase = false), model to sha, threads = cfg.threads) ?: error("retrieval did not open")
            r.use { ret ->
                require(ret.packs.isNotEmpty()) { "pack $pack did not open with this model" }
                out["searchPack"] = pack; out["scannedChunks"] = ret.scannedChunks
                val params = team.sopa.boar.engine.rag.RetrievalMode.BALANCED.params()
                val rows = qs.map { q ->
                    ret.probe?.reset()
                    t = System.nanoTime()
                    val app = ret.retriever.retrieve(q.text, RagPure.ANSWER_CONTEXT_CHUNKS, params = params).map { it.title }
                    val appMs = ms(t)
                    val qEmb = ret.probe?.questionEmbedMs
                    t = System.nanoTime()
                    val mean = MeaningScan.top(ret.packs, ret.embed(q.text), RagPure.ANSWER_CONTEXT_CHUNKS).map { it.title }
                    val meanMs = ms(t)
                    searchRows += EmbedBench.SearchRow(q.id, q.lang, q.title in app, q.title in mean, appMs, meanMs)
                    json("id" to q.id, "lang" to q.lang, "title" to q.title, "appMs" to appMs, "appEmbedMs" to qEmb, "appHit" to (q.title in app),
                        "app" to app, "meaningMs" to meanMs, "meaningHit" to (q.title in mean), "meaning" to mean)
                }
                out["search"] = rows
                out["memAvailableAfterSearch"] = memAvailableBytes()
            }
        }
        out["summary"] = EmbedBench.summary(queryMs, passageMs, searchRows)
        out["thermalEnd"] = thermal(); out["batteryEnd"] = battery()
        val f = File(evalDir, "embedbench-$requestId.json")
        evalDir.mkdirs()
        atomicWrite(f, json(*out.entries.map { it.key to it.value }.toTypedArray()).toString())
        mirror(f)
        writeStatus(requestId, "state" to "done", "resultPath" to "files/eval/embedbench-$requestId.json")
        log("[EVAL] embedBench done: ${f.path}")
    }

    /**
     * [config]'s model on the engine it asks for: BOAR's own with Auto settings (the default, as before), BOAR's own with
     * the mapped file instead of repacked weights, or Boar Labs' Big Boar (its own process) at the same settings.
     */
    private suspend fun load(config: EvalConfig.Model, file: File, topology: CpuTopology, totalRam: Long): team.sopa.boar.engine.TextModel? {
        // The run's setup: Auto, or the wizard's Custom draft.
        val auto = runTweaks.resolve(topology, totalRam).params
        return when (config.engine) {
            EvalConfig.MAPPED -> LlamaSession.load(file.absolutePath, runTweaks.copy(weightRepack = false).resolve(topology, totalRam).params)
            EvalConfig.BIG_BOAR -> {
                // Started from BenchActivity, Boar Labs wasn't set up: Big Boar needs the app context and the Labs prefs.
                team.sopa.boar.labs.LabPrefs.init(context)
                if (team.sopa.boar.labs.LabContext.app == null) team.sopa.boar.labs.LabContext.app = context.applicationContext
                val engine = team.sopa.boar.labs.LabRegistry.ALL.firstNotNullOfOrNull { lab -> lab.engine?.takeIf { it.id == BIG_BOAR_ENGINE } }
                // From the engine itself: the catalog lists a lab's models only once LabHooks set up the switched-on labs.
                val asset = engine?.models()?.firstOrNull { it.id == config.modelId }
                if (engine == null || asset == null) { log("[EVAL] Big Boar isn't in this build or ${config.modelId} isn't in the catalog"); null }
                else runCatching { engine.load(asset, auto) }.onFailure { log("[EVAL] Big Boar load failed: $it") }.getOrNull()
            }
            else -> LlamaSession.load(file.absolutePath, auto)
        }
    }

    private fun isPt(q: String) = team.sopa.boar.engine.answer.AnswerLanguage.of(q) == team.sopa.boar.engine.answer.AnswerLanguage.Lang.PT

    private suspend fun answerRow(
        s: team.sopa.boar.engine.TextModel, retrieval: Retrieval?, runId: String, config: EvalConfig.Model, q: EvalQuery, personalityId: String,
        systemPrompt: String, styleReminder: String?, maxTokens: Int, residency: String, loadMs: Double,
        mode: team.sopa.boar.engine.rag.RetrievalMode,
        /** Set for a question about the user's files: the context its whole parts must fit; the chat's decisions follow (PersonalFiles). */
        filesContext: Int? = null,
        fileQuestion: team.sopa.boar.engine.rag.FileQuestion = team.sopa.boar.engine.rag.FileQuestion.None,
        /** The sources it reads (SearchArm, "D" or "S1-1000"); null for a question about the files, which sends the parts whole. */
        arm: String? = null,
    ): JsonObject {
        val personal = filesContext != null
        val buildSources = retrieval?.moreOfArticle?.contextFor(arm)
        // The tool slot (Boar Labs), as in the chat: a tool's instant answer is the row, no generation; a context is read by the model.
        // For a question about the files only a safety card answers, and the list of them is written without a model.
        val toolStart = System.nanoTime()
        val labs = runLabs
        val tool = if (fileQuestion == team.sopa.boar.engine.rag.FileQuestion.ListFiles && retrieval != null)
            ToolResult.Instant(PersonalFiles.LIST_TOOL, team.sopa.boar.engine.rag.FileQuestion.listText(retrieval.retriever.ownFiles(), retrieval.retriever.ownFiles(active = false), isPt(q.query)))
        else (if (labs != null) team.sopa.boar.engine.routing.LabTools.first(labs.first) { it.run(q.query, emptyList()) } else AnswerTools.run(q.query, emptyList()))
            ?.takeIf { !personal || PersonalFiles.keepsTool(it.tool) }
        if (tool is ToolResult.Instant) return toolRow(runId, config, q, personalityId, maxTokens, residency, loadMs, tool, (System.nanoTime() - toolStart) / 1e6)
        val params = if (personal) PersonalFiles.retrieval(mode.params(), fileQuestion, q.query) else mode.params()
        if (!personal && (runStaged ?: team.sopa.boar.plugins.AnswerModes.staged()))
            return stagedRow(s, { query, k -> retrieval?.search(query, k, params) ?: emptyList() }, runId, config, q, personalityId,
                AnswerTools.systemPrompt(systemPrompt, tool), styleReminder, maxTokens, residency, loadMs, mode, tool, arm, buildSources)
        val pipeline = AnswerPipeline(s, { query, k -> retrieval?.search(query, k, params).orEmpty().map { team.sopa.boar.engine.answer.LabRanges.marked(it, isPt(q.query)) } }, classify, retrievalIrrelevant,
            context = buildSources)
        val peak = PeakRss().apply { start() }
        val start = System.nanoTime()
        var genStart = 0L
        var firstToken = 0L
        var tokens = 0
        var done: AnswerEvent.Done? = null
        var error: String? = null
        try {
            // The prompt, the summary's line and the note on the files, as the chat sends them.
            val summaryLine = if (personal && PersonalFiles.asksSummary(q.query)) (if (isPt(q.query)) PersonalFiles.SUMMARY_PT else PersonalFiles.SUMMARY_EN) else null
            val base = AnswerRequest(q.query, AnswerTools.systemPrompt(if (personal) PersonalFiles.stylePrompt(systemPrompt) else systemPrompt, tool), summaryLine ?: styleReminder, maxTokens)
            val filesNote = if (personal) retrieval?.retriever?.filesNote(fileQuestion) else null
            pipeline.answer(if (filesContext != null) PersonalFiles.request(base, filesContext, if (isPt(q.query)) PersonalFiles.NOT_FOUND_PT else PersonalFiles.NOT_FOUND, filesNote) else base).collect { e ->
                when (e) {
                    is AnswerEvent.Stage -> if (e.stage == team.sopa.boar.engine.answer.AnswerStage.THINKING) genStart = System.nanoTime()
                    is AnswerEvent.Piece -> { tokens++; if (firstToken == 0L) firstToken = System.nanoTime() }
                    is AnswerEvent.Done -> done = e
                    else -> {}
                }
            }
        } catch (e: Throwable) {
            error = e.message ?: e.toString()
        }
        val end = System.nanoTime()
        val peakRss = peak.stop()
        val d = done
        // The check slot, as in the chat: a finished answer may be repaired (Boar Guard). Not in Personal Files.
        val repair = d?.text?.takeIf { error == null && it.isNotBlank() && !personal }?.let { text ->
            if (labs != null) team.sopa.boar.engine.routing.LabTools.first(labs.second) { it.check(q.query, text) } else team.sopa.boar.plugins.AnswerChecks.run(q.query, text)
        }
        val answer = (repair?.text ?: d?.text ?: "").let { if (personal) PersonalFiles.dropHedge(it) else it }
        val ttftMs = if (genStart > 0) ((if (firstToken > 0) firstToken else end) - genStart) / 1e6 else null
        val genLatency = if (genStart > 0 && ttftMs != null) (end - genStart) / 1e6 - ttftMs else null
        val outcome = if (error != null) "failure" else if (answer.isNotBlank()) "success" else "failure"
        val m = d?.metrics
        val titles = d?.sources?.map { it.title } ?: emptyList()
        val taskType = d?.taskType ?: classify(q.query)
        return json(
            "modelId" to config.modelId, "taskType" to taskType, "adaptiveRoutingUsed" to false,
            "reasonCodes" to DeviceEval.fixedPlanReasonCodes(!retrievalIrrelevant(taskType), config.modelId),
            "retrievalUsed" to (titles.isNotEmpty()), "modelSwitches" to 0, "crossMessageModelSwitch" to false,
            "modelResidency" to residency, "modelLoadMs" to loadMs, "ttftMs" to ttftMs, "generationLatencyMs" to genLatency,
            "totalLatencyMs" to (end - start) / 1e6, "tokensGenerated" to tokens, "tokPerSec" to DeviceEval.tokensPerSecond(tokens, genLatency),
            "peakRssBytes" to peakRss, "outcome" to outcome, "errorMessage" to (error ?: if (outcome == "failure") "empty answer" else null),
            "runId" to runId, "evalSetVersion" to q.setVersion, "retrievalMs" to d?.retrievalMs,
            "contextTokensBefore" to d?.tokensBefore, "contextTokensAfter" to d?.tokensAfter,
            "promptTokens" to m?.promptTokensDecoded, "promptMs" to m?.prefillMs, "cachedTokens" to m?.let { it.promptTokens - it.promptTokensDecoded },
            "predictedTokens" to m?.generatedTokens, "predictedMs" to m?.decodeMs,
            "configId" to config.id, "configLabel" to config.label, "personalityId" to personalityId, "maxTokens" to maxTokens,
            "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to answer, "promptFormat" to d?.promptFormat,
            "retrievedTitles" to titles, "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, titles),
            "fileSources" to d?.sources.orEmpty().filter { it.collectionId != null }.map { it.title },
            "timedOut" to false, "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion,
            "tool" to listOfNotNull(tool?.tool, repair?.tool).joinToString("+").ifEmpty { null },
            // Which engine wrote it (builtin, mapped or bigboar); Big Boar runs in its own process, so peakRssBytes is the app's only.
            "inferenceEngine" to config.engine,
            // How search ranked the passages (balanced, keyword or meaning), so runs in different modes can be compared.
            "retrievalMode" to mode.name.lowercase(),
            // Personal Files: the user's files held nothing for this question (the fixed line, no model).
            "notFound" to d?.notFound,
            // Which sources it read (SearchArm): D, or S1-1000 (Read more sources); with the source tokens sent.
            "searchArm" to arm,
        )
    }

    /** A row a tool answered: its text, reason code answer:<tool> (as answer.ts's receipts), nothing generated or retrieved. */
    private fun toolRow(
        runId: String, config: EvalConfig.Model, q: EvalQuery, personalityId: String, maxTokens: Int, residency: String, loadMs: Double, tool: ToolResult.Instant, ms: Double,
    ) = json(
        "modelId" to config.modelId, "taskType" to classify(q.query), "adaptiveRoutingUsed" to false, "reasonCodes" to listOf("answer:${tool.tool}"),
        "retrievalUsed" to false, "modelSwitches" to 0, "crossMessageModelSwitch" to false, "modelResidency" to residency, "modelLoadMs" to loadMs,
        "ttftMs" to ms, "totalLatencyMs" to ms, "tokensGenerated" to 0, "outcome" to "success", "runId" to runId, "evalSetVersion" to q.setVersion,
        "configId" to config.id, "configLabel" to config.label, "personalityId" to personalityId, "maxTokens" to maxTokens,
        "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to tool.text, "retrievedTitles" to emptyList<String>(),
        "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, emptyList()),
        "timedOut" to false, "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion, "tool" to tool.tool,
        "inferenceEngine" to config.engine,
    )

    /**
     * A search-only row (t9 0321): the sources the answer would get, in order, each with its similarity, fused score,
     * match type and kind ("pack", "file" for the user's own files, "kb" for the built-in corpus). No answer is written.
     */
    private fun searchRow(
        retrieval: Retrieval?, runId: String, config: EvalConfig.Model, q: EvalQuery, personalityId: String, maxTokens: Int,
        residency: String, loadMs: Double, mode: team.sopa.boar.engine.rag.RetrievalMode,
    ): JsonObject {
        retrieval?.probe?.reset()
        val start = System.nanoTime()
        var error: String? = null
        val found = try {
            retrieval?.search(q.query, RagPure.ANSWER_CONTEXT_CHUNKS, mode.params()) ?: run { error = "no retrieval"; emptyList() }
        } catch (e: Throwable) { error = e.message ?: e.toString(); emptyList() }
        val ms = (System.nanoTime() - start) / 1e6
        val sources = JsonArray(found.map { c ->
            JsonObject(mapOf(
                "title" to JsonPrimitive(c.title), "similarity" to (c.similarity?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull), "score" to JsonPrimitive(c.score),
                "match" to JsonPrimitive(c.matchType.name.lowercase()),
                "kind" to JsonPrimitive(if (c.docId.startsWith("pack:")) "pack" else if (c.collectionId != null) "file" else "kb"),
            ))
        })
        val row = json(
            "modelId" to config.modelId, "taskType" to classify(q.query), "adaptiveRoutingUsed" to false, "retrievalUsed" to found.isNotEmpty(),
            "modelResidency" to residency, "modelLoadMs" to loadMs, "totalLatencyMs" to ms, "retrievalMs" to ms, "tokensGenerated" to 0,
            "outcome" to if (error == null) "success" else "failure", "errorMessage" to error, "runId" to runId, "evalSetVersion" to q.setVersion,
            "configId" to config.id, "configLabel" to config.label, "personalityId" to personalityId, "maxTokens" to maxTokens,
            "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to "", "retrievedTitles" to found.map { it.title },
            "retrievedSources" to sources, "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, found.map { it.title }),
            "timedOut" to false, "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion,
            "inferenceEngine" to config.engine, "retrievalMode" to mode.name.lowercase(), "path" to "search-only",
        )
        // Debug builds: the search's timings, stage by stage (empty in a release build).
        return JsonObject(row + (retrieval?.probeFields() ?: emptyList()))
    }

    private fun failureRow(runId: String, config: EvalConfig, q: EvalQuery, personalityId: String, maxTokens: Int, error: String) = json(
        "modelId" to (config as? EvalConfig.Model)?.modelId, "taskType" to classify(q.query), "adaptiveRoutingUsed" to (config is EvalConfig.Adaptive),
        "outcome" to "failure", "errorMessage" to error, "tokensGenerated" to 0, "runId" to runId, "evalSetVersion" to q.setVersion,
        "configId" to config.id, "configLabel" to config.label, "personalityId" to personalityId, "maxTokens" to maxTokens,
        "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to "", "retrievedTitles" to emptyList<String>(),
        "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, emptyList()),
        "timedOut" to false, "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion,
    )

    /**
     * A Boar Staged Answers row, the chat's path (StagedAnswer, one generation since Dec 1): the same fields as [answerRow],
     * plus when each step showed up (ms from the start, the model already loaded: stagedSourcesMs, stagedIntroFirstMs for
     * the answer's first word, stagedIntroDoneMs for its end), and the numbers no source has. ttftMs is the first word.
     */
    private suspend fun stagedRow(
        s: team.sopa.boar.engine.TextModel, retrieve: (String, Int) -> List<team.sopa.boar.engine.rag.Chunk>, runId: String, config: EvalConfig.Model, q: EvalQuery,
        personalityId: String, systemPrompt: String, styleReminder: String?, maxTokens: Int, residency: String, loadMs: Double,
        mode: team.sopa.boar.engine.rag.RetrievalMode, tool: ToolResult?,
        /** The sources it reads (SearchArm) and their builder (MoreOfArticle.contextFor; null for D). */
        arm: String?, buildSources: ((String, List<team.sopa.boar.engine.rag.Chunk>, String) -> team.sopa.boar.engine.rag.Compress.Result)?,
    ): JsonObject {
        val shortReminder = Personalities.parse(asset("personalities.json")).promptFor("succinct", null).second
        val peak = PeakRss().apply { start() }
        val start = System.nanoTime()
        var tokens = 0
        var done: team.sopa.boar.engine.answer.StagedEvent.Done? = null
        var error: String? = null
        try {
            team.sopa.boar.engine.answer.StagedAnswer(retrieve, classify, retrievalIrrelevant, context = buildSources)
                .answer(team.sopa.boar.engine.answer.StagedRequest(q.query, systemPrompt, shortReminder, styleReminder.takeIf { personalityId != "succinct" }, maxTokens,
                    note = if (team.sopa.boar.engine.rag.BoarPack.selfQuestion(q.query)) runCatching { team.sopa.boar.labs.LabHooks.pluginsNote(context,
                        team.sopa.boar.engine.answer.AnswerLanguage.of(q.query) == team.sopa.boar.engine.answer.AnswerLanguage.Lang.PT) }.getOrNull() else null),
                    load = { s }, shouldStop = { stopRequested })
                .collect { e ->
                    when (e) {
                        is team.sopa.boar.engine.answer.StagedEvent.Piece -> tokens++
                        is team.sopa.boar.engine.answer.StagedEvent.Done -> done = e
                        else -> {}
                    }
                }
        } catch (e: Throwable) {
            error = e.message ?: e.toString()
        }
        val end = System.nanoTime()
        val peakRss = peak.stop()
        val d = done
        val answer = d?.text.orEmpty()
        val t = d?.times
        val outcome = if (error == null && answer.isNotBlank()) "success" else "failure"
        val genLatency = t?.let { tt -> tt.introFirstMs?.let { (end - start) / 1e6 - it } }
        val titles = d?.sources?.map { it.title } ?: emptyList()
        val taskType = classify(q.query)
        val m = d?.metrics
        return json(
            "modelId" to config.modelId, "taskType" to taskType, "adaptiveRoutingUsed" to false,
            "reasonCodes" to DeviceEval.fixedPlanReasonCodes(!retrievalIrrelevant(taskType), config.modelId),
            "retrievalUsed" to titles.isNotEmpty(), "modelSwitches" to 0, "crossMessageModelSwitch" to false,
            "modelResidency" to residency, "modelLoadMs" to loadMs, "ttftMs" to t?.introFirstMs, "generationLatencyMs" to genLatency,
            "totalLatencyMs" to (end - start) / 1e6, "tokensGenerated" to tokens, "tokPerSec" to DeviceEval.tokensPerSecond(tokens, genLatency),
            "peakRssBytes" to peakRss, "outcome" to outcome, "errorMessage" to (error ?: if (outcome == "failure") "empty answer" else null),
            "runId" to runId, "evalSetVersion" to q.setVersion, "retrievalMs" to d?.retrievalMs,
            "promptTokens" to m?.promptTokensDecoded, "promptMs" to m?.prefillMs, "cachedTokens" to m?.let { it.promptTokens - it.promptTokensDecoded },
            "predictedTokens" to m?.generatedTokens, "predictedMs" to m?.decodeMs,
            "configId" to config.id, "configLabel" to config.label, "personalityId" to personalityId, "maxTokens" to maxTokens,
            "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to answer, "promptFormat" to if (s.hasChatTemplate) "chat-template" else "plain",
            "retrievedTitles" to titles, "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, titles),
            "timedOut" to false, "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion,
            "tool" to tool?.tool, "inferenceEngine" to config.engine, "retrievalMode" to mode.name.lowercase(),
            "path" to "staged", "stagedSourcesMs" to t?.sourcesMs, "stagedIntroFirstMs" to t?.introFirstMs, "stagedIntroDoneMs" to t?.introDoneMs,
            "stagedKeyFacts" to d?.keyFacts?.size, "stagedSources" to d?.sources?.size,
            "unsupportedNumbers" to d?.unsupported,
            // The user's own files among the sources (a custom collection), for the scorecard's noFileSources rule.
            "fileSources" to d?.sources.orEmpty().filter { it.collectionId != null }.map { it.title },
            // Which sources it read (SearchArm): D, or S1-1000 (Read more sources).
            "searchArm" to arm,
            "sourceTokens" to d?.sources?.sumOf { team.sopa.boar.engine.rag.Compress.approxTokens("${it.title}\n${it.body}") },
        )
    }

    companion object {
        const val TAG = "BOAR_EVAL"
        /** Big Boar's engine id (BmoeLab). */
        private const val BIG_BOAR_ENGINE = "bmoe"

        /** evalRowsToCsv (EvalExport in the engine, so a saved run's export is tested). */
        fun toCsv(rows: List<JsonObject>): String = team.sopa.boar.engine.eval.EvalExport.csv(rows)
    }
}

/** Peak resident memory while a question runs, sampled from /proc (VmRSS) every 250 ms. */
private class PeakRss {
    @Volatile private var peak = 0L
    @Volatile private var running = false
    private fun rss(): Long = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }.split(Regex("\\s+"))[1].toLong() * 1024
    }.getOrDefault(0L)
    fun start() {
        running = true
        peak = rss()
        Thread { while (running) { peak = maxOf(peak, rss()); Thread.sleep(250) } }.apply { isDaemon = true }.start()
    }
    fun stop(): Long { running = false; return maxOf(peak, rss()) }
}

/** MemAvailable from /proc/meminfo, in bytes; null when it can't be read. */
private fun memAvailableBytes(): Long? = runCatching {
    File("/proc/meminfo").useLines { lines -> lines.first { it.startsWith("MemAvailable:") }.split(Regex("\\s+"))[1].toLong() * 1024 }
}.getOrNull()

/** This process's resident memory (VmRSS), in bytes; null when it can't be read. */
private fun rssBytes(): Long? = runCatching {
    File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }.split(Regex("\\s+"))[1].toLong() * 1024
}.getOrNull()

private fun atomicWrite(f: File, text: String) {
    val tmp = File(f.parentFile, f.name + ".tmp")
    tmp.writeText(text)
    tmp.renameTo(f)
}

/** A JSON object from pairs; null values are left out, as JSON.stringify drops undefined. */
internal fun json(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.mapNotNull { (k, v) -> v?.let { k to toJsonElement(it) } }.toMap())

private fun toJsonElement(v: Any): kotlinx.serialization.json.JsonElement = when (v) {
    is kotlinx.serialization.json.JsonElement -> v
    is String -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is Int -> JsonPrimitive(v)
    is Long -> JsonPrimitive(v)
    is Double -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.filterNotNull().map(::toJsonElement))
    is Map<*, *> -> JsonObject(v.entries.mapNotNull { (k, x) -> x?.let { k.toString() to toJsonElement(it) } }.toMap())
    else -> JsonPrimitive(v.toString())
}
