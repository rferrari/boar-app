package team.sopa.boar.engine.desktop

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import team.sopa.boar.engine.models.AssetKind
import team.sopa.boar.engine.models.AssetStore.DownloadException
import team.sopa.boar.engine.models.CatalogAsset
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import kotlin.concurrent.thread

/** Copying a knowledge pack from a paired computer (GET /v1/packs), against a local server that speaks Range and If-Range. */
class PackCopyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val pin = "JJk3zY2FPqvhklN6wc_mdU5ZTDpl7Xofk5BkWptePLw"
    private val granite = "bf3cc111"
    private lateinit var server: SSLServerSocket
    private lateinit var url: String
    private val ranges = mutableListOf<String?>()

    /** What the computer has now, and how many bytes of an answer it sends before the connection drops. */
    @Volatile private var bytes = ByteArray(300_000) { (it * 31 % 251).toByte() }
    @Volatile private var dropAfter = Int.MAX_VALUE
    @Volatile private var list = ""

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    @Before fun start() {
        val ks = KeyStore.getInstance("PKCS12").apply { PackCopyTest::class.java.getResourceAsStream("/desktop/desktop.p12")!!.use { load(it, "boar-test".toCharArray()) } }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, "boar-test".toCharArray()) }
        val ctx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        server = ctx.serverSocketFactory.createServerSocket(0, 8, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        thread(isDaemon = true) { while (!server.isClosed) { val s = runCatching { server.accept() }.getOrNull() ?: break; thread(isDaemon = true) { runCatching { s.use(::serve) } } } }
        url = "https://127.0.0.1:${server.localPort}"
    }

    @After fun stop() = server.close()

    private fun serve(s: Socket) {
        val lines = generateSequence { s.getInputStream().let { i -> buildString { while (true) { val c = i.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) } } }.takeIf { it.isNotEmpty() } }.toList()
        val head = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
        val out = s.getOutputStream()
        fun reply(status: String, extra: String, b: ByteArray, upTo: Int = b.size) {
            out.write("HTTP/1.1 $status\r\nContent-Length: ${b.size}\r\n${extra}Connection: close\r\n\r\n".toByteArray()); out.write(b, 0, minOf(upTo, b.size)); out.flush()
        }
        val now = bytes
        when (lines[0].split(' ')[1]) {
            "/v1/packs" -> reply("200 OK", "", list.toByteArray())
            "/v1/packs/farm/file" -> {
                synchronized(ranges) { ranges += head["range"] }
                val from = head["range"]?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
                if (from == null || head["if-range"] != "\"${sha(now)}\"") reply("200 OK", "", now, dropAfter)
                else reply("206 Partial Content", "Content-Range: bytes $from-${now.size - 1}/${now.size}\r\n", now.copyOfRange(from, now.size), dropAfter)
            }
            else -> reply("404 Not Found", "", """{"error":{"message":"No route.","code":"not_found"}}""".toByteArray())
        }
    }

    private fun pack(sha: String? = sha(bytes), size: Long = bytes.size.toLong(), file: String = "farm.sqlite", catalogId: String? = null) =
        DesktopClient.Pack(file.removeSuffix(".sqlite"), file, "Farm", "en", 12, size, sha, catalogId, 2, granite)
    private fun asset(id: String, sha: String, file: String) = CatalogAsset(id, AssetKind.CORPUS, id, filename = "corpus/$file", sizeBytes = 9, sha256 = sha,
        sourceUrl = "", license = "", description = "", required = false, format = "sqlite-pack")
    private val dest get() = File(tmp.root, "farm.sqlite")
    private fun copy(p: DesktopClient.Pack = pack(), stopped: () -> Boolean = { false }) =
        PackCopy.copy(DesktopClient(pin), url, "t", p, PackCopy.asset(p), dest, stopped) {}
    private fun parts() = tmp.root.listFiles().orEmpty().filter { it.name.endsWith(".part") }

    @Test fun `the list keeps only packs this phone can search, and no odd file names`() {
        fun e(file: String, id: String = file.removeSuffix(".sqlite"), fmt: Int = 2, emb: String = granite, sha: String = "\"${"a".repeat(64)}\"") =
            """{"id":"$id","file":"$file","name":"N","language":"pt","articles":5,"size_bytes":10,"sha256":$sha,"origin":"built","format_version":$fmt,"embedding_model_sha256":"$emb"}"""
        list = """{"data":[${listOf(e("good.sqlite"), e("hashing.sqlite", sha = "null"), e("../evil.sqlite"), e("a/b.sqlite"), e("x.sqlite", id = "y"),
            e("notes.txt"), e(".sqlite"), e("old.sqlite", fmt = 1), e("bge.sqlite", emb = "other"), e("badsha.sqlite", sha = "\"zz\"")).joinToString(",")}]}"""
        val l = DesktopClient(pin).packs(url, "t", granite)
        assertEquals(listOf("good", "hashing", "badsha"), l.map { it.id })
        assertEquals("a".repeat(64), l[0].sha256)
        assertNull(l[1].sha256)
        assertNull(l[2].sha256)
    }

    @Test fun `copies the whole pack and leaves no part behind`() {
        copy()
        assertArrayEquals(bytes, dest.readBytes())
        assertEquals(emptyList<File>(), parts())
    }

    @Test fun `a dropped connection keeps what came, and the next copy goes on from there`() {
        dropAfter = 120_000
        try { copy(); fail("a cut copy ended as whole") } catch (_: IOException) {}
        assertFalse(dest.exists())
        val have = parts().single().length()
        assertTrue(have in 1..120_000)
        dropAfter = Int.MAX_VALUE
        copy()
        assertEquals("bytes=$have-", ranges.last())
        assertArrayEquals(bytes, dest.readBytes())
    }

    @Test fun `a pack rebuilt on the computer never resumes into the old bytes`() {
        dropAfter = 100_000
        val old = pack()
        try { copy(old); fail() } catch (_: IOException) {}
        dropAfter = Int.MAX_VALUE
        bytes = ByteArray(300_000) { (it * 7 % 253).toByte() }
        // Listed before the change: the computer sends the whole new file, which isn't the one listed.
        try { copy(old); fail("another file taken for the listed one") } catch (_: DownloadException.Checksum) {}
        assertFalse(dest.exists())
        copy()
        assertArrayEquals(bytes, dest.readBytes())
        assertEquals(emptyList<File>(), parts())
    }

    @Test fun `bytes that don't match the hash never become the pack`() {
        dest.writeText("the pack in use")
        try { copy(pack(sha = "b".repeat(64))); fail() } catch (_: DownloadException.Checksum) {}
        assertEquals("the pack in use", dest.readText())
        assertEquals(emptyList<File>(), parts())
    }

    @Test fun `a file of another size is refused`() {
        try { copy(pack(size = 299_999)); fail() } catch (_: DownloadException.SizeChanged) {}
        assertFalse(dest.exists())
    }

    @Test fun `Stop ends the copy`() {
        try { copy(stopped = { true }); fail() } catch (_: IOException) {}
        assertFalse(dest.exists())
    }

    @Test fun `a pack without its hash is not copied`() {
        try { copy(pack(sha = null)); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(emptyList<String?>(), ranges)
    }

    @Test fun `where a pack goes on the phone`() {
        val s = "c".repeat(64)
        val catalog = listOf(asset("wiki-x", s, "wiki-x-2026.12.sqlite"))
        fun to(file: String, id: String?, sha: String? = s) = PackCopy.target(pack(sha = sha, file = file, catalogId = id), catalog)
        assertEquals("wiki-x", to("wiki-x-2026.12.sqlite", "wiki-x")!!.id)
        // The catalog's name with other bytes, whatever the computer calls it: BOAR would never open it.
        assertNull(to("wiki-x-2026.12.sqlite", "wiki-x", "d".repeat(64)))
        assertNull(to("wiki-x-2026.11.sqlite", "wiki-x"))
        assertNull(to("wiki-x.sqlite", null))
        assertEquals("corpus/farm.sqlite", to("farm.sqlite", null)!!.filename)
        // A catalog pack this BOAR doesn't know is a pack of the user's.
        assertEquals("corpus/wiki-new-2027.01.sqlite", to("wiki-new-2027.01.sqlite", "wiki-new")!!.filename)
    }
}
