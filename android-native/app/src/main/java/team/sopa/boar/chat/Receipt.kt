package team.sopa.boar.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The measured facts of one answer, shown beside it once it finishes (main's AnswerReceipt and receiptShort /
 * receiptDetails, src/ui/chat/presentation.ts). Kept in the message's meta, so a reopened chat still shows it.
 */
data class Receipt(
    /** From the question being sent to the last token. */
    val totalMs: Double,
    /** From the question being sent to the first token: search, reading the sources and the prompt. */
    val ttftMs: Double,
    /** Generation speed. */
    val tokPerSec: Double,
    val tokens: Int,
    val model: String? = null,
    val retrievalMs: Double? = null,
    val prefillMs: Double? = null,
    val contextTokens: Int? = null,
    /** The answer style's id ("succinct", "detailed", "personal", "custom"); null on answers saved before it was kept. */
    val style: String? = null,
    /** How it was answered: null (the normal answer), "deep" (Deep Research), "chat" (written from this chat), "adaptive". */
    val path: String? = null,
    /** Adaptive routing only: the task type it planned for ("lookup", "explanation"…), and whether a second model checked it. */
    val task: String? = null,
    val checked: Boolean = false,
    /** Answered or helped by a Boar Labs tool (team.sopa.boar.plugins.AnswerTools): its name, "calculator-battery". */
    val tool: String? = null,
    /** Why BOAR answered in another style than the one picked ("health": kept brief); null when it used the pick. */
    val styleNote: String? = null,
    /** Boar Staged answers: when each step happened, ms from the start ("sources", "introFirst", "detailsFirst", "total"…). */
    val stages: Map<String, Double>? = null,
    /** An instant plugin answer shown at typing speed (presentation only; [totalMs] is the real time). */
    val typed: Boolean = false,
    /**
     * The sources it read (SearchArm): "D", today's, or "S1-1000", more of the top articles (Read more sources on a
     * 12 GB phone, or Deep Research there). Null: an answer that didn't search this way (a tool, a recap, adaptive
     * routing, Personal Files) or one saved before it was kept.
     */
    val searchArm: String? = null,
    /**
     * Who answered, kept only while a computer is paired (the remote slot): [BY_REMOTE], or [byPhone] with why the
     * computer didn't, when it said. Null: no computer paired, nothing to tell apart.
     */
    val by: String? = null,
    /** With [BY_REMOTE]: where its model ran (boar_model.where), "local" on the computer or a server's address; null: not said. */
    val byWhere: String? = null,
    /**
     * The phone answered a question that was free to go to the paired computer (not a plugin's, not one for the user's
     * files…: RemoteRoute). False also when nobody looked, with no computer paired: then it doesn't go as history later.
     */
    val mayLeave: Boolean = false,
) {
    fun toJson() = JsonObject(listOfNotNull(
        "totalMs" to JsonPrimitive(totalMs), "ttftMs" to JsonPrimitive(ttftMs), "tokPerSec" to JsonPrimitive(tokPerSec), "tokens" to JsonPrimitive(tokens),
        model?.let { "model" to JsonPrimitive(it) }, retrievalMs?.let { "retrievalMs" to JsonPrimitive(it) },
        prefillMs?.let { "prefillMs" to JsonPrimitive(it) }, contextTokens?.let { "contextTokens" to JsonPrimitive(it) },
        style?.let { "style" to JsonPrimitive(it) }, path?.let { "path" to JsonPrimitive(it) }, task?.let { "task" to JsonPrimitive(it) },
        if (checked) "checked" to JsonPrimitive(true) else null, tool?.let { "tool" to JsonPrimitive(it) },
        styleNote?.let { "styleNote" to JsonPrimitive(it) },
        stages?.let { m -> "stages" to JsonObject(m.mapValues { JsonPrimitive(it.value) }) },
        searchArm?.let { "searchArm" to JsonPrimitive(it) }, by?.let { "by" to JsonPrimitive(it) },
        byWhere?.let { "byWhere" to JsonPrimitive(it) }, if (mayLeave) "mayLeave" to JsonPrimitive(true) else null,
    ).toMap())

    companion object {
        const val BY_REMOTE = "remote"
        fun byPhone(why: String?): String = if (why == null) "phone" else "phone:$why"

        fun fromJson(o: JsonObject): Receipt {
            fun d(k: String) = o[k]?.jsonPrimitive?.content?.toDoubleOrNull()
            fun s(k: String) = o[k]?.jsonPrimitive?.content
            return Receipt(d("totalMs")!!, d("ttftMs")!!, d("tokPerSec")!!, d("tokens")!!.toInt(), s("model"),
                d("retrievalMs"), d("prefillMs"), d("contextTokens")?.toInt(), s("style"), s("path"), s("task"), s("checked") == "true", s("tool"), s("styleNote"),
                (o["stages"] as? JsonObject)?.mapNotNull { (k, v) -> v.jsonPrimitive.content.toDoubleOrNull()?.let { k to it } }?.toMap(),
                searchArm = s("searchArm"), by = s("by"), byWhere = s("byWhere"), mayLeave = s("mayLeave") == "true")
        }
    }
}

object ReceiptFormat {
    /** "9.1 s" under a minute, "2 min 5 s" above. */
    fun seconds(ms: Double, locale: Locale = Locale.getDefault()): String =
        if (ms < 60_000) String.format(locale, "%.1f s", ms / 1000)
        else (ms / 1000).roundToInt().let { "${it / 60} min ${it % 60} s" }

    fun rate(tokPerSec: Double, locale: Locale = Locale.getDefault()): String = String.format(locale, "%.1f", tokPerSec)

    /** About 0.75 English words per token. */
    fun words(tokens: Double): Int = (tokens * 0.75).roundToInt()
}
