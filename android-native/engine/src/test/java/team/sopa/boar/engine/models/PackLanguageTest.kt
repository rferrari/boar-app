package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PackLanguageTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())

    private fun pack(id: String, language: String?) = CatalogAsset(
        id = id, kind = AssetKind.CORPUS, label = id, filename = "corpus/$id.sqlite", sizeBytes = 1, sha256 = "", sourceUrl = "u",
        license = "l", description = "d", required = false, language = language,
    )

    private val items = listOf(pack("a", "en"), pack("b", "pt"), pack("c", "en"), pack("d", null))

    @Test fun `All keeps every pack in its order`() {
        assertEquals(listOf("a", "b", "c", "d"), PackLanguage.apply(items, PackLanguage.Filter.ALL).map { it.id })
    }

    @Test fun `PT keeps only the Portuguese packs`() {
        assertEquals(listOf("b"), PackLanguage.apply(items, PackLanguage.Filter.PT).map { it.id })
    }

    @Test fun `EN keeps only the English packs, in their order`() {
        assertEquals(listOf("a", "c"), PackLanguage.apply(items, PackLanguage.Filter.EN).map { it.id })
    }

    @Test fun `every corpus entry in the catalog has a language, and it matches the pack`() {
        assertTrue(catalog.corpusCatalog.isNotEmpty())
        catalog.corpusCatalog.forEach { p ->
            assertTrue("${p.id} - ${p.language}", p.language == "en" || p.language == "pt")
            // The id names the pack's language too (-en-, -pt-); the app reads the field, the test checks they agree.
            assertTrue("${p.id} - ${p.language}", p.id.contains("-${p.language}-"))
        }
    }

    // Since Dec 8 one answer model has a language: LFM3-1.7B-BR, setup's pick in Portuguese (PortugueseModelTest).
    @Test fun `models carry no language, except the Portuguese answer model`() {
        catalog.models.filter { it.kind != AssetKind.CORPUS && it.id != "lfm3-1.7b-br-q4km" }.forEach { assertNull(it.id, it.language) }
        assertEquals("pt", catalog.byId("lfm3-1.7b-br-q4km")!!.language)
    }

    @Test fun `the catalog has packs in both languages`() {
        assertTrue(PackLanguage.apply(catalog.corpusCatalog, PackLanguage.Filter.PT).isNotEmpty())
        assertTrue(PackLanguage.apply(catalog.corpusCatalog, PackLanguage.Filter.EN).isNotEmpty())
    }
}
