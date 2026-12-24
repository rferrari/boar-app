package team.sopa.boar.engine.desktop

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

/**
 * The client against a real TLS server with a self-signed key, as DeepDen's phone port: the pin is the only
 * trust, pairing trades a code for a token, and an answer streams as server-sent events. The pins were computed with
 * openssl (`openssl x509 -pubkey | openssl pkey -pubin -outform DER | openssl dgst -sha256`), not by the code tested.
 */
class DesktopClientTest {
    private val desktopPin = "JJk3zY2FPqvhklN6wc_mdU5ZTDpl7Xofk5BkWptePLw"
    private val otherPin = "mkh4O1Yf7oYP0mu3UOPq1eu6uLe5VEC8cCc_P-SRwcA"
    private val token = "boar_test_token"
    private lateinit var server: SSLServerSocket
    private val port get() = server.localPort
    private lateinit var url: String
    private val seen = mutableListOf<String>()
    /** The server sends boar_label as well as the id. */
    @Volatile private var labelled = false
    /** What the server streams for a question holding one of these words, in place of the usual answer. */
    private val oddStreams = mapOf(
        "keepalive" to ": keepalive\n\ndata: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Slow \"}}]}\n\n: keepalive\n\n:\n\n" +
            "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"thought.\"}}]}\n\ndata: [DONE]\n\n",
        "cut off" to "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Half an ans\"}}]}\n\n",
        "garbled" to "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Some \"}}]}\n\ndata: {\"choi\n\ndata: [DONE]\n\n",
        "engine died" to "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Some \"}}]}\n\n" +
            "data: {\"error\":{\"message\":\"llama-server stopped\",\"type\":\"internal_error\",\"code\":\"internal_error\"}}\n\ndata: [DONE]\n\n",
        "no words" to "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}],\"boar_sources\":[]}\n\ndata: [DONE]\n\n",
        "named model" to "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Yes.\"}}]}\n\ndata: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]," +
            "\"boar_model\":{\"id\":\"nemotron-14b\",\"label\":\"Nemotron 14B\",\"role\":\"research\",\"where\":\"local\"}}\n\ndata: [DONE]\n\n",
        "lan server" to "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Yes.\"}}]}\n\ndata: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]," +
            "\"boar_model\":{\"id\":\"g\",\"label\":\"Gemma\",\"role\":\"answer\",\"where\":\"http://192.168.15.30:11434\"}}\n\ndata: [DONE]\n\n",
    )
    @Volatile private var noModel = false

    private fun res(name: String) = javaClass.getResourceAsStream("/desktop/$name")!!

    @Before fun start() {
        val ks = KeyStore.getInstance("PKCS12").apply { res("desktop.p12").use { load(it, "boar-test".toCharArray()) } }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, "boar-test".toCharArray()) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        server = ctx.serverSocketFactory.createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { s.use(::serve) } }
            }
        }
        url = "https://127.0.0.1:$port"
    }

    @After fun stop() = server.close()

    /** One HTTP/1.1 request per connection, enough for the client (it sends Content-Length, never chunks). */
    private fun serve(s: Socket) {
        val input = s.getInputStream()
        fun line(): String { val b = StringBuilder(); while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.append(c.toChar()) }; return b.toString() }
        val (method, path) = line().split(' ').let { it[0] to it[1] }
        val headers = generateSequence { line().takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val body = ByteArray(headers["content-length"]?.toInt() ?: 0).also { var n = 0; while (n < it.size) n += input.read(it, n, it.size - n) }.toString(Charsets.UTF_8)
        synchronized(seen) { seen += "$method $path host=${headers["host"]} $body" }
        val authed = headers["authorization"] == "Bearer $token"
        fun reply(status: Int, text: String, type: String = "application/json") {
            val b = text.toByteArray(Charsets.UTF_8)
            s.getOutputStream().apply {
                write("HTTP/1.1 $status X\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(b); flush()
            }
        }
        when {
            path == "/v1/pair" ->
                if (body.contains("\"code\":\"good-code-1234567890\"")) reply(200, """{"token":"$token","token_id":"t1","name":"POCO X6","expires_at":1793000000000}""")
                else reply(403, """{"error":{"message":"Wrong code.","type":"invalid_code","code":"invalid_code"}}""")
            !authed -> reply(401, """{"error":{"message":"Bad token.","type":"invalid_token","code":"invalid_token"}}""")
            path == "/v1/models" && noModel -> reply(200, """{"object":"list","data":[],"boar_urls":[]}""")
            path == "/v1/models" -> reply(200, if (labelled) """{"object":"list","data":[{"id":"qwen3-4b-instruct-2507-q4km","boar_label":"Qwen3 4B","object":"model","owned_by":"boar"}],""" +
                    """"boar_urls":["https://192.168.0.107:41425","https://8.8.8.8:41425","http://10.0.0.5:41425","https://192.168.0.107:41425"]}"""
                else """{"object":"list","data":[{"id":"Qwen3 14B","object":"model","owned_by":"boar"}]}""")
            path == "/v1/chat/completions" && oddStreams.keys.any { it in body } ->
                reply(200, oddStreams.entries.first { it.key in body }.value, "text/event-stream")
            path == "/v1/chat/completions" -> {
                val events = listOf(
                    """{"choices":[{"index":0,"delta":{"role":"assistant"},"finish_reason":null}]}""",
                    """{"choices":[{"index":0,"delta":{"content":"A black hole "},"finish_reason":null}]}""",
                    """{"choices":[{"index":0,"delta":{"content":"is dense [1]."},"finish_reason":null}]}""",
                    """{"choices":[{"index":0,"delta":{},"finish_reason":"stop"}],"boar_sources":[{"title":"Black hole","source":"Wikipedia","collection":"Built-in library","similarity":0.812,"text":"A black hole is…"}]""" +
                        ""","boar_urls":["https://10.0.0.9:41425"]}""",
                )
                reply(200, events.joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n", "text/event-stream")
            }
            else -> reply(404, """{"error":{"message":"No route.","type":"not_found","code":"not_found"}}""")
        }
    }

    @Test fun `the openssl pin is the code's pin`() {
        val cert = CertificateFactory.getInstance("X.509").generateCertificate(res("desktop.crt")) as X509Certificate
        assertEquals(desktopPin, Pins.of(cert.publicKey.encoded))
    }

    @Test fun `pairs with the right key, sending the code and the phone's name`() {
        val p = DesktopClient(desktopPin).pair(url, "good-code-1234567890", "POCO X6")
        assertEquals(token, p.token)
        assertEquals("t1", p.tokenId)
        assertEquals(1793000000000L, p.expiresAt)
        assertTrue(seen.single(), seen.single().contains("\"name\":\"POCO X6\""))
        // The Host the desktop allows on its phone port.
        assertTrue(seen.single(), seen.single().contains("host=127.0.0.1:"))
    }

    @Test fun `another computer's key is refused before anything is sent`() {
        try {
            DesktopClient(otherPin).pair(url, "good-code-1234567890", "POCO X6")
            fail("paired with the wrong key")
        } catch (e: SSLHandshakeException) {
            // The pin didn't match.
        }
        assertTrue(seen.isEmpty())
    }

    @Test fun `a wrong code is the desktop's 403 with its code`() {
        try {
            DesktopClient(desktopPin).pair(url, "bad-code-12345678901", "POCO X6")
            fail("paired with a wrong code")
        } catch (e: DesktopClient.DesktopException) {
            assertEquals(403, e.status)
            assertEquals("invalid_code", e.code)
        }
    }

    @Test fun `reach finds the address that answers among the missing ones`() {
        // A closed port on loopback: nothing listens there.
        val closed = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val r = DesktopClient(desktopPin).reach(listOf("https://127.0.0.1:$closed", url), token)!!
        assertEquals(url, r.url)
        assertEquals("Qwen3 14B", r.model)
        assertNull(DesktopClient(desktopPin).reach(listOf("https://127.0.0.1:$closed"), token))
    }

    @Test fun `the computer's short model name when it sends one`() {
        labelled = true
        assertEquals("Qwen3 4B", DesktopClient(desktopPin).reach(listOf(url), token)!!.model)
    }

    @Test fun `the computer's new addresses come with a look, only local https ones`() {
        labelled = true
        val r = DesktopClient(desktopPin).reach(listOf(url), token)!!
        assertEquals(listOf("https://192.168.0.107:41425"), r.urls)
    }

    @Test fun `and with an answer`() {
        val a = DesktopClient(desktopPin).chat(url, token, listOf(DesktopClient.Turn("user", "What is a black hole?"))) {}
        assertEquals(listOf("https://10.0.0.9:41425"), a.urls)
    }

    @Test fun `a revoked token is thrown, not skipped`() {
        try {
            DesktopClient(desktopPin).reach(listOf(url), "boar_revoked")
            fail("reached with a revoked token")
        } catch (e: DesktopClient.DesktopException) {
            assertTrue(e.unpaired)
        }
    }

    @Test fun `streams an answer with its sources`() {
        val pieces = mutableListOf<String>()
        val a = DesktopClient(desktopPin).chat(url, token, listOf(DesktopClient.Turn("user", "What is a black hole?")), onPiece = { pieces.add(it) })
        assertEquals(listOf("A black hole ", "is dense [1]."), pieces)
        assertEquals("A black hole is dense [1].", a.text)
        assertEquals("Black hole", a.sources.single().title)
        assertEquals(0.812, a.sources.single().similarity!!, 1e-9)
        assertTrue(seen.single().contains("\"stream\":true"))
        assertNull(a.model)
    }

    @Test fun `never a public address or plain http, whatever is stored`() {
        listOf("https://8.8.8.8:41425", "http://127.0.0.1:$port", "https://localhost:$port").forEach { u ->
            try {
                DesktopClient(desktopPin).chat(u, token, listOf(DesktopClient.Turn("user", "hi"))) {}
                fail("called $u")
            } catch (e: IOException) {
                assertTrue(e.message, e.message!!.startsWith("Not a local address"))
            }
        }
        assertTrue(seen.isEmpty())
    }

    private fun ask(q: String, pieces: MutableList<String> = mutableListOf()) =
        DesktopClient(desktopPin).chat(url, token, listOf(DesktopClient.Turn("user", q))) { pieces.add(it) }

    @Test fun `keepalive comment lines are skipped`() {
        val pieces = mutableListOf<String>()
        assertEquals("Slow thought.", ask("keepalive", pieces).text)
        assertEquals(listOf("Slow ", "thought."), pieces)
    }

    @Test fun `the wait between two events is longer than three keepalives and shorter than two minutes`() {
        assertTrue(DesktopClient.ANSWER_READ_MS in 30_000..120_000)
    }

    @Test fun `a stream that ends without DONE is a failure, not a short answer`() {
        try { ask("cut off"); fail("took half an answer") } catch (_: IOException) {}
    }

    @Test fun `an unreadable event is a failure, not a hole in the answer`() {
        try { ask("garbled"); fail("skipped a broken event") } catch (_: IOException) {}
    }

    @Test fun `an error in the stream carries its code`() {
        try { ask("engine died"); fail("no error") } catch (e: DesktopClient.DesktopException) { assertEquals("internal_error", e.code) }
    }

    @Test fun `the model that answered, when the computer names it`() = assertEquals("Nemotron 14B", ask("named model").model)

    @Test fun `where the model ran, when the computer says`() {
        assertEquals("local", ask("named model").where)
        assertEquals("http://192.168.15.30:11434", ask("lan server").where)
        assertNull(ask("What is a black hole?").where)
    }

    @Test fun `no answer model on the computer is not ready, not a nameless model`() {
        noModel = true
        try { DesktopClient(desktopPin).reach(listOf(url), token); fail("reached without a model") } catch (e: DesktopClient.DesktopException) { assertEquals("not_ready", e.code) }
    }

    // RemoteAsk: the paired computers in order, and when the phone answers instead.

    private fun computer(vararg urls: String, pin: String = desktopPin, tok: String = token) = RemoteAsk.Computer(pin, urls.toList(), tok)
    private fun run(q: String, vararg c: RemoteAsk.Computer, pieces: MutableList<String> = mutableListOf()) =
        RemoteAsk().ask(c.toList(), listOf(DesktopClient.Turn("user", q)), {}) { pieces.add(it) }

    @Test fun `the computer answers, with who and where`() {
        val r = run("What is a black hole?", computer(url)) as RemoteAsk.Outcome.Answered
        assertEquals("A black hole is dense [1].", r.answer.text)
        assertEquals("Qwen3 14B", r.model)
        assertEquals(url, r.url)
        assertEquals(desktopPin, r.pin)
        assertEquals("Nemotron 14B", (run("named model", computer(url)) as RemoteAsk.Outcome.Answered).model)
    }

    @Test fun `every failure hands the question to the phone`() {
        val closed = java.net.ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertEquals(RemoteAsk.Outcome.Phone(null), run("hi", computer("https://127.0.0.1:$closed")))
        assertEquals(RemoteAsk.Outcome.Phone(null), run("hi", computer(url, pin = otherPin)))
        assertEquals(RemoteAsk.Outcome.Phone(RemoteAsk.Why.UNPAIRED), run("hi", computer(url, tok = "boar_revoked")))
        for (q in listOf("cut off", "garbled", "engine died", "no words")) assertEquals(q, RemoteAsk.Outcome.Phone(RemoteAsk.Why.FAILED), run(q, computer(url)))
        noModel = true
        assertEquals(RemoteAsk.Outcome.Phone(RemoteAsk.Why.NOT_READY), run("hi", computer(url)))
        assertEquals(RemoteAsk.Outcome.Phone(null), run("hi"))
    }

    @Test fun `a second computer answers when the first doesn't know this phone`() {
        assertTrue(run("What is a black hole?", computer(url, tok = "boar_revoked"), computer(url)) is RemoteAsk.Outcome.Answered)
    }

    @Test fun `Stop keeps what came and doesn't go to the phone`() {
        val ask = RemoteAsk()
        val r = ask.ask(listOf(computer(url)), listOf(DesktopClient.Turn("user", "What is a black hole?")), {}) { ask.cancel() }
        assertEquals(RemoteAsk.Outcome.Stopped("Qwen3 14B"), r)
    }

    @Test fun `Stop with no computer left to ask is a stop, not a question for the phone`() {
        assertEquals(RemoteAsk.Outcome.Stopped(null), RemoteAsk().apply { cancel() }.ask(emptyList(), listOf(DesktopClient.Turn("user", "hi")), {}) {})
    }

    @Test fun `Stop before the computer is reached sends no question`() {
        val ask = RemoteAsk().apply { cancel() }
        assertEquals(RemoteAsk.Outcome.Stopped(null), ask.ask(listOf(computer(url)), listOf(DesktopClient.Turn("user", "hi")), {}) {})
        assertTrue(seen.none { "/v1/chat" in it })
    }
}
