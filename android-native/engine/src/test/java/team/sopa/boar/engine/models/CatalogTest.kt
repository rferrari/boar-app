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
        // Two compact models since Dec 8: Qwen3 1.7B, and LFM3-1.7B-BR for Portuguese (PortugueseModelTest).
        assertEquals(listOf("qwen3-4b-instruct-2507-q4km", "qwen3-1.7b-q4km", "lfm3-1.7b-br-q4km"), catalog.answerModels.map { it.id })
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
        catalog.tiers.forEach { t -> (t.corpusPackIds + t.corpusPackIdsByLanguage.values.flatten()).forEach { assertTrue("${t.id}: $it", it in corpus) } }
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
        // The two Basic packs too (adam, Dec 12): out of setup and the list, still listed and searched where installed.
        assertEquals(listOf("phi-3.5-mini-instruct-q4km", "wiki-essential-en-5500c-r2", "wiki-essential-pt-6000c-r2"), catalog.models.filter { it.hidden }.map { it.id })
        (catalog.requiredModels + catalog.answerModels).forEach { assertTrue(it.id, !it.hidden) }
        catalog.tiers.flatMap { it.corpusPackIds + it.corpusPackIdsByLanguage.values.flatten() }.forEach { assertTrue(it, !catalog.byId(it)!!.hidden) }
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

    @Test fun `the 21 topic packs download from the Hugging Face dataset, GitHub as the fallback, embedded with the search model`() {
        // adam, Dec 3: "ship all 20", downloadable from Hugging Face, not inside the APK; offered to every phone, none in setup's tiers.
        // Topic packs have caps per group of articles, set in their spec (NAMING.md: depth `topic`); the cores and Essential are not.
        val topics = catalog.corpusCatalog.filter { it.id.endsWith("-topic-r2") }
        assertEquals(21, topics.size)
        val search = catalog.models.single { it.kind == AssetKind.EMBEDDING && it.required }
        val inTiers = catalog.tiers.flatMap { it.corpusPackIds + it.corpusPackIdsByLanguage.values.flatten() }.toSet()
        // The pack's search model is in the catalog's JSON (the app checks it against the pack's own meta).
        val raw = kotlinx.serialization.json.Json.parseToJsonElement(File("../app/src/main/assets/boar-data/catalog.json").readText())
            .let { it as kotlinx.serialization.json.JsonObject }["models"] as kotlinx.serialization.json.JsonArray
        val packModel = raw.map { it as kotlinx.serialization.json.JsonObject }
            .associate { (it["id"] as kotlinx.serialization.json.JsonPrimitive).content to (it["embeddingModelSha256"] as? kotlinx.serialization.json.JsonPrimitive)?.content }
        topics.forEach {
            assertEquals(it.id, "sqlite-pack", it.format)
            assertEquals(it.id, "corpus/${it.id}-${edition(it.id)}.sqlite", it.filename)
            assertEquals(it.id, "https://huggingface.co/datasets/BOAR-App/boar-knowledge-packs/resolve/main/${it.id}-${edition(it.id)}.sqlite", it.sourceUrl)
            assertEquals(it.id, "https://github.com/rferrari/boar-app/releases/download/knowledge-packs/${it.id}-${edition(it.id)}.sqlite", it.fallbackUrl)
            assertEquals(it.id, search.sha256, packModel[it.id])
            assertFalse(it.id, it.required)
            assertFalse(it.id, it.id in inTiers)
        }
    }

    /** Each pack's current edition: 2026.12, except Vida prática's 2027.01 (SAMU's number fixed to 192, Dec 15). */
    private fun edition(id: String) = if (id == "wiki-vida-pratica-pt-topic-r2") "2027.01" else "2026.12"
}
