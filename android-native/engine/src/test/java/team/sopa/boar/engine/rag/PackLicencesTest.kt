package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/** The "Licence and sources" view's data and the attribution on source lines (licence audit, Dec 5; adam approved). */
class PackLicencesTest {
    private val lawSources = """{"lawtext":{"documents":877,"licenses":{"Texto oficial: excluído da proteção":555}}}"""
    private val topicMeta = mapOf(
        "format" to "boar-knowledge-pack", "formatVersion" to "2", "language" to "pt", "name" to "Artes, literatura e música (português)",
        "license" to "CC BY-SA 4.0 (Wikipedia); Domínio público (Wikisource)",
        "notice" to "Artes. A BOAR topic pack, built 2026-12-02.\n\nWikipédia: texto de artigos. Changes: converted to plain text, cut by length.",
        "sources" to """{"wikisource":{"documents":564,"licenses":{"Domínio público (Wikisource)":564}},"ptwiki":{"dataset":"HuggingFaceFW/finewiki (ptwiki)","shards":["a.parquet"],"articles":6407},"selection":{"file":"arts-pt.tsv","sha256":"x"},"redirects":"r.sql.gz","pageviews":"p.tsv","days":2}""",
        "builtAt" to "2026-12-02T09:45:18.745Z",
    )

    @Test fun `a topic pack's name, licence, notice, sources and built day come from its meta`() {
        val l = PackLicences.of("wiki-arts-pt-topic-r2", topicMeta)
        assertEquals("Artes, literatura e música (português)", l.name)
        assertEquals("CC BY-SA 4.0 (Wikipedia); Domínio público (Wikisource)", l.license)
        assertTrue(l.notice!!.startsWith("Artes. A BOAR topic pack"))
        assertEquals("2026-12-02", l.builtAt)
        // Build inputs (selection, redirects, pageviews, days) are not sources.
        assertEquals(listOf("wikisource", "ptwiki"), l.sources.map { it.key })
        assertEquals(listOf("Wikisource", "Portuguese Wikipedia"), l.sources.map { it.name })
        assertEquals("Wikipédia em português", PackLicences.of("x", topicMeta, pt = true).sources[1].name)
        assertEquals(564, l.sources[0].documents)
        assertEquals(listOf("Domínio público (Wikisource)"), l.sources[0].licenses)
        assertEquals(6407, l.sources[1].documents)
        assertEquals(setOf(PackCredit.WIKIPEDIA_PT), l.credits)
        assertFalse(l.legal)
    }

    @Test fun `a core pack without a notice still shows its licence, and no notice`() {
        val l = PackLicences.of("wiki-vital5-en-5500c-r2", mapOf("name" to "Encyclopedia core (English)", "license" to "CC BY-SA 4.0 (Wikipedia)",
            "sources" to """{"enwiki":{"dataset":"HuggingFaceFW/finewiki (enwiki)","articles":49156}}"""))
        assertNull(l.notice)
        assertEquals(setOf(PackCredit.WIKIPEDIA_EN), l.credits)
        assertNull(l.builtAt)
        // No name: the pack's id.
        assertEquals("local-x", PackLicences.of("local-x", emptyMap()).name)
    }

    @Test fun `the law pack is legal, by its law-text source or by a disclaimer key`() {
        assertTrue(PackLicences.of("law-lusophone-pt-topic-r2", mapOf("sources" to lawSources)).legal)
        val future = PackLicences.of("p", mapOf("disclaimer" to "Not legal advice."))
        assertTrue(future.legal)
        assertEquals("Not legal advice.", future.disclaimer)
        assertFalse(PackLicences.of("p", topicMeta).legal)
    }

    @Test fun `CDC and NLM credits only for packs that hold their text, read from the meta`() {
        val cdc = PackLicences.of("cp-cdc-travel", mapOf("name" to "CDC travel health by destination (Commonplace)", "source" to "CDC travel health", "license" to "Public domain (U.S. government work)"))
        assertEquals(setOf(PackCredit.CDC), cdc.credits)
        // A format-1 pack's plain-text source is its one source.
        assertEquals(listOf("CDC travel health"), cdc.sources.map { it.name })
        val nlm = PackLicences.of("cp-medlineplus", mapOf("name" to "MedlinePlus health topics (Commonplace)", "license" to "Public domain (U.S. NLM)"))
        assertEquals(setOf(PackCredit.NLM), nlm.credits)
        assertEquals(setOf(PackCredit.WIKIPEDIA_PT, PackCredit.CDC), PackLicences.credits(listOf(PackLicences.of("a", topicMeta), cdc)))
        // "cdc" inside a word is not the CDC.
        assertTrue(PackLicences.of("p", mapOf("name" to "abcdcde")).credits.isEmpty())
        assertTrue(PackLicences.credits(emptyList()).isEmpty())
    }

    @Test fun `credit lines a pack asks for are kept as written`() {
        val l = PackLicences.of("p", mapOf("credits" to "Courtesy of MedlinePlus from the National Library of Medicine\n\n Source: CDC \n"))
        assertEquals(listOf("Courtesy of MedlinePlus from the National Library of Medicine", "Source: CDC"), l.creditLines)
        assertEquals(setOf(PackCredit.CDC, PackCredit.NLM), l.credits)
    }

    @Test fun `licence links, in the order the licence string names them`() {
        assertEquals(listOf("CC BY-SA 4.0" to PackLicences.CC_BY_SA_4, "CC BY 4.0" to "https://creativecommons.org/licenses/by/4.0/"),
            PackLicences.licenceLinks("CC BY-SA 4.0 (Wikipedia); CC BY 4.0 (OpenStax)"))
        assertEquals(listOf("CC BY-SA 3.0" to "https://creativecommons.org/licenses/by-sa/3.0/"), PackLicences.licenceLinks("CC BY-SA 3.0"))
        assertTrue(PackLicences.licenceLinks("Official texts").isEmpty())
        assertTrue(PackLicences.licenceLinks(null).isEmpty())
    }

    @Test fun `the crypto pack's sources are named, in English and Portuguese`() {
        val json = """{"bips":{"documents":548,"licenses":{"BSD-2-Clause":208}},"eips":{"documents":3864,"licenses":{"CC0 1.0":3864}},"ethereumorg":{"documents":990,"licenses":{"MIT":990}},"selection":{"file":"crypto-en.tsv"}}"""
        assertEquals(listOf("Bitcoin BIPs", "Ethereum EIPs and ERCs", "ethereum.org"), PackLicences.sources(json).map { it.name })
        assertEquals(listOf("BIPs do Bitcoin", "EIPs e ERCs do Ethereum", "ethereum.org"), PackLicences.sources(json, pt = true).map { it.name })
    }

    @Test fun `bad sources json reads as no sources`() {
        assertTrue(PackLicences.sources("not json").isEmpty())
        assertTrue(PackLicences.sources(null).isEmpty())
        assertTrue(PackLicences.sources("[1,2]").isEmpty())
    }

    @Test fun `an answer citing a law text is told apart from one that doesn't`() {
        assertTrue(PackLicences.citesLawText(listOf("Wikipedia — https://pt.wikipedia.org/wiki/X", "Official text — https://www.planalto.gov.br/ccivil_03/leis/l8078.htm (Texto oficial)")))
        assertFalse(PackLicences.citesLawText(listOf("Wikipedia — https://pt.wikipedia.org/wiki/Official_text", null, "notes.txt")))
        assertFalse(PackLicences.citesLawText(emptyList()))
    }

    // Attribution (article_meta.attribution): Stack Exchange-style author credit, read when the column exists.

    @Test fun `the source line keeps label, URL and licence, and adds the attribution when there is one`() {
        assertEquals("Wikipedia — https://en.wikipedia.org/wiki/Nosebleed", Packs.sourceLine("Nosebleed", PackSource.ENWIKI, null, null, null))
        assertEquals("Reference — https://a.example/q/1 (CC BY-SA 4.0)", Packs.sourceLine("Q", PackSource.REFERENCE, "https://a.example/q/1", "CC BY-SA 4.0", ""))
        assertEquals("Reference — https://a.example/q/1 (CC BY-SA 4.0) · asked by Ana, answered by Bo",
            Packs.sourceLine("Q", PackSource.REFERENCE, "https://a.example/q/1", "CC BY-SA 4.0", "asked by Ana, answered by Bo"))
        // Still shareable by Press (a pack's line, not a user's file).
        assertTrue(team.sopa.boar.engine.labs.PressReceipt.shareable("Reference — https://a.example/q/1 (CC BY-SA 4.0) · asked by Ana, answered by Bo"))
    }

    private val dir = File("src/test/resources/golden/packs")
    private fun copy(name: String) = Files.createTempDirectory("boar-licence").toFile().let { d -> File(d, name).also { File(dir, name).copyTo(it) }.path }

    private fun packWithMeta(attribution: Boolean): Pair<WikiPack, Long> {
        val db = JdbcSqlite(copy("mini.sqlite"))
        val id = db.query("SELECT id FROM articles ORDER BY id LIMIT 1") { it.long(0) }.first()
        if (attribution) {
            db.exec("CREATE TABLE article_meta (article_id INTEGER PRIMARY KEY, url TEXT, license TEXT, attribution TEXT)")
            db.execute("INSERT INTO article_meta VALUES (?, ?, ?, ?)", listOf(id, "https://a.example/q/1", "CC BY-SA 4.0", "asked by Ana (https://a.example/u/1)"))
        } else {
            db.exec("CREATE TABLE article_meta (article_id INTEGER PRIMARY KEY, url TEXT, license TEXT)")
            db.execute("INSERT INTO article_meta VALUES (?, ?, ?)", listOf(id, "https://a.example/q/1", "CC BY-SA 4.0"))
        }
        return WikiPack.open(db, jvmZstd) to id
    }

    @Test fun `a pack with an attribution column gives it to the article and the reader's source line`() {
        val (pack, id) = packWithMeta(attribution = true)
        assertEquals("asked by Ana (https://a.example/u/1)", pack.article(id).attribution)
        val a = SourceArticle.read("pack:p:a$id", "x", KnowledgeBase(JdbcSqlite()), listOf(OpenPack.Format2("p", pack)))!!
        assertTrue(a.source!!, a.source!!.endsWith("(CC BY-SA 4.0) · asked by Ana (https://a.example/u/1)"))
    }

    @Test fun `a pack whose article_meta has only url and licence reads as before`() {
        val (pack, id) = packWithMeta(attribution = false)
        assertNull(pack.article(id).attribution)
        assertEquals("CC BY-SA 4.0", pack.article(id).license)
    }

    @Test fun `a chat source from a hit carries the attribution`() {
        val hit = PackHit(1, 2, "Q", "", "text", 0, 4, 1.0, "bm25", PackSource.REFERENCE, 0, true, false, "https://a.example/q/1", "CC BY-SA 4.0", "asked by Ana")
        assertEquals("Reference — https://a.example/q/1 (CC BY-SA 4.0) · asked by Ana", Packs.packHitToChunk("p", hit).source)
    }
}
