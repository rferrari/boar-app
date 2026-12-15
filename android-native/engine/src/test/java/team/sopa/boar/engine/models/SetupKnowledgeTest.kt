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

    @Test fun `Essential adds exactly the Wikipedia pack, as the catalog sizes it`() {
        val extra = SetupKnowledge.extraBytes(emptyList(), packs("essential"))
        assertEquals(catalog.byId("wiki-vital5-en-5500c-r2")!!.sizeBytes, extra)
        // The r2 Vital Articles pack (whole articles up to 5,500 characters, gap-filled Dec 6): about 405 MB.
        assertTrue(extra in 380_000_000L..430_000_000L)
    }

    @Test fun `for a Portuguese user Essential adds the Portuguese core and not the English core`() {
        val tier = catalog.tier("essential")!!
        val pt = tier.packIdsFor("pt").mapNotNull(catalog::byId)
        val extra = SetupKnowledge.extraBytes(emptyList(), pt)
        assertEquals(catalog.byId("wiki-core-pt-6000c-r2")!!.sizeBytes, extra)
        // The Encyclopedia over Essential: the 1M pack alone, as the tiers don't share packs.
        assertEquals(catalog.byId("wiki-top1m-en-5500c-r2")!!.sizeBytes, SetupKnowledge.extraBytes(packs("essential"), packs("encyclopedia")))
    }

    @Test fun `setup's Continue goes through the rule`() {
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        val screen = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        assertTrue(vm.contains("SetupKnowledge.skipChoice("))
        assertTrue(screen.contains("vm.continueFromModel()"))
    }

    @Test fun `a package's size is its packs alone, without the models or the picked topics`() {
        val pt = catalog.tier("essential")!!.packIdsFor("pt").mapNotNull(catalog::byId)
        val withModels = pt + catalog.models.filter { it.kind != AssetKind.CORPUS }.take(2)
        val expected = catalog.byId("wiki-core-pt-6000c-r2")!!.sizeBytes
        assertEquals(expected, SetupKnowledge.packsBytes(withModels))
    }

    @Test fun `each card shows one size, its packs, and nothing else changes with the picks`() {
        val screen = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        val marker = "StepHeader(2, t(\"flows.onboarding.knowledgeTitle\")"
        assertTrue(screen.contains(marker))
        val cards = screen.substringAfter(marker).substringBefore("TopicPills(state, vm)")
        assertTrue(cards.contains("native.setup.packSize"))
        assertTrue(cards.contains("vm.packageBytes(p.pkg)"))
        for (gone in listOf("meta.onDisk", "meta.time", "alreadyDownloaded", "encyclopediaExtra", "p.downloadBytes", "p.installedBytes"))
            assertFalse(gone, cards.contains(gone))
        for (dir in listOf("values", "values-pt"))
            assertTrue(dir, File("../app/src/main/res/$dir/strings_native.xml").readText().contains("native_setup_packSize\" formatted=\"false\">{{size}}"))
    }

    @Test fun `the button's total is the package's packs plus the picked topics, each counted once, no models`() {
        val tier = catalog.tier("essential")!!.packIdsFor("pt").mapNotNull(catalog::byId)
        val topic = catalog.byId("wiki-arts-pt-topic-r2")!!
        val models = catalog.models.filter { it.kind != AssetKind.CORPUS }.take(2)
        assertEquals(SetupKnowledge.packsBytes(tier) + topic.sizeBytes, SetupKnowledge.packsBytes(tier, listOf(topic, tier[0])))
        assertEquals(SetupKnowledge.packsBytes(tier), SetupKnowledge.packsBytes(tier + models, emptyList()))
        val vm = File("../app/src/main/java/team/sopa/boar/setup/SetupViewModel.kt").readText()
        assertTrue(vm.contains("fun chosenPacksBytes()"))
    }
}
