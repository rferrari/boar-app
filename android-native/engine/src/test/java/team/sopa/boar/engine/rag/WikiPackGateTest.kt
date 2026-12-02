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
 * The named-article gate of a format-2 pack scales with the pack's size (meta.articles). A 49 K-article pack (the
 * Encyclopedia core) names the article a question asks about even when ordinary words carry most of the question's
 * weight ("Singapore" held 0.22 of a question on the real pack); a full-Wikipedia-size pack keeps the old 0.5 gate.
 */
class WikiPackGateTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-pack-gate").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }

        /** The mini fixture, saying it has [articles] articles. */
        fun packOf(articles: Long, name: String): WikiPack {
            val copy = File(tmp, "$name.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            db.execute("UPDATE meta SET value = ? WHERE key = 'articles'", listOf(articles.toString()))
            return WikiPack.open(db, jvmZstd)
        }

        // "French Revolution" holds about a third of this question's weight in the fixture.
        const val QUESTION = "Why did the French Revolution happen and what changed for ordinary people afterwards"
    }

    @Test fun `a core-size pack names the article the question asks about`() {
        val hits = packOf(49_156, "core").search(QUESTION)
        assertTrue("hits: ${hits.map { it.title + " " + it.via }}", hits.isNotEmpty())
        assertEquals("French Revolution", hits.first().title)
        assertEquals("title", hits.first().via)
    }

    @Test fun `a full-Wikipedia-size pack keeps the old gate`() {
        val hits = packOf(6_900_000, "full").search(QUESTION)
        assertTrue("hits: ${hits.map { it.title + " " + it.via }}", hits.none { it.via == "title" })
    }
}
