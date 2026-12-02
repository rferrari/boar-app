package team.sopa.boar.engine.eval

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * The bench's search model bench (a device request's "embedBench"; debug builds only, the runner refuses it in a
 * release build): one search model's load time and memory, the query and passage embedding times, and, with a pack
 * built with that model, its recall at 4 on the test questions. The phone side is DeviceEvalRunner.runEmbedBench; this
 * is the part that needs no phone (the request, the questions, the summary), so it is tested here.
 */
object EmbedBench {
    /** The search model the app ships, under files/. */
    const val DEFAULT_MODEL = "models/embedding.gguf"
    /** The test questions (engine/src/test/resources/embedding-test/questions.v1.json), pushed under files/. */
    const val DEFAULT_QUESTIONS = "embedding-test/questions.v1.json"
    /** The app's search model settings (BoarServices.embed). */
    const val N_CTX = 512
    const val DEFAULT_THREADS = 2
    private val KEYS = setOf("model", "threads", "limit", "pack", "questions")
    private val PACK = Regex("^[A-Za-z0-9_.-]{1,128}\\z")

    /**
     * [model] and [questions]: paths relative to the app's files/ folder (no "..", not absolute); [threads]: 1-8;
     * [limit]: how many library passages to embed (null: all); [pack]: a pack under files/corpus by file name without
     * ".sqlite" (null: no search).
     */
    data class Config(
        val model: String = DEFAULT_MODEL,
        val threads: Int = DEFAULT_THREADS,
        val limit: Int? = null,
        val pack: String? = null,
        val questions: String = DEFAULT_QUESTIONS,
    )

    data class Question(val id: String, val title: String, val lang: String, val text: String)

    /** One question's search (the app's retriever and the brute-force scan), as a row of the output's "search". */
    data class SearchRow(val id: String, val lang: String, val appHit: Boolean, val meaningHit: Boolean, val appMs: Double, val meaningMs: Double)

    private fun refuse(why: String): Nothing = throw EvalRequestException("\"embedBench\": $why")

    /** A relative path under files/: no "..", no leading "/", no backslash, not empty. */
    fun safeRelativePath(p: String): Boolean =
        p.isNotBlank() && !p.startsWith("/") && '\\' !in p && '\u0000' !in p && p.split('/').none { it == ".." || it.isEmpty() }

    /** The request's "embedBench" object; throws [EvalRequestException] naming the bad field. */
    fun parseConfig(v: kotlinx.serialization.json.JsonElement): Config {
        val o = v as? JsonObject ?: throw EvalRequestException("\"embedBench\" must be an object")
        (o.keys - KEYS).firstOrNull()?.let { refuse("unknown field \"$it\" (${KEYS.joinToString(", ")})") }
        fun str(k: String): String? = o[k]?.let { e -> (e as? JsonPrimitive)?.takeIf { it.isString }?.content ?: refuse("\"$k\" must be a string") }
        fun int(k: String): Int? = o[k]?.let { e -> (e as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull ?: refuse("\"$k\" must be a whole number") }
        val model = str("model") ?: DEFAULT_MODEL
        if (!safeRelativePath(model) || !model.endsWith(".gguf")) refuse("\"model\" must be a .gguf path under files/, like \"$DEFAULT_MODEL\"")
        val questions = str("questions") ?: DEFAULT_QUESTIONS
        if (!safeRelativePath(questions)) refuse("\"questions\" must be a path under files/, like \"$DEFAULT_QUESTIONS\"")
        val threads = int("threads") ?: DEFAULT_THREADS
        if (threads !in 1..8) refuse("\"threads\" must be 1 to 8")
        val limit = int("limit")?.also { if (it < 0) refuse("\"limit\" must be 0 or more") }
        val pack = str("pack")?.also { if (!PACK.matches(it)) refuse("\"pack\" must be a pack's file name without .sqlite") }
        return Config(model, threads, limit, pack, questions)
    }

    /**
     * The questions file ({"questions":[{"id","title","en","pt"}]}): each question in English, then in Portuguese.
     * Throws [IllegalArgumentException] on a malformed file.
     */
    fun questions(text: String): List<Question> {
        val root = runCatching { Json.parseToJsonElement(text) as JsonObject }.getOrNull() ?: throw IllegalArgumentException("questions: not a JSON object")
        val items = root["questions"] as? JsonArray ?: throw IllegalArgumentException("questions: no \"questions\" list")
        return items.flatMap { e ->
            val o = e as? JsonObject ?: throw IllegalArgumentException("questions: each item must be an object")
            fun s(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                ?: throw IllegalArgumentException("questions: an item has no \"$k\"")
            val id = s("id"); val title = s("title")
            listOf("en", "pt").map { l -> Question(id, title, l, s(l)) }
        }
    }

    /** The median of [xs], or null when empty. */
    fun median(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    /**
     * The output's "summary": per language, how many questions the app's search and the brute-force scan found the
     * article for (recall at 4), out of how many, and the median search times; plus the median query and passage
     * embedding times. Keys with nothing to say are left out.
     */
    fun summary(queryEmbedMs: List<Double>, passageMs: List<Double>, search: List<SearchRow>): Map<String, Any?> = buildMap {
        median(queryEmbedMs)?.let { put("queryEmbedMedianMs", it) }
        median(passageMs)?.let { put("passageEmbedMedianMs", it) }
        if (search.isNotEmpty()) put("recallAt4", search.groupBy { it.lang }.toSortedMap().mapValues { (_, rows) ->
            mapOf("app" to rows.count { it.appHit }, "meaning" to rows.count { it.meaningHit }, "of" to rows.size,
                "appMedianMs" to median(rows.map { it.appMs }), "meaningMedianMs" to median(rows.map { it.meaningMs }))
        })
    }

    /** Every top-level field the output file may have, in the order written (docs/DEVICE_EVALUATION.md lists them). */
    val OUTPUT_FIELDS = listOf(
        "requestId", "model", "modelBytes", "threads", "nCtx", "device", "thermalStart", "batteryStart", "sha256",
        "rssBeforeLoad", "memAvailableBeforeLoad", "loadMs", "rssAfterLoad", "memAvailableAfterLoad",
        "dims", "queryEmbedMs", "rssAfterQueries",
        "peakRssPassages", "passages", "passagesWallMs", "passageMs", "passageChars", "memAvailableAfterPassages", "thermalAfterPassages",
        "searchPack", "scannedChunks", "search", "memAvailableAfterSearch",
        "summary", "thermalEnd", "batteryEnd",
    )
}
