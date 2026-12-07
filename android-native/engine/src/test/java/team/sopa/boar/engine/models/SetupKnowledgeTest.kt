package team.sopa.boar.engine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Setup's knowledge step (spec §7): the Encyclopedia without asking when it fits; the real difference when it doesn't. */
class SetupKnowledgeTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())
    private fun packs(tier: String) = catalog.tier(tier)!!.corpusPackIds.mapNotNull(catalog::byId)

    @Test fun `with room for the Encyclopedia there is no choice`() {
        assertTrue(SetupKnowledge.skipChoice(0L))
        assertFalse(SetupKnowledge.skipChoice(1L))
        assertFalse(SetupKnowledge.skipChoice(null))
    }

    @Test fun `the Encyclopedia adds exactly the Wikipedia pack, as the catalog sizes it`() {
        val extra = SetupKnowledge.extraBytes(packs("full"), packs("encyclopedia"))
        assertEquals(catalog.byId("wiki-vital5-en-5500c-r2")!!.sizeBytes, extra)
        // The r2 Vital Articles pack (whole articles up to 5,500 characters, gap-filled Dec 6): about 405 MB.
        assertTrue(extra in 380_000_000L..430_000_000L)
    }

    @Test fun `for a Portuguese user the Encyclopedia adds the Portuguese core and not the English core`() {
        val tier = catalog.tier("encyclopedia")!!
        val pt = tier.packIdsFor("pt").mapNotNull(catalog::byId)
        val extra = SetupKnowledge.extraBytes(packs("full"), pt)
        assertEquals(catalog.byId("wiki-core-pt-6000c-r2")!!.sizeBytes, extra)
    }

    @Test fun `setup's Continue goes through the rule, and the low-space card says the difference`() {
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        val screen = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        assertTrue(vm.contains("SetupKnowledge.skipChoice("))
        assertTrue(screen.contains("vm.continueFromModel()"))
        assertTrue(screen.contains("native.setup.encyclopediaExtra"))
        for (dir in listOf("values", "values-pt"))
            assertTrue(File("../app/src/main/res/$dir/strings_native.xml").readText().contains("native_setup_encyclopediaExtra\" formatted=\"false\">{{size}}"))
    }

    @Test fun `the Encyclopedia card says the full size of its knowledge, not the difference, and not the models`() {
        val tier = catalog.tier("encyclopedia")!!
        val pt = tier.packIdsFor("pt").mapNotNull(catalog::byId)
        assertEquals(pt.filter { it.kind == AssetKind.CORPUS }.sumOf { it.sizeBytes }, SetupKnowledge.knowledgeBytes(pt))
        assertTrue(SetupKnowledge.knowledgeBytes(pt) > SetupKnowledge.extraBytes(packs("full"), pt))
        val screen = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        assertTrue(screen.contains("vm.encyclopediaKnowledgeBytes()"))
        assertFalse(screen.contains("vm.encyclopediaExtraBytes()"))
        for (dir in listOf("values", "values-pt")) {
            val line = File("../app/src/main/res/$dir/strings_native.xml").readLines().single { "native_setup_encyclopediaExtra\"" in it }
            assertFalse(dir, line.contains("+{{size}}"))
            assertFalse(dir, line.contains("mesmos") || line.contains("the same"))
        }
    }
}
