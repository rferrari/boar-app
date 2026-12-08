package team.sopa.boar.engine.eval

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * What an evaluation run ran on, written next to its rows as `<runId>.manifest.json` (adam, Dec 8: "maybe we need to
 * upgrade how we measure"). The 2.2 evolution numbers had right values and wrong conditions (24 of 64 rows): internal
 * test packs read as BOAR's library, desktop runs as phone runs. A run now says it itself: where it ran ([kind]), the
 * build, the device, the models and packs with their sizes and hashes, the styles, the creativity and the question sets.
 * `scripts/eval-index.mjs` reads it, and compares only runs with the same [comparisonKey] (and the same judge).
 */
@Serializable
data class RunManifest(
    val runId: String,
    /** [PHONE] (DeviceEvalRunner) or [DESKTOP] (DesktopRunner). */
    val kind: String,
    val createdAt: Long,
    val appVersion: String? = null,
    /** The git commit the app was built from ("+" when the checkout had changes). */
    val buildCommit: String? = null,
    val device: String? = null,
    val totalRamBytes: Long? = null,
    /** The answer models the run's configs use. */
    val models: List<Item> = emptyList(),
    /** The knowledge packs searched, by the id the rows' sources carry. */
    val packs: List<Item> = emptyList(),
    val searchModel: Item? = null,
    /** Whether the knowledge base (the built-in articles, the user's files) was searched with the packs; null: unknown. */
    val knowledgeBase: Boolean? = null,
    val styles: List<String> = emptyList(),
    /** AnswerTemperature's level id and its temperature, when the build has them. */
    val creativity: String? = null,
    val temperature: Float? = null,
    /** The rows' evalSetVersion values (topics, sets). */
    val questionSets: List<String> = emptyList(),
    val schema: Int = SCHEMA,
) {
    /** A file the run read: its id, path (relative to the app's files or as given), size and SHA-256 when known. */
    @Serializable data class Item(val id: String, val file: String? = null, val sizeBytes: Long? = null, val sha256: String? = null)

    fun write(dir: File): File = File(dir, fileName(runId)).also { it.writeText(JSON.encodeToString(serializer(), this)) }

    /**
     * What two runs must share to be compared: where they ran, the packs, the search model, the styles, the creativity and
     * the question sets. The models and the build may differ: those are what a comparison is usually about.
     */
    fun comparisonKey(): String = listOf(
        kind, packs.map { it.id }.sorted().joinToString(","), searchModel?.sha256 ?: searchModel?.id.orEmpty(), knowledgeBase?.toString().orEmpty(),
        styles.sorted().joinToString(","), creativity.orEmpty(), questionSets.sorted().joinToString(","),
    ).joinToString("|")

    companion object {
        const val PHONE = "phone"
        const val DESKTOP = "desktop"
        const val SCHEMA = 1
        private val JSON = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = true }
        fun fileName(runId: String) = "$runId.manifest.json"
        fun read(f: File): RunManifest? = runCatching { JSON.decodeFromString(serializer(), f.readText()) }.getOrNull()
    }
}

/**
 * Whether a phone row's times count. The Nov 29 X6 run timed two answers behind the lock screen (1,045 s and 1,130 s)
 * and its medians were published as speed: a row now says it. Unknown (a desktop row, an older phone) counts.
 */
object RowValidity {
    /** PowerManager.THERMAL_STATUS_SEVERE: the phone throttles hard from here. */
    const val THERMAL_SEVERE = 3

    fun timingValid(screenOn: Boolean?, thermalStatus: Int?): Boolean = reason(screenOn, thermalStatus) == null

    /**
     * Two readings of one row (when it started and when it ended) as one: the screen off at either is off, the hotter
     * status counts. A screen off for most of an answer and woken before its end still shows at the start.
     */
    fun worst(a: Pair<Boolean?, Int?>, b: Pair<Boolean?, Int?>): Pair<Boolean?, Int?> {
        val screen = if (a.first == false || b.first == false) false else a.first ?: b.first
        val thermal = listOfNotNull(a.second, b.second).maxOrNull()
        return screen to thermal
    }

    /** Why the row's timing doesn't count ("screen-off", "thermal-<n>"), or null when it does. */
    fun reason(screenOn: Boolean?, thermalStatus: Int?): String? = when {
        screenOn == false -> "screen-off"
        thermalStatus != null && thermalStatus >= THERMAL_SEVERE -> "thermal-$thermalStatus"
        else -> null
    }
}
