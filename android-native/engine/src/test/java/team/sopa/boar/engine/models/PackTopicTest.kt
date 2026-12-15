package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Topic pills in setup and the topic filter in Knowledge (adam, Dec 7, from mockup-knowledge-packs). */
class PackTopicTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())

    @Test fun `a pack's topic is its id without scope, language, depth and model`() {
        assertEquals("arts", PackTopic.key("wiki-arts-en-topic-r2"))
        assertEquals("home-diy", PackTopic.key("mixed-home-diy-en-topic-r2"))
        assertEquals("vida-pratica", PackTopic.key("wiki-vida-pratica-pt-topic-r2"))
        assertEquals("lusophone", PackTopic.key("law-lusophone-pt-topic-r2"))
        assertNull(PackTopic.key("qwen3-4b"))
    }

    @Test fun `the encyclopedia packs share one topic, general`() {
        for (id in listOf("wiki-essential-en-5500c-r2", "wiki-vital5-en-5500c-r2", "wiki-core-pt-6000c-r2", "wiki-top1m-en-5500c-r2", "wiki-all-pt-6000c-r2", "wiki-essential-pt-6000c-r2", "wiki-top500k-en-5500c-r2", "wiki-top2m-en-5500c-r2"))
            assertEquals(PackTopic.GENERAL, PackTopic.key(id))
    }

    @Test fun `setup offers the topic packs of the user's language and none of the encyclopedia packs`() {
        val en = PackTopic.offered(catalog, "en").map { it.id }
        val pt = PackTopic.offered(catalog, "pt-BR").map { it.id }
        assertTrue(en.isNotEmpty() && pt.isNotEmpty())
        assertTrue(en.all { catalog.byId(it)!!.language == "en" })
        assertTrue(pt.all { catalog.byId(it)!!.language == "pt" })
        assertTrue("wiki-arts-en-topic-r2" in en && "wiki-arts-pt-topic-r2" in pt)
        for (id in en + pt) assertFalse(id, PackTopic.key(id) == PackTopic.GENERAL)
        // A language without packs gets the English ones; unknown too.
        assertEquals(en, PackTopic.offered(catalog, "de").map { it.id })
        assertEquals(en, PackTopic.offered(catalog, null).map { it.id })
    }

    @Test fun `a pill shows the title without its language`() {
        assertEquals("Arts, literature & music", PackTopic.shortTitle("Arts, literature & music (English)"))
        assertEquals("Artes, literatura e música", PackTopic.shortTitle("Artes, literatura e música (inglês)"))
        assertEquals("History", PackTopic.shortTitle("History"))
    }

    @Test fun `the topic filter keeps the packs of one topic, null keeps all`() {
        val packs = catalog.corpusCatalog
        assertEquals(packs, PackTopic.filter(packs, null))
        assertEquals(listOf("wiki-arts-en-topic-r2", "wiki-arts-pt-topic-r2"), PackTopic.filter(packs, "arts").map { it.id }.sorted())
        assertEquals(setOf("wiki-essential-en-5500c-r2", "wiki-vital5-en-5500c-r2", "wiki-core-pt-6000c-r2", "wiki-top1m-en-5500c-r2", "wiki-all-pt-6000c-r2", "wiki-essential-pt-6000c-r2", "wiki-top500k-en-5500c-r2", "wiki-top2m-en-5500c-r2"), PackTopic.filter(packs, PackTopic.GENERAL).map { it.id }.toSet())
        // Several topics at once; none keeps all.
        assertEquals(listOf("wiki-arts-en-topic-r2", "wiki-arts-pt-topic-r2", "wiki-sports-en-topic-r2", "wiki-sports-pt-topic-r2"),
            PackTopic.filter(packs, setOf("arts", "sports")).map { it.id }.sorted())
        assertEquals(packs, PackTopic.filter(packs, emptySet<String>()))
        // The pills, one per topic in catalog order, general first.
        val keys = PackTopic.keys(packs)
        assertEquals(PackTopic.GENERAL, keys.first())
        assertEquals(keys.distinct(), keys)
        assertTrue("arts" in keys && "sports" in keys)
    }
}
