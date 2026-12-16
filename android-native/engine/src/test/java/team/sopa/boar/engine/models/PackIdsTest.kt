package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The cutover's pack names (adam, Dec 7; boar-pack-builder docs/NAMING.md): the catalog id is the file name and the
 * upload name, `<corpus>-<scope>-<lang>-<depth>-<embed>`. Each pack has a description in English and Portuguese
 * (packs.<id>.description, as personalities.<id>.description), and the Portuguese core is offered to Portuguese users.
 */
class PackIdsTest {
    private val GITHUB_ASSET_MAX = 2L * 1024 * 1024 * 1024
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())
    private val packs get() = catalog.corpusCatalog.filter { it.format == "sqlite-pack" }

    private fun strings(dir: String): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""").findAll(File("../app/src/main/res/$dir/strings.xml").readText())
            .associate { it.groupValues[1] to it.groupValues[2].replace("\\'", "'").replace("&amp;", "&") }

    /** The resource name I18n.t gives a key ("." to "_", "-" to "__"). */
    private fun resName(key: String) = key.replace('.', '_').replace("-", "__")

    @Test fun `every pack id is a scheme name, the same as its file and its upload names`() {
        val scheme = Regex("(wiki|factbook|wikisource|law|mixed)-[a-z0-9]+(-[a-z0-9]+)*-(en|pt|multi)-([0-9]+c|[0-9]+kc|full|topic)-(r2|bge)")
        assertEquals(
            setOf(
                "wiki-essential-en-5500c-r2", "wiki-vital5-en-5500c-r2", "wiki-core-pt-6000c-r2",
                "wiki-top1m-en-5500c-r2", "wiki-all-pt-6000c-r2", "wiki-essential-pt-6000c-r2",
                "wiki-top500k-en-5500c-r2", "wiki-top2m-en-5500c-r2",
                "wiki-arts-en-topic-r2", "wiki-arts-pt-topic-r2", "wiki-business-en-topic-r2", "mixed-business-en-topic-r2", "wiki-business-pt-topic-r2",
                "mixed-farming-en-topic-r2", "mixed-food-pt-topic-r2", "wiki-geography-en-topic-r2", "wiki-geography-pt-topic-r2",
                "wiki-history-en-topic-r2", "wiki-history-pt-topic-r2", "mixed-home-diy-en-topic-r2", "law-lusophone-pt-topic-r2",
                "wiki-nature-en-topic-r2", "wiki-nature-pt-topic-r2", "mixed-school-en-topic-r2", "mixed-school-pt-topic-r2",
                "wiki-sports-en-topic-r2", "wiki-sports-pt-topic-r2", "mixed-survival-en-topic-r2", "wiki-vida-pratica-pt-topic-r2",
            ),
            packs.map { it.id }.toSet(),
        )
        for (p in packs) {
            assertTrue(p.id, p.id.matches(scheme))
            assertEquals(p.id, "corpus/${p.id}-${edition(p.id)}.sqlite", p.filename)
            assertEquals(p.id, "https://huggingface.co/datasets/BOAR-App/boar-knowledge-packs/resolve/main/${p.id}-${edition(p.id)}.sqlite", p.sourceUrl)
            // A GitHub release asset holds at most 2 GB: the 1M packs are on Hugging Face only (adam, Dec 8).
            if (p.sizeBytes > GITHUB_ASSET_MAX) assertEquals(p.id, null, p.fallbackUrl)
            else assertEquals(p.id, "https://github.com/rferrari/boar-app/releases/download/knowledge-packs/${p.id}-${edition(p.id)}.sqlite", p.fallbackUrl)
        }
        // A clean break: no old id is left in a tier.
        catalog.tiers.flatMap { it.corpusPackIds + it.corpusPackIdsByLanguage.values.flatten() }.forEach { assertTrue(it, catalog.byId(it) != null) }
    }

    @Test fun `every pack has a description in English and Portuguese, the catalog's English as the fallback`() {
        val en = strings("values")
        val pt = strings("values-pt")
        for (p in packs) {
            val name = resName("packs.${p.id}.description")
            val enText = en[name]
            val ptText = pt[name]
            assertTrue("$name in values", !enText.isNullOrBlank())
            assertTrue("$name in values-pt", !ptText.isNullOrBlank())
            assertEquals(p.id, p.description, enText)
            assertTrue(p.id, enText != ptText)
        }
    }

    @Test fun `every pack has a title in English and Portuguese, the catalog label as the fallback, and the UI reads it`() {
        // Titles follow the app's language (adam, Dec 7): an English app says "Arts, literature & music (Portuguese)".
        val en = strings("values")
        val pt = strings("values-pt")
        for (p in packs) {
            val name = resName("packs.${p.id}.label")
            assertTrue("$name in values", !en[name].isNullOrBlank())
            assertTrue("$name in values-pt", !pt[name].isNullOrBlank())
        }
        assertEquals("Arts, literature & music (Portuguese)", en[resName("packs.wiki-arts-pt-topic-r2.label")])
        assertEquals("Artes, literatura e música (inglês)", pt[resName("packs.wiki-arts-en-topic-r2.label")])
        val helper = File("../app/src/main/java/team/sopa/boar/ui/I18n.kt").readText()
        assertTrue(helper.contains("\"packs.\${asset.id}.label\""))
        val setup = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        val models = File("../app/src/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText()
        assertTrue(setup.contains("assetLabel(d.asset)"))
        assertFalse(setup.contains("d.asset.label"))
        assertFalse(setup.contains("asset.shortName"))
        assertTrue(models.contains("Text(assetLabel(item)"))
        assertFalse(models.contains("Text(item.shortName"))
    }

    @Test fun `setup and the pack views show the pack's translated description`() {
        val setup = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        val models = File("../app/src/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText()
        assertTrue(setup.contains("Meta(assetDescription(m)"))
        assertFalse(setup.contains("Meta(m.description"))
        assertTrue(models.contains("assetDescription(item)"))
        assertFalse(models.contains("item.description.replace("))
        val helper = File("../app/src/main/java/team/sopa/boar/ui/I18n.kt").readText()
        assertTrue(helper.contains("\"packs.\${asset.id}.description\""))
    }

    @Test fun `the Portuguese core is in the catalog and replaces the English core in a Portuguese user's Essential`() {
        val core = catalog.byId("wiki-core-pt-6000c-r2")!!
        assertEquals(AssetKind.CORPUS, core.kind)
        assertEquals("2abe5d28941b0bc251c5a26826770faf4092e90ffed412128b0e76deae8fe28c", core.sha256)
        assertEquals(343_728_128L, core.sizeBytes)
        assertEquals("sqlite-pack", core.format)
        assertFalse(core.required)
        val encyclopedia = catalog.tier("essential")!!
        assertEquals(listOf("wiki-core-pt-6000c-r2"), encyclopedia.packIdsFor("pt"))
        assertEquals(encyclopedia.packIdsFor("pt"), encyclopedia.packIdsFor("pt-BR"))
        assertEquals(listOf("wiki-vital5-en-5500c-r2"), encyclopedia.packIdsFor("en"))
        assertEquals(encyclopedia.packIdsFor("en"), encyclopedia.packIdsFor(null))
        // Basic (tier "basic") left setup on Dec 12: no tier offers its packs in either language.
        assertEquals(null, catalog.tier("basic"))
        // Setup asks the tier for the user's language.
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        assertTrue(vm.contains(".packIdsFor(setupLanguage())"))
        assertFalse(vm.contains("?.corpusPackIds"))
    }

    /** Each pack's current edition: 2026.12, except Vida prática's 2027.01 (SAMU's number fixed to 192, Dec 15). */
    private fun edition(id: String) = if (id == "wiki-vida-pratica-pt-topic-r2") "2027.01" else "2026.12"
}
