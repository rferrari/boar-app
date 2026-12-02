package team.sopa.boar.engine.eval

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One evaluation question (src/eval/evalSet.ts), with the set version its rows record. */
@Serializable
data class EvalQuery(
    val id: String,
    val category: String,
    val query: String,
    val expectedKbTitles: List<String> = emptyList(),
    val gradingNotes: String = "",
    val setVersion: String,
)

@Serializable
data class EvalSets(val evalSet: List<EvalQuery>, val extraSets: List<EvalQuery>) {
    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String): EvalSets = json.decodeFromString(serializer(), text)
    }
}

/** A request from scripts/eval-device.mjs (src/eval/deviceEvalRequest.pure.ts EvalRequest). */
data class EvalRequest(
    val requestId: String,
    val models: List<String>? = null,
    val adaptive: Boolean? = null,
    val queries: List<String>? = null,
    /** "legacy" (default) or "answer". */
    val pipeline: String? = null,
    /** Pipeline "answer" fields, kept as sent: this build runs the legacy pipeline only. */
    val answerOnly: Map<String, JsonElement> = emptyMap(),
    /**
     * An outside question set (a BOAR Bench request's "questions": id, query, category), run on the legacy pipeline in
     * place of the built-in set, so the app users run answers the same questions as another engine. Native only.
     */
    val questions: List<EvalQuery>? = null,
    /** The engine every model runs on ([EvalConfig.ENGINES]); null is BOAR's own with Auto settings. Native only. */
    val engine: String? = null,
    /** Per model (a selector from [models] or a model id): its engine, over [engine]. Native only. */
    val engines: Map<String, String> = emptyMap(),
    /** How search ranks what it finds ([team.sopa.boar.engine.rag.RetrievalMode], lowercase); null is BALANCED. Native only. */
    val retrieval: String? = null,
    /** The Boar Labs plugins (lab ids) that answer or check, as in the chat with only those on; null is none. Native only. */
    val labs: List<String>? = null,
    /**
     * The answer style for the whole run (a personality id, "personal" for Personal Files), checked against the app's
     * styles by the runner; null is the default style. Native only.
     */
    val style: String? = null,
    /**
     * A bench preset ("fast", "fast-plugins", "complete-research"; [BenchPresets]): its level picks the models (unless
     * [models] names them) and the styles, its topics the questions. Null: the request as before. Native only.
     */
    val preset: BenchPreset? = null,
    /**
     * The language fix's arm for this run (t9 0420 item 5): 0 no language line (the "before"), 1 the line (users), 2 also
     * the style reminder in Portuguese, 3 also the style prompt. Null: as the build ships (1). Bench only.
     */
    val languageArm: Int? = null,
    /**
     * Search only (t9 0321, the ebook case): each question's search runs and its sources are written with their scores
     * (title, similarity, fused score, match type, pack or the user's file); no answer. Bench only, over adb: the bench
     * screen has no way to ask for it. Null or false: the run as before.
     */
    val searchOnly: Boolean? = null,
    /**
     * The sources every answer reads, overriding the app's choice (SearchArm; adam, 1 Dec): "D", today's; "S1-1000", more
     * of the top 3 articles up to about 1,000 source tokens (MoreOfArticle), on any phone. For testing over adb. Null:
     * as the app would answer (Settings › Read more sources on a 12 GB phone, and Deep Research there).
     */
    val searchArm: String? = null,
    /**
     * Debug builds only (the runner refuses it in a release build, [DeviceEval.debugOnlyFields]): the corpus packs that
     * load for this run, by file name without ".sqlite" (["et-l4-granite"]); null: every pack, as before.
     */
    val packs: List<String>? = null,
    /** Debug builds only: false searches an empty knowledge base, so the packs are the only library. Null: as before. */
    val knowledgeBase: Boolean? = null,
    /**
     * Debug builds only: the search model bench ([EmbedBench]): one search model's load, memory, query and passage
     * embedding times and a pack's recall; no answer model. Null: the request as before.
     */
    val embedBench: EmbedBench.Config? = null,
)

data class ModelRef(val id: String, val label: String)

sealed interface EvalConfig {
    val label: String
    /** [engine]: one of [ENGINES]; BOAR's own engine with Auto settings unless asked otherwise. */
    data class Model(val modelId: String, override val label: String, val engine: String = BUILTIN) : EvalConfig
    data class Adaptive(override val label: String) : EvalConfig
    /** evalConfigId: "model:<id>" (or "model:<id>@<engine>" off the default engine) or "adaptive". */
    val id: String get() = when (this) {
        is Model -> if (engine == BUILTIN) "model:$modelId" else "model:$modelId@$engine"
        is Adaptive -> "adaptive"
    }

    companion object {
        /** BOAR's engine with Auto settings (repacked weights), as the chat loads a model by default. */
        const val BUILTIN = "builtin"
        /** BOAR's engine reading the weights from the mapped file (the chat's "Try again with less memory"). */
        const val MAPPED = "mapped"
        /** Boar Labs' Big Boar, streaming a mixture of experts' weights from storage. */
        const val BIG_BOAR = "bigboar"
        val ENGINES = listOf(BUILTIN, MAPPED, BIG_BOAR)
    }
}

sealed interface Resolved {
    data class Ok(val configs: List<EvalConfig>, val queries: List<EvalQuery>) : Resolved
    data class Err(val error: String) : Resolved
}

class EvalRequestException(message: String) : IllegalArgumentException(message)

/** The device evaluation protocol's logic, ported from deviceEvalRequest.pure.ts and evalHarness.pure.ts (golden tests). */
object DeviceEval {
    private val REQUEST_ID = Regex("^[a-z0-9][a-z0-9-]{0,63}\\z")
    private val SET_VERSION = Regex("^[A-Za-z0-9_.-]{1,64}\\z")
    /** The request's "searchArm" values (EvalRequest.searchArm). */
    val SEARCH_ARMS = team.sopa.boar.engine.answer.SearchArm.ALL
    /**
     * "retrieval": "meaning-all" (debug builds only): meaning only, by brute force over every chunk of the loaded
     * format-1 packs, the top 4 ([team.sopa.boar.engine.rag.MeaningScan]); not a [team.sopa.boar.engine.rag.RetrievalMode].
     */
    const val MEANING_ALL = "meaning-all"

    /**
     * The fields of [r] a release build refuses (empty: the request runs in any build): "retrieval": "meaning-all",
     * "packs", "knowledgeBase", "embedBench" and a question's "expectedKbTitles". DeviceEvalRunner fails the request with
     * these names unless BuildConfig.DEBUG, so none of them is reachable in a release build, even over adb.
     */
    fun debugOnlyFields(r: EvalRequest): List<String> = listOfNotNull(
        "retrieval".takeIf { r.retrieval == MEANING_ALL },
        "packs".takeIf { r.packs != null },
        "knowledgeBase".takeIf { r.knowledgeBase != null },
        "embedBench".takeIf { r.embedBench != null },
        "expectedKbTitles".takeIf { r.questions.orEmpty().any { it.expectedKbTitles.isNotEmpty() } },
    )
    private val ANSWER_ONLY = listOf("questions", "answerAnyway", "evalSetVersion", "install", "answerSettings", "confirmLargeModels")

    private fun stringList(value: JsonElement?, field: String): List<String>? {
        if (value == null) return null
        val bad = value !is JsonArray || value.any { it !is JsonPrimitive || !it.isString || it.content.isBlankJs() }
        if (bad) throw EvalRequestException("\"$field\" must be a list of non-empty strings")
        return (value as JsonArray).map { jsTrim((it as JsonPrimitive).content) }
    }

    private fun JsonElement?.isBool() = this is JsonPrimitive && !isString && booleanOrNull != null

    /** parseEvalRequest; throws [EvalRequestException] with the TS message. Answer-pipeline fields are checked lightly. */
    fun parseRequest(text: String): EvalRequest {
        val raw = runCatching { Json.parseToJsonElement(text) }.getOrElse { throw EvalRequestException("invalid JSON") }
        // typeof [] is "object" in JavaScript: an array passes this check and fails on its missing requestId.
        if (raw is JsonArray) throw EvalRequestException("requestId must be 1-64 lowercase letters, digits or dashes")
        if (raw !is JsonObject) throw EvalRequestException("request must be a JSON object")
        val id = (raw["requestId"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (id == null || !REQUEST_ID.matches(id)) throw EvalRequestException("requestId must be 1-64 lowercase letters, digits or dashes")
        if (raw["adaptive"] != null && !raw["adaptive"].isBool()) throw EvalRequestException("\"adaptive\" must be a boolean")
        val pipeline = raw["pipeline"]
        val pipe = (pipeline as? JsonPrimitive)?.takeIf { it.isString }?.content
        if (pipeline != null && pipe != "legacy" && pipe != "answer") throw EvalRequestException("\"pipeline\" must be \"legacy\" or \"answer\"")
        // A question set of its own is fine on the legacy pipeline too (native); the other answer-pipeline fields aren't.
        val ownSet = raw["questions"] != null && pipe == "legacy" // only when asked for: a request without a pipeline keeps the TS errors
        val answerOnly = ANSWER_ONLY.filter { raw[it] != null && !(ownSet && (it == "questions" || it == "evalSetVersion")) }
        if (raw["confirmLargeModels"] != null && !raw["confirmLargeModels"].isBool()) throw EvalRequestException("\"confirmLargeModels\" must be a boolean")
        if (pipe != "answer" && answerOnly.isNotEmpty()) throw EvalRequestException("${answerOnly.joinToString(", ")} need \"pipeline\": \"answer\"")
        if (raw["answerAnyway"] != null && !raw["answerAnyway"].isBool()) throw EvalRequestException("\"answerAnyway\" must be a boolean")
        raw["evalSetVersion"]?.let { v ->
            if (v !is JsonPrimitive || !v.isString || !SET_VERSION.matches(v.content)) {
                throw EvalRequestException("\"evalSetVersion\" must be 1-64 letters, digits, dots, dashes or underscores")
            }
        }
        val engine = raw["engine"]?.let { v ->
            (v as? JsonPrimitive)?.takeIf { it.isString && it.content in EvalConfig.ENGINES }?.content
                ?: throw EvalRequestException("\"engine\" must be one of ${EvalConfig.ENGINES.joinToString(", ")}")
        }
        val engines = raw["engines"]?.let { v ->
            val bad = v !is JsonObject || v.values.any { it !is JsonPrimitive || !it.isString || it.content !in EvalConfig.ENGINES }
            if (bad) throw EvalRequestException("\"engines\" must map models to one of ${EvalConfig.ENGINES.joinToString(", ")}")
            (v as JsonObject).mapValues { (it.value as JsonPrimitive).content }
        } ?: emptyMap()
        val modes = team.sopa.boar.engine.rag.RetrievalMode.entries.filter { it != team.sopa.boar.engine.rag.RetrievalMode.CUSTOM }.map { it.name.lowercase() } + MEANING_ALL
        val retrieval = raw["retrieval"]?.let { v ->
            (v as? JsonPrimitive)?.takeIf { it.isString && it.content in modes }?.content
                ?: throw EvalRequestException("\"retrieval\" must be one of ${modes.joinToString(", ")}")
        }
        val style = raw["style"]?.let { v ->
            (v as? JsonPrimitive)?.takeIf { it.isString && !it.content.isBlankJs() }?.content?.let(::jsTrim)
                ?: throw EvalRequestException("\"style\" must be a style id")
        }
        // meaning-all scans the library packs: with Personal Files (the user's files only) it would bring library passages in.
        if (retrieval == MEANING_ALL && style == team.sopa.boar.engine.answer.PersonalFiles.STYLE) {
            throw EvalRequestException("\"retrieval\": \"$MEANING_ALL\" searches the library packs, not with \"style\": \"${team.sopa.boar.engine.answer.PersonalFiles.STYLE}\"")
        }
        // adam, Nov 14: presets by level and topic. "preset": "fast-plugins", or "level" with "topics".
        val preset = raw["preset"]?.let { v ->
            (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(BenchPresets::parse)
                ?: throw EvalRequestException("\"preset\" must be a level (fast, medium, complete), then a topic: \"fast-plugins\"")
        } ?: raw["level"]?.let { v ->
            val level = (v as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(BenchLevel::of)
                ?: throw EvalRequestException("\"level\" must be fast, medium or complete")
            BenchPreset(level, stringList(raw["topics"], "topics")?.takeIf { it.isNotEmpty() } ?: listOf(BenchPresets.CORE))
        }
        if (preset != null && (raw["questions"] != null || raw["queries"] != null)) {
            throw EvalRequestException("a preset brings its own questions: leave out \"questions\" and \"queries\"")
        }
        val embedBench = raw["embedBench"]?.let(EmbedBench::parseConfig)
        if (embedBench != null && raw.keys.any { it != "requestId" && it != "embedBench" }) {
            throw EvalRequestException("\"embedBench\" runs alone: send only \"requestId\" and \"embedBench\"")
        }
        return EvalRequest(
            packs = stringList(raw["packs"], "packs")?.also { if (it.isEmpty()) throw EvalRequestException("\"packs\" must name at least one pack") },
            knowledgeBase = raw["knowledgeBase"]?.let { v -> if (!v.isBool()) throw EvalRequestException("\"knowledgeBase\" must be a boolean"); (v as JsonPrimitive).content == "true" },
            embedBench = embedBench,
            preset = preset,
            searchArm = raw["searchArm"]?.let { v ->
                (v as? JsonPrimitive)?.takeIf { it.isString && it.content in SEARCH_ARMS }?.content
                    ?: throw EvalRequestException("\"searchArm\" must be one of ${SEARCH_ARMS.joinToString(", ")}")
            },
            searchOnly = raw["searchOnly"]?.let { v -> if (!v.isBool()) throw EvalRequestException("\"searchOnly\" must be a boolean"); (v as JsonPrimitive).content == "true" },
            languageArm = (raw["languageArm"] as? JsonPrimitive)?.content?.toIntOrNull()?.also {
                if (it !in 0..3) throw EvalRequestException("\"languageArm\" must be 0, 1, 2 or 3")
            },
            requestId = id,
            style = style,
            engine = engine,
            engines = engines,
            retrieval = retrieval,
            labs = stringList(raw["labs"], "labs"),
            models = stringList(raw["models"], "models"),
            adaptive = (raw["adaptive"] as? JsonPrimitive)?.booleanOrNull,
            queries = stringList(raw["queries"], "queries"),
            pipeline = pipe,
            answerOnly = answerOnly.associateWith { raw[it]!! },
            questions = if (ownSet) parseQuestions(raw["questions"]!!, (raw["evalSetVersion"] as? JsonPrimitive)?.content ?: "custom") else null,
        )
    }

    private fun parseQuestions(value: JsonElement, setVersion: String): List<EvalQuery> {
        val items = (value as? JsonArray)?.takeIf { it.isNotEmpty() } ?: throw EvalRequestException("\"questions\" must be a non-empty list")
        return items.map { e ->
            val o = e as? JsonObject ?: throw EvalRequestException("each question must be an object with id and query")
            fun str(k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content
            EvalQuery(
                id = str("id")?.takeIf { it.isNotBlank() } ?: throw EvalRequestException("a question has no id"),
                category = str("category") ?: "custom",
                query = str("query")?.takeIf { it.isNotBlank() } ?: throw EvalRequestException("question ${str("id")} has no query"),
                // Debug builds only (debugOnlyFields): the article titles that answer it, so its rows say expectedKbHit.
                expectedKbTitles = o["expectedKbTitles"]?.let { v -> stringList(v, "expectedKbTitles") }.orEmpty(),
                setVersion = setVersion,
            )
        }
    }

    /** The request id even from a request that failed to parse, for its "failed" status. */
    fun requestIdOf(text: String): String = Regex("\"requestId\"${WS}*:${WS}*\"([a-z0-9-]{1,64})\"").find(text)?.groupValues?.get(1) ?: "invalid"

    private fun normalize(s: String) = s.lowercase().replace(Regex("[^a-z0-9]"), "")

    /** matchModels: an exact id, else every installed model whose id or label contains the selector. */
    fun matchModels(selector: String, installed: List<ModelRef>): List<ModelRef> {
        val exact = installed.filter { it.id == selector }
        if (exact.isNotEmpty()) return exact
        val needle = normalize(selector)
        return installed.filter { normalize(it.id).contains(needle) || normalize(it.label).contains(needle) }
    }

    /** resolveEvalRequest: no models and no adaptive flag means every installed model plus adaptive. */
    fun resolve(request: EvalRequest, installed: List<ModelRef>, evalSet: List<EvalQuery>, adaptiveLabel: String, extraSets: List<EvalQuery> = emptyList()): Resolved {
        val everything = request.models.isNullOrEmpty() && request.adaptive != true
        val models = if (everything) installed.toMutableList() else mutableListOf()
        val engineOf = HashMap<String, String>()
        if (!everything) {
            for (selector in request.models.orEmpty()) {
                val matches = matchModels(selector, installed)
                if (matches.size != 1) {
                    val detail = if (matches.isEmpty()) "matches no installed model" else "is ambiguous (${matches.joinToString(", ") { it.id }})"
                    return Resolved.Err("model \"$selector\" $detail")
                }
                if (models.none { it.id == matches[0].id }) models += matches[0]
                request.engines[selector]?.let { engineOf[matches[0].id] = it }
            }
        }
        val configs = models.map<ModelRef, EvalConfig> {
            EvalConfig.Model(it.id, it.label, request.engines[it.id] ?: engineOf[it.id] ?: request.engine ?: EvalConfig.BUILTIN)
        }.toMutableList()
        if (everything || request.adaptive == true) configs += EvalConfig.Adaptive(adaptiveLabel)
        // An outside question set replaces the built-in one, every question as sent.
        request.questions?.let { return Resolved.Ok(configs, it) }
        var queries = evalSet
        val wanted = request.queries
        if (!wanted.isNullOrEmpty()) {
            val all = evalSet + extraSets
            val unknown = wanted.filter { s -> all.none { it.id == s || it.category == s } }
            if (unknown.isNotEmpty()) return Resolved.Err("unknown query id or category: ${unknown.joinToString(", ")}")
            queries = all.filter { it.id in wanted || it.category in wanted }
        }
        return Resolved.Ok(configs, queries)
    }

    /** buildFixedModelPlan's reason codes. */
    fun fixedPlanReasonCodes(retrieve: Boolean, modelId: String) = listOf(
        "eval:fixed-model",
        if (retrieve) "retrieve:relevant-to-task" else "retrieve:skipped-task-not-knowledge-based",
        "generate:fixed-$modelId",
    )

    /** expectedKbHit: null when nothing is expected, else whether every expected title was retrieved. */
    fun expectedKbHit(expected: List<String>, retrieved: List<String>): Boolean? = if (expected.isEmpty()) null else expected.all { it in retrieved }

    /** tokensPerSecond (tokens after the first, over the time after it). */
    fun tokensPerSecond(tokens: Int, generationLatencyMs: Double?): Double? =
        if (generationLatencyMs == null || generationLatencyMs <= 0 || tokens <= 0) null else tokens / (generationLatencyMs / 1000)

    /** newEvalRunId: "eval-" + the ISO instant with ':' and '.' as '-'. */
    fun newRunId(nowMs: Long = System.currentTimeMillis()): String =
        "eval-" + java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC)
            .format(java.time.Instant.ofEpochMilli(nowMs)).replace(':', '-').replace('.', '-')

    private const val WS = "[\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"
    private fun jsTrim(s: String) = team.sopa.boar.engine.rag.Js.trim(s)
    private fun String.isBlankJs() = jsTrim(this).isEmpty()
}
