package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * The V24 rerank orders the pool by each passage's vector alone. A rare name the search model reads as a common one
 * lost its own passages: "What is Glamsterdam…" (Ethereum's next upgrade) found the crypto pack's Glamsterdam page by
 * keyword, then the rerank put Amsterdam, Dam Square and Amstelveen first (cosines 0.88 and 0.87 against 0.82; adam,
 * Dec 10). A question word few passages hold, across every installed pack, now moves its best two passages first.
 */
class RerankRareWordTest {
    private fun chunk(id: String, title: String, body: String) = Chunk(chunkId = id, docId = id, title = title, body = body)

    private val glam = chunk("pack:c:1", "Glamsterdam (ethereum.org)", "What improvements will Glamsterdam include for L1 scaling?")
    private val glam2 = chunk("pack:c:2", "Glamsterdam (ethereum.org)", "Headliner: enshrined proposer-builder separation.")
    private val ams = chunk("pack:w:1", "Amsterdam", "Amsterdam is the capital of the Netherlands.")
    private val dam = chunk("pack:w:2", "Dam Square", "Dam Square lies in the historical centre of Amsterdam.")
    private val scores = mapOf(ams.chunkId to 0.88, dam.chunkId to 0.87, glam.chunkId to 0.82, glam2.chunkId to 0.76)

    @Test fun `the rare word's best passages go first, each group by its cosine`() {
        val got = PassageRerank.order(listOf(glam, glam2, ams, dam), scores, listOf("glamsterdam"))
        assertEquals(listOf(glam, glam2, ams, dam).map { it.chunkId }, got.map { it.chunkId })
    }

    @Test fun `a rare word moves up only its best two passages, so the question's other subject keeps its place`() {
        // "If you stood the Burj Khalifa on the deepest point of Lake Baikal…": every passage that says "Burj" went first
        // and Lake Baikal fell out of the top 4 (judged run, Dec 10).
        val burj1 = chunk("pack:b:1", "Burj Khalifa", "The Burj Khalifa is 828 m tall.")
        val burj2 = chunk("pack:b:2", "Burj Khalifa", "Construction of the Burj Khalifa began in 2004.")
        val top = chunk("pack:t:1", "At the Top (Burj Khalifa)", "At the Top is the Burj's observation deck.")
        val fountain = chunk("pack:f:1", "Dubai Fountain", "The fountain lies at the foot of the Burj Khalifa.")
        val baikal1 = chunk("pack:l:1", "Lake Baikal", "Lake Baikal is 1,642 m deep at its deepest point.")
        val baikal2 = chunk("pack:l:2", "Lake Baikal", "Baikal is the deepest lake in the world.")
        val s = mapOf(baikal1.chunkId to 0.86, burj1.chunkId to 0.85, baikal2.chunkId to 0.84, burj2.chunkId to 0.83,
            top.chunkId to 0.80, fountain.chunkId to 0.79)
        val got = PassageRerank.order(listOf(burj1, burj2, top, fountain, baikal1, baikal2), s, listOf("burj"))
        assertEquals(listOf(burj1, burj2, baikal1, baikal2, top, fountain).map { it.chunkId }, got.map { it.chunkId })
        // Two rare words of the same name pick the same two passages, not four about it.
        val both = PassageRerank.order(listOf(burj1, burj2, top, fountain, baikal1, baikal2), s, listOf("burj", "khalifa"))
        assertEquals(listOf(burj1, burj2, baikal1, baikal2).map { it.chunkId }, both.take(4).map { it.chunkId })
    }

    @Test fun `each rare word moves up its own best passages`() {
        val e1 = chunk("pack:e:1", "EIP-7251", "EIP-7251 raises the max effective balance.")
        val g3 = chunk("pack:c:3", "Glamsterdam (ethereum.org)", "Glamsterdam ships in 2026.")
        val got = PassageRerank.order(listOf(glam, glam2, g3, ams, dam, e1),
            scores + mapOf(g3.chunkId to 0.70, e1.chunkId to 0.60), listOf("glamsterdam", "7251"))
        assertEquals(listOf(glam, glam2, e1, ams, dam, g3).map { it.chunkId }, got.map { it.chunkId })
    }

    @Test fun `without a rare word the order is the cosine's, as before`() {
        val got = PassageRerank.order(listOf(glam, glam2, ams, dam), scores, emptyList())
        assertEquals(listOf(ams, dam, glam, glam2).map { it.chunkId }, got.map { it.chunkId })
    }

    @Test fun `a rare word matches the whole word, its plural and any case, not inside another word`() {
        val plural = chunk("pack:x:1", "Notes", "Two GLAMSTERDAMS were planned.")
        val inside = chunk("pack:x:2", "Notes", "Preglamsterdamish talk.")
        assertTrue(PassageRerank.hasWord(plural, "glamsterdam"))
        assertTrue(!PassageRerank.hasWord(inside, "glamsterdam"))
        assertTrue(PassageRerank.hasWord(chunk("pack:x:3", "Glamsterdam", ""), "glamsterdam"))
    }

    @Test fun `rare means in at least one passage and in no more than the cap, which a small library lowers`() {
        // 5.7 M indexed passages (the 1M Encyclopedia and the crypto pack): the cap is 500.
        val big = 5_700_000L
        assertEquals(listOf("glamsterdam"), PassageRerank.rareWords(listOf("glamsterdam", "headline", "features", "zzqx"),
            mapOf("glamsterdam" to 110L, "headline" to 9_000L, "features" to 300_000L, "zzqx" to 0L), big))
        // 20,000 passages (a small pack): the cap is 20, so 110 passages isn't rare there.
        assertEquals(emptyList<String>(), PassageRerank.rareWords(listOf("glamsterdam"), mapOf("glamsterdam" to 110L), 20_000L))
    }

    @Test fun `a pack counts the passages that hold a word`() {
        val tmp = Files.createTempDirectory("boar-rare").toFile()
        try {
            val copy = File(tmp, "mini.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy)
            val pack = WikiPack.open(JdbcSqlite(copy.path), jvmZstd)
            assertTrue(pack.passageCount("quantum") > 0)
            assertEquals(0L, pack.passageCount("glamsterdam"))
            assertTrue(pack.indexedPassages > 0)
        } finally { tmp.deleteRecursively() }
    }
    @Test fun `an accented name gives the same whole words, its accents composed or not`() {
        val composed = java.text.Normalizer.normalize("Quem foi João Gonçalves Zarco?", java.text.Normalizer.Form.NFC)
        val decomposed = java.text.Normalizer.normalize(composed, java.text.Normalizer.Form.NFD)
        assertEquals(PassageRerank.queryWords(composed), PassageRerank.queryWords(decomposed))
        assertTrue(PassageRerank.queryWords(decomposed).containsAll(listOf("joao", "goncalves", "zarco")))
    }

    @Test fun `a plural question word matches its singular in a passage, still as a whole word`() {
        val one = chunk("pack:x:4", "Nile crocodile", "The Nile crocodile is a large reptile.")
        assertTrue(PassageRerank.hasWord(one, "crocodiles"))
        assertTrue(PassageRerank.hasWord(chunk("pack:x:5", "Notes", "Two crocodiles."), "crocodiles"))
        assertTrue(!PassageRerank.hasWord(chunk("pack:x:6", "Notes", "Crocodilesque talk."), "crocodiles"))
    }
}
