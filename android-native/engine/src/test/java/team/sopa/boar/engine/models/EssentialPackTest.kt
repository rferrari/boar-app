package team.sopa.boar.engine.models

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.rag.SearchModelFloors
import java.io.File

/**
 * Backlog 11: the JSON article sets leave the catalog and the APK. corpus-full (4,000 random articles) is dropped;
 * corpus-standard (1,000) becomes the Essential knowledge pack (wiki-essential-en-5500c-r2), the whole library of a phone with no
 * room for the Encyclopedia; the 300 built-in articles stay in the APK.
 */
class EssentialPackTest {
    private val catalogText = File("../app/src/main/assets/boar-data/catalog.json").readText()
    private val catalog = Catalog.parse(catalogText)
    private fun packs(tier: String) = catalog.tier(tier)!!.corpusPackIds.mapNotNull(catalog::byId)

    @Test fun `a phone without room for the Essential package gets the Basic knowledge pack`() {
        // Setup's Basic package is the catalog tier "full" (SetupViewModel's SetupPackage; Essential before the 1M packs).
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        assertTrue(vm.contains("BASIC(\"basic\", \"full\")"))
        val essential = packs("full")
        assertEquals(listOf("wiki-essential-en-5500c-r2"), essential.map { it.id })
        assertEquals("sqlite-pack", essential.single().format)
        assertEquals("corpus/wiki-essential-en-5500c-r2-2026.12.sqlite", essential.single().filename)
        // BOAR's Hugging Face first, its GitHub release as the backup (adam, Dec 3).
        assertTrue(essential.single().sourceUrl.startsWith("https://huggingface.co/datasets/BOAR-App/boar-knowledge-packs/resolve/"))
        assertTrue(essential.single().fallbackUrl!!.startsWith("https://github.com/rferrari/boar-app/releases/download/knowledge-packs/"))
        // A small pack: about a thousand full articles, not a second Encyclopedia.
        assertTrue(essential.single().sizeBytes in 1_000_000L..60_000_000L)
    }

    @Test fun `the Essential package is the Vital Articles pack, or the Portuguese core for Portuguese users, without the small pack`() {
        // adam, Dec 8: all 999 Essential articles are in the Vital Articles pack, the same text, so the Encyclopedia
        // downloaded and searched them twice; a Portuguese setup doesn't get the English Essential either.
        assertEquals(listOf("wiki-vital5-en-5500c-r2"), packs("essential").map { it.id })
        assertEquals(listOf("wiki-core-pt-6000c-r2"), catalog.tier("essential")!!.corpusPackIdsByLanguage["pt"])
    }

    @Test fun `corpus-full and corpus-standard are no longer offered or downloaded`() {
        for (id in listOf("corpus-full", "corpus-standard")) {
            assertEquals(id, null, catalog.byId(id))
            catalog.tiers.forEach { t -> assertFalse("${t.id} - $id", id in t.corpusPackIds) }
        }
        assertTrue(catalog.corpusCatalog.none { it.format != "sqlite-pack" })
    }

    @Test fun `every pack setup downloads is built with the search model setup installs`() {
        // The app opens a pack only when its embeddingModelSha256 is the search model's (Packs.packFormat); a pack built
        // with another model would download and then be ignored, leaving a small phone with the built-in articles only.
        val search = catalog.models.single { it.kind == AssetKind.EMBEDDING && it.required }
        val raw = Json.parseToJsonElement(catalogText).jsonObject["models"]!!.jsonArray.map { it.jsonObject }
        val packIds = catalog.tiers.flatMap { it.corpusPackIds + it.corpusPackIdsByLanguage.values.flatten() }.toSet()
        assertTrue(packIds.isNotEmpty())
        for (id in packIds) {
            val entry: JsonObject = raw.single { it["id"]!!.jsonPrimitive.content == id }
            assertEquals(id, search.sha256, entry["embeddingModelSha256"]?.jsonPrimitive?.content)
        }
    }

    @Test fun `the search model is granite r2 and the retriever knows its floors`() {
        // The clean-install release searches with granite-embedding-97m-multilingual-r2 (Q8_0): the topic packs, the
        // Encyclopedia and Essential are built with it. A model SearchModelFloors doesn't know would get bge-small's
        // floors, which let r2's unrelated passages (cosine ~0.67) through.
        val search = catalog.models.single { it.kind == AssetKind.EMBEDDING && it.required }
        assertEquals(SearchModelFloors.GRANITE_R2_SHA256, search.sha256)
        assertEquals(SearchModelFloors.GRANITE_R2, SearchModelFloors.forModel(search.sha256))
        assertEquals("models/embedding.gguf", search.filename)
        assertTrue(catalog.models.none { it.sha256 == SearchModelFloors.BGE_SMALL_SHA256 })
        // The Encyclopedia's Vital Articles pack is the r2 build, not the bge-small one on knowledge-pack-v1.
        val vital = catalog.byId("wiki-vital5-en-5500c-r2")!!
        assertFalse(vital.sourceUrl.contains("/knowledge-pack-v1/"))
    }

    @Test fun `the APK carries the 300 built-in articles and no other article set`() {
        val gradle = File("../app/build.gradle.kts").readText()
        val marker = "val copySharedAssets by tasks.registering(Sync::class)"
        assertTrue(gradle.contains(marker))
        val task = gradle.substringAfter(marker).substringBefore("into(sharedAssets)")
        assertTrue(task.contains("\"corpus/corpus.json\""))
        assertFalse(task.contains("corpus/*.json"))
        assertFalse(task.contains("corpus-standard"))
        assertFalse(task.contains("corpus-full"))
        // Nothing in the app reads them from the APK's assets.
        val appSrc = File("../app/src").walkTopDown().filter { it.isFile && it.extension == "kt" }
        appSrc.forEach { f ->
            val s = f.readText()
            assertFalse(f.path, s.contains("assets.open(\"corpus/corpus-standard") || s.contains("assets.open(\"corpus/corpus-full"))
        }
    }
}
