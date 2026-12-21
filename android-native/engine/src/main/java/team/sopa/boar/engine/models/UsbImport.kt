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

    /** The computer's choices: the app's language, the model to start on, and the models outside the catalog. */
    @Serializable
    data class Manifest(val language: String? = null, val activeModelId: String? = null, val models: List<CatalogAsset> = emptyList())

    /** A file in the folder ([source]) and the asset it installs as. */
    data class Item(val asset: CatalogAsset, val source: String)

    /** What to import, in order, and the files refused (name to reason). */
    data class Plan(val items: List<Item>, val refused: Map<String, String>)

    private val json = Json { ignoreUnknownKeys = true }
    private val SHA = Regex("[0-9a-fA-F]{64}")

    /** No manifest or a broken one is empty. A model without a full SHA-256 is dropped: nothing is imported unchecked. */
    fun parse(text: String?): Manifest {
        val m = text?.let { runCatching { json.decodeFromString(Manifest.serializer(), it) }.getOrNull() } ?: return Manifest()
        return m.copy(language = m.language?.takeIf { it == "en" || it == "pt" },
            models = m.models.filter { SHA.matches(it.sha256) && it.sizeBytes > 0 && it.filename.startsWith("models/") && it.filename.endsWith(".gguf") })
    }

    private fun baseName(filename: String) = filename.substringAfterLast('/')

    /**
     * [files] is the folder's files with their sizes. The search model and the packs come first, then the answer models:
     * the import is useful as soon as possible and a big model can't hold up the rest.
     */
    fun plan(files: Map<String, Long>, catalog: List<CatalogAsset>, manifest: Manifest): Plan {
        val byName = catalog.associateBy { baseName(it.filename) } +
            manifest.models.filter { m -> catalog.none { it.id == m.id } }.associateBy { baseName(it.filename) }
        val items = mutableListOf<Item>()
        val refused = linkedMapOf<String, String>()
        for ((name, size) in files) {
            if (name == MANIFEST || name == STATUS || name.endsWith(".part")) continue
            val a = byName[name]
            when {
                a == null -> refused[name] = "not in the catalog or the manifest"
                a.sizeBytes != size -> refused[name] = "size $size, expected ${a.sizeBytes}"
                else -> items += Item(a, name)
            }
        }
        val order = { a: CatalogAsset -> when (a.kind) { AssetKind.EMBEDDING -> 0; AssetKind.CORPUS -> 1; else -> 2 } }
        return Plan(items.sortedWith(compareBy({ order(it.asset) }, { it.asset.sizeBytes })), refused)
    }
}
