package team.sopa.boar.engine.models

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Pack updates (adam, Dec 7, "a+b"): (a) a new edition is a new file name, `<id>-2026.12.sqlite`; the old edition keeps
 * working until the new one is in, then goes. (b) a file whose catalog hash changed under the same name is outdated, not
 * resumed into: the update downloads beside it and replaces it only once verified.
 */
class PackUpdateTest {
    private val old = Random(1).nextBytes(400_000)
    private val new = Random(2).nextBytes(400_000)
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private lateinit var server: ServerSocket
    private lateinit var dir: File
    @Volatile private var served: ByteArray = old
    @Volatile private var refuse = false

    @Before fun start() {
        dir = Files.createTempDirectory("boar-packs").toFile()
        server = ServerSocket(0)
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val sock = runCatching { server.accept() }.getOrNull() ?: break
                sock.use { c ->
                    val reader = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    reader.readLine()
                    while (true) { val l = reader.readLine() ?: break; if (l.isEmpty()) break }
                    val out = c.getOutputStream()
                    if (refuse) { out.write("HTTP/1.1 429 Slow\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); out.flush(); return@use }
                    out.write("HTTP/1.1 200 OK\r\nContent-Length: ${served.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(served); out.flush()
                }
            }
        }
    }

    @After fun stop() { server.close(); dir.deleteRecursively() }

    private fun pack(filename: String, bytes: ByteArray) = CatalogAsset(
        id = "wiki-arts-en-topic-r2", kind = AssetKind.CORPUS, label = "Arts", filename = filename, sizeBytes = bytes.size.toLong(),
        sha256 = sha(bytes), sourceUrl = "http://127.0.0.1:${server.localPort}/p.sqlite", license = "CC", description = "", required = false,
        format = "sqlite-pack", language = "en",
    )

    private fun store(a: CatalogAsset) = AssetStore(dir, Catalog(50_000_000_000, 12L shl 30, listOf(a), emptyList()))

    @Test fun `a pack whose catalog hash changed under the same name is outdated and still usable`() = runBlocking {
        val v1 = pack("corpus/wiki-arts-en-topic-r2.sqlite", old)
        store(v1).download(v1)
        val v2 = pack("corpus/wiki-arts-en-topic-r2.sqlite", new)
        val st = store(v2).status(v2)
        assertTrue(st.present)
        assertTrue(st.outdated)
    }

    @Test fun `the update downloads beside the old file and replaces it only once verified`() = runBlocking {
        val v1 = pack("corpus/wiki-arts-en-topic-r2.sqlite", old)
        store(v1).download(v1)
        val v2 = pack("corpus/wiki-arts-en-topic-r2.sqlite", new)
        val s = store(v2)
        served = new
        refuse = true
        try { s.download(v2); fail("refused") } catch (_: Exception) {}
        assertArrayEquals(old, s.fileOf(v2).readBytes())
        refuse = false
        s.download(v2)
        assertArrayEquals(new, s.fileOf(v2).readBytes())
        assertFalse(s.status(v2).outdated)
        assertEquals(true, s.status(v2).checksumOk)
        assertFalse(File(dir, "corpus").listFiles()!!.any { it.name.endsWith(".update") })
    }

    @Test fun `an older edition is used and shown as outdated until the new edition is in, then it goes`() = runBlocking {
        val v1 = pack("corpus/wiki-arts-en-topic-r2.sqlite", old)
        store(v1).download(v1)
        val v2 = pack("corpus/wiki-arts-en-topic-r2-2026.12.sqlite", new)
        val s = store(v2)
        val st = s.status(v2)
        assertTrue(st.present)
        assertTrue(st.outdated)
        assertEquals(File(dir, "corpus/wiki-arts-en-topic-r2.sqlite"), s.usableFile(v2))
        served = new
        s.download(v2)
        assertEquals(File(dir, "corpus/wiki-arts-en-topic-r2-2026.12.sqlite"), s.usableFile(v2))
        assertFalse(File(dir, "corpus/wiki-arts-en-topic-r2.sqlite").exists())
        assertFalse(s.status(v2).outdated)
        assertFalse(File(dir, "integrity.json").readText().contains("\"corpus/wiki-arts-en-topic-r2.sqlite\""))
    }

    @Test fun `a new edition stopped half way leaves the older one in use, and cancelling keeps it`() = runBlocking {
        val v1 = pack("corpus/wiki-arts-en-topic-r2.sqlite", old)
        store(v1).download(v1)
        val v2 = pack("corpus/wiki-arts-en-topic-r2-2026.12.sqlite", new)
        val s = store(v2)
        File(dir, "corpus/wiki-arts-en-topic-r2-2026.12.sqlite").writeBytes(new.copyOf(1000))
        assertEquals(File(dir, "corpus/wiki-arts-en-topic-r2.sqlite"), s.usableFile(v2))
        val st = s.status(v2)
        assertTrue(st.present && st.outdated)
        assertEquals(1000L, st.partialBytes)
        s.discardPartial(v2)
        assertFalse(File(dir, "corpus/wiki-arts-en-topic-r2-2026.12.sqlite").exists())
        assertArrayEquals(old, File(dir, "corpus/wiki-arts-en-topic-r2.sqlite").readBytes())
    }

    @Test fun `cancelling a same-name update keeps the old file`() = runBlocking {
        val v1 = pack("corpus/wiki-arts-en-topic-r2.sqlite", old)
        store(v1).download(v1)
        val v2 = pack("corpus/wiki-arts-en-topic-r2.sqlite", new)
        val s = store(v2)
        File(dir, "corpus/wiki-arts-en-topic-r2.sqlite.update").writeBytes(new.copyOf(1000))
        s.discardPartial(v2)
        assertFalse(File(dir, "corpus/wiki-arts-en-topic-r2.sqlite.update").exists())
        assertArrayEquals(old, s.fileOf(v2).readBytes())
        assertTrue(s.status(v2).outdated)
    }

    @Test fun `a same-name update of another size keeps the old file in use, and cancelling keeps it`() = runBlocking {
        val small = old.copyOf(100_000)
        val v1 = pack("corpus/wiki-arts-en-topic-r2.sqlite", small)
        served = small
        store(v1).download(v1)
        val v2 = pack("corpus/wiki-arts-en-topic-r2.sqlite", new)
        val s = store(v2)
        assertEquals(s.fileOf(v2), s.usableFile(v2))
        assertTrue(s.status(v2).outdated)
        File(dir, "corpus/wiki-arts-en-topic-r2.sqlite.update").writeBytes(new.copyOf(1000))
        s.discardPartial(v2)
        assertArrayEquals(small, s.fileOf(v2).readBytes())
    }

    @Test fun `a file changed since it was verified isn't trusted as an older edition`() = runBlocking {
        val v1 = pack("corpus/wiki-arts-en-topic-r2.sqlite", old)
        store(v1).download(v1)
        val f = File(dir, "corpus/wiki-arts-en-topic-r2.sqlite")
        f.setLastModified(f.lastModified() - 60_000)
        val v2 = pack("corpus/wiki-arts-en-topic-r2-2026.12.sqlite", new)
        assertFalse(store(v2).status(v2).present)
        val same = pack("corpus/wiki-arts-en-topic-r2.sqlite", new)
        assertFalse(store(same).status(same).outdated)
    }

    @Test fun `the newest edition comes first, a name without one is the oldest`() {
        val d = File(dir, "corpus").apply { mkdirs() }
        for (n in listOf("wiki-arts-en-topic-r2.sqlite", "wiki-arts-en-topic-r2-2026.11.sqlite", "wiki-arts-en-topic-r2-2027.01.sqlite")) File(d, n).writeText("x")
        val a = pack("corpus/wiki-arts-en-topic-r2-2027.02.sqlite", new)
        assertEquals(listOf("wiki-arts-en-topic-r2-2027.01.sqlite", "wiki-arts-en-topic-r2-2026.11.sqlite", "wiki-arts-en-topic-r2.sqlite"),
            PackEdition.others(a, File(dir, a.filename)).map { it.name })
    }

    @Test fun `an edition belongs to its own pack only`() {
        assertTrue(PackEdition.sameEdition("wiki-arts-en-topic-r2", "wiki-arts-en-topic-r2.sqlite"))
        assertTrue(PackEdition.sameEdition("wiki-arts-en-topic-r2", "wiki-arts-en-topic-r2-2026.12.sqlite"))
        assertFalse(PackEdition.sameEdition("wiki-arts-en-topic-r2", "wiki-arts-pt-topic-r2.sqlite"))
        assertFalse(PackEdition.sameEdition("wiki-core-pt-6000c-r2", "wiki-core-pt-6000c-r2-extra.sqlite"))
        assertNull(PackEdition.editionOf("wiki-arts-en-topic-r2.sqlite"))
        assertEquals("2026.12", PackEdition.editionOf("wiki-arts-en-topic-r2-2026.12.sqlite"))
    }

    @Test fun `every catalog pack carries its edition in the file and upload names`() {
        val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())
        for (p in catalog.corpusCatalog.filter { it.format == "sqlite-pack" }) {
            val name = p.filename.substringAfterLast('/')
            assertTrue(p.filename, PackEdition.sameEdition(p.id, name) && PackEdition.editionOf(name) != null)
            assertTrue(p.sourceUrl, p.sourceUrl.endsWith("/$name"))
            p.fallbackUrl?.let { assertTrue(it, it.endsWith("/$name")) }
        }
    }
}
