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
 * A Portuguese format-2 pack (topic packs): built by scripts/build-wiki-pack.mjs --lang pt from pt-mini.jsonl, its
 * keyword index has no English stemmer (meta.tokenizer) and its articles are pt.wikipedia's (source ptwiki). The app
 * must stem the question the same way and resolve titles and redirects among ptwiki articles.
 */
class WikiPackLanguageTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-pt-pack").toFile()
        private val pack: WikiPack by lazy {
            val copy = File(tmp, "pt-mini.sqlite")
            File("src/test/resources/golden/packs/pt-mini.sqlite").copyTo(copy, overwrite = true)
            WikiPack.open(JdbcSqlite(copy.path), jvmZstd)
        }
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
    }

    @Test fun `the fixture is a Portuguese pack without the English stemmer`() {
        assertEquals("pt", pack.meta["language"])
        assertEquals("unicode61 remove_diacritics 2", pack.meta["tokenizer"])
    }

    @Test fun `a question is stemmed with the pack's own tokenizer, not Porter`() {
        // Porter would cut "corações" to "coracoe" and "devastação" to "devastacao" stays; the index holds whole words.
        val stems = pack.stems("corações devastação").map { it.stem }
        assertEquals(listOf("coracoes", "devastacao"), stems)
    }

    @Test fun `titles and redirects resolve among pt wikipedia articles`() {
        val mata = pack.resolveTitle("Mata Atlântica", fuzzy = false)
        assertEquals(1L, mata)
        assertEquals(mata, pack.resolveTitle("Floresta Atlântica", fuzzy = false))
        assertEquals(PackSource.PTWIKI, pack.article(mata!!).source)
    }

    @Test fun `a question naming an article gets that article first`() {
        val hits = pack.search("O que causou a devastação da Mata Atlântica?")
        assertTrue("hits: ${hits.map { it.title }}", hits.isNotEmpty())
        assertEquals("Mata Atlântica", hits.first().title)
    }

    @Test fun `Portuguese keywords find the passage that holds them`() {
        val hits = pack.search("ciclos do café e da cana-de-açúcar")
        assertTrue("hits: ${hits.map { it.title + " / " + it.section }}", hits.any { it.title == "Mata Atlântica" && it.section == "Devastação" })
    }

    @Test fun `a pt wikipedia hit links to pt wikipedia and keeps its plain title`() {
        assertEquals("https://pt.wikipedia.org/wiki/Mata_Atl%C3%A2ntica", Packs.articleUrl("Mata Atlântica", PackSource.PTWIKI))
        val hit = pack.search("Fado Lisboa").first { it.title == "Fado" }
        val chunk = Packs.packHitToChunk("pt-mini", hit)
        assertEquals("Fado", chunk.title)
        assertTrue("${chunk.source}", chunk.source.orEmpty().startsWith("Wikipedia — https://pt.wikipedia.org/wiki/Fado"))
    }
}
