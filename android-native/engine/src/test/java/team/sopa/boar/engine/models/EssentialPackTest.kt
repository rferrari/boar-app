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
import java.io.File

/**
 * Backlog 11: the JSON article sets leave the catalog and the APK. corpus-full (4,000 random articles) is dropped;
 * corpus-standard (1,000) becomes the Essential knowledge pack (wiki-essential), the whole library of a phone with no
 * room for the Encyclopedia; the 300 built-in articles stay in the APK.
 */
class EssentialPackTest {
    private val catalogText = File("../app/src/main/assets/boar-data/catalog.json").readText()
    private val catalog = Catalog.parse(catalogText)
    private fun packs(tier: String) = catalog.tier(tier)!!.corpusPackIds.mapNotNull(catalog::byId)

    @Test fun `a phone without room for the Encyclopedia gets the Essential knowledge pack`() {
        // Setup's Essential package is the catalog tier "full" (SetupViewModel's SetupPackage).
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        assertTrue(vm.contains("ESSENTIAL(\"essential\", \"full\")"))
        val essential = packs("full")
        assertEquals(listOf("wiki-essential"), essential.map { it.id })
        assertEquals("sqlite-pack", essential.single().format)
        assertEquals("corpus/wiki-essential.sqlite", essential.single().filename)
        assertTrue(essential.single().sourceUrl.startsWith("https://github.com/rferrari/boar-app/releases/download/knowledge-packs/"))
        // A small pack: about a thousand full articles, not a second Encyclopedia.
        assertTrue(essential.single().sizeBytes in 1_000_000L..60_000_000L)
    }

    @Test fun `the Encyclopedia is Essential plus the Vital Articles pack`() {
        assertEquals(listOf("wiki-essential", "wiki-vital5"), packs("encyclopedia").map { it.id })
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
        val packIds = catalog.tiers.flatMap { it.corpusPackIds }.toSet()
        assertTrue(packIds.isNotEmpty())
        for (id in packIds) {
            val entry: JsonObject = raw.single { it["id"]!!.jsonPrimitive.content == id }
            assertEquals(id, search.sha256, entry["embeddingModelSha256"]?.jsonPrimitive?.content)
        }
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
