package team.sopa.boar.engine.models

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * USB offline setup (scripts/usb-setup.mjs, `make start`): the computer pushes models and knowledge packs into the app's
 * shared folder `Android/data/<pkg>/files/usb-import/` (adb can write it on a release build), with `import.json` last.
 * The app moves them into its own files, checking each SHA-256, so it never needs the network, not even for setup.
 *
 * A file is matched by name: a catalog asset's file name (its `filename` without the folder), or a model the manifest
 * lists (any GGUF the user picked, kept like a model added from Hugging Face). Anything else is refused, never imported.
 */
object UsbImport {
    const val DIR = "usb-import"
    const val MANIFEST = "import.json"
    const val STATUS = "status.json"

    /**
     * The computer's choices: the app's language, the model to start on, and the models outside the catalog. [transfer]
     * names this push (status.json repeats it, so the computer reads its own result); [files] lists every file it sent,
     * so a file left by an earlier, stopped push isn't taken as chosen (PR 206 review). Null on a manifest from before.
     */
    @Serializable
    data class Manifest(val language: String? = null, val activeModelId: String? = null, val models: List<CatalogAsset> = emptyList(),
                        val transfer: String? = null, val files: List<String>? = null)

    /** A file in the folder ([source]) and the asset it installs as. */
    data class Item(val asset: CatalogAsset, val source: String)

    /** What to import, in order, the files refused (name to reason), and the files the push listed that aren't there. */
    data class Plan(val items: List<Item>, val refused: Map<String, String>, val missing: List<String> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private val SHA = Regex("[0-9a-fA-F]{64}")
    /** One file straight in models/: no folder, no "..", a .gguf name (PR 206 review: the manifest can't pick the path). */
    private val MODEL_FILE = Regex("models/[A-Za-z0-9][A-Za-z0-9._-]*\\.gguf")

    /**
     * No manifest or a broken one is empty. A model without a full SHA-256 is dropped: nothing is imported unchecked. A
     * model outside the catalog is an answer model in models/, nothing else: whoever writes the folder supplies a file, not
     * where BOAR puts it or what it is (no externalPath, no engine, no other kind; PR 206 review).
     */
    fun parse(text: String?): Manifest {
        val m = text?.let { runCatching { json.decodeFromString(Manifest.serializer(), it) }.getOrNull() } ?: return Manifest()
        return m.copy(language = m.language?.takeIf { it == "en" || it == "pt" },
            models = m.models.filter { SHA.matches(it.sha256) && it.sizeBytes > 0 && MODEL_FILE.matches(it.filename) && ".." !in it.filename }
                .map { it.copy(kind = AssetKind.LLM, externalPath = null, engine = null, bundled = false, required = false) })
    }

    private fun baseName(filename: String) = filename.substringAfterLast('/')

    /**
     * [files] is the folder's files with their sizes. The search model and the packs come first, then the answer models:
     * the import is useful as soon as possible and a big model can't hold up the rest. [installed] says a file is already
     * in BOAR's files: a listed file an earlier try imported (and deleted from the folder) isn't missing.
     */
    fun plan(files: Map<String, Long>, catalog: List<CatalogAsset>, manifest: Manifest, installed: (CatalogAsset) -> Boolean = { false }): Plan {
        // The catalog wins a file name: a manifest model can't take a catalog file's place with its own SHA-256 (PR 206 review).
        val catalogNames = catalog.map { baseName(it.filename) }.toSet()
        val byName = manifest.models.filter { m -> catalog.none { it.id == m.id } && baseName(m.filename) !in catalogNames }
            .associateBy { baseName(it.filename) } + catalog.associateBy { baseName(it.filename) }
        val listed = manifest.files?.toSet()
        val items = mutableListOf<Item>()
        val refused = linkedMapOf<String, String>()
        for ((name, size) in files) {
            if (name == MANIFEST || name == STATUS || name.endsWith(".part")) continue
            val a = byName[name]
            when {
                listed != null && name !in listed -> refused[name] = "not sent in this push"
                a == null -> refused[name] = "not in the catalog or the manifest"
                a.sizeBytes != size -> refused[name] = "size $size, expected ${a.sizeBytes}"
                else -> items += Item(a, name)
            }
        }
        val order = { a: CatalogAsset -> when (a.kind) { AssetKind.EMBEDDING -> 0; AssetKind.CORPUS -> 1; else -> 2 } }
        val missing = listed.orEmpty().filter { it !in files && byName[it]?.let(installed) != true }
        return Plan(items.sortedWith(compareBy({ order(it.asset) }, { it.asset.sizeBytes })), refused, missing)
    }
}
