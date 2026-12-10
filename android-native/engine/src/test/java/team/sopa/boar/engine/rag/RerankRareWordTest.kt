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
 * Dec 10). A question word few passages hold, across every installed pack, now keeps the passages that have it first.
 */
class RerankRareWordTest {
    private fun chunk(id: String, title: String, body: String) = Chunk(chunkId = id, docId = id, title = title, body = body)

    private val glam = chunk("pack:c:1", "Glamsterdam (ethereum.org)", "What improvements will Glamsterdam include for L1 scaling?")
    private val glam2 = chunk("pack:c:2", "Glamsterdam (ethereum.org)", "Headliner: enshrined proposer-builder separation.")
    private val ams = chunk("pack:w:1", "Amsterdam", "Amsterdam is the capital of the Netherlands.")
    private val dam = chunk("pack:w:2", "Dam Square", "Dam Square lies in the historical centre of Amsterdam.")
    private val scores = mapOf(ams.chunkId to 0.88, dam.chunkId to 0.87, glam.chunkId to 0.82, glam2.chunkId to 0.76)

    @Test fun `passages with the question's rare word go first, each group by its cosine`() {
        val got = PassageRerank.order(listOf(glam, glam2, ams, dam), scores, listOf("glamsterdam"))
        assertEquals(listOf(glam, glam2, ams, dam).map { it.chunkId }, got.map { it.chunkId })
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
}
