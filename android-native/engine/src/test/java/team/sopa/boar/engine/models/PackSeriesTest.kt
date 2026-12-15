package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Wikipedia tiers (adam, Dec 12): the English Wikipedia packs are nested sizes, each holding the smaller ones (Essential,
 * 500k, 1M, 2M); the Portuguese core and the whole Portuguese Wikipedia are the Portuguese series. Each carries a series
 * and a rank in catalog.json; Knowledge shows one Wikipedia card per language with the sizes as choices, and a bigger
 * tier installed asks to remove a smaller one, never removes it by itself. The 8.5 MB Basic packs leave setup.
 */
class PackSeriesTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())
    private val modelsVm = File("../app/src/main/java/team/sopa/boar/models/ModelsViewModel.kt").readText()

    private fun pack(id: String, series: String? = null, rank: Int? = null) = CatalogAsset(
        id = id, kind = AssetKind.CORPUS, label = id, filename = "corpus/$id.sqlite", sizeBytes = 1, sha256 = "x", sourceUrl = "u",
        license = "l", description = "d", required = false, series = series, rank = rank, language = "en",
    )

    private val essential = pack("e", "wiki-en", 1)
    private val k500 = pack("k500", "wiki-en", 2)
    private val m1 = pack("m1", "wiki-en", 3)
    private val m2 = pack("m2", "wiki-en", 4)
    private val ptCore = pack("pc", "wiki-pt", 1)
    private val arts = pack("arts")

    @Test fun `the English Wikipedia packs are one series of four nested sizes, Portuguese of two`() {
        val en = catalog.corpusCatalog.filter { it.series == "wiki-en" }.sortedBy { it.rank }
        assertEquals(listOf("wiki-vital5-en-5500c-r2", "wiki-top500k-en-5500c-r2", "wiki-top1m-en-5500c-r2", "wiki-top2m-en-5500c-r2"), en.map { it.id })
        assertEquals(listOf(1, 2, 3, 4), en.map { it.rank })
        val pt = catalog.corpusCatalog.filter { it.series == "wiki-pt" }.sortedBy { it.rank }
        assertEquals(listOf("wiki-core-pt-6000c-r2", "wiki-all-pt-6000c-r2"), pt.map { it.id })
        assertEquals(listOf(1, 2), pt.map { it.rank })
        // A bigger rank is a bigger download, and every tier is in its series' language.
        for (s in listOf(en, pt)) {
            assertEquals(s.map { it.sizeBytes }.sorted(), s.map { it.sizeBytes })
            assertEquals(1, s.map { it.language }.distinct().size)
        }
        // Topic packs carry no series.
        assertTrue(catalog.corpusCatalog.filter { it.id.endsWith("-topic-r2") }.all { it.series == null && it.rank == null })
    }

    @Test fun `the 500k and 2M packs are in the catalog, on Hugging Face only, built with the search model`() {
        val search = catalog.models.single { it.kind == AssetKind.EMBEDDING && it.required }
        val k = catalog.byId("wiki-top500k-en-5500c-r2")!!
        assertEquals("corpus/wiki-top500k-en-5500c-r2-2026.12.sqlite", k.filename)
        assertEquals(3_820_109_824L, k.sizeBytes)
        assertEquals("bb602a0b30516963ee075a313f18f3330103f02bcad40e210f985fc5ebd68212", k.sha256)
        val m = catalog.byId("wiki-top2m-en-5500c-r2")!!
        assertEquals("corpus/wiki-top2m-en-5500c-r2-2026.12.sqlite", m.filename)
        assertEquals(13_138_190_336L, m.sizeBytes)
        assertEquals("580befc112e3ca821bf43f9ad155b5dccd294312ee56a906b6f2f6354c1be0f1", m.sha256)
        val raw = File("../app/src/main/assets/boar-data/catalog.json").readText()
        for (p in listOf(k, m)) {
            assertEquals(p.id, "https://huggingface.co/datasets/BOAR-App/boar-knowledge-packs/resolve/main/${p.id}-2026.12.sqlite", p.sourceUrl)
            // Over 2 GB: a GitHub release asset can't hold it.
            assertNull(p.id, p.fallbackUrl)
            assertEquals(AssetKind.CORPUS, p.kind)
            assertEquals("sqlite-pack", p.format)
            assertEquals("en", p.language)
            assertFalse(p.required)
            assertFalse(p.hidden)
            val entry = raw.substringAfter("\"id\": \"${p.id}\"").substringBefore("}")
            assertTrue(p.id, entry.contains("\"embeddingModelSha256\": \"${search.sha256}\""))
            assertEquals(PackTopic.GENERAL, PackTopic.key(p.id))
        }
    }

    @Test fun `Basic leaves setup and the list, but a phone that has it keeps it`() {
        // Hidden, not deleted: an installed Basic stays listed (with its delete) and searched under its own id, instead of
        // turning into an imported "local-" pack with another id.
        for (id in listOf("wiki-essential-en-5500c-r2", "wiki-essential-pt-6000c-r2")) {
            val p = catalog.byId(id)!!
            assertTrue(id, p.hidden)
            assertNull(id, p.series)
            catalog.tiers.forEach { t -> assertFalse("${t.id} $id", id in t.corpusPackIds + t.corpusPackIdsByLanguage.values.flatten()) }
            assertFalse(id, id in PackTopic.offered(catalog, p.language).map { it.id })
        }
        assertEquals(listOf("essential", "encyclopedia"), catalog.tiers.map { it.id })
        // The pack list hides a hidden pack unless it's on the phone.
        assertTrue(modelsVm.contains("filter { !it.hidden || services.fileOf(it).isFile }"))
    }

    @Test fun `the list groups each series into one entry, its tiers by rank, in the order the list had them`() {
        val groups = PackSeries.group(listOf(m1, arts, essential, ptCore, m2, k500))
        assertEquals(3, groups.size)
        val en = groups[0] as PackSeries.Entry.Series
        assertEquals("wiki-en", en.id)
        assertEquals(listOf("e", "k500", "m1", "m2"), en.tiers.map { it.id })
        assertEquals("arts", (groups[1] as PackSeries.Entry.Single).asset.id)
        assertEquals(listOf("pc"), (groups[2] as PackSeries.Entry.Series).tiers.map { it.id })
        assertTrue(PackSeries.group(emptyList()).isEmpty())
    }

    @Test fun `a bigger tier just installed finds the smaller ones of its series, biggest first`() {
        assertEquals(listOf("k500", "e"), PackSeries.smallerInstalled(listOf(essential, k500, m2, ptCore, arts), m1).map { it.id })
        assertTrue(PackSeries.smallerInstalled(listOf(m1, m2), essential).isEmpty())
        // Another series or no series is never offered for removal.
        assertTrue(PackSeries.smallerInstalled(listOf(ptCore, arts), m2).isEmpty())
        assertTrue(PackSeries.smallerInstalled(listOf(essential), arts).isEmpty())
        // The pack itself is not a smaller one.
        assertTrue(PackSeries.smallerInstalled(listOf(m1), m1).isEmpty())
    }

    @Test fun `a smaller tier is covered by the biggest installed tier of its series`() {
        assertEquals("m2", PackSeries.coveredBy(listOf(m1, m2, ptCore), essential)?.id)
        assertEquals("m1", PackSeries.coveredBy(listOf(m1), k500)?.id)
        assertNull(PackSeries.coveredBy(listOf(essential, k500), m1))
        assertNull(PackSeries.coveredBy(listOf(ptCore), essential))
        assertNull(PackSeries.coveredBy(listOf(m2), arts))
    }

    @Test fun `the card opens on the biggest installed tier, else the first`() {
        val tiers = listOf(essential, k500, m1, m2)
        assertEquals("m1", PackSeries.shownTier(tiers, setOf("e", "m1")).id)
        assertEquals("e", PackSeries.shownTier(tiers, emptySet()).id)
    }

    @Test fun `a bigger tier on the phone counts as the smaller tiers of its series it holds`() {
        // Ideas gated on Essential (suggestions.json) still show once Essential was removed for the 1M.
        val all = listOf(essential, k500, m1, m2, ptCore, arts)
        assertEquals(setOf("m1", "k500", "e", "arts"), PackSeries.withHeldTiers(listOf("m1", "arts"), all))
        assertEquals(setOf("pc"), PackSeries.withHeldTiers(listOf("pc"), all))
        assertTrue(PackSeries.withHeldTiers(emptyList(), all).isEmpty())
        val chat = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(chat.contains("PackSeries.withHeldTiers(services.catalog.corpusCatalog.filter { services.fileOf(it).isFile }.map { it.id }, services.catalog.corpusCatalog)"))
    }
}
