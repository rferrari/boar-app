package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UsbImportTest {
    private val sha = "a".repeat(64)
    private fun asset(id: String, kind: AssetKind, filename: String, size: Long) =
        CatalogAsset(id = id, kind = kind, label = id, filename = filename, sizeBytes = size, sha256 = sha, sourceUrl = "", license = "", description = "", required = false)

    private val catalog = listOf(
        asset("granite", AssetKind.EMBEDDING, "models/embedding.gguf", 10),
        asset("qwen3-1.7b-q4km", AssetKind.LLM, "models/qwen3-1.7b-q4km.gguf", 20),
        asset("wiki-vital5-en-5500c-r2", AssetKind.CORPUS, "corpus/wiki-vital5-en-5500c-r2-2026.12.sqlite", 30),
    )
    private val manifestText = """
        {"language":"pt","activeModelId":"custom-ling","models":[
          {"id":"custom-ling","kind":"llm","label":"Ling","filename":"models/custom-ling.gguf","sizeBytes":40,
           "sha256":"$sha","sourceUrl":"","license":"unknown","description":"","required":false}]}
    """.trimIndent()

    @Test fun `the manifest gives the language, the model to start on and the models outside the catalog`() {
        val m = UsbImport.parse(manifestText)
        assertEquals("pt", m.language)
        assertEquals("custom-ling", m.activeModelId)
        assertEquals(listOf("custom-ling"), m.models.map { it.id })
    }

    @Test fun `no manifest or a broken one is empty, and only en and pt are a language`() {
        assertTrue(UsbImport.parse(null).models.isEmpty())
        assertNull(UsbImport.parse("not json").language)
        assertNull(UsbImport.parse("""{"language":"fr"}""").language)
    }

    @Test fun `a manifest model without a full sha256 is dropped`() {
        assertTrue(UsbImport.parse(manifestText.replace(sha, "abc")).models.isEmpty())
    }

    @Test fun `files in the folder go to their catalog or manifest place by name`() {
        val plan = UsbImport.plan(
            mapOf("embedding.gguf" to 10L, "qwen3-1.7b-q4km.gguf" to 20L, "wiki-vital5-en-5500c-r2-2026.12.sqlite" to 30L, "custom-ling.gguf" to 40L),
            catalog, UsbImport.parse(manifestText))
        assertEquals(listOf("granite", "wiki-vital5-en-5500c-r2", "qwen3-1.7b-q4km", "custom-ling"), plan.items.map { it.asset.id })
        assertEquals("custom-ling.gguf", plan.items.last().source)
        assertTrue(plan.refused.isEmpty())
    }

    @Test fun `a file with the wrong size or an unknown name is refused, and the manifest and status files are not files to import`() {
        val plan = UsbImport.plan(
            mapOf("qwen3-1.7b-q4km.gguf" to 19L, "notes.txt" to 5L, "import.json" to 3L, "status.json" to 3L, "x.gguf.part" to 1L),
            catalog, UsbImport.parse(null))
        assertTrue(plan.items.isEmpty())
        assertEquals(setOf("qwen3-1.7b-q4km.gguf", "notes.txt"), plan.refused.keys)
    }

    @Test fun `the search model and the packs go before the answer models, so the smallest useful files land first`() {
        val plan = UsbImport.plan(mapOf("qwen3-1.7b-q4km.gguf" to 20L, "embedding.gguf" to 10L), catalog, UsbImport.parse(null))
        assertEquals(listOf("granite", "qwen3-1.7b-q4km"), plan.items.map { it.asset.id })
    }
}
