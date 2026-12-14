package team.sopa.boar.app

import team.sopa.boar.engine.models.PackEdition
import team.sopa.boar.engine.models.AssetStore
import android.content.Context
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import team.sopa.boar.engine.BoarEngine
import team.sopa.boar.engine.CpuTopology
import team.sopa.boar.engine.EngineParams
import team.sopa.boar.engine.LlamaSession
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.models.LoadGuard
import team.sopa.boar.engine.answer.ModelHost
import team.sopa.boar.engine.answer.Personalities
import team.sopa.boar.engine.answer.SessionEngine
import team.sopa.boar.engine.answer.StepEngine
import team.sopa.boar.engine.chat.ChatStore
import team.sopa.boar.engine.db.NativeSqlite
import team.sopa.boar.engine.models.AssetKind
import team.sopa.boar.engine.models.Catalog
import team.sopa.boar.engine.models.CatalogAsset
import team.sopa.boar.engine.rag.KnowledgeBase
import team.sopa.boar.engine.rag.OpenPack
import team.sopa.boar.engine.rag.Packs
import team.sopa.boar.engine.rag.Retriever
import team.sopa.boar.engine.rag.WikiPack
import team.sopa.boar.engine.settings.AppSettings
import java.io.File

/**
 * Everything the screens share, opened once per process on the Expo app's own files (files/settings.json,
 * files/SQLite/aoair_knowledge.db, files/models, files/corpus), so an upgrade keeps models, chats and settings.
 * One generation model is loaded at a time ([host]); the embedder loads when retrieval first needs it.
 */
class BoarServices private constructor(private val context: Context) {
    private val files = context.filesDir
    /** The app's files dir, where models, packs and the chat database live. */
    val filesDir: java.io.File get() = files
    val settings = AppSettings(File(files, "settings.json"))

    init {
        team.sopa.boar.engine.models.DownloadMirror.base = team.sopa.boar.BuildConfig.DOWNLOAD_MIRROR
        // Staged answers are core since Nov 12 (adam): the setting decides. The old plugin's switch, once: off stays off.
        team.sopa.boar.plugins.AnswerModes.staged = { settings.stagedQuotes }
        runCatching {
            val labs = context.getSharedPreferences("labs", android.content.Context.MODE_PRIVATE)
            // An unreadable settings.json is never replaced by {"stagedQuotes":false}: the key waits for a start that can
            // read it, and the setting is on meanwhile (validator S-3).
            if (labs.contains("enabled.staged") && settings.readable) {
                team.sopa.boar.engine.answer.StagedMigration.settingFrom(labs.getBoolean("enabled.staged", false))?.let { settings.stagedQuotes = it }
                labs.edit().remove("enabled.staged").apply()
            }
        }
    }
    private val baseCatalog: Catalog = Catalog.parse(asset("boar-data/catalog.json"))
    private val discoveredFile = File(files, "discovered_models.json")
    private val discoveredJson = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Models added from the Hugging Face search (discoveredModels.ts, same file as the Expo app): not vetted, so kept
     * apart from the built-in catalog and listed after it.
     */
    fun discovered(): List<CatalogAsset> = runCatching {
        discoveredJson.decodeFromString(kotlinx.serialization.builtins.ListSerializer(CatalogAsset.serializer()), discoveredFile.readText())
    }.getOrDefault(emptyList())

    /** Written to a temporary file, then moved over the old one: a failed write never leaves a truncated list. */
    private fun writeDiscovered(list: List<CatalogAsset>) {
        val tmp = File(files, "discovered_models.json.tmp")
        tmp.writeText(discoveredJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(CatalogAsset.serializer()), list))
        java.nio.file.Files.move(tmp.toPath(), discoveredFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    /** The built-in catalog plus the discovered models (a search result already in the catalog isn't listed twice). */
    @Volatile private var ownCatalog: Catalog = withDiscovered()

    /** [ownCatalog] plus the models of the Boar Labs engine plugins switched on now (team.sopa.boar.plugins.EnginePlugins). */
    val catalog: Catalog get() {
        val extra = team.sopa.boar.plugins.EnginePlugins.models()
        return if (extra.isEmpty()) ownCatalog else ownCatalog.copy(models = ownCatalog.models + extra.filter { e -> ownCatalog.models.none { it.id == e.id } })
    }

    private fun withDiscovered(): Catalog {
        val extra = discovered().filter { d -> baseCatalog.models.none { it.filename == d.filename } }
        return baseCatalog.copy(models = baseCatalog.models + extra)
    }

    fun addDiscovered(asset: CatalogAsset) = synchronized(this) {
        val all = discovered()
        if (all.none { it.id == asset.id }) { writeDiscovered(all + asset); settings.stampModel(AppSettings.MODEL_ADDED, asset.id) }
        ownCatalog = withDiscovered()
    }

    fun removeDiscovered(id: String) = synchronized(this) {
        writeDiscovered(discovered().filter { it.id != id })
        ownCatalog = withDiscovered()
    }
    /**
     * The answer styles. The native app starts on Detailed (the Expo app on Succinct); a style the user picked is kept.
     * The evaluation runner keeps the shared default, so its runs compare with the Expo app's.
     */
    // personalities.json's defaultId is the one source for the default style (the chat, Settings, the benchmark runner).
    val personalities: Personalities = Personalities.parse(asset("boar-data/personalities.json"))
    val topology: CpuTopology = CpuTopology.read()
    /** Total RAM, for the Auto context size; 0 when Android doesn't say. */
    val totalRamBytes: Long = runCatching {
        android.app.ActivityManager.MemoryInfo().also { context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(it) }.totalMem
    }.getOrDefault(0L)

    private val kbDb = NativeSqlite.open(File(files, "SQLite").apply { mkdirs() }.resolve("aoair_knowledge.db").path)
    val knowledgeBase = KnowledgeBase(kbDb)
    /** A consistent copy of the knowledge base at [to] (VACUUM INTO), for the retrieval parity check. */
    fun exportKnowledgeBase(to: File) = kbDb.exec("VACUUM INTO '${to.path.replace("'", "''")}'")
    val chats = ChatStore(kbDb)
    /** The PIN that opens the app and seals the chats (none until the user sets one). */
    val pinLock = team.sopa.boar.security.PinLock(settings, chats, eraseOwnFiles = {
        // An answer still being written would save its message after the chats are erased (CodeRabbit): every answer
        // is stopped and waited for first; one that won't stop fails the erase, and the PIN stays.
        check(stopAnswersAndWait()) { "an answer is still being written" }
        knowledgeBase.eraseAllCollections()
        val waiting = java.io.File(context.filesDir, "setup-imports")
        check(waiting.deleteRecursively() || !waiting.exists()) { "setup-imports not erased" }
    })
    /** The Truffle Vault: boar icons unearthed by using the app, counted on the phone. */
    val vault = team.sopa.boar.appearance.TruffleVault(context, settings)

    /** The vault's facts that come from the phone and the app's files: on start and after leaving a screen that changes them. */
    fun checkVault() = runCatching {
        val packs = catalog.corpusCatalog.count { it.format == "sqlite-pack" && File(files, it.filename).isFile } +
            File(files, "corpus").listFiles { f -> f.name.endsWith(".sqlite") }.orEmpty().count { f -> catalog.corpusCatalog.none { PackEdition.sameEdition(it.id, f.name) } }
        vault.onOpen(pinOn = pinLock.isSet, packs = packs, hfModels = discovered().size)
    }

    private fun asset(path: String) = context.assets.open(path).bufferedReader().use { it.readText() }

    @Volatile private var loadedLexicon: Map<String, String>? = null

    /**
     * Portuguese article names for PT questions (assets/lexicon/pt-en.json), loaded on first use and kept once loaded.
     * A failed read gives no names for that search and is tried again on the next, not kept as an empty list.
     */
    val lexicon: Map<String, String> get() = loadedLexicon ?: synchronized(lexiconLock) {
        loadedLexicon ?: runCatching { Json.parseToJsonElement(asset("lexicon/pt-en.json")).jsonObject.mapValues { it.value.jsonPrimitive.content } }
            .getOrNull()?.also { loadedLexicon = it } ?: emptyMap()
    }
    private val lexiconLock = Any()

    /** Where [asset] is on the phone: under the app's files, or its [CatalogAsset.externalPath] (placed over USB). */
    fun fileOf(asset: CatalogAsset) = asset.externalPath?.let(::File) ?: File(files, asset.filename)

    /** Installed: a file, or an engine plugin's model folder. */
    /**
     * On the phone and whole: a download in progress (or stopped half way) isn't installed (StartLoad.complete). A Labs
     * engine's model copied over USB ([CatalogAsset.externalPath]) is there as soon as its file or folder is.
     */
    fun isInstalled(asset: CatalogAsset) = fileOf(asset).let {
        if (asset.externalPath != null) it.isFile || it.isDirectory
        else team.sopa.boar.engine.models.StartLoad.complete(it.isFile, it.length(), asset.sizeBytes)
    }
    /** Everything BOAR keeps on the phone: models, packs, the knowledge base with imported documents, chats, settings. */
    fun storageUsedBytes(): Long = files.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun installed(kind: AssetKind) = catalog.models.filter { it.kind == kind && isInstalled(it) }

    /** The user's model, else the first installed one (the catalog's order puts the default first). */
    fun activeModel(): CatalogAsset? =
        settings.activeModelId("llm")?.let(catalog::byId)?.takeIf(::isInstalled) ?: installed(AssetKind.LLM).firstOrNull()

    /** CR-2: the marker next to the models and the bookkeeping in settings.json. */
    val loadGuard = LoadGuard(object : LoadGuard.MarkerStore {
        private val f = File(files, "model-load.marker.json")
        override fun read() = f.takeIf { it.isFile }?.readText()
        override fun write(json: String) = f.writeText(json)
        override fun clear() { f.delete() }
    }, settings.loadLedger).apply { exitWasNotLoadKill = { at -> ExitReason.notALoadKill(context, at) } }

    /**
     * The model the chat answers with: the active one, unless its last load killed the app (CR-2). Then the model loaded
     * before it, else the smallest installed one that isn't blocked, so a phone doesn't crash on every start.
     */
    fun answerModel(): CatalogAsset? {
        val m = activeModel() ?: return null
        val llms = installed(AssetKind.LLM)
        val pick = team.sopa.boar.engine.models.StartLoad.answering(startModel(m), llms.map(::startModel), loadGuard::isBlocked, settings.lastLoadedModelId)
        return pick?.let { p -> if (p.id == m.id) m else llms.firstOrNull { it.id == p.id } }
    }

    /** The user's model is held back (its last load closed the app) and [answerModel] answers in its place, or none does. */
    fun answeringInstead(): Boolean = activeModel()?.let { loadGuard.isBlocked(it.id) } == true

    /** A model a Labs engine streams from storage (Big Boar) isn't held to the RAM check: it never loads whole. */
    private fun startModel(a: CatalogAsset) = team.sopa.boar.engine.models.StartLoad.Model(a.id, a.sizeBytes, streamed = !runsOnBuiltIn(a))

    /** What the chat may load on its own now (StartLoad): a blocked model never, a RED one only after "Load anyway". */
    fun startDecision(): team.sopa.boar.engine.models.StartLoad.Decision =
        team.sopa.boar.engine.models.StartLoad.decide(activeModel()?.let(::startModel), installed(AssetKind.LLM).map(::startModel),
            loadGuard::isBlocked, settings.lastLoadedModelId, totalRamBytes, settings.loadAnywayIds.toSet())

    /** Rated RED for this phone's memory (Compatibility, as the Model Catalog shows it). */
    fun isRisky(a: CatalogAsset): Boolean = team.sopa.boar.engine.models.StartLoad.risky(startModel(a), totalRamBytes)

    /** "Load anyway": [modelId] loads at start from now on without asking. */
    fun rememberLoadAnyway(modelId: String) {
        val ids = settings.loadAnywayIds
        if (modelId !in ids) settings.loadAnywayIds = ids + modelId
    }

    // --- Packs and retrieval -----------------------------------------------------------------------------------

    /**
     * Debug and devtest builds only (EmbeddingTestSwitch): a search model pushed to files/embedding-test/embedding.gguf
     * replaces the catalog's from the next app start, and only packs built with that file load. Null in a release build
     * whatever is on disk, so a release reads neither the file nor its hash. The built-in knowledge base keeps the
     * catalog model's vectors, so its meaning hits mean nothing while the switch is on: this is for timing and memory.
     */
    private val testEmbedder: File? = EmbeddingTestSwitch.file(files)

    private val embeddingSha: String by lazy {
        testEmbedder?.let { f -> EmbeddingTestSwitch.sha256(f).also { android.util.Log.i("BOAR", "embedding test: ${f.path} sha256 $it") } }
            ?: catalog.models.first { it.kind == AssetKind.EMBEDDING && it.required }.sha256
    }

    @Volatile private var openPacks: List<OpenPack>? = null
    /** The open format-2 packs by their file's canonical path, for [sharedWikiPack]. */
    @Volatile private var openWikiFiles: Map<String, WikiPack> = emptyMap()

    /** Installed knowledge packs in knowledgePacks()'s order: catalog packs first, then other files by name. */
    val packs: List<OpenPack> get() = openPacks ?: synchronized(this) { openPacks ?: scanPacks().also { openPacks = it } }

    /** After a pack is downloaded or removed: the next search opens the current set, which is opened and warmed now. */
    fun reloadPacks() {
        synchronized(this) {
            // An evaluation run searches these same packs until it ends: they are closed when it returns them, not under it.
            if (evalLeases > 0) openPacks?.let { retiredPacks += it } else openPacks?.forEach(::closePack)
            openPacks = null
            openWikiFiles = emptyMap()
        }
        warmUpSearch()
    }

    /**
     * Prepares the search in the background (Retriever.warmUp): the Portuguese names' index, the knowledge base's
     * embeddings and the packs' lead vectors, so the first question doesn't wait for them (F3: 3.6 s of the first
     * Portuguese search, most of the first English one's 2 s). When the app opens and after a pack is installed or removed.
     */
    fun warmUpSearch() {
        lifeScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val t0 = System.nanoTime()
            runCatching { retriever.warmUp() }
            android.util.Log.i("BOAR", "search warm-up ${(System.nanoTime() - t0) / 1_000_000} ms")
        }
    }

    private fun closePack(p: OpenPack) { runCatching { when (p) { is OpenPack.Format1 -> p.db.close(); is OpenPack.Format2 -> p.pack.close() } } }

    /** Evaluation runs searching through the app's packs ([sharedWikiPack]), and the packs reloadPacks replaced meanwhile. */
    private var evalLeases = 0
    private val retiredPacks = mutableListOf<OpenPack>()

    /**
     * An evaluation run takes the app's open packs before it borrows any, and gives them back when its search closes:
     * meanwhile reloadPacks keeps the packs it replaces open, and they close once no run holds them. A pack is safe to
     * search from the chat and the run at once (WikiPack's entry points are synchronized).
     */
    @Synchronized fun takePacksForEval() { evalLeases++ }

    @Synchronized fun returnPacksFromEval() {
        if (evalLeases > 0) evalLeases--
        if (evalLeases == 0) { retiredPacks.forEach(::closePack); retiredPacks.clear() }
    }

    /**
     * The app's open copy of the pack in [file] when it was opened for the search model [searchSha], else null. The eval
     * runner searches through it instead of opening a second copy: two copies of every pack's lead vectors and caches
     * filled the 256 MB heap on the F3 with the English and Portuguese packs installed (Dec 11).
     */
    @Synchronized fun sharedWikiPack(file: File, searchSha: String): WikiPack? {
        if (searchSha != embeddingSha) return null
        packs
        return openWikiFiles[runCatching { file.canonicalPath }.getOrNull() ?: return null]
    }

    private fun scanPacks(): List<OpenPack> {
        val dir = File(files, "corpus")
        // A pack's own file, else its older edition until the new one is in (adam, Dec 7); an edition of a catalog pack is
        // never read as an imported pack besides.
        val store = AssetStore(files, catalog)
        val packs = catalog.corpusCatalog.filter { it.format == "sqlite-pack" }
        val catalogFiles = packs.mapNotNull { p -> store.usableFile(p)?.let { p.id to it } }
        val local = dir.listFiles { f -> f.name.endsWith(".sqlite") }.orEmpty().sortedBy { it.name }
            .filter { f -> packs.none { PackEdition.sameEdition(it.id, f.name) } }.map { "local-${it.name.removeSuffix(".sqlite")}" to it }
        val wikiFiles = HashMap<String, WikiPack>()
        return (catalogFiles + local).filter { it.second.isFile }.mapNotNull { (id, f) ->
            runCatching {
                val db = NativeSqlite.open(f.path, readOnly = true)
                val meta = db.query("SELECT key, value FROM meta") { it.string(0)!! to (it.string(1) ?: "") }.toMap()
                when (Packs.packFormat(meta, embeddingSha)) {
                    1 -> OpenPack.Format1(id, db)
                    2 -> OpenPack.Format2(id, WikiPack.open(db, NativeSqlite.zstd, leadCacheDir = File(context.cacheDir, "pack-leads"), leadDots = NativeSqlite.leadDots)
                        .also { p -> runCatching { wikiFiles[f.canonicalPath] = p } })
                    else -> { db.close(); null }
                }
            }.getOrNull()
        }.also { openWikiFiles = wikiFiles }
    }

    private val embedLock = Mutex()
    private var embedder: LlamaSession? = null

    /** The embedding model, loaded on first use; an empty vector when none is installed. */
    suspend fun embed(text: String): FloatArray = embedLock.withLock {
        val e = embedder ?: run {
            val f = testEmbedder ?: installed(AssetKind.EMBEDDING).firstOrNull()?.let(::fileOf) ?: return FloatArray(0)
            LlamaSession.load(f.path, EngineParams(nCtx = 512, threads = 2, embeddings = true)).also { embedder = it }
        } ?: return FloatArray(0)
        e.embed(text)
    }

    /**
     * Search for an answer: the built-in retrieval, then the Labs search stages (team.sopa.boar.plugins.PipelineStages),
     * which get twice [topK] passages to choose from. Every answer path calls this, not the retriever directly.
     * [params]: the retrieval's fusion weights and similarity floors, today's by default.
     */
    fun search(
        query: String, topK: Int, params: team.sopa.boar.engine.rag.RetrievalParams = team.sopa.boar.engine.rag.RetrievalParams.DEFAULT,
    ): List<team.sopa.boar.engine.rag.Chunk> {
        val stages = runCatching { team.sopa.boar.plugins.PipelineStages.search() }.getOrDefault(emptyList())
        if (stages.isEmpty()) return retriever.retrieve(query, topK, params = params)
        // The user's file part takes its place within the half the stages keep, not the last of the 8 (F3, Dec 13: Facts
        // kept the first 4 and the file never reached an answer).
        var chunks = retriever.retrieve(query, topK * 2, params = params, ownPlace = topK)
        // A stage that fails is skipped, never fatal: the answer keeps what search found.
        for (st in stages) chunks = runCatching { st.process(query, chunks, topK) }.getOrDefault(chunks)
        return chunks.take(topK + team.sopa.boar.plugins.EXTRA)
    }

    // --- Memory pressure -----------------------------------------------------------------------------------------

    private val lifeScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
    private var backgroundRelease: kotlinx.coroutines.Job? = null

    /**
     * Android asks for memory back: a Labs engine (its own process, e.g. Big Boar's 5 GB) goes on critical pressure.
     * BOAR's own model and its prompt cache are never released here; a plain app switch (UI_HIDDEN, BACKGROUND)
     * releases nothing either: reloading a 35B takes a minute or more.
     */
    fun onTrimMemory(level: Int) {
        val critical = level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= android.content.ComponentCallbacks2.TRIM_MEMORY_MODERATE
        if (critical && host.residentIsExternal()) lifeScope.launch { host.unloadIfIdle("memory pressure $level") }
    }

    private val boarSync = Mutex()

    /**
     * BOAR's own passages (the guide and the FAQ, every language, BoarPack) in the index, as this build ships them
     * (t9 0225, 0233): removed when gone or changed, embedded when new. Nothing to embed after the first start of a build.
     * Returns how many it embedded; 0 when the search model isn't installed yet (setup calls it again after its index).
     */
    suspend fun syncBoarPack(): Int = boarSync.withLock {
        runCatching {
            val guides = context.assets.list("boar-guide").orEmpty().filter { it.endsWith(".md") }
                .associate { it.removeSuffix(".md") to asset("boar-guide/$it") }
            val faq = runCatching { asset("boar-faq/faq.json") }.getOrNull()
            knowledgeBase.syncBoar(team.sopa.boar.engine.rag.BoarPack.passages(guides, faq)) { embed(it) }
        }.getOrDefault(0)
    }

    /** The search model's own similarity floors (granite r2's: the catalog's search model), for every Retriever. */
    val searchFloors: team.sopa.boar.engine.rag.SearchModelFloors get() = team.sopa.boar.engine.rag.SearchModelFloors.forModel(embeddingSha)

    val retriever: Retriever by lazy {
        Retriever(knowledgeBase, { packs }, { text -> runBlocking { embed(text) } }, { lexicon }, searchFloors)
    }

    /**
     * Read more sources (S1-1000, SearchArm): more of the top articles, over the same knowledge base, packs and search
     * model as [retriever]. Used only on a 12 GB phone: the chat with the switch on, and Deep Research.
     */
    val moreOfArticle: team.sopa.boar.engine.rag.MoreOfArticle by lazy {
        team.sopa.boar.engine.rag.MoreOfArticle(knowledgeBase, { packs }, { text -> runBlocking { embed(text) } }, { embeddingSha })
    }

    // --- The generation model ----------------------------------------------------------------------------------

    /** One generation model at a time, loaded with the user's Advanced tweaks. */
    val host = SessionHost()

    /**
     * BOAR's own engine (llama.cpp through JNI, in this process) as an engine provider like the Labs ones: every model
     * resolves to a provider ([providerFor]) and the host loads it the same way. Its own extras stay here: the load
     * guard around each load (a load that kills the app is detected on the next start) and the repacked → mapped
     * fallback after a stall (#73).
     */
    inner class BuiltInEngine : team.sopa.boar.plugins.EngineProvider {
        override val id = BUILT_IN_ENGINE
        override val engineLabel = "BOAR"
        override val engineEmoji = "🐗"
        override val engineArt: Int get() = team.sopa.boar.R.drawable.mascot
        override fun models() = ownCatalog.models.filter { it.kind == AssetKind.LLM }

        /** Models that stalled with repacked weights in this process: mapped from storage until the app restarts (#73). */
        val keepMapped: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet<String>())
        @Volatile var residentRepacked = false
            private set

        /** A stall while repacked: reload as the mapped file before the next generation. */
        fun needsReload(asset: CatalogAsset) = residentRepacked && asset.id in keepMapped && settings.engineTweaks.weightRepack != true

        override suspend fun load(asset: CatalogAsset, params: EngineParams): TextModel? {
            val tweaks = settings.engineTweaks
            val previous = (host.residentId() ?: settings.lastLoadedModelId)?.let(catalog::byId)?.let { LoadGuard.Meta(it.filename, it.id, it.label) }
            val meta = LoadGuard.Meta(asset.filename, asset.id, asset.label)
            val repack = tweaks.weightRepack ?: !(loadGuard.mappedNext(asset.id) || asset.id in keepMapped)
            loadGuard.begin(meta, previous, repack)
            // A cancelled load clears its marker: it didn't kill the app, and must not block the model next time.
            val s = try { LlamaSession.load(fileOf(asset).path, params.copy(repack = repack)) } catch (e: kotlinx.coroutines.CancellationException) { loadGuard.end(meta, false); throw e }
            loadGuard.end(meta, s != null)
            if (s == null) return null
            residentRepacked = repack
            if (repack) s.onGenerated = { m ->
                if (LoadGuard.isDecodeStall(m.generatedTokens, m.decodeMs) && keepMapped.add(asset.id))
                    android.util.Log.w("BOAR", "${asset.id} stalled with repacked weights (${m.generatedTokens} tokens in ${m.decodeMs.toInt()} ms): mapped from the next answer")
            }
            return s
        }
    }

    val builtInEngine = BuiltInEngine()

    /**
     * The engine that runs [asset]: one Boar Labs routes it to (the user's engine choice, EnginePlugins.route), else BOAR's
     * for a Labs engine's model the user moved to BOAR (EnginePlugins.prefersBuiltIn), else its own Labs engine
     * (CatalogAsset.engine), else BOAR's. With Labs off nothing is routed: CatalogAsset.engine decides.
     */
    fun providerFor(asset: CatalogAsset): team.sopa.boar.plugins.EngineProvider? =
        team.sopa.boar.plugins.EnginePlugins.routed(asset)
            ?: builtInEngine.takeIf { asset.engine != null && team.sopa.boar.plugins.EnginePlugins.prefersBuiltIn(asset) }
            ?: asset.engine?.let { team.sopa.boar.plugins.EnginePlugins.forEngine(it) } ?: builtInEngine.takeIf { asset.engine == null }

    /** [asset] answers through BOAR's own engine (not a Labs engine, by its catalog entry or the user's choice). */
    fun runsOnBuiltIn(asset: CatalogAsset): Boolean = providerFor(asset) === builtInEngine

    /** The Labs engine that runs [asset] ("Big Boar"); null for BOAR's own. */
    fun engineLabelOf(asset: CatalogAsset): String? = providerFor(asset)?.takeIf { it !== builtInEngine }?.engineLabel

    inner class SessionHost : ModelHost {
        private val lock = Mutex()
        @Volatile private var session: TextModel? = null
        private var filename: String? = null
        private var residentId: String? = null
        /** The engine the resident model runs on: a new engine choice for the same file (BOAR ↔ Big Boar) loads it again. */
        private var residentProvider: team.sopa.boar.plugins.EngineProvider? = null
        /** The minute-later settle of the current load (LoadGuard.settled), cancelled when that load goes. */
        private var settleJob: kotlinx.coroutines.Job? = null
        /** An engine setting changed since the resident model was loaded: the next load that finds it idle reloads it. */
        @Volatile private var staleSettings = false

        /** An engine setting changed (reloadForTweaks): marked first, so a model kept by an answer still reloads later. */
        fun settingsChanged() { staleSettings = true }

        /**
         * The context the next answer runs with (CodeRabbit, PR 193): the search picks its sources before the model loads,
         * and an engine change in Evaluation reloads it with the context the settings give now.
         */
        fun nextContext(): Int =
            openedContext?.takeIf { session != null && !staleSettings } ?: settings.engineTweaks.resolve(topology, totalRamBytes).params.nCtx

        override fun residentFilename(): String? = filename
        fun residentId(): String? = residentId
        override fun filenameOf(modelId: String): String? = catalog.byId(modelId)?.takeIf(::isInstalled)?.filename

        /** One path for every engine: the model's provider loads it; the host keeps one model resident at a time. */
        override suspend fun load(modelId: String): StepEngine? = lock.withLock {
            val asset = catalog.byId(modelId)?.takeIf(::isInstalled) ?: return null
            val provider = providerFor(asset) ?: return null
            val tweaks = settings.engineTweaks
            val reload = provider === builtInEngine && filename == asset.filename && builtInEngine.needsReload(asset)
            if (team.sopa.boar.engine.models.ResidentReload.needed(filename == asset.filename, session != null, reload, provider === residentProvider, staleSettings, session?.isGenerating == true)) {
                settleJob?.cancel(); settleJob = null
                // Loaded below with the settings as they are now.
                staleSettings = false
                // Switching models: the one going out didn't kill the app (an engine without a marker must not inherit it).
                if (session != null) { residentId?.let(loadGuard::settled); session?.close(); DebugLog.modelUnload(residentId) }
                session = null
                filename = null
                residentId = null
                val params = tweaks.resolve(topology, totalRamBytes).params
                val t0 = android.os.SystemClock.elapsedRealtime()
                val m = runCatching { provider.load(asset, params) }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; android.util.Log.w("BOAR", "${provider.id} load failed", it) }.getOrNull()
                DebugLog.modelLoad(asset.id, android.os.SystemClock.elapsedRealtime() - t0, m != null, params.threads, params.nCtx,
                    provider === builtInEngine && builtInEngine.residentRepacked)
                if (m == null) return null
                val engineOwn = m.onGenerated
                // A finished answer proves the model fits: the load guard's marker can go.
                m.onGenerated = { g -> loadGuard.settled(asset.id); DebugLog.generation(asset.id, g, params.nCtx); engineOwn?.invoke(g) }
                session = m
                filename = asset.filename
                residentId = asset.id
                residentProvider = provider
                openedContext = params.nCtx
                // Or a minute loaded without being killed: Android kills an app whose model doesn't fit within seconds.
                settleJob?.cancel()
                val loaded = m
                settleJob = lifeScope.launch {
                    kotlinx.coroutines.delay(LOAD_SETTLE_MS)
                    // Only for this very load: a model unloaded and loaded again since has its own marker and timer.
                    lock.withLock { if (session === loaded) loadGuard.settled(asset.id) }
                }
                settings.lastLoadedModelId = asset.id
                settings.stampModel(AppSettings.MODEL_LAST_USED, asset.id)
            }
            SessionEngine(session!!, tweaks.thinkingEnabled)
        }

        /** Frees the model unless it's answering (an answer in the background must finish); the next answer reloads it. */
        suspend fun unloadIfIdle(why: String) = lock.withLock {
            val s = session ?: return@withLock
            if (s.isGenerating) return@withLock
            val id = residentId
            staleSettings = false
            s.close()
            session = null
            filename = null
            residentId = null
            DebugLog.event("model.release", "id" to id, "why" to why)
            if (id != null) DebugLog.modelUnload(id)
        }

        /** The resident model is a Labs engine's (its own process), for releasing it under memory pressure. */
        fun residentIsExternal(): Boolean = residentId?.let(catalog::byId)?.let { !runsOnBuiltIn(it) } == true

        /** The context window the resident model was opened with (sizes Auto answer length); null before a load. */
        @Volatile var openedContext: Int? = null
            private set

        /** The loaded model, for the default path (AnswerPipeline). */
        fun current(): team.sopa.boar.engine.TextModel? = session

        /** BOAR left the foreground: a kill from now on is Android reclaiming a background app, not the model's load. */
        fun settleResident() { residentId?.let(loadGuard::settled) }

        /** Frees the model; the next answer loads it again (with changed Advanced tweaks, or another model). [onlyIfIdle]: not while it answers. */
        suspend fun unload(onlyIfIdle: Boolean = false) = lock.withLock {
            if (onlyIfIdle && session?.isGenerating == true) return@withLock
            val id = residentId
            staleSettings = false
            // Unloaded on purpose (free memory, Close BOAR): the model didn't kill the app, so its load marker goes.
            settleJob?.cancel(); settleJob = null
            id?.let(loadGuard::settled)
            session?.close()
            session = null
            filename = null
            residentId = null
            if (id != null) DebugLog.modelUnload(id)
        }
    }

    // --- Free memory when I leave BOAR -------------------------------------------------------------------------

    /** A Labs engine's release after [BACKGROUND_RELEASE_MS] in the background, apart from BOAR's own free-memory timer. */
    private var labsRelease: kotlinx.coroutines.Job? = null
    @Volatile private var inForeground = true
    /** True while BOAR is on screen. */
    val isInForeground: Boolean get() = inForeground
    /** Run when BOAR comes back on screen (the chat's title deferred while it was in the background). */
    private val foregroundHooks = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addForegroundHook(hook: () -> Unit) { foregroundHooks += hook }
    fun removeForegroundHook(hook: () -> Unit) { foregroundHooks -= hook }
    /** What uses the model besides a single generation: the chat's answer, its title or summary job, its preload. */
    private val busyChecks = java.util.concurrent.CopyOnWriteArrayList<() -> Boolean>()

    fun addBusyCheck(check: () -> Boolean) { busyChecks += check }
    fun removeBusyCheck(check: () -> Boolean) { busyChecks -= check }
    /** The chat's Stop, for an answer a Labs engine is writing when BOAR leaves the screen. */
    private val stoppers = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addStopper(stop: () -> Unit) { stoppers += stop }
    fun removeStopper(stop: () -> Unit) { stoppers -= stop }
    private fun modelBusy(): Boolean = labHolds.get() > 0 || busyChecks.any { runCatching { it() }.getOrDefault(false) }

    /** A lab writing with the chat's model (Press's rewrite): the chat waits for it, and it waits for the chat (G-4). */
    private val labHolds = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * Nothing uses the model: a lab holds it, checked and claimed in one step, so a chat answer, title or preload can't
     * start in between (validator G-4). False when something does; the lab says busy. Release with [releaseModelForLab].
     */
    @Synchronized fun claimModelForLab(): Boolean {
        if (modelBusy()) return false
        labHolds.incrementAndGet()
        return true
    }

    fun releaseModelForLab() { labHolds.updateAndGet { maxOf(0, it - 1) } }

    /** True while a lab holds the model. */
    val isLabUsingModel: Boolean get() = labHolds.get() > 0
    /** Read-only: the chat (or anything that registered a busy check) is using the model now; Press's rewrite waits for it. */
    val isModelBusy: Boolean get() = modelBusy()

    /** Stops every answer, title and summary and waits up to [timeoutMs] for them to end; true when nothing runs. Blocking. */
    /**
     * An engine setting changed (Device setup, Settings' Reset to Auto): the model reloads with it on the next answer.
     * An answer being written stops first (validator Q-5). In the services' own scope, so leaving the page that made the
     * change doesn't cancel it (CodeRabbit on 2.1.0).
     */
    // Unloaded only if idle under the host's lock: an answer that started after the wait keeps its model (BOAR-97, CodeRabbit).
    // The change is marked on the host first, so that kept model (or one an answer that wouldn't stop held) reloads at the
    // next load that finds it idle, instead of being reused with the old setup (CodeRabbit).
    fun reloadForTweaks() { host.settingsChanged(); lifeScope.launch { if (stopAnswersAndWait()) host.unload(onlyIfIdle = true) } }

    fun stopAnswersAndWait(timeoutMs: Long = 15_000): Boolean {
        stoppers.forEach { runCatching { it() } }
        val until = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (modelBusy() && android.os.SystemClock.elapsedRealtime() < until) Thread.sleep(200)
        return !modelBusy()
    }

    /**
     * BOAR left the screen: with Settings → Free memory when I leave BOAR on, the model is unloaded after the chosen
     * delay (Auto: at once). An answer, title or summary still running is waited for; coming back first cancels it. The chat stays as it is and the next question loads the model again.
     */
    @Synchronized fun onBackground() {
        inForeground = false
        host.settleResident()
        backgroundRelease?.cancel()
        backgroundRelease = null
        labsRelease?.cancel()
        // A Labs engine answering is stopped now and its process closed: Android closes the whole app within seconds
        // when a background app's child process keeps the CPU busy (F3, Oct 19: 15 s after Home, "excessive cpu").
        // The answer shows as stopped; the next question loads the engine again.
        if (host.residentIsExternal() && modelBusy()) {
            stoppers.forEach { runCatching { it() } }
            lifeScope.launch {
                val until = android.os.SystemClock.elapsedRealtime() + LABS_STOP_WAIT_MS
                while (modelBusy() && android.os.SystemClock.elapsedRealtime() < until) kotlinx.coroutines.delay(250)
                if (!inForeground && host.residentIsExternal()) host.unloadIfIdle("left the screen during a Labs engine answer")
            }
        }
        // A Labs engine (its own process) still idle after BACKGROUND_RELEASE_MS gives its memory back, setting or not.
        labsRelease = lifeScope.launch {
            kotlinx.coroutines.delay(BACKGROUND_RELEASE_MS)
            if (host.residentIsExternal()) host.unloadIfIdle("background ${BACKGROUND_RELEASE_MS / 60_000} min")
        }
        if (!settings.freeMemoryInBackground) return
        val wait = team.sopa.boar.engine.settings.FreeMemory.delayMs(settings.freeMemoryAfterMinutes)
        backgroundRelease = lifeScope.launch {
            kotlinx.coroutines.delay(wait)
            while (true) {
                val d = team.sopa.boar.engine.settings.FreeMemory.decide(settings.freeMemoryInBackground, inForeground, host.current() != null, modelBusy())
                when (d) {
                    team.sopa.boar.engine.settings.FreeMemory.Decision.SKIP -> return@launch
                    team.sopa.boar.engine.settings.FreeMemory.Decision.WAIT -> kotlinx.coroutines.delay(team.sopa.boar.engine.settings.FreeMemory.BUSY_POLL_MS)
                    team.sopa.boar.engine.settings.FreeMemory.Decision.UNLOAD -> {
                        host.unload()
                        android.util.Log.i("BOAR", "model unloaded after ${wait / 1000} s in the background")
                        return@launch
                    }
                }
            }
        }
    }

    @Synchronized fun onForeground() {
        inForeground = true
        backgroundRelease?.cancel()
        backgroundRelease = null
        labsRelease?.cancel()
        labsRelease = null
        foregroundHooks.forEach { runCatching { it() } }
    }

    /** Loads the active model if it isn't resident; null when no model is installed or it fails to load. */
    /**
     * The answer model, loaded. While a lab holds it (Press's rewrite, up to its 2 minutes) everyone else waits here first:
     * the chat's answer, title, summary and preload (validator G-4: the guard ran one way). [forLab] is the holder itself.
     */
    suspend fun activeSession(forLab: Boolean = false): team.sopa.boar.engine.TextModel? {
        if (!forLab) {
            val until = android.os.SystemClock.elapsedRealtime() + 150_000
            while (labHolds.get() > 0 && android.os.SystemClock.elapsedRealtime() < until) kotlinx.coroutines.delay(250)
        }
        val m = answerModel() ?: return null
        host.load(m.id) ?: return null
        return host.current()
    }

    companion object {
        /** How long a loaded model must stay alive before its load counts as safe (LoadGuard.settled). */
        const val LOAD_SETTLE_MS = 60_000L
        /**
         * The Custom answer style (a prompt the user writes) is hidden from Settings and the style sheet: it could be used to
         * make BOAR say anything and post it as BOAR's own words. The setting and prompt still work if already chosen.
         */
        const val SHOW_CUSTOM_STYLE = false
        /** The chat's style before settings load; the same as personalities.json's defaultId. */
        const val DEFAULT_PERSONALITY_ID = "detailed"
        /** BOAR's own engine's provider id (models with no CatalogAsset.engine). */
        const val BUILT_IN_ENGINE = "llama"
        /** How long a Labs engine may sit idle with BOAR in the background before its memory goes back. */
        const val BACKGROUND_RELEASE_MS = 5 * 60_000L
        /** How long a stopped Labs engine answer may take to end before its process is closed anyway (well under 15 s). */
        const val LABS_STOP_WAIT_MS = 5_000L

        @Volatile private var instance: BoarServices? = null

        fun get(context: Context): BoarServices = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                // 2.1.0 (BOAR-81): the profiles retire first, before anything reads a setting (the CPU build here, the debug
                // log and the chat's model below): a value a profile paused never acts, even once (CodeRabbit).
                val settings = AppSettings(File(app.filesDir, "settings.json")).also { it.retireProfiles() }
                // The CPU build is chosen once per process, from the user's tweak (Auto by default).
                BoarEngine.init(app.applicationInfo.nativeLibraryDir, settings.engineTweaks.cpuBuild)
                // BOAR's own passages first (they change the knowledge base), then the search's warm-up.
                BoarServices(app).also { instance = it; DebugLog.init(app, it.settings); it.lifeScope.launch { it.syncBoarPack(); it.warmUpSearch() } }
            }
        }
    }
}
