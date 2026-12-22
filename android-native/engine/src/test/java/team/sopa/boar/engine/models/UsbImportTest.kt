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

    private fun model(extra: String, filename: String = "models/custom-ling.gguf", id: String = "custom-ling") = """
        {"models":[{"id":"$id","kind":"llm","label":"Ling","filename":"$filename","sizeBytes":40,
          "sha256":"$sha","sourceUrl":"","license":"unknown","description":"","required":false$extra}]}
    """.trimIndent()

    @Test fun `a manifest model can't choose where it lands outside the models folder (PR 206 review)`() {
        // An absolute path, an engine folder or another kind would let the folder's writer pick BOAR's files.
        val m = UsbImport.parse(model(",\"externalPath\":\"/data/data/team.sopa.boar/shared_prefs/x.xml\",\"engine\":\"bmoe\"")).models.single()
        assertNull(m.externalPath)
        assertNull(m.engine)
        assertEquals(AssetKind.LLM, UsbImport.parse(model("").replace("\"llm\"", "\"embedding\"")).models.single().kind)
        for (bad in listOf("models/../integrity.json.gguf", "models/a/b.gguf", "models/.gguf", "corpus/x.gguf", "models/x.sqlite"))
            assertTrue(bad, UsbImport.parse(model("", filename = bad)).models.isEmpty())
    }

    @Test fun `a manifest model can't take a catalog file's name, the catalog's sha256 stays the check`() {
        val m = UsbImport.parse(model("", filename = "models/qwen3-1.7b-q4km.gguf", id = "my-qwen"))
        val plan = UsbImport.plan(mapOf("qwen3-1.7b-q4km.gguf" to 20L), catalog, m)
        assertEquals(listOf("qwen3-1.7b-q4km"), plan.items.map { it.asset.id })
        assertEquals(sha, plan.items.single().asset.sha256)
        assertTrue(UsbImport.plan(mapOf("qwen3-1.7b-q4km.gguf" to 40L), catalog, m).items.isEmpty())
    }

    @Test fun `only the files this push lists are imported, and a listed file that isn't there is missing`() {
        val m = UsbImport.parse("""{"transfer":"t-1","files":["embedding.gguf","wiki-vital5-en-5500c-r2-2026.12.sqlite"]}""")
        assertEquals("t-1", m.transfer)
        val plan = UsbImport.plan(mapOf("embedding.gguf" to 10L, "qwen3-1.7b-q4km.gguf" to 20L), catalog, m)
        assertEquals(listOf("granite"), plan.items.map { it.asset.id })
        assertEquals(setOf("qwen3-1.7b-q4km.gguf"), plan.refused.keys)
        assertEquals(listOf("wiki-vital5-en-5500c-r2-2026.12.sqlite"), plan.missing)
    }

    @Test fun `a listed file an earlier try already imported is not missing on a retry (PR 206 review)`() {
        val m = UsbImport.parse("""{"transfer":"t-1","files":["embedding.gguf","wiki-vital5-en-5500c-r2-2026.12.sqlite"]}""")
        val plan = UsbImport.plan(emptyMap(), catalog, m) { it.id == "granite" }
        assertEquals(listOf("wiki-vital5-en-5500c-r2-2026.12.sqlite"), plan.missing)
    }
}
