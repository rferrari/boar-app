package team.sopa.boar.engine.desktop

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.Proxy
import java.net.URL
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

/**
 * The phone's side of DeepDen's API (boar-remote docs/PROTOCOL.md, v1; the lab is BOAR Remote): every call over TLS
 * that trusts only the paired computer's key ([PinnedTls]), to a local address only ([PairLink.normalizeUrl]), never
 * through a proxy and never plain HTTP. One client per paired computer.
 */
class DesktopClient(pin: String) {
    private val sockets = PinnedTls.socketFactory(pin)

    data class Paired(val token: String, val tokenId: String, val name: String, val expiresAt: Long?)
    data class Turn(val role: String, val text: String)
    data class Source(val title: String, val source: String, val collection: String?, val similarity: Double?, val text: String,
                      val url: String? = null, val license: String? = null)
    /**
     * [model]: who wrote it when the computer says (boar_model), and [where] it ran: [LOCAL], or the address of the server
     * that ran it for the computer. [urls]: the computer's addresses now (boar_urls), local https ones only.
     */
    data class Answer(val text: String, val sources: List<Source>, val model: String?, val urls: List<String>, val where: String? = null)

    /** A knowledge pack the computer can hand over. [sha256]: null while it's still hashing the file. [catalogId]: BOAR's own pack. */
    data class Pack(val id: String, val file: String, val name: String, val language: String?, val articles: Long, val sizeBytes: Long, val sha256: String?,
                    val catalogId: String?, val formatVersion: Int, val embeddingSha: String?)

    /** Where a paired computer answered, the model it runs, and its addresses now. */
    data class Reached(val url: String, val model: String, val urls: List<String>)

    /**
     * The computer said no, in OpenAI's error shape: 401 the token is unknown, revoked or expired; 403 a wrong or used
     * pairing code (`invalid_code`, `pairing_closed`); 503 `not_ready`, no answer model is loaded there. A stream that
     * fails part way carries the status 200.
     */
    class DesktopException(val status: Int, val code: String?, message: String) : IOException(message) {
        /** The pairing is gone: pair again. */
        val unpaired get() = status == 401
    }

    @Volatile private var streaming: HttpsURLConnection? = null
    @Volatile private var cancelled = false

    /** Trades the one-time [code] for a token of this phone's own, named [deviceName] in the desktop's settings. */
    fun pair(url: String, code: String, deviceName: String): Paired {
        val body = buildJsonObject { put("code", code); put("name", deviceName) }
        val o = request(url, "/v1/pair", null, body, CONNECT_MS, PAIR_READ_MS).jsonObject
        return Paired(
            token = o.str("token") ?: throw IOException("The computer sent no token."),
            tokenId = o.str("token_id") ?: "",
            name = o.str("name") ?: deviceName,
            expiresAt = (o["expires_at"] as? JsonPrimitive)?.longOrNull,
        )
    }

    /** The model the computer answers with (GET /v1/models), by its short name when it sends one, and its addresses now. */
    private fun models(url: String, token: String): Reached {
        val o = request(url, "/v1/models", token, null, PROBE_CONNECT_MS, PROBE_READ_MS).jsonObject
        val m = (o["data"] as? JsonArray)?.firstOrNull() as? JsonObject ?: throw DesktopException(503, "not_ready", "No answer model is loaded on the computer.")
        return Reached(url, m.str("boar_label")?.takeIf { it.isNotBlank() } ?: m.str("id") ?: "DeepDen", urlsOf(o))
    }

    /**
     * The first of [urls] that answers; null when none does. All are tried at once, so an old address or being away from
     * home costs one short timeout, not one each. A refusal (401 unpaired, 503 no model) is thrown: the computer is there
     * and said why. [stopped]: gives up as soon as it is true.
     */
    fun reach(urls: List<String>, token: String, stopped: () -> Boolean = { false }): Reached? {
        val answers = LinkedBlockingQueue<Result<Reached>>()
        for (u in urls) thread(isDaemon = true, name = "desktop-reach") { answers.put(runCatching { models(u, token) }) }
        val until = System.nanoTime() + REACH_MS * 1_000_000L
        var left = urls.size
        while (left > 0 && !stopped() && System.nanoTime() < until) {
            val r = answers.poll(50, TimeUnit.MILLISECONDS) ?: continue
            left--
            r.onSuccess { return it }.onFailure { if (it is DesktopException) throw it }
        }
        return null
    }

    /**
     * Asks [turns]' last user message, with the earlier turns as its history, and streams the answer through [onPiece].
     * The computer answers its own way, from its own library: no system prompt or style is sent. Throws when the answer
     * isn't whole: an error event, an event that can't be read, or a stream that ends without [DONE].
     */
    fun chat(url: String, token: String, turns: List<Turn>, onPiece: (String) -> Unit): Answer {
        val messages = JsonArray(turns.map { t -> buildJsonObject { put("role", t.role); put("content", t.text) } })
        val c = open(url, "/v1/chat/completions", token, CONNECT_MS, ANSWER_READ_MS)
        streaming = c
        try {
            if (cancelled) throw IOException("Stopped.")
            send(c, buildJsonObject { put("messages", messages); put("stream", true) })
            if (c.responseCode !in 200..299) throw failure(c)
            val text = StringBuilder()
            var sources: List<Source> = emptyList()
            var model: String? = null
            var where: String? = null
            var urls: List<String> = emptyList()
            var done = false
            c.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (cancelled) throw IOException("Stopped.")
                    // Not data: a blank line, or ": keepalive" every 10 s while the model thinks.
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") { done = true; break }
                    val e = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrElse { throw IOException("The computer sent an event BOAR can't read.") }
                    (e["error"] as? JsonObject)?.let { err -> throw DesktopException(200, err.str("code"), err.str("message") ?: "The computer couldn't answer.") }
                    val piece = (((e["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("delta") as? JsonObject)?.str("content")
                    if (!piece.isNullOrEmpty()) { text.append(piece); onPiece(piece) }
                    (e["boar_sources"] as? JsonArray)?.let { sources = sourcesOf(it) }
                    (e["boar_model"] as? JsonObject)?.let { m -> 
                        model = (m.str("label") ?: m.str("id"))?.takeIf { it.isNotBlank() }
                        where = m.str("where")?.trim()?.take(MAX_WHERE)?.takeIf { it.isNotEmpty() }
                    }
                    urlsOf(e).takeIf { it.isNotEmpty() }?.let { urls = it }
                }
            }
            if (!done) throw IOException("The computer's answer was cut off.")
            return Answer(text.toString(), sources, model, urls, where)
        } finally {
            streaming = null
            c.disconnect()
        }
    }

    /** The computer's packs this phone can search (format 2, built with the search model [embeddingSha]); others and odd file names are left out. */
    fun packs(url: String, token: String, embeddingSha: String): List<Pack> =
        (request(url, "/v1/packs", token, null, CONNECT_MS, PACKS_READ_MS).jsonObject["data"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.mapNotNull { o ->
            fun n(k: String) = (o[k] as? JsonPrimitive)?.longOrNull
            val file = o.str("file")?.takeIf(PACK_FILE::matches) ?: return@mapNotNull null
            Pack(file.removeSuffix(".sqlite"), file, o.str("name")?.trim()?.take(80)?.ifEmpty { null } ?: file, o.str("language")?.take(8), n("articles") ?: 0, n("size_bytes") ?: 0,
                o.str("sha256")?.lowercase()?.takeIf(SHA::matches), o.str("catalog_id")?.takeIf { o.str("origin") == "catalog" }, n("format_version")?.toInt() ?: 0, o.str("embedding_model_sha256"))
                .takeIf { o.str("id") == it.id && it.sizeBytes > 0 && it.formatVersion == 2 && it.embeddingSha.equals(embeddingSha, ignoreCase = true) }
        }

    /** The bytes of pack [id] from [from] on, if it's still the file [sha] (If-Range); a changed one comes whole, as a 200. */
    internal fun openPack(url: String, token: String, id: String, from: Long, sha: String): HttpsURLConnection {
        val c = open(url, "/v1/packs/$id/file", token, CONNECT_MS, ANSWER_READ_MS)
        c.setRequestProperty("Accept", "*/*")
        c.setRequestProperty("Accept-Encoding", "identity")
        if (from > 0) { c.setRequestProperty("Range", "bytes=$from-"); c.setRequestProperty("If-Range", "\"$sha\"") }
        if (c.responseCode != 200 && c.responseCode != 206) throw failure(c).also { c.disconnect() }
        return c
    }

    /** Stops the answer being streamed: its read fails, and [chat] throws. */
    fun cancel() { cancelled = true; streaming?.let { c -> runCatching { c.disconnect() } } }

    private fun request(url: String, path: String, token: String?, body: JsonObject?, connectMs: Int, readMs: Int): JsonElement {
        val c = open(url, path, token, connectMs, readMs)
        try {
            if (body != null) send(c, body)
            if (c.responseCode !in 200..299) throw failure(c)
            return Json.parseToJsonElement(c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        } finally {
            c.disconnect()
        }
    }

    private fun open(url: String, path: String, token: String?, connectMs: Int, readMs: Int): HttpsURLConnection {
        // The network rule at the call itself: only a local https address, whatever was stored.
        val base = PairLink.normalizeUrl(url)?.takeIf { it == url } ?: throw IOException("Not a local address: $url")
        val c = URL(base + path).openConnection(Proxy.NO_PROXY) as HttpsURLConnection
        c.sslSocketFactory = sockets
        c.hostnameVerifier = PinnedTls.anyHost
        c.instanceFollowRedirects = false
        c.useCaches = false
        c.connectTimeout = connectMs
        c.readTimeout = readMs
        c.setRequestProperty("Accept", "application/json, text/event-stream")
        token?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        return c
    }

    private fun send(c: HttpsURLConnection, body: JsonObject) {
        val bytes = body.toString().toByteArray(Charsets.UTF_8)
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        c.setFixedLengthStreamingMode(bytes.size)
        c.outputStream.use { it.write(bytes) }
    }

    private fun failure(c: HttpsURLConnection): DesktopException {
        val status = c.responseCode
        val err = runCatching { Json.parseToJsonElement(c.errorStream.bufferedReader(Charsets.UTF_8).use { it.readText() }).jsonObject["error"]?.jsonObject }.getOrNull()
        return DesktopException(status, err?.str("code"), err?.str("message") ?: "HTTP $status")
    }

    companion object {
        /** boar_model.where: the computer ran the model itself. */
        const val LOCAL = "local"
        private const val MAX_WHERE = 80
        /** Each address gets this long to connect when looking for the computer: a missing one must not hold the chat. */
        private const val PROBE_CONNECT_MS = 1_500
        private const val PROBE_READ_MS = 3_000
        /** The whole look, however many addresses. */
        private const val REACH_MS = 3_500
        private const val CONNECT_MS = 5_000
        private const val PACKS_READ_MS = 15_000
        /** A plain file name: no folder, nothing hidden, nothing a URL would need escaped. */
        private val PACK_FILE = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,120}\\.sqlite")
        private val SHA = Regex("[0-9a-f]{64}")
        private const val PAIR_READ_MS = 15_000
        /** Between two lines of an answer: the computer sends a keepalive every 10 s, so silence this long is a lost connection. */
        const val ANSWER_READ_MS = 60_000

        private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

        /**
         * boar_urls (the computer's own addresses: another Wi-Fi, a new DHCP lease): only what PairLink accepts, local
         * https addresses, at most as many as a pairing link carries. Whatever it sends, the pin is still checked.
         */
        fun urlsOf(o: JsonObject): List<String> = (o["boar_urls"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.let(PairLink::normalizeUrl) }.distinct().take(PairLink.MAX_URLS)

        fun sourcesOf(a: JsonArray): List<Source> = a.mapNotNull { (it as? JsonObject) }.map { s ->
            Source(s.str("title") ?: "", s.str("source") ?: "", s.str("collection"), (s["similarity"] as? JsonPrimitive)?.doubleOrNull, s.str("text") ?: "",
                s.str("url")?.takeIf { it.isNotBlank() }, s.str("license")?.takeIf { it.isNotBlank() })
        }
    }
}
