package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Reads the real exported catalog (scripts/export-native-data.mjs), so a mismatch with manifest.ts fails here. */
class CatalogTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())

    @Test fun `answer models are the default then the compact tier`() {
        assertEquals("qwen3-4b-instruct-2507-q4km", catalog.defaultAnswerModel.id)
        assertEquals("qwen3-1.7b-q4km", catalog.compactAnswerModel.id)
        assertEquals(listOf(AnswerTier.DEFAULT, AnswerTier.COMPACT), catalog.answerModels.map { it.answerTier })
    }

    @Test fun `setup offers every suggested model, smallest first, never a hidden one`() {
        val ids = catalog.setupModels.map { it.id }
        assertEquals("qwen2.5-1.5b-instruct-q4km", ids.first())
        assertTrue(catalog.answerModels.all { it.id in ids })
        assertTrue("phi-3.5-mini-instruct-q4km" !in ids)
        assertEquals(catalog.setupModels.sortedBy { it.sizeBytes }, catalog.setupModels)
    }

    @Test fun `required models are the embedding model plus the default answer model`() {
        assertEquals(setOf(AssetKind.EMBEDDING, AssetKind.LLM), catalog.requiredModels.map { it.kind }.toSet())
    }

    @Test fun `every asset has a pinned sha256 and a file under the app's folder`() {
        catalog.models.forEach {
            assertTrue(it.id, it.sha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(it.id, it.filename.isNotBlank() && !it.filename.startsWith("/"))
        }
    }

    @Test fun `every tier points at corpus assets that exist`() {
        val corpus = catalog.corpusCatalog.map { it.id }.toSet()
        catalog.tiers.forEach { t -> t.corpusPackIds.forEach { assertTrue("${t.id}: $it", it in corpus) } }
    }

    @Test fun `architecture is optional, so older catalogs and saved models still parse`() {
        assertTrue(catalog.models.all { it.architecture == null })
        val asset = """{"id":"hf-a-b","kind":"llm","label":"b","filename":"models/hf-a-b.gguf","sizeBytes":1,"sha256":"","sourceUrl":"u","license":"l","description":"d","required":false}"""
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        assertEquals(null, json.decodeFromString(CatalogAsset.serializer(), asset).architecture)
        val withArch = asset.dropLast(1) + ""","architecture":"lfm2moe"}"""
        assertEquals("lfm2moe", json.decodeFromString(CatalogAsset.serializer(), withArch).architecture)
    }

    @Test fun `Phi-3_5-mini is no longer suggested, and nothing setup needs is hidden`() {
        assertEquals(listOf("phi-3.5-mini-instruct-q4km"), catalog.models.filter { it.hidden }.map { it.id })
        (catalog.requiredModels + catalog.answerModels).forEach { assertTrue(it.id, !it.hidden) }
    }

    @Test fun `Ling-3_0-tiny is in the catalog for 12 GB phones, pinned, and never the recommended model`() {
        val id = "hf-bartowski-ling-3-0-tiny-gguf-ling-3-0-tiny-q4-0-gguf"
        val ling = catalog.models.single { it.id == id }
        assertEquals(AssetKind.LLM, ling.kind)
        assertEquals(4623917248L, ling.sizeBytes)
        assertEquals("c1a548fd60cfb5a46d6e5fd7635224dec473664c9320a656132106bf7ce23cfb", ling.sha256)
        assertEquals("https://huggingface.co/bartowski/Ling-3.0-tiny-GGUF/resolve/ea072726af0d2e8ba325b2f90fc0efa762105a91/Ling-3.0-tiny-Q4_0.gguf", ling.sourceUrl)
        // The same file name Discover gives it, so a phone that added it by hand lists it once.
        assertEquals("models/$id.gguf", ling.filename)
        assertEquals("MIT", ling.license)
        assertTrue(ling.description.contains("inclusionAI") && ling.description.contains("bartowski"))
        assertTrue(!ling.hidden && !ling.required && ling.answerTier == null && ling.pick == null)
        assertTrue(ling.id in catalog.setupModels.map { it.id })
        // The 12 GB recommendation and badges stay as they were.
        val gb = 1024L * 1024 * 1024
        assertEquals("qwen3-4b-instruct-2507-q4km", SetupModel.recommended(catalog.setupModels, 10L * gb + gb * 7 / 10)?.id)
        assertEquals("qwen3-1.7b-q4km", SetupModel.recommended(catalog.setupModels, 7L * gb)?.id)
        assertEquals(listOf("lfm2.5-8b-a1b-q4km"), catalog.models.filter { SetupModel.picked(it, 11L * gb) }.map { it.id })
        // Measured on the X6 (12 GB): no "may be slow" there; still flagged on an 8 GB phone.
        assertFalse(SetupModel.heavyForPhone(ling, 10L * gb + gb * 7 / 10))
        assertTrue(SetupModel.heavyForPhone(ling, 7L * gb))
    }
}
