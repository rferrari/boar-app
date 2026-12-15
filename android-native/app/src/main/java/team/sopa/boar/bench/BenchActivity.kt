package team.sopa.boar.bench

import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.SliderDefaults
import android.app.ActivityManager
import android.content.Context
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import team.sopa.boar.ui.t
import team.sopa.boar.engine.BoarEngine
import team.sopa.boar.engine.CpuVariants
import team.sopa.boar.engine.routing.Classify
import team.sopa.boar.engine.routing.TaskType
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.CpuTopology
import team.sopa.boar.engine.EngineParams
import team.sopa.boar.engine.FlashAttn
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.KvType
import team.sopa.boar.engine.LlamaSession
import team.sopa.boar.engine.Sampling
import java.io.File

/**
 * Week-1 bench: load a GGUF with any engine setting, run a llama-bench style test or ask a question.
 * Also runs headless from adb (Xiaomi blocks injected taps), for example:
 *   adb shell am start -n team.sopa.boar.debug/team.sopa.boar.bench.BenchActivity \
 *     --es model qwen2.5-1.5b-instruct-q4km.gguf --ei threads 4 --es cpus big --es run bench
 * Results go to logcat (tag BOAR_BENCH) and to Android/data/<pkg>/files/results/.
 */
class BenchActivity : ComponentActivity() {
    private var session: LlamaSession? = null

    /** Opened from Recents: the intent is the task's first one, not a new request. */
    private fun fromRecents() = (intent.flags and android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        BoarEngine.init(applicationInfo.nativeLibraryDir, intent.getStringExtra("variant") ?: CpuVariants.AUTO)
        val topology = CpuTopology.read()
        // The adb run's status, for the Log header's "Finished" / "Stopped" (t9 1425); null: no adb run here.
        val runState = mutableStateOf<team.sopa.boar.engine.eval.BenchRunState?>(null)
        val log = mutableStateOf("${BoarEngine.systemInfo()}\ncores: ${topology.cores.joinToString { "${it.id}@${it.maxKhz / 1000}MHz" }}\nbig: ${topology.bigCores}\n")
        val models = modelFiles()

        // Only on a fresh start: a recreated activity must not load a second copy of the model. (No "themes" run since
        // Dec 3: every theme is open.)
        if (savedInstanceState == null && intent.getStringExtra("run") == "labtest") {
            // adb only: a lab's self-test without its screen (--es lab image|printer --es args "all=1;seed=7"), logged as BOAR_LABTEST.
            val say: (String) -> Unit = { line -> log.value += line + "\n"; Log.i("BOAR_LABTEST", line) }
            val id = intent.getStringExtra("lab").orEmpty()
            val args = intent.getStringExtra("args").orEmpty().split(';').mapNotNull { kv -> kv.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim() to it[1].trim() } }.toMap()
            lifecycleScope.launch {
                team.sopa.boar.labs.LabPrefs.init(this@BenchActivity)
                if (team.sopa.boar.labs.LabContext.app == null) team.sopa.boar.labs.LabContext.app = applicationContext
                val lab = team.sopa.boar.labs.LabRegistry.ALL.firstOrNull { it.id == id }
                val ran = runCatching { lab?.selfTest(this@BenchActivity, args, say) == true }.onFailure { say("FAIL labtest $id: $it") }.getOrDefault(true)
                if (!ran) say("FAIL labtest: no self-test for lab \"$id\"")
                say("labtest end")
            }
        } else if (savedInstanceState == null && intent.getStringExtra("run") == "retrieval") {
            // scripts/retrieval-parity.mjs: the app's own retrieval on the questions it sent, results for the desktop.
            val say: (String) -> Unit = { line -> log.value += line + "\n"; Log.i("BOAR_PARITY", line) }
            lifecycleScope.launch {
                runCatching { team.sopa.boar.eval.RetrievalParityRunner.run(
                    this@BenchActivity, String(android.util.Base64.decode(intent.getStringExtra("q64") ?: "", android.util.Base64.DEFAULT), Charsets.UTF_8),
                    intent.getBooleanExtra("copyPacks", false), say,
                ) }.onFailure { say("retrieval parity failed: $it") }
            }
        } else if (savedInstanceState == null && intent.getStringExtra("run") == "eval" && fromRecents()) {
            // Opened again from Recents, Android hands back the first request: never run it twice (F3, Dec 15: a 2M run
            // restarted from Recents cancelled the 500k run that followed it).
            log.value += "opened from Recents: the earlier evaluation request is not run again\n"
        } else if (savedInstanceState == null && intent.getStringExtra("run") == "eval") {
            // scripts/eval-device.mjs --package team.sopa.boar.debug --no-reload: wait for its request, answer it.
            val runner = team.sopa.boar.eval.DeviceEvalRunner(
                this,
                classify = { q -> Classify.classifyTask(q).value },
                retrievalIrrelevant = { t -> Classify.isRetrievalIrrelevant(TaskType.of(t)) },
                log = { line -> log.value += line + "\n"; Log.i(team.sopa.boar.eval.DeviceEvalRunner.TAG, line) },
            )
            runner.onStatus = { runState.value = it }
            val waitMs = intent.getIntExtra("waitmin", 10) * 60_000L
            // A release build can't be reached with run-as: the request can come base64 in the intent (request64), and
            // the results are then copied to Android/data/<pkg>/files/eval-out, where adb can pull them.
            val request64 = intent.getStringExtra("request64")
            // The status and rows copied to eval-out after every answer, not only at the end (t9 0521 item 6: over adb a run
            // showed no progress until it ended).
            if (request64 != null) runner.mirrorDir = File(getExternalFilesDir(null), "eval-out").apply { mkdirs() }
            lifecycleScope.launch {
                if (request64 != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    File(filesDir, "eval/requests").apply { mkdirs() }.resolve("pending.json")
                        .writeBytes(android.util.Base64.decode(request64, android.util.Base64.DEFAULT))
                }
                if (!runner.pollOnce(waitMs)) log.value += "no evaluation request within the wait\n"
                if (request64 != null) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val out = File(getExternalFilesDir(null), "eval-out").apply { mkdirs() }
                    File(filesDir, "eval").walkTopDown().filter { it.isFile }.forEach { f -> f.copyTo(File(out, f.relativeTo(File(filesDir, "eval")).path), overwrite = true) }
                    Log.i(team.sopa.boar.eval.DeviceEvalRunner.TAG, "eval-out copied: ${out.path}")
                }
            }
        } else if (savedInstanceState == null) intent.getStringExtra("run")?.let { run ->
            val params = paramsFromIntent(topology)
            val model = intent.getStringExtra("model")?.let { name -> models.firstOrNull { it.name == name } } ?: models.firstOrNull()
            lifecycleScope.launch { runHeadless(run, model, params, log) }
        }

        setContent {
            // The phone's own BOAR theme and text size.
            val st = team.sopa.boar.app.BoarServices.get(this).settings
            team.sopa.boar.ui.theme.BoarTheme(st.themeId, st.fontScale) {
                BenchScreen(models, topology, log.value, runState.value, onLog = { log.value += it + "\n" }, onRun = { run, model, params -> lifecycleScope.launch { runHeadless(run, model, params, log) } },
                    onBack = { finish() })
            }
        }
    }

    private fun modelFiles(): List<File> {
        val dirs = listOfNotNull(getExternalFilesDir("models"), File(filesDir, "models"))
        return dirs.flatMap { it.listFiles { f -> f.name.endsWith(".gguf") }.orEmpty().toList() }.sortedBy { it.length() }
    }

    private fun paramsFromIntent(topology: CpuTopology): EngineParams {
        val i = intent
        val threads = i.getIntExtra("threads", 4)
        val cpus = when (val c = i.getStringExtra("cpus") ?: "") {
            "big" -> topology.cpuList(topology.bigCores)
            "all", "" -> ""
            else -> c
        }
        return EngineParams(
            nCtx = i.getIntExtra("nctx", 4096),
            nBatch = i.getIntExtra("batch", 512),
            nUbatch = i.getIntExtra("ubatch", 512),
            threads = threads,
            cpus = cpus,
            strictCpu = i.getBooleanExtra("strict", false),
            typeK = KvType.valueOf(i.getStringExtra("kv") ?: "F16"),
            typeV = KvType.valueOf(i.getStringExtra("kv") ?: "F16"),
            flashAttn = FlashAttn.valueOf(i.getStringExtra("fa") ?: "AUTO"),
        )
    }

    private suspend fun runHeadless(run: String, model: File?, params: EngineParams, log: androidx.compose.runtime.MutableState<String>) {
        fun say(s: String) { log.value += s + "\n"; Log.i("BOAR_BENCH", s) }
        if (model == null) { say("no .gguf in ${getExternalFilesDir("models")}"); return }
        val rssBefore = rssKb()
        val t0 = System.nanoTime()
        session?.close()
        val s = LlamaSession.load(model.absolutePath, params) ?: run { say("load failed: ${model.name}"); return }
        session = s
        val loadMs = (System.nanoTime() - t0) / 1e6
        say("loaded ${model.name} in ${"%.0f".format(loadMs)} ms · ${s.info}")
        val out = JSONObject()
            .put("model", model.name).put("params", JSONObject(params.toJson())).put("cpuBuild", BoarEngine.loadedVariant).put("loadMs", loadMs)
            .put("device", android.os.Build.MODEL).put("soc", if (android.os.Build.VERSION.SDK_INT >= 31) android.os.Build.SOC_MODEL else android.os.Build.HARDWARE)
            .put("system", BoarEngine.systemInfo())
        when (run) {
            "bench" -> {
                val r = s.bench(intent.getIntExtra("pp", 512), intent.getIntExtra("tg", 128), intent.getIntExtra("reps", 3))
                say("pp${r.nPp}: ${r.pp?.mean?.let { "%.1f".format(it) }} t/s ±${r.pp?.sd?.let { "%.1f".format(it) }} · tg${r.nTg}: ${r.tg?.mean?.let { "%.1f".format(it) }} t/s ±${r.tg?.sd?.let { "%.1f".format(it) }} · threads ${r.threads}")
                out.put("pp", r.pp?.mean).put("ppSd", r.pp?.sd).put("tg", r.tg?.mean).put("tgSd", r.tg?.sd)
            }
            else -> {
                val q = intent.getStringExtra("prompt") ?: "Why do we have seasons on Earth? Answer in three sentences."
                val fmt = s.formatChat(listOf(ChatMessage("user", q)), enableThinking = false)
                val text = StringBuilder()
                s.generate(fmt.prompt, Sampling(nPredict = intent.getIntExtra("npredict", 256), stops = fmt.stops)).collect { e ->
                    when (e) {
                        is GenerationEvent.Piece -> text.append(e.text)
                        is GenerationEvent.Done -> {
                            val m = e.metrics
                            say(text.toString())
                            say("ttft ${"%.0f".format(m.ttftMs)} ms · prefill ${"%.1f".format(m.prefillTokPerSec)} t/s · decode ${"%.1f".format(m.decodeTokPerSec)} t/s · ${m.generatedTokens} tok · ${m.stopReason}")
                            out.put("answer", text.toString()).put("ttftMs", m.ttftMs).put("prefillTokPerSec", m.prefillTokPerSec)
                                .put("decodeTokPerSec", m.decodeTokPerSec).put("generatedTokens", m.generatedTokens).put("stopReason", m.stopReason)
                        }
                    }
                }
            }
        }
        out.put("rssKbBefore", rssBefore).put("rssKbAfter", rssKb()).put("pssKb", pssKb()).put("thermal", thermal())
        val dir = File(getExternalFilesDir(null), "results").apply { mkdirs() }
        File(dir, "${run}-${System.currentTimeMillis()}.json").writeText(out.toString(2))
        say("RESULT ${out}")
    }

    private fun rssKb(): Long = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("VmRSS:") }.split(Regex("\\s+"))[1].toLong()
    }.getOrDefault(-1L)

    private fun pssKb(): Int {
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.getProcessMemoryInfo(intArrayOf(android.os.Process.myPid())).firstOrNull()?.totalPss ?: -1
    }

    private fun thermal(): Int = (getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus

    override fun onDestroy() {
        session?.close()
        super.onDestroy()
    }
}

@Composable
private fun BenchScreen(
    models: List<File>,
    topology: CpuTopology,
    log: String,
    runState: team.sopa.boar.engine.eval.BenchRunState?,
    onLog: (String) -> Unit,
    onRun: (String, File?, EngineParams) -> Unit,
    onBack: () -> Unit,
) {
    var model by remember { mutableStateOf(models.firstOrNull()) }
    var threads by remember { mutableStateOf(4f) }
    var bigOnly by remember { mutableStateOf(false) }
    var nCtx by remember { mutableStateOf("4096") }
    var batch by remember { mutableStateOf("512") }
    var kv by remember { mutableStateOf(KvType.F16) }
    var fa by remember { mutableStateOf(FlashAttn.AUTO) }
    val scope = rememberCoroutineScope()

    fun params() = EngineParams(
        nCtx = nCtx.toIntOrNull() ?: 4096,
        nBatch = batch.toIntOrNull() ?: 512,
        nUbatch = minOf(batch.toIntOrNull() ?: 512, 512),
        threads = threads.toInt(),
        cpus = if (bigOnly) topology.cpuList(topology.bigCores) else "",
        typeK = kv, typeV = kv, flashAttn = fa,
    )

    val c = team.sopa.boar.ui.theme.Boar.colors
    val type = team.sopa.boar.ui.theme.Boar.type
    // Settings' layout (header, section cards, chips, link buttons), so the bench reads as part of BOAR. adb only.
    Column(Modifier.fillMaxSize().background(c.bgTerminal).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(c.bgSurface).padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("←", style = type.titleLg, color = c.textPrimary, modifier = Modifier.clickable(onClick = onBack).padding(4.dp))
            Text(t("native.bench.title"), style = type.titleLg, color = c.textHeading, modifier = Modifier.weight(1f))
            Text("ADB ONLY", style = type["mono.xs"], color = c.textAccentCyan, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.background(c.cyanBgSubtle, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // The log first, newest line on top, with how long since the last line (adam, Nov 12: an evaluation looked frozen
            // with its log at the bottom). A long answer writes nothing for a minute or two; the clock shows it's still going.
            // The phone's vitals above the log (adam, Nov 14): heat, throttling, cores and memory while a run goes.
            BenchVitals()
            team.sopa.boar.ui.BoarSection("Log") {
                val lines = remember(log) { BenchLog.newestFirst(log) }
                var lastAt by remember { mutableStateOf(System.currentTimeMillis()) }
                var now by remember { mutableStateOf(System.currentTimeMillis()) }
                androidx.compose.runtime.LaunchedEffect(log) { lastAt = System.currentTimeMillis() }
                androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1_000) } }
                // Yellow "last line N ago" only while a run goes; a run that ended says so (t9 1425: a finished run read as stalled).
                val ended = runState?.header()
                // The dot in a fixed status color: some themes repaint emerald as amber, and a finished run must not look like a running one.
                if (ended != null) Text(androidx.compose.ui.text.buildAnnotatedString {
                    withStyle(androidx.compose.ui.text.SpanStyle(color = if (runState.finished) androidx.compose.ui.graphics.Color(0xFF22C55E) else androidx.compose.ui.graphics.Color(0xFFEF4444))) { append(ended.substringBefore(' ')) }
                    append(ended.substring(ended.indexOf(' ').coerceAtLeast(0)))
                }, style = type["mono.xs"], color = c.textAccentEmerald, fontWeight = FontWeight.Bold)
                else Text(BenchLog.since(now - lastAt), style = type["mono.xs"], color = c.textAccentEmerald, fontWeight = FontWeight.Bold)
                // The run's progress, from the runner's own status (adam, 30 Nov: "i miss a progress bar there").
                runState?.progress?.let { p ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        androidx.compose.material3.LinearProgressIndicator(progress = { p }, modifier = Modifier.weight(1f).then(Modifier.height(6.dp)),
                            color = c.emerald500, trackColor = c.bgSubtle, strokeCap = androidx.compose.ui.graphics.StrokeCap.Round)
                        Text(runState.progressLine().orEmpty(), style = type["mono.xs"], color = c.textSecondary)
                    }
                }
                Text(lines, style = type["mono.xs"], color = c.textSecondary, modifier = Modifier.fillMaxWidth().background(c.bgTerminal, RoundedCornerShape(8.dp)).padding(10.dp))
            }
            // The model, engine and Run controls time the engine by hand on this screen only; evaluation runs over adb use
            // Device setup's engine settings (adam, 1 Dec: "read only for user?"). Folded, with that said, so they don't
            // read as the run's settings.
            // An adb run: what it uses, read-only (adam, 1 Dec: "just show what is being used to test in read only").
            if (runState != null) team.sopa.boar.ui.BoarSection(t("native.bench.thisRun")) {
                team.sopa.boar.ui.settings.SettingRow(t("native.bench.model")) { team.sopa.boar.ui.settings.RowValue(runState.model ?: "-") }
                Text(t("native.bench.engine"), style = type.body, color = c.textPrimary)
                Text(runState.setup ?: "-", style = type.subtext, color = c.textSecondary)
            }
            // No adb run: the speed test by hand, in plain words, folded.
            var timing by remember { mutableStateOf(false) }
            if (runState == null) team.sopa.boar.ui.BoarSection(t("native.bench.timing"), timing, { timing = !timing }, summary = t("native.bench.timingSummary")) {
                Text(t("native.bench.timingNote"), style = type.subtext, color = c.textSecondary)
            }
            if (runState == null && timing) team.sopa.boar.ui.BoarSection("Model") {
                if (models.isEmpty()) Text("Push a .gguf to Android/data/<package>/files/models", style = type.subtext, color = c.textAccentAmber)
                else team.sopa.boar.ui.settings.Choices(null, models.map { it to "${it.name} · ${it.length() / 1_000_000} MB" }, model) { model = it }
            }
            if (runState == null && timing) team.sopa.boar.ui.BoarSection("Engine") {
                Text("Threads: ${threads.toInt()}", style = type.caption, color = c.textSecondary, fontWeight = FontWeight.SemiBold)
                Slider(value = threads, onValueChange = { threads = it }, valueRange = 1f..topology.cores.size.coerceAtLeast(1).toFloat(),
                    steps = (topology.cores.size - 2).coerceAtLeast(0), colors = SliderDefaults.colors(thumbColor = c.emerald500, activeTrackColor = c.emerald500, inactiveTrackColor = c.bgSubtle))
                team.sopa.boar.ui.settings.Choices("Cores", listOf(false to "Any core", true to "Big cores ${topology.bigCores}"), bigOnly) { bigOnly = it }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BenchField("n_ctx", nCtx, Modifier.weight(1f)) { nCtx = it }
                    BenchField("n_batch", batch, Modifier.weight(1f)) { batch = it }
                }
                team.sopa.boar.ui.settings.Choices("KV cache", KvType.entries.map { it to it.name }, kv) { kv = it }
                team.sopa.boar.ui.settings.Choices("Flash attention", FlashAttn.entries.map { it to it.name }, fa) { fa = it }
            }
            if (runState == null && timing) team.sopa.boar.ui.BoarSection("Run") {
                team.sopa.boar.ui.settings.LinkButton(t("native.bench.speedButton")) { onRun("bench", model, params()) }
                team.sopa.boar.ui.settings.LinkButton(t("native.bench.askButton")) { onRun("ask", model, params()) }
            }
        }
    }
}

/** A number field as Settings would draw it: its label above, the input box below. */
@Composable
private fun BenchField(label: String, value: String, modifier: Modifier, onValue: (String) -> Unit) {
    val c = team.sopa.boar.ui.theme.Boar.colors
    val type = team.sopa.boar.ui.theme.Boar.type
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = type.caption, color = c.textSecondary, fontWeight = FontWeight.SemiBold)
        androidx.compose.foundation.text.BasicTextField(value, onValue, singleLine = true, textStyle = type.body.copy(color = c.textPrimary),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(c.emerald500),
            modifier = Modifier.fillMaxWidth().background(c.bgInput, RoundedCornerShape(8.dp)).border(1.dp, c.borderDefault, RoundedCornerShape(8.dp)).padding(10.dp))
    }
}

/** The bench log as shown: newest line first, the last [MAX] lines; "last line 42 s ago" under the heading. */
internal object BenchLog {
    const val MAX = 60
    fun newestFirst(log: String): String = log.trimEnd('\n').lines().takeLast(MAX).asReversed().joinToString("\n")
    fun since(ms: Long): String = (ms / 1000).let { s -> if (s < 60) "● last line ${s} s ago" else "● last line ${s / 60} min ${s % 60} s ago" }
}
