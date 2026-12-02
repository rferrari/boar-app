package team.sopa.boar.engine.rag

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * Both language cores installed (t9 0610, "find the gap"): a Portuguese question got English articles above the
 * Portuguese ones, since the PT-to-EN lexicon names English articles and the merge weighed every pack the same. A
 * question's own language's packs (meta.language) now rank first; another language's packs fill the places left.
 */
class PackLanguageOrderTest {
    companion object {
        private val dir = File("src/test/resources/golden/packs")
        private val tmp = Files.createTempDirectory("boar-pack-lang").toFile()
        private fun copy(name: String, as_: String = name) = File(tmp, as_).also { File(dir, name).copyTo(it, overwrite = true) }.path
        private fun wiki(path: String) = WikiPack.open(JdbcSqlite(path), jvmZstd)
        private val kb by lazy { KnowledgeBase(JdbcSqlite(copy("kb.sqlite"))) }
        private val pt by lazy { OpenPack.Format2("local-pt-mini", wiki(copy("pt-mini.sqlite"))) }
        /** The English fixture pack labelled English, as the English core is. */
        private val en by lazy {
            val path = copy("mini.sqlite", "mini-en.sqlite")
            JdbcSqlite(path).execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('language', 'en')")
            OpenPack.Format2("local-mini-en", wiki(path))
        }
        /** The same pack without meta.language, as older packs are. */
        private val unlabelled by lazy { OpenPack.Format2("local-mini", wiki(copy("mini.sqlite"))) }
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }

        private fun search(q: String, vararg packs: OpenPack, topK: Int = 6) =
            Retriever(kb, { packs.toList() }, GoldenEmbedding::hashVec, { RagTextGoldenTest.lexicon }).retrieve(q, topK)
        private fun packOf(c: Chunk) = c.chunkId.removePrefix("pack:").substringBefore(':').takeIf { c.chunkId.startsWith("pack:") }
    }

    private val ptQuestion = "Fale sobre a Revolução Francesa e o fado em Lisboa"

    @Test fun `a Portuguese question gets the Portuguese pack's articles before the English pack's`() {
        val r = search(ptQuestion, en, pt)
        // The knowledge base (the built-in corpus) keeps its place; among the packs, the Portuguese one leads.
        assertEquals("${r.map { packOf(it) + " " + it.title }}", "Fado", r.first { packOf(it) != null }.title)
        val lastPt = r.indexOfLast { packOf(it) == pt.id }
        val firstEn = r.indexOfFirst { packOf(it) == en.id }
        assertTrue("${r.map { packOf(it) + " " + it.title }}", lastPt >= 0 && (firstEn < 0 || lastPt < firstEn))
    }

    @Test fun `the English pack still fills the places the Portuguese one leaves`() {
        val r = search(ptQuestion, en, pt)
        assertTrue("${r.map { packOf(it) + " " + it.title }}", r.any { packOf(it) == en.id && it.title == "French Revolution" })
    }

    @Test fun `an English question gets the English pack's articles before the Portuguese pack's`() {
        for (q in listOf("Tell me about the French Revolution and fado in Lisbon", "What is the Pantanal, and what was the French Revolution?")) {
            val r = search(q, en, pt)
            val lastEn = r.indexOfLast { packOf(it) == en.id }
            val firstPt = r.indexOfFirst { packOf(it) == pt.id }
            assertTrue("$q ${r.map { packOf(it) + " " + it.title }}", lastEn >= 0 && (firstPt < 0 || lastEn < firstPt))
        }
    }

    @Test fun `the question's own language ranks as with its pack alone, the other language only adds after it`() {
        for (q in listOf(ptQuestion, "O que é o Pantanal?", "O Pantanal e a Mata Atlântica na Revolução Industrial", "Fado, Lisboa e a Revolução Francesa", "Tell me about the French Revolution and fado in Lisbon")) {
            val other = if (PackLanguageOrder.questionLanguage(q) == "pt") en.id else pt.id
            val alone = search(q, if (other == en.id) pt else en).map { it.chunkId.replace("local-mini-en", "x").replace("local-pt-mini", "x") }
            val both = search(q, en, pt).filter { packOf(it) != other }.map { it.chunkId.replace("local-mini-en", "x").replace("local-pt-mini", "x") }
            assertEquals(q, alone.take(both.size), both)
        }
    }

    @Test fun `a pack without a language keeps today's order`() {
        // The English names the lexicon finds lead, as before (wiki-vital5 and converted packs have no meta.language).
        val r = search(ptQuestion, unlabelled, pt)
        val firstPack = r.first { packOf(it) != null }
        assertEquals("${r.map { packOf(it) + " " + it.title }}", "French Revolution", firstPack.title)
        assertEquals(unlabelled.id, packOf(firstPack))
    }

    @Test fun `a Portuguese question with only the English pack keeps today's order`() {
        assertEquals(search(ptQuestion, unlabelled).map { it.title }, search(ptQuestion, en).map { it.title })
    }
}
