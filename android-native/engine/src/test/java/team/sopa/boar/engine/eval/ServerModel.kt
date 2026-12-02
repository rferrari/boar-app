package team.sopa.boar.engine.eval

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.FormattedPrompt
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.LlamaSession
import team.sopa.boar.engine.Sampling
import team.sopa.boar.engine.TextModel
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * The desktop runner's server backend (BOAR_DESKTOP_SERVER): generation on a llama-server (a CUDA build, on the GPU)
 * through POST /completion, streamed. The chat prompt is BOAR's own whenever our JNI can open the model: [templater] is
 * the same GGUF opened on the CPU (small context, mapped weights), so formatChat is the call LlamaSession makes. Only a
 * model our llama.cpp pin can't load (templater null, e.g. LFM3) is formatted by the server instead: POST
 * /apply-template with enable_thinking false, the model's own chat template; the server's end-of-generation tokens
 * end the answer (no extra stops). The sampling is the JNI's chain (top-k, top-p, min-p, temperature; repeat penalty
 * 1.0), and the server's timings become GenerationMetrics.
 */
class ServerModel(
    private val base: String,
    private val templater: LlamaSession?,
    /** The longest wait for the server's next bytes (BOAR_DESKTOP_SERVER_TIMEOUT_S, default 600 s). */
    private val readTimeoutMs: Int = 600_000,
) : TextModel {
    companion object {
        const val CONNECT_TIMEOUT_MS = 10_000
    }

    @Volatile private var cancelled = false

    /** Who formats the chat prompt: "jni" (BOAR's formatChat) or "server" (/apply-template). */
    val formatter: String get() = if (templater != null) "jni" else "server"

    override val hasChatTemplate: Boolean get() = templater?.hasChatTemplate ?: true
    override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean): FormattedPrompt =
        templater?.formatChat(messages, enableThinking) ?: serverTemplate(messages, enableThinking)
    @Volatile override var onGenerated: ((GenerationMetrics) -> Unit)? = null
    override fun cancel() { cancelled = true }
    override fun close() { templater?.close() }

    private fun post(path: String, body: JsonObject): HttpURLConnection {
        // HttpURLConnection: the unit tests compile against android.jar, which has no java.net.http.
        val conn = URL("$base$path").openConnection() as HttpURLConnection
        // Finite waits: a server that accepts and then stalls fails the question instead of hanging the run. The read
        // wait covers the longest gap between streamed pieces (a long prompt read on a partly offloaded model).
        conn.connectTimeout = CONNECT_TIMEOUT_MS
        conn.readTimeout = readTimeoutMs
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        if (conn.responseCode != 200) error("llama-server $path ${conn.responseCode}: ${conn.errorStream?.bufferedReader()?.readText()?.take(300)}")
        return conn
    }

    private suspend fun serverTemplate(messages: List<ChatMessage>, enableThinking: Boolean): FormattedPrompt = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val body = JsonObject(mapOf(
            "messages" to JsonArray(messages.map { JsonObject(mapOf("role" to JsonPrimitive(it.role), "content" to JsonPrimitive(it.content))) }),
            "chat_template_kwargs" to JsonObject(mapOf("enable_thinking" to JsonPrimitive(enableThinking))),
        ))
        val conn = post("/apply-template", body)
        val prompt = try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { Json.parseToJsonElement(it.readText()).jsonObject["prompt"]!!.jsonPrimitive.content }
        } finally { conn.disconnect() }
        FormattedPrompt(prompt = prompt, supportsThinking = false, thinkingStart = "", thinkingEnd = emptyList(), stops = emptyList())
    }

    override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> = flow {
        cancelled = false
        val body = JsonObject(buildMap {
            put("prompt", JsonPrimitive(prompt))
            put("n_predict", JsonPrimitive(sampling.nPredict))
            put("temperature", JsonPrimitive(sampling.temperature))
            put("top_k", JsonPrimitive(sampling.topK))
            put("top_p", JsonPrimitive(sampling.topP))
            put("min_p", JsonPrimitive(sampling.minP))
            put("repeat_penalty", JsonPrimitive(sampling.repeatPenalty))
            put("repeat_last_n", JsonPrimitive(64))
            put("samplers", JsonArray(listOf("penalties", "top_k", "top_p", "min_p", "temperature").map(::JsonPrimitive)))
            put("stop", JsonArray(sampling.stops.map(::JsonPrimitive)))
            if (sampling.seed >= 0) put("seed", JsonPrimitive(sampling.seed))
            put("cache_prompt", JsonPrimitive(true))
            put("stream", JsonPrimitive(true))
        })
        val t0 = System.nanoTime()
        val conn = post("/completion", body)
        var last: JsonObject? = null
        var firstMs = -1.0
        try { conn.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
            while (true) {
                val line = r.readLine() ?: break
                if (!line.startsWith("data: ")) continue
                val o = Json.parseToJsonElement(line.removePrefix("data: ")).jsonObject
                val text = o["content"]?.jsonPrimitive?.content.orEmpty()
                if (text.isNotEmpty()) {
                    if (firstMs < 0) firstMs = (System.nanoTime() - t0) / 1e6
                    emit(GenerationEvent.Piece(text))
                }
                if (o["stop"]?.jsonPrimitive?.content == "true") { last = o; break }
                if (cancelled) break
            }
        } } finally { conn.disconnect() }
        val totalMs = (System.nanoTime() - t0) / 1e6
        val t = last?.get("timings")?.jsonObject
        val promptN = t?.get("prompt_n")?.jsonPrimitive?.int ?: 0
        val cacheN = t?.get("cache_n")?.jsonPrimitive?.int ?: 0
        val promptMs = t?.get("prompt_ms")?.jsonPrimitive?.double ?: 0.0
        val predN = t?.get("predicted_n")?.jsonPrimitive?.int ?: 0
        val predMs = t?.get("predicted_ms")?.jsonPrimitive?.double ?: 0.0
        val stop = when (last?.get("stop_type")?.jsonPrimitive?.content) {
            "eos" -> "eos"; "word" -> "stop"; "limit" -> "length"; null -> if (cancelled) "cancelled" else "error"; else -> "length"
        }
        val m = GenerationMetrics(
            promptTokens = promptN + cacheN, promptTokensDecoded = promptN, generatedTokens = predN,
            ttftMs = if (firstMs >= 0) firstMs else -1.0, prefillMs = promptMs, decodeMs = predMs,
            prefillTokPerSec = if (promptMs > 0) promptN * 1000.0 / promptMs else 0.0,
            decodeTokPerSec = if (predMs > 0) predN * 1000.0 / predMs else 0.0,
            totalMs = totalMs, stopReason = stop, error = if (last == null && !cancelled) "no final message from llama-server" else null,
        )
        runCatching { onGenerated?.invoke(m) }
        emit(GenerationEvent.Done(m))
    }.flowOn(Dispatchers.IO)
}

/** Writes every prompt a model is given to [file] (BOAR_DESKTOP_PROMPT_LOG), one JSON string per line, for parity checks. */
class PromptLog(private val inner: TextModel, private val file: File) : TextModel by inner {
    override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> {
        file.appendText(JsonPrimitive(prompt).toString() + "\n")
        return inner.generate(prompt, sampling)
    }
}
