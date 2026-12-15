package team.sopa.boar.engine.models

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The model and corpus catalog, read from assets/boar-data/catalog.json. That file is the source: edit it there
 * (it was first exported from the Expo app's manifest).
 */
@Serializable
data class Catalog(
    val storageBudgetBytes: Long,
    val ramBudgetBytes: Long,
    val models: List<CatalogAsset>,
    val tiers: List<SetupTier>,
) {
    /** LLMs that can be the answer model at setup, the default tier first (manifest.ts ANSWER_MODELS). */
    val answerModels: List<CatalogAsset>
        get() = models.filter { it.kind == AssetKind.LLM && it.answerTier != null }
            .sortedBy { if (it.answerTier == AnswerTier.DEFAULT) 0 else 1 }

    /** Every suggested LLM the user can pick at setup, smallest first: the two answer tiers plus the other catalog models. */
    val setupModels: List<CatalogAsset>
        get() = models.filter { it.kind == AssetKind.LLM && !it.hidden }.sortedBy { it.sizeBytes }

    val defaultAnswerModel: CatalogAsset get() = answerModels.first { it.answerTier == AnswerTier.DEFAULT }
    val compactAnswerModel: CatalogAsset get() = answerModels.first { it.answerTier == AnswerTier.COMPACT && it.language == null }
    val requiredModels: List<CatalogAsset> get() = models.filter { it.required } + defaultAnswerModel
    val corpusCatalog: List<CatalogAsset> get() = models.filter { it.kind == AssetKind.CORPUS }

    fun byId(id: String): CatalogAsset? = models.firstOrNull { it.id == id }
    fun tier(id: String): SetupTier? = tiers.firstOrNull { it.id == id }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * A [CatalogAsset.testOnly] entry is dropped here, so no list the user sees (setup, tiers, the Model Catalog,
         * the chat's model) can hold one even if it lands in catalog.json by mistake. Bench-only models live in
         * bench-models.json, read only by the bench ([team.sopa.boar.engine.eval.BenchModels]).
         */
        fun parse(text: String): Catalog = json.decodeFromString(serializer(), text).let { c ->
            if (c.models.none { it.testOnly }) c else c.copy(models = c.models.filterNot { it.testOnly })
        }
    }
}

@Serializable
enum class AssetKind {
    @SerialName("llm") LLM,
    @SerialName("embedding") EMBEDDING,
    @SerialName("corpus") CORPUS,
}

@Serializable
enum class AnswerTier {
    @SerialName("default") DEFAULT,
    @SerialName("compact") COMPACT,
}

@Serializable
data class CatalogAsset(
    val id: String,
    val kind: AssetKind,
    val label: String,
    val displayName: String? = null,
    /** Path under the app's files directory once installed, e.g. "models/embedding.gguf". */
    val filename: String,
    val sizeBytes: Long,
    val sha256: String,
    val sourceUrl: String,
    val license: String,
    val description: String,
    val required: Boolean,
    val answerTier: AnswerTier? = null,
    /** No longer suggested (manifest.ts `hidden`): listed only where it's already on the phone, and it keeps working there. */
    val hidden: Boolean = false,
    /**
     * A model only the bench runs (a test of a candidate, t9 0443: Qwen3-0.6B). Never in a user list: [Catalog.parse]
     * drops it, and its entry lives in bench-models.json, not catalog.json.
     */
    val testOnly: Boolean = false,
    val bundled: Boolean = false,
    val format: String? = null,
    val requires: List<String> = emptyList(),
    /** Curated capabilities (manifest.ts); null = not yet assessed, never an assumed capability set. */
    val capabilities: ModelCapabilities? = null,
    /** The engine that runs it: null for BOAR's own; otherwise a Boar Labs engine plugin's id ("bmoe", "colibri"). */
    val engine: String? = null,
    /**
     * An absolute path outside the app's files, for a model copied to the phone over USB instead of downloaded (a file,
     * or an engine's model folder). Never downloaded, size-checked or deleted by the app.
     */
    val externalPath: String? = null,
    /**
     * The GGUF general.architecture ("qwen3moe") when known before the file is on the phone: from the Hugging Face listing
     * for a discovered model, or set by a Labs engine for its own. Null when unknown (catalog.json, models added earlier).
     */
    val architecture: String? = null,
    /** A second suggestion at setup, with its own badge ("fast"), on phones that run it well (SetupModel.picked). */
    val pick: String? = null,
    /**
     * Measured to run well on a phone with at least this much RAM (GiB, as Android reports it), so it isn't flagged
     * "may be slow" there (SetupModel.heavyForPhone); under it, it is. Ling-3.0-tiny: 10, from the X6 (12 GB), 1 Dec.
     */
    val fineFromRamGiB: Int? = null,
    /**
     * A second copy of the same bytes (adam, Dec 3: BOAR's models and packs on Hugging Face, GitHub "as fallback/backup in
     * case rate limit on hg"): tried when [sourceUrl] refuses or can't be reached. The sha256 check covers both.
     */
    val fallbackUrl: String? = null,
    /**
     * A knowledge pack's language, "en" or "pt" (adam, Dec 7: the pack list's All / PT / EN filter and the card's language tag).
     * Set in catalog.json for every corpus entry, never read from the id; null for models.
     */
    val language: String? = null,
    /**
     * A Wikipedia pack's series ("wiki-en", "wiki-pt"; adam, Dec 12): nested sizes of one Wikipedia, each holding the
     * smaller ones ([PackSeries]). Null for every other pack and for models.
     */
    val series: String? = null,
    /** The pack's size in its [series], 1 the smallest (wiki-en: Essential 1, 500k 2, 1M 3, 2M 4). Null without a series. */
    val rank: Int? = null,
) {
    /**
     * Short UI name ("Qwen3 4B"), falling back to the technical label (manifest.ts displayNameOf); a model added from
     * Hugging Face reads from its file name ("Meta Llama 3.1 8B Instruct · Q4_K_M").
     */
    val shortName: String get() = displayName ?: if (id.startsWith("hf-")) ModelNames.readable(label) else label
}

/**
 * What a model is good for (src/routing/types.ts ModelCapabilities): explicit, curated data, never inferred from the
 * filename. [roles] holds ModelRole strings ("fast", "general", ...); empty = not yet assessed, not "no roles".
 */
@Serializable
data class ModelCapabilities(
    val roles: List<String> = emptyList(),
    val supportsStructuredOutput: Boolean? = null,
    val supportsLongContext: Boolean? = null,
    val supportsToolLikeTasks: Boolean? = null,
    /** True only for models confirmed to need (and embed) a chat template; absent = the plain prompt shape. */
    val usesChatTemplate: Boolean? = null,
    /** Rough working-set estimate, same basis as the engine's pre-flight RAM check. */
    val estimatedMemoryMb: Double? = null,
    /** Only from real telemetry or a benchmark, never invented. */
    val estimatedTokensPerSecond: Double? = null,
)

@Serializable
data class SetupTier(
    val id: String,
    val label: String,
    val description: String,
    val corpusPackIds: List<String>,
    /**
     * The tier's whole pack list for users of a language, in place of [corpusPackIds] ("pt": Essential and the
     * Portuguese core, without the English core; adam Dec 7). Keyed by the language's primary subtag.
     */
    val corpusPackIdsByLanguage: Map<String, List<String>> = emptyMap(),
) {
    /** The tier's packs for a user of [language] ("pt", "pt-BR", "en"; null = unknown: [corpusPackIds]). */
    fun packIdsFor(language: String?): List<String> =
        language?.substringBefore('-')?.substringBefore('_')?.lowercase()?.let { corpusPackIdsByLanguage[it] } ?: corpusPackIds
}
