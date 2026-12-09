package team.sopa.boar.engine.eval

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import team.sopa.boar.engine.BoarEngine
import team.sopa.boar.engine.EngineParams
import team.sopa.boar.engine.LlamaSession
import team.sopa.boar.engine.db.NativeSqlite
import team.sopa.boar.engine.rag.BoarPack
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.rag.Compress
import team.sopa.boar.engine.rag.KnowledgeBase
import team.sopa.boar.engine.rag.OpenPack
import team.sopa.boar.engine.rag.Packs
import team.sopa.boar.engine.rag.PassageRerank
import team.sopa.boar.engine.rag.RagPure
import team.sopa.boar.engine.rag.RetrievalMode
import team.sopa.boar.engine.rag.Retriever
import team.sopa.boar.engine.rag.SearchModelFloors
import team.sopa.boar.engine.rag.SearchTiming
import team.sopa.boar.engine.rag.WikiPack
import team.sopa.boar.engine.routing.Classify
import team.sopa.boar.engine.routing.TaskType
import java.io.File

/**
 * What reaches the prompt, old search against new, without generating (test code, never in the APK). For each question
 * and each arm, the chat's source step as StagedAnswer runs it: classify, Retriever.retrieve(question, 4) through the
 * app's own code, Compress.forAnswer. One JSONL row per question: the sources sent, their tokens, the search time.
 * Skipped unless BOAR_PROBE_SETS is set. Ported from measure/rag-search (a35d4a2e), which measured V24 as an arm of its own.
 *
 * Arms (BOAR_PROBE_ARMS, comma-separated):
 * - base: the search before V24 (Retriever.passageRerank off);
 * - app: the app's search as it ships (V24 when every pack stores chunk_vecs from this search model, else base);
 * - V24ref: measure/rag-search's V24 arm, outside the app: today's 24, ranked by the stored vector or, without one, a
 *   vector embedded now (on a pack without chunk_vecs this embeds 24 passages a question: the cost the app avoids).
 *   A pack with chunk_vecs from this search model gives its stored vectors even when another pack has none.
 *
 * Env: BOAR_PROBE_SETS "label=file;label=file" (a bench topic, or a device request: its questions, queries or preset),
 * BOAR_DESKTOP_PACKS, BOAR_DESKTOP_EMBEDDING and BOAR_DESKTOP_KB (DesktopRunner's defaults; + BOAR_DESKTOP_NO_KB: the
 * file must be empty), BOAR_DESKTOP_OUT,
 * BOAR_DESKTOP_LIB_DIR, BOAR_PROBE_REPEAT (searches per question, the time is the median), BOAR_PROBE_THREADS (4).
 */
class RetrievalProbe {
    private fun env(name: String): String? = System.getenv(name)?.takeIf { it.isNotBlank() }
    private val repo = File("../..").canonicalFile
    private val assetsDir = File(repo, "android-native/app/src/main/assets")
    private fun asset(name: String) = File(assetsDir, "boar-data/$name").readText()

    @Test fun `measures what reaches the prompt, old search and new`() {
        val sets = env("BOAR_PROBE_SETS")
        assumeTrue("set BOAR_PROBE_SETS to run the retrieval probe", sets != null)
        runBlocking { run(sets!!) }
    }

    private fun queries(file: File): List<EvalQuery> {
        val text = file.readText()
        val raw = Json.parseToJsonElement(text).jsonObject
        if (raw["requestId"] == null && raw["version"] != null) return BenchTopic.parse(text).queries(EvalSets.parse(asset("eval-set.json")))
        val request = DeviceEval.parseRequest(text)
        val builtIn = EvalSets.parse(asset("eval-set.json"))
        // A preset ("fast-plugins"): its topics' questions, in order, each once (BenchPresets.plan); models and passes aren't used here.
        request.preset?.let { preset ->
            val names = File(assetsDir, "boar-data/topics").list().orEmpty().toList()
            val topics = BenchTopic.newest(names).map { BenchTopic.parse(asset("topics/$it")) }.associateBy { it.id }
            val seen = HashSet<String>()
            return preset.topics.flatMap { id -> (topics[id] ?: error("unknown topic \"$id\" (${topics.keys.sorted().joinToString(", ")})")).queries(builtIn) }
                .filter { seen.add(it.id) }
        }
        return request.questions ?: request.queries?.takeIf { it.isNotEmpty() }?.let { ids ->
            val all = builtIn.evalSet + builtIn.extraSets
            ids.map { id -> all.firstOrNull { it.id == id } ?: error("question \"$id\" isn't in eval-set.json") }
        } ?: builtIn.evalSet
    }

    private suspend fun run(setsSpec: String) {
        val out = File(env("BOAR_DESKTOP_OUT") ?: "build/retrieval-probe").apply { mkdirs() }
        // DesktopRunner's defaults: the search model in ~/.local/share/boar-test-models, the knowledge base in the output folder.
        val models = File(System.getProperty("user.home"), ".local/share/boar-test-models")
        val embFile = File(env("BOAR_DESKTOP_EMBEDDING") ?: File(models, "embedding.gguf").path)
        val kbFile = File(env("BOAR_DESKTOP_KB") ?: File(out, "aoair_knowledge.db").path)
        val packFiles = env("BOAR_DESKTOP_PACKS")?.split(':')?.filter { it.isNotBlank() }?.map(::File).orEmpty()
        val arms = (env("BOAR_PROBE_ARMS") ?: "base,app").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val repeat = env("BOAR_PROBE_REPEAT")?.toInt() ?: 1
        val log = File(out, "probe.log")
        fun say(s: String) { val line = "[probe] $s"; println(line); log.appendText(line + "\n") }

        BoarEngine.init(env("BOAR_DESKTOP_LIB_DIR")!!, "best")
        val catalog = Json.parseToJsonElement(asset("catalog.json")).jsonObject["models"]!!.jsonArray.map { it.jsonObject }
        val embSha = catalog.first { it["kind"]!!.jsonPrimitive.content == "embedding" && it["required"]?.jsonPrimitive?.content == "true" }["sha256"]!!.jsonPrimitive.content
        // As DesktopRunner: the search model must be the app's, or every row compares another model's vectors.
        val embFileSha = java.security.MessageDigest.getInstance("SHA-256").let { md ->
            embFile.inputStream().use { input -> val buf = ByteArray(1 shl 20); while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        check(embFileSha == embSha) { "${embFile.path} isn't the app's search model (sha256 $embFileSha, catalog.json has $embSha)" }
        val threads = env("BOAR_PROBE_THREADS")?.toInt() ?: 4
        val embedder = LlamaSession.load(embFile.path, EngineParams(nCtx = 512, threads = threads, embeddings = true)) ?: error("can't load ${embFile.path}")
        val closeables = mutableListOf<AutoCloseable>()
        try {
            val kbDb = NativeSqlite.open(kbFile.path)
            closeables += kbDb
            val kb = KnowledgeBase(kbDb)
            if (env("BOAR_DESKTOP_NO_KB") != null) check(kb.chunkCount() == 0L) { "BOAR_DESKTOP_NO_KB: ${kbFile.path} has chunks" }
            say("knowledge base ${kbFile.path}: ${kb.chunkCount()} chunks")
            // As BoarServices.scanPacks and DesktopRunner open them: local files in name order, read-only.
            val packs = packFiles.sortedBy { it.name }.mapNotNull { f ->
                val db = NativeSqlite.open(f.path, readOnly = true)
                val meta = db.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap()
                val id = "local-${f.name.removeSuffix(".sqlite")}"
                when (Packs.packFormat(meta, embSha)) {
                    1 -> OpenPack.Format1(id, db).also { closeables += db }
                    2 -> OpenPack.Format2(id, WikiPack.open(db, NativeSqlite.zstd, leadDots = NativeSqlite.leadDots.takeIf { System.getenv("BOAR_LEAD_DOTS") != "0" })).also { closeables += db }
                    else -> { db.close(); say("pack ${f.name} skipped"); null }
                }
            }
            val lexicon: Map<String, String> = runCatching {
                Json.parseToJsonElement(File(repo, "assets/lexicon/pt-en.json").readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }
            }.getOrDefault(emptyMap())
            val embedCache = HashMap<String, FloatArray>()
            var embedMs = 0.0
            val embed: (String) -> FloatArray = { text ->
                embedCache.getOrPut(text) { val t = System.nanoTime(); runBlocking { embedder.embed(text) }.also { embedMs += (System.nanoTime() - t) / 1e6 } }
            }
            val floors = SearchModelFloors.forModel(embSha)
            val retriever = Retriever(kb, { packs }, embed, { lexicon }, floors)
            for (p in packs) if (p is OpenPack.Format2) {
                val t = System.nanoTime(); p.pack.warmUp()
                say("pack ${p.id}: ${p.pack.articleCount} articles, chunk vectors from this search model: ${p.pack.hasChunkVectorsFrom(embSha)}, warm-up ${"%.1f".format((System.nanoTime() - t) / 1e9)} s")
            }
            retriever.warmUp()
            val rerank = PassageRerank.of(packs, kb, embSha)
            say("V24 in the app's search: ${if (rerank != null) "on" else "off (a pack without chunk_vecs from this search model)"}")
            // V24ref's stored vectors: every pack whose chunk_vecs are this search model's, even when another pack has none
            // (the app then turns V24 off); that pack's passages are embedded now.
            val reference = PassageRerank(packs.filter { it !is OpenPack.Format2 || it.pack.hasChunkVectorsFrom(embSha) }, kb)
            val params = RetrievalMode.BALANCED.params()

            class Out(val sent: List<Chunk>, val retrieved: List<Chunk>, val note: Map<String, String>)
            fun compress(q: String, found: List<Chunk>, task: String) = Compress.forAnswerTopWhole(q, found, task).chunks
            fun search(arm: String, q: String, task: String): Out = when (arm) {
                "base", "app" -> {
                    retriever.passageRerank = arm == "app"
                    val found = try { retriever.retrieve(q, K, params = params) } finally { retriever.passageRerank = true }
                    Out(compress(q, found, task), found, emptyMap())
                }
                "V24ref" -> {
                    retriever.passageRerank = false
                    val wide = try { retriever.retrieve(q, PassageRerank.POOL, params = params) } finally { retriever.passageRerank = true }
                    val qv = embed(q)
                    val stored = reference.scores(wide, qv)
                    val scores = wide.map { c -> stored[c.chunkId] ?: RagPure.cosine(qv, embed("${c.title}\n${c.body}".take(1200))) }
                    val top = wide.indices.sortedByDescending { scores[it] }.take(K).map { wide[it] }
                    Out(compress(q, top, task), top, mapOf("pool" to wide.size.toString(), "stored" to stored.size.toString()))
                }
                else -> error("unknown arm $arm (base, app, V24ref)")
            }

            for (spec in setsSpec.split(';').filter { it.isNotBlank() }) {
                val (label, path) = spec.split('=', limit = 2)
                val qs = queries(File(path))
                for (arm in arms) {
                    val rowsFile = File(out, "$label.$arm.jsonl").apply { delete() }
                    val times = ArrayList<Double>()
                    val vecTimes = ArrayList<Double>()
                    for (q in qs) {
                        val task = Classify.classifyTask(q.query).value
                        val searches = !Classify.isRetrievalIrrelevant(TaskType.of(task)) || BoarPack.searchesAnyway(q.query)
                        var res: Out? = null
                        val ms = ArrayList<Double>()
                        val stages = ArrayList<Map<String, Double>>()
                        repeat(repeat) {
                            embedCache.clear() // the question's embedding counts in the search time, as on the phone
                            // And the packs' scans and stems: each sample (and each arm) searches as a new question would.
                            for (p in packs) if (p is OpenPack.Format2) p.pack.forgetQueries()
                            embedMs = 0.0
                            val sink = HashMap<String, Double>()
                            SearchTiming.sink = sink
                            val t = System.nanoTime()
                            res = try { if (searches) search(arm, q.query, task) else Out(emptyList(), emptyList(), emptyMap()) } finally { SearchTiming.sink = null }
                            ms += (System.nanoTime() - t) / 1e6
                            stages += sink
                        }
                        val r = res!!
                        // Each stage's time in the median sample (SearchTiming; stages nest, see there).
                        val stageMs = stages[ms.indices.sortedBy { ms[it] }[ms.size / 2]]
                        val med = ms.sorted()[ms.size / 2]
                        times += med
                        // The rerank's own cost in the app arm: reading and scoring the pool's stored vectors (no embedding).
                        val vecMs = if (arm == "app" && rerank != null && searches) {
                            retriever.passageRerank = false
                            val pool = try { retriever.retrieve(q.query, PassageRerank.POOL, params = params) } finally { retriever.passageRerank = true }
                            val qv = embed(q.query)
                            val t = System.nanoTime(); rerank.rerank(pool, qv, K); ((System.nanoTime() - t) / 1e6).also { vecTimes += it }
                        } else null
                        val row = JsonObject(buildMap {
                            put("queryId", JsonPrimitive(q.id)); put("query", JsonPrimitive(q.query)); put("category", JsonPrimitive(q.category ?: ""))
                            put("taskType", JsonPrimitive(task)); put("arm", JsonPrimitive(arm)); put("searchMs", JsonPrimitive(med))
                            put("embedMs", JsonPrimitive(embedMs))
                            put("stageMs", JsonObject(stageMs.toSortedMap().mapValues { JsonPrimitive(it.value) }))
                            vecMs?.let { put("rerankMs", JsonPrimitive(it)) }
                            put("sourcesSent", JsonArray(r.sent.map { c -> JsonObject(mapOf("title" to JsonPrimitive(c.title), "body" to JsonPrimitive(c.body))) }))
                            put("sourceTokens", JsonPrimitive(r.sent.sumOf { Compress.approxTokens("${it.title}\n${it.body}") }))
                            put("retrieved", JsonArray(r.retrieved.map { c -> JsonPrimitive(c.title) }))
                            put("retrievedIds", JsonArray(r.retrieved.map { c -> JsonPrimitive(c.chunkId) }))
                            put("note", JsonObject(r.note.mapValues { JsonPrimitive(it.value) }))
                        })
                        rowsFile.appendText(row.toString() + "\n")
                    }
                    val vec = if (vecTimes.isEmpty()) "" else ", rerank (24 stored vectors read and scored) median ${"%.2f".format(vecTimes.sorted()[vecTimes.size / 2])} ms, max ${"%.2f".format(vecTimes.max())} ms"
                    say("$label / $arm: ${qs.size} questions, search median ${"%.0f".format(times.sorted()[times.size / 2])} ms, mean ${"%.0f".format(times.average())} ms$vec")
                }
            }
        } finally {
            closeables.asReversed().forEach { runCatching { it.close() } }
            embedder.close()
        }
    }

    companion object {
        /** AnswerPipeline.ANSWER_CONTEXT_CHUNKS: the chat retrieves 4 passages. */
        const val K = 4
    }
}
