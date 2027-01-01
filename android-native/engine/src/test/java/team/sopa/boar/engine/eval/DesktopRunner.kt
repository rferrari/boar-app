package team.sopa.boar.engine.eval

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import team.sopa.boar.engine.BoarEngine
import team.sopa.boar.engine.EngineParams
import team.sopa.boar.engine.EngineTweaks
import team.sopa.boar.engine.LlamaSession
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.answer.AnswerEvent
import team.sopa.boar.engine.answer.AnswerPipeline
import team.sopa.boar.engine.answer.AnswerRequest
import team.sopa.boar.engine.answer.AnswerStage
import team.sopa.boar.engine.answer.Personalities
import team.sopa.boar.engine.answer.SearchArm
import team.sopa.boar.engine.answer.StagedAnswer
import team.sopa.boar.engine.answer.StagedEvent
import team.sopa.boar.engine.answer.StagedRequest
import team.sopa.boar.engine.db.NativeSqlite
import team.sopa.boar.engine.rag.BoarPack
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.answer.PersonalFiles
import team.sopa.boar.engine.rag.DocumentImport
import team.sopa.boar.engine.rag.FileQuestion
import team.sopa.boar.engine.rag.Compress
import team.sopa.boar.engine.rag.KnowledgeBase
import team.sopa.boar.engine.rag.MoreOfArticle
import team.sopa.boar.engine.rag.OpenPack
import team.sopa.boar.engine.rag.Packs
import team.sopa.boar.engine.rag.RetrievalMode
import team.sopa.boar.engine.rag.Retriever
import team.sopa.boar.engine.rag.SeedCorpus
import team.sopa.boar.engine.rag.WikiPack
import team.sopa.boar.engine.routing.Classify
import team.sopa.boar.engine.routing.ShortAnswer
import team.sopa.boar.engine.routing.TaskType
import team.sopa.boar.engine.settings.AppSettings
import java.io.File

/**
 * The desktop runner (docs/DESKTOP_RUNNER.md): a question set answered on this computer (Linux x86_64) through BOAR's
 * own answer path, the way the phone's bench runner does it (app/.../eval/DeviceEvalRunner.kt: runConfigs, answerRow,
 * stagedRow), so a 60-question run takes minutes instead of an hour on a phone. Test code only, never in the APK.
 * Skipped unless BOAR_DESKTOP_QUESTIONS is set; needs the host build of libboar_engine.so (engine/desktop/build.sh) in
 * BOAR_DESKTOP_LIB_DIR. Usage: engine/desktop/run.sh.
 *
 * Same as the phone: the knowledge base (built here from the bundled corpus and BOAR's guide and FAQ, as setup does),
 * the packs in name order, the search model, BALANCED retrieval, the chat's staged path (one generation; Detailed at its
 * Auto length, 1,024), the small-model prompt under 2 GB, the short-answer rule, the sampling defaults, the Auto engine
 * settings for an 8 GB phone (context 4096, batch 512, F16 KV, repacked weights). Different: the thread counts (this
 * machine's), the CPU kernels (x86 instead of ARM), and no Boar Labs (no tools, checks or plugins note): a build
 * without experimental features.
 */
class DesktopRunner {
    companion object {
        /** The app's own path, what the chat does today: StagedAnswer with today's sources (SearchArm.D). The default. */
        const val APP = "A"
        /** One answer through AnswerPipeline (staged off), the same prompt and sources as [APP]. */
        const val ONE_ANSWER = "D"
        /** The app path with Read more sources (SearchArm.S1_1000, MoreOfArticle), as the chat on a 12 GB phone with it on. */
        const val S1 = SearchArm.S1_1000
        /** The app path with figure sentences added inside D's budget (NumberArm). A measurement, not in the app. */
        const val NUMBERS = "N"
        /** [NUMBERS], the figures filling up to 1,000 source tokens. */
        const val NUMBERS_1000 = "N-1000"
        val ARMS = listOf(APP, ONE_ANSWER, S1, NUMBERS, NUMBERS_1000)

        /** BOAR_DESKTOP_ARM (any case), else the request's "searchArm" (D is the app path), else the app path. */
        fun arm(env: String?, requestSearchArm: String?): String {
            val named = env?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
                ?: return if (requestSearchArm == SearchArm.S1_1000) S1 else APP
            return ARMS.firstOrNull { it.uppercase() == named } ?: error("BOAR_DESKTOP_ARM is one of ${ARMS.joinToString(", ")}")
        }
    }

    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }

    private val repo = File("../..").canonicalFile
    private val assetsDir = File(repo, "android-native/app/src/main/assets")
    private fun asset(name: String) = File(assetsDir, "boar-data/$name").readText()

    @Test fun `answers the question set on the desktop`() {
        val questionsFile = env("BOAR_DESKTOP_QUESTIONS")
        assumeTrue("set BOAR_DESKTOP_QUESTIONS to run the desktop runner", questionsFile != null)
        runBlocking { run(File(questionsFile!!)) }
    }

    /** The questions and the request's own settings: a bench topic, or a device request (DeviceEval.parseRequest). */
    private class QuestionSet(val queries: List<EvalQuery>, val topic: BenchTopic?, val style: String?, val searchArm: String?)

    private fun questionSet(file: File): QuestionSet {
        val text = file.readText()
        val raw = Json.parseToJsonElement(text).jsonObject
        // A bench topic (app/src/main/assets/boar-data/topics/<id>.v<n>.json): the questions as the app takes them.
        if (raw["requestId"] == null && raw["version"] != null) {
            val topic = BenchTopic.parse(text)
            return QuestionSet(topic.queries(EvalSets.parse(asset("eval-set.json"))), topic, null, null)
        }
        // A device request, as BenchActivity reads it: its own "questions" ("pipeline": "legacy"), or "queries" ids from
        // the built-in set, or neither (the whole built-in set). Models, labs and presets are the phone's: not used here.
        val request = DeviceEval.parseRequest(text)
        val builtIn = EvalSets.parse(asset("eval-set.json"))
        val queries = request.questions ?: request.queries?.takeIf { it.isNotEmpty() }?.let { ids ->
            val all = builtIn.evalSet + builtIn.extraSets
            ids.map { id -> all.firstOrNull { it.id == id } ?: error("question \"$id\" isn't in eval-set.json") }
        } ?: builtIn.evalSet
        return QuestionSet(queries, null, request.style, request.searchArm)
    }

    private suspend fun run(questionsFile: File) {
        val home = System.getProperty("user.home")
        val models = File(home, ".local/share/boar-test-models")
        val out = File(env("BOAR_DESKTOP_OUT") ?: "build/desktop-runner").apply { mkdirs() }
        val modelFile = File(env("BOAR_DESKTOP_MODEL") ?: File(models, "qwen3-1.7b-q4km.gguf").path)
        val modelId = env("BOAR_DESKTOP_MODEL_ID") ?: modelFile.name.removeSuffix(".gguf")
        val embFile = File(env("BOAR_DESKTOP_EMBEDDING") ?: File(models, "embedding.gguf").path)
        val kbFile = File(env("BOAR_DESKTOP_KB") ?: File(out, "aoair_knowledge.db").path)
        val packFiles = env("BOAR_DESKTOP_PACKS")?.split(':')?.filter { it.isNotBlank() }?.map(::File).orEmpty()
        val threads = env("BOAR_DESKTOP_THREADS")?.toInt() ?: Runtime.getRuntime().availableProcessors()
        val limit = env("BOAR_DESKTOP_LIMIT")?.toInt()
        val commit = env("BOAR_DESKTOP_COMMIT") ?: runCatching {
            ProcessBuilder("git", "-C", repo.path, "rev-parse", "--short=8", "HEAD").start().inputStream.bufferedReader().readText().trim()
        }.getOrDefault("").ifBlank { "unknown" }
        // Uncommitted changes in the checkout: the rows say so ("dirty"), since appVersion names only the commit.
        val dirty = env("BOAR_DESKTOP_COMMIT") == null && runCatching {
            ProcessBuilder("git", "-C", repo.path, "status", "--porcelain", "--untracked-files=no").start().inputStream.bufferedReader().readText().isNotBlank()
        }.getOrDefault(false)
        // The app's versionName (app/build.gradle.kts's default) and where it ran.
        val versionName = runCatching {
            Regex("""versionName = .*?\?: "([^"]+)"""").find(File(repo, "android-native/app/build.gradle.kts").readText())?.groupValues?.get(1)
        }.getOrNull() ?: "unknown"
        val appVersion = "$versionName-desktop-$commit"
        val log = File(out, "runner.log")
        fun say(s: String) { val line = "[desktop] $s"; println(line); log.appendText(line + "\n") }

        val set = questionSet(questionsFile)
        val topic = set.topic
        val queries = set.queries.let { if (limit != null) it.take(limit) else it }
        val arm = arm(env("BOAR_DESKTOP_ARM"), set.searchArm)

        val catalog = Json.parseToJsonElement(asset("catalog.json")).jsonObject["models"]!!.jsonArray.map { it.jsonObject }
        val embSha = catalog.first { it["kind"]!!.jsonPrimitive.content == "embedding" && it["required"]?.jsonPrimitive?.content == "true" }["sha256"]!!.jsonPrimitive.content
        // The search model must be the app's: packs are checked against its checksum, and the knowledge base's vectors
        // aren't re-embedded when it changes, so another one would mix two models' vectors.
        val embFileSha = java.security.MessageDigest.getInstance("SHA-256").let { md ->
            embFile.inputStream().use { input -> val buf = ByteArray(1 shl 20); while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        check(embFileSha == embSha) { "${embFile.path} isn't the app's search model (sha256 $embFileSha, catalog.json has $embSha)" }
        val modelLabel = catalog.firstOrNull { it["id"]?.jsonPrimitive?.content == modelId }?.get("label")?.jsonPrimitive?.content ?: modelId

        BoarEngine.init(env("BOAR_DESKTOP_LIB_DIR") ?: System.getProperty("java.library.path").split(':').first(), "best")
        say("engine: ${BoarEngine.systemInfo()}")

        // The search model as the bench opens it (nCtx 512, embeddings), with this machine's threads.
        val embedder = LlamaSession.load(embFile.path, EngineParams(nCtx = 512, threads = minOf(threads, 4), embeddings = true))
            ?: error("can't load the search model ${embFile.path}")
        val closeables = mutableListOf<AutoCloseable>()
        try {
            val kbDb = NativeSqlite.open(kbFile.path)
            closeables += kbDb
            val kb = KnowledgeBase(kbDb)
            seedKnowledgeBase(kb, embedder, ::say)
            env("BOAR_DESKTOP_IMPORTS")?.split(':')?.filter { it.isNotBlank() }?.let { importFiles(kb, embedder, it.map(::File), ::say) }

            // Local pack files in name order, read-only, as DeviceEvalRunner.openRetrieval opens files/corpus/*.sqlite.
            val packs = packFiles.sortedBy { it.name }.mapNotNull { f ->
                val db = NativeSqlite.open(f.path, readOnly = true)
                val meta = db.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap()
                val id = "local-${f.name.removeSuffix(".sqlite")}"
                when (Packs.packFormat(meta, embSha)) {
                    1 -> OpenPack.Format1(id, db).also { closeables += db }
                    2 -> OpenPack.Format2(id, WikiPack.open(db, NativeSqlite.zstd, leadDots = NativeSqlite.leadDots.takeIf { System.getenv("BOAR_LEAD_DOTS") != "0" })).also { closeables += db }
                    else -> { db.close(); say("pack ${f.name} skipped (not a pack for this search model)"); null }
                }
            }
            val lexicon: Map<String, String> = runCatching {
                Json.parseToJsonElement(File(repo, "assets/lexicon/pt-en.json").readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }
            }.getOrDefault(emptyMap())
            val embed: (String) -> FloatArray = { text -> runBlocking { embedder.embed(text) } }
            // The search model's own similarity floors, as BoarServices.retriever and DeviceEvalRunner pass them.
            val retriever = Retriever(kb, { packs }, embed, { lexicon }, team.sopa.boar.engine.rag.SearchModelFloors.forModel(embSha))
            // BOAR_DESKTOP_PASSAGE_RERANK=off: the search before V24 (PassageRerank), to compare a run with the app's.
            if (env("BOAR_DESKTOP_PASSAGE_RERANK")?.lowercase() == "off") retriever.passageRerank = false
            val rerankOn = retriever.passageRerank && team.sopa.boar.engine.rag.PassageRerank.of(packs, kb, embSha) != null
            say("passage rerank (V24): ${if (rerankOn) "on" else if (!retriever.passageRerank) "off (BOAR_DESKTOP_PASSAGE_RERANK)" else "off (a pack without chunk_vecs from this search model)"}")
            say("retrieval: knowledge base (${kb.chunkCount()} chunks) + ${packs.size} packs (${packs.joinToString { it.id }}), lexicon ${lexicon.size} names")

            // Auto settings for an 8 GB phone (the F3): context 4096, batch 512, F16 KV, repacked weights; this machine's threads.
            val params = EngineParams(nCtx = EngineTweaks.contextSizeForRam(8L * 1024 * 1024 * 1024), threads = threads, threadsBatch = threads)
            val t0 = System.nanoTime()
            val server = env("BOAR_DESKTOP_SERVER")?.trimEnd('/')
            // BOAR_DESKTOP_SERVER: generation on a llama-server (the GPU), the prompt still formatted by our JNI on the
            // same GGUF (CPU, small context, mapped weights: templating only). Unset: everything on our JNI.
            val model: TextModel = if (server != null) {
                // A model our pin can't open is formatted by the server's own template instead (ServerModel).
                ServerModel(server, if (env("BOAR_DESKTOP_SERVER_TEMPLATE") != null) null
                    else LlamaSession.load(modelFile.path, EngineParams(nCtx = 256, threads = 1, repack = false)),
                    readTimeoutMs = (env("BOAR_DESKTOP_SERVER_TIMEOUT_S")?.toInt() ?: 600) * 1000)
            } else LlamaSession.load(modelFile.path, params) ?: error("can't load ${modelFile.path}")
            closeables += model
            val session: TextModel = env("BOAR_DESKTOP_PROMPT_LOG")?.let { PromptLog(model, File(it)) } ?: model
            var loadMs = (System.nanoTime() - t0) / 1e6
            var residency = "cold"
            say("model $modelId loaded in ${"%.0f".format(loadMs)} ms (" + (server?.let { "llama-server $it, prompts formatted by: ${(model as ServerModel).formatter}" } ?: "$params") + ")")

            val runId = DeviceEval.newRunId()
            val rowsFile = File(out, "$runId.jsonl")
            val personalities = Personalities.parse(asset("personalities.json"))
            val runStyle = env("BOAR_DESKTOP_STYLE") ?: set.style ?: personalities.defaultId
            val maxTokens = AppSettings.autoMaxTokens(runStyle)
            // What the run ran on (RunManifest), beside its rows: a desktop run is never read as a phone run.
            RunManifest(
                runId = runId, kind = RunManifest.DESKTOP, createdAt = System.currentTimeMillis(), appVersion = appVersion,
                buildCommit = commit + if (dirty) "+" else "", device = "desktop " + System.getProperty("os.name") + (server?.let { " + llama-server" } ?: ""),
                totalRamBytes = null,
                models = listOf(RunManifest.Item(modelId, modelFile.path, modelFile.length())),
                // Only the packs opened (one for another search model is skipped above).
                packs = packs.map { p -> packFiles.first { "local-" + it.name.removeSuffix(".sqlite") == p.id }.let { f -> RunManifest.Item(p.id, f.path, f.length()) } },
                knowledgeBase = true,
                searchModel = RunManifest.Item("search", embFile.path, embFile.length(), runCatching { sha256(embFile) }.getOrNull()),
                styles = listOf(runStyle), questionSets = set.queries.map { it.setVersion }.distinct(),
                creativity = team.sopa.boar.engine.answer.AnswerTemperature.levelInUse.id,
                temperature = team.sopa.boar.engine.answer.AnswerTemperature.current,
            ).write(out)
            val small = modelFile.length() < Personalities.SMALL_MODEL_BYTES
            val classify: (String) -> String = { q -> Classify.classifyTask(q).value }
            val irrelevant: (String) -> Boolean = { t -> Classify.isRetrievalIrrelevant(TaskType.of(t)) }
            val retrievalMode = RetrievalMode.BALANCED
            val retrievalParams = retrievalMode.params()
            val retrieve: (String, Int) -> List<Chunk> = { query, k -> retriever.retrieve(query, k, params = retrievalParams) }
            // Read more sources (S1) as the app builds it, over the same knowledge base, packs and search model.
            val more = MoreOfArticle(kb, { packs }, embed, { embSha })
            val numbers = NumberArm(more, { packs }, embed)
            val (sources, searchArm) = when (arm) {
                S1 -> more.contextFor(SearchArm.S1_1000) to SearchArm.S1_1000
                NUMBERS -> numbers.nContext() to NUMBERS
                NUMBERS_1000 -> numbers.nContext(1000) to NUMBERS_1000
                else -> null to SearchArm.D
            }
            say("run $runId: ${queries.size} questions, arm $arm (sources $searchArm), style $runStyle, maxTokens $maxTokens, small model $small -> ${rowsFile.path}")
            val runStart = System.nanoTime()
            for ((i, q) in queries.withIndex()) {
                more.clear()
                numbers.reset()
                // As runConfigs: the chat's short-answer rules (health, seed phrase, small talk answer in Succinct).
                val style = if (ShortAnswer.reason(runStyle, q.query, null) != null) "succinct" else runStyle
                val (systemPrompt, styleReminder) = personalities.promptFor(style, null, small)
                val rowLimit = if (ShortAnswer.isSmallTalk(q.query)) minOf(maxTokens, AppSettings.AUTO_MAX_TOKENS) else maxTokens
                // A question about the imported files, as the chat takes it: the list without a model, the rest from the files alone.
                // BOAR_DESKTOP_FILE_QUESTIONS=off: every question searches everything, as before BOAR-262.
                val about = if (env("BOAR_DESKTOP_FILE_QUESTIONS")?.lowercase() == "off") FileQuestion.None else FileQuestion.of(q.query, retriever.ownFiles())
                val row = if (about != FileQuestion.None)
                    answerRow(session, { query, k -> retriever.retrieve(query, k, params = PersonalFiles.retrieval(retrievalParams, about, q.query)) }, runId, modelId, modelLabel, q, style,
                        PersonalFiles.stylePrompt(systemPrompt), styleReminder, minOf(rowLimit, AppSettings.AUTO_MAX_TOKENS_FILES), residency, loadMs, retrievalMode, classify, irrelevant, appVersion,
                        about, retriever)
                else if (arm == ONE_ANSWER)
                    answerRow(session, retrieve, runId, modelId, modelLabel, q, style, systemPrompt, styleReminder, rowLimit, residency, loadMs,
                        retrievalMode, classify, irrelevant, appVersion)
                else
                    stagedRow(session, retrieve, runId, modelId, modelLabel, q, style, systemPrompt, styleReminder, rowLimit, residency, loadMs,
                        retrievalMode, personalities, classify, irrelevant, appVersion, sources)
                residency = "resident"
                loadMs = 0.0
                // What the arm did for this question (S1: MoreOfArticle.last; N: NumberArm.note).
                val armNote: Map<String, JsonElement> = when (arm) {
                    S1 -> more.last?.let { f ->
                        mapOf("articles" to f.articles, "articlePassages" to f.articlePassages, "addedPerArticle" to f.addedPerArticle,
                            "leadsAdded" to f.leadsAdded, "leadsAlreadyInD" to f.leadsAlreadyInD).mapValues { toJsonElement(it.value) }
                    }.orEmpty()
                    NUMBERS, NUMBERS_1000 -> numbers.note.toMap()
                    else -> emptyMap()
                }
                // As runConfigs: every row says the pass's style and the labs the request switched on (none); desktop
                // rows also say the arm, the host and who formatted the prompt.
                val styled = JsonObject(row + listOfNotNull(
                    "style" to JsonPrimitive(runStyle), "labsOn" to JsonArray(emptyList()),
                    "arm" to JsonPrimitive(arm), "searchArm" to JsonPrimitive(searchArm), "dirty" to JsonPrimitive(dirty),
                    armNote.takeIf { it.isNotEmpty() }?.let { "armNote" to JsonObject(it) },
                    "host" to JsonPrimitive(if (server != null) "desktop-server" else "desktop"),
                    "promptFormatter" to JsonPrimitive((model as? ServerModel)?.formatter ?: "jni"), "threads" to JsonPrimitive(threads),
                ).toMap())
                // A topic's rows say the topic and its rules' checks (Scorecard.check), as the scorecard reads them.
                val checked = topic?.question(q.id)?.rules?.let { rules ->
                    JsonObject(styled + mapOf("topic" to JsonPrimitive(topic.id), "topicVersion" to JsonPrimitive(topic.version),
                        "checks" to JsonArray(Scorecard.check(styled, rules).map { c ->
                            JsonObject(mapOf("rule" to JsonPrimitive(c.rule), "ok" to JsonPrimitive(c.ok), "detail" to JsonPrimitive(c.detail)))
                        })))
                } ?: styled
                rowsFile.appendText(checked.toString() + "\n")
                say("${i + 1}/${queries.size} ${q.id}: ${styled["outcome"]?.jsonPrimitive?.content} in ${"%.1f".format((styled["totalLatencyMs"]?.jsonPrimitive?.content?.toDouble() ?: 0.0) / 1000)} s, " +
                    "${styled["tokensGenerated"]} pieces, first source ${(styled["retrievedTitles"] as? JsonArray)?.firstOrNull()}")
            }
            say("done: ${queries.size} questions in ${"%.1f".format((System.nanoTime() - runStart) / 1e9)} s -> ${rowsFile.path}")
        } finally {
            closeables.asReversed().forEach { runCatching { it.close() } }
            embedder.close()
        }
    }

    /**
     * The knowledge base as setup builds it (SetupViewModel.index, then BoarServices.syncBoarPack): the built-in corpus
     * plus the Encyclopedia tier's corpus packs (corpus-standard, corpus-full), then BOAR's guide and FAQ. Embeds only
     * what's missing, so a second run reuses the file.
     */
    private suspend fun seedKnowledgeBase(kb: KnowledgeBase, embedder: LlamaSession, say: (String) -> Unit) {
        val corpus = File(repo, "assets/corpus")
        val collections = listOf(SeedCorpus.Collection(SeedCorpus.BUILTIN, SeedCorpus.docs(SeedCorpus.BUILTIN, File(corpus, "corpus.json").readText()))) +
            listOf("corpus-standard", "corpus-full").map { id -> SeedCorpus.Collection(id, SeedCorpus.docs(id, File(corpus, "$id.json").readText())) }
        val t0 = System.nanoTime()
        val embedded = SeedCorpus(kb) { text -> embedder.embed(text) }.seed(collections)
        val guides = File(assetsDir, "boar-guide").listFiles { f -> f.name.endsWith(".md") }.orEmpty().associate { it.name.removeSuffix(".md") to it.readText() }
        val faq = File(assetsDir, "boar-faq/faq.json").takeIf { it.isFile }?.readText()
        val boar = kb.syncBoar(BoarPack.passages(guides, faq)) { embedder.embed(it) }
        say("knowledge base: embedded $embedded corpus documents and $boar BOAR passages in ${"%.1f".format((System.nanoTime() - t0) / 1e9)} s")
    }

    /** The user's files as Knowledge → My imports takes them (DocumentImport), one import each; a PDF's text comes from pdftotext. Skips one already in. */
    private suspend fun importFiles(kb: KnowledgeBase, embedder: LlamaSession, files: List<File>, say: (String) -> Unit) {
        val there = kb.ownFiles().map { it.name }.toSet()
        for (f in files.filter { it.name !in there }) {
            val text = if (!f.name.endsWith(".pdf", ignoreCase = true)) f.readText()
                else ProcessBuilder("pdftotext", "-layout", f.path, "-").redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).start().inputStream.bufferedReader().readText()
            check(text.isNotBlank()) { "no text in ${f.path}" }
            DocumentImport.import(kb, { embedder.embed(it) }, listOf(DocumentImport.File(f.name, f.length(), text)), f.name.substringBeforeLast('.'))
        }
        say("imports: ${kb.ownFiles().joinToString { "${it.name} (${it.parts} parts)" }}")
    }

    /** Each source as the prompt has it (desktop only, so an arm's sources can be checked) and their size in tokens. */
    private fun sent(sources: List<Chunk>?): Map<String, Any?> = mapOf(
        "sourcesSent" to JsonArray(sources.orEmpty().map { c -> JsonObject(mapOf("title" to JsonPrimitive(c.title), "body" to JsonPrimitive(c.body))) }),
        "sourceTokens" to sources?.sumOf { Compress.approxTokens("${it.title}\n${it.body}") },
    )

    /** DeviceEvalRunner.answerRow with staged off, field for field (no tool, no check: no Boar Labs). */
    private suspend fun answerRow(
        s: TextModel, retrieve: (String, Int) -> List<Chunk>, runId: String, modelId: String, modelLabel: String, q: EvalQuery,
        personalityId: String, systemPrompt: String, styleReminder: String?, maxTokens: Int, residency: String, loadMs: Double,
        mode: RetrievalMode, classify: (String) -> String, retrievalIrrelevant: (String) -> Boolean, appVersion: String,
        about: FileQuestion = FileQuestion.None, retriever: Retriever? = null,
    ): JsonObject {
        val pt = team.sopa.boar.engine.answer.AnswerLanguage.of(q.query) == team.sopa.boar.engine.answer.AnswerLanguage.Lang.PT
        if (about == FileQuestion.ListFiles) return json(
            "modelId" to modelId, "configId" to "model:$modelId", "outcome" to "success", "runId" to runId, "personalityId" to personalityId, "queryId" to q.id, "query" to q.query,
            "answer" to FileQuestion.listText(retriever!!.ownFiles(), retriever.ownFiles(active = false), pt), "totalLatencyMs" to 0.0, "tokensGenerated" to 0, "path" to PersonalFiles.LIST_TOOL)
        val summaryLine = if (about.readsFiles && PersonalFiles.asksSummary(q.query)) (if (pt) PersonalFiles.SUMMARY_PT else PersonalFiles.SUMMARY_EN) else null
        val base = AnswerRequest(q.query, systemPrompt, summaryLine ?: styleReminder, maxTokens)
        // The F3's context (8 GB), as the runner's CPU path opens it.
        val request = if (!about.readsFiles) base else PersonalFiles.request(base, EngineTweaks.contextSizeForRam(8L * 1024 * 1024 * 1024),
            if (pt) PersonalFiles.NOT_FOUND_PT else PersonalFiles.NOT_FOUND, retriever!!.filesNote(about))
        val pipeline = AnswerPipeline(s, { query, k -> retrieve(query, k).map { team.sopa.boar.engine.answer.LabRanges.marked(it, pt) } }, classify, retrievalIrrelevant)
        val peak = PeakRss().apply { start() }
        val start = System.nanoTime()
        var genStart = 0L
        var firstToken = 0L
        var tokens = 0
        var done: AnswerEvent.Done? = null
        var error: String? = null
        try {
            pipeline.answer(request).collect { e ->
                when (e) {
                    is AnswerEvent.Stage -> if (e.stage == AnswerStage.THINKING) genStart = System.nanoTime()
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
        val answer = (d?.text ?: "").let { if (about.readsFiles) PersonalFiles.dropHedge(it) else it }
        val ttftMs = if (genStart > 0) ((if (firstToken > 0) firstToken else end) - genStart) / 1e6 else null
        val genLatency = if (genStart > 0 && ttftMs != null) (end - genStart) / 1e6 - ttftMs else null
        val outcome = if (error != null) "failure" else if (answer.isNotBlank()) "success" else "failure"
        val m = d?.metrics
        val titles = d?.sources?.map { it.title } ?: emptyList()
        val taskType = d?.taskType ?: classify(q.query)
        return json(
            "modelId" to modelId, "taskType" to taskType, "adaptiveRoutingUsed" to false,
            "reasonCodes" to DeviceEval.fixedPlanReasonCodes(!retrievalIrrelevant(taskType), modelId),
            "retrievalUsed" to (titles.isNotEmpty()), "modelSwitches" to 0, "crossMessageModelSwitch" to false,
            "modelResidency" to residency, "modelLoadMs" to loadMs, "ttftMs" to ttftMs, "generationLatencyMs" to genLatency,
            "totalLatencyMs" to (end - start) / 1e6, "tokensGenerated" to tokens, "tokPerSec" to DeviceEval.tokensPerSecond(tokens, genLatency),
            "peakRssBytes" to peakRss, "outcome" to outcome, "errorMessage" to (error ?: if (outcome == "failure") "empty answer" else null),
            "runId" to runId, "evalSetVersion" to q.setVersion, "retrievalMs" to d?.retrievalMs,
            "contextTokensBefore" to d?.tokensBefore, "contextTokensAfter" to d?.tokensAfter,
            "promptTokens" to m?.promptTokensDecoded, "promptMs" to m?.prefillMs, "cachedTokens" to m?.let { it.promptTokens - it.promptTokensDecoded },
            "predictedTokens" to m?.generatedTokens, "predictedMs" to m?.decodeMs,
            "configId" to "model:$modelId", "configLabel" to modelLabel, "personalityId" to personalityId, "maxTokens" to maxTokens,
            "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to answer, "promptFormat" to d?.promptFormat,
            "retrievedTitles" to titles, "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, titles),
            "fileSources" to d?.sources.orEmpty().filter { it.collectionId != null }.map { it.title },
            // The answer's numbers that no source (nor the question) has, as the staged path checks them.
            "unsupportedNumbers" to StagedAnswer.unsupportedNumbers(answer, d?.sources.orEmpty().map { "${it.title}\n${it.body}" } + q.query),
            "timedOut" to false, "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion,
            "inferenceEngine" to "builtin", "retrievalMode" to mode.name.lowercase(), "path" to if (about.readsFiles) PersonalFiles.PATH else "single",
        ).let { JsonObject(it + json(*sent(d?.sources).toList().toTypedArray())) }
    }

    /** DeviceEvalRunner.stagedRow, field for field (no tool, no plugins note: no Boar Labs). */
    private suspend fun stagedRow(
        s: TextModel, retrieve: (String, Int) -> List<Chunk>, runId: String, modelId: String, modelLabel: String, q: EvalQuery,
        personalityId: String, systemPrompt: String, styleReminder: String?, maxTokens: Int, residency: String, loadMs: Double,
        mode: RetrievalMode, personalities: Personalities, classify: (String) -> String, retrievalIrrelevant: (String) -> Boolean, appVersion: String,
        /** The sources it reads (StagedAnswer's context): null for today's, as SearchArm.D. */
        sources: ((String, List<Chunk>, String) -> Compress.Result)?,
    ): JsonObject {
        val shortReminder = personalities.promptFor("succinct", null).second
        val peak = PeakRss().apply { start() }
        val start = System.nanoTime()
        var tokens = 0
        var done: StagedEvent.Done? = null
        var error: String? = null
        try {
            StagedAnswer(retrieve, classify, retrievalIrrelevant, context = sources)
                .answer(StagedRequest(q.query, systemPrompt, shortReminder, styleReminder.takeIf { personalityId != "succinct" }, maxTokens),
                    load = { s }, shouldStop = { false })
                .collect { e ->
                    when (e) {
                        is StagedEvent.Piece -> tokens++
                        is StagedEvent.Done -> done = e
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
            "modelId" to modelId, "taskType" to taskType, "adaptiveRoutingUsed" to false,
            "reasonCodes" to DeviceEval.fixedPlanReasonCodes(!retrievalIrrelevant(taskType), modelId),
            "retrievalUsed" to titles.isNotEmpty(), "modelSwitches" to 0, "crossMessageModelSwitch" to false,
            "modelResidency" to residency, "modelLoadMs" to loadMs, "ttftMs" to t?.introFirstMs, "generationLatencyMs" to genLatency,
            "totalLatencyMs" to (end - start) / 1e6, "tokensGenerated" to tokens, "tokPerSec" to DeviceEval.tokensPerSecond(tokens, genLatency),
            "peakRssBytes" to peakRss, "outcome" to outcome, "errorMessage" to (error ?: if (outcome == "failure") "empty answer" else null),
            "runId" to runId, "evalSetVersion" to q.setVersion, "retrievalMs" to d?.retrievalMs,
            "promptTokens" to m?.promptTokensDecoded, "promptMs" to m?.prefillMs, "cachedTokens" to m?.let { it.promptTokens - it.promptTokensDecoded },
            "predictedTokens" to m?.generatedTokens, "predictedMs" to m?.decodeMs,
            "configId" to "model:$modelId", "configLabel" to modelLabel, "personalityId" to personalityId, "maxTokens" to maxTokens,
            "queryId" to q.id, "category" to q.category, "query" to q.query, "answer" to answer, "promptFormat" to if (s.hasChatTemplate) "chat-template" else "plain",
            "retrievedTitles" to titles, "expectedKbTitles" to q.expectedKbTitles, "expectedKbHit" to DeviceEval.expectedKbHit(q.expectedKbTitles, titles),
            "timedOut" to false, "createdAt" to System.currentTimeMillis(), "engine" to "native", "appVersion" to appVersion,
            "inferenceEngine" to "builtin", "retrievalMode" to mode.name.lowercase(),
            "path" to "staged", "stagedSourcesMs" to t?.sourcesMs, "stagedIntroFirstMs" to t?.introFirstMs, "stagedIntroDoneMs" to t?.introDoneMs,
            "stagedKeyFacts" to d?.keyFacts?.size, "stagedSources" to d?.sources?.size,
            "unsupportedNumbers" to d?.unsupported,
            "fileSources" to d?.sources.orEmpty().filter { it.collectionId != null }.map { it.title },
        ).let { JsonObject(it + json(*sent(d?.sources).toList().toTypedArray())) }
    }

    /** Peak resident memory while a question runs, sampled from /proc (VmRSS) every 250 ms, as the phone's runner does. */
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

    /** A JSON object from pairs; null values are left out (DeviceEvalRunner's json). */
    private fun json(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.mapNotNull { (k, v) -> v?.let { k to toJsonElement(it) } }.toMap())

    private fun toJsonElement(v: Any): JsonElement = when (v) {
        is String -> JsonPrimitive(v)
        is Boolean -> JsonPrimitive(v)
        is Int -> JsonPrimitive(v)
        is Long -> JsonPrimitive(v)
        is Double -> JsonPrimitive(v)
        is List<*> -> JsonArray(v.filterNotNull().map(::toJsonElement))
        is JsonElement -> v
        else -> JsonPrimitive(v.toString())
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
