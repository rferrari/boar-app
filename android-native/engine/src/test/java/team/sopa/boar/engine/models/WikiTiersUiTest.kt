package team.sopa.boar.engine.models

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Wikipedia tiers in Knowledge (adam, Dec 12): one card per series with the sizes as choices; a bigger tier installed
 * asks to remove a smaller one ([Remove] / [Keep both]), never removes it by itself; a smaller tier a bigger one covers
 * asks before it downloads. The logic is [PackSeries] (PackSeriesTest); these check the screen uses it.
 */
class WikiTiersUiTest {
    private val catalog = Catalog.parse(File("../app/src/main/assets/boar-data/catalog.json").readText())
    private val models = File("../app/src/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText()
    private val modelsVm = File("../app/src/main/java/team/sopa/boar/models/ModelsViewModel.kt").readText()

    @Test fun `Knowledge shows one card per series with the sizes as choices`() {
        val marker = "fun KnowledgePacks("
        assertTrue(models.contains(marker))
        val list = models.substringAfter(marker).substringBefore("\n}\n")
        assertTrue(list.contains("PackSeries.group(PackTopic.filter(byLanguage, shownTopics))"))
        assertTrue(list.contains("SeriesCard("))
        val cardMarker = "private fun SeriesCard("
        assertTrue(models.contains(cardMarker))
        val card = models.substringAfter(cardMarker).substringBefore("\n}\n")
        // The sizes as a value row that opens a picker (docs/UI_PATTERNS.md), then the chosen tier's own card.
        assertTrue(card.contains("ValueRow("))
        assertTrue(card.contains("PackSeries.shownTier("))
        assertTrue(card.contains("CatalogCard("))
        assertTrue(card.contains("native.packs.series.\${series.id}"))
    }

    @Test fun `a bigger tier installed asks to remove the smaller one, never removes it by itself`() {
        val marker = "fun download(a: CatalogAsset)"
        assertTrue(modelsVm.contains(marker))
        val download = modelsVm.substringAfter(marker).substringBefore("\n    }\n")
        // An update of the same pack is not a bigger tier.
        assertTrue(download.contains("if (a.kind == AssetKind.CORPUS && !wasOutdated) offerRemoveSmaller(a)"))
        assertFalse(download.contains("store.delete(small"))
        val offerMarker = "private fun offerRemoveSmaller("
        assertTrue(modelsVm.contains(offerMarker))
        assertTrue(modelsVm.substringAfter(offerMarker).substringBefore("\n    }\n").contains("PackSeries.smallerInstalled("))
        assertTrue(modelsVm.contains("val removeSmaller: List<Pair<CatalogAsset, CatalogAsset>> = emptyList()"))
        // The dialog: [Remove] removes, [Keep both] only closes it.
        val dialogMarker = "state.removeSmaller.firstOrNull()?.let { (big, small) ->"
        assertTrue(models.contains(dialogMarker))
        val dialog = models.substringAfter(dialogMarker).substringBefore("\n    }\n")
        assertTrue(dialog.contains("native.packs.removeSmallerMessage"))
        assertTrue(dialog.contains("vm.remove(small); vm.removeSmallerAnswered()"))
        assertTrue(dialog.contains("native.packs.keepBoth"))
        assertTrue(dialog.contains("vm.removeSmallerAnswered() }) { Text(t(\"native.packs.keepBoth\"))"))
    }

    @Test fun `downloading a tier a bigger one already covers asks first`() {
        val cardMarker = "private fun CatalogCard("
        assertTrue(models.contains(cardMarker))
        val card = models.substringAfter(cardMarker).substringBefore("\n}\n")
        assertTrue(card.contains("coveredBy: CatalogAsset? = null"))
        assertTrue(card.contains("if (coveredBy != null) confirmCovered = true else vm.download(item)"))
        assertTrue(card.contains("native.packs.coveredMessage"))
        assertTrue(card.contains("native.packs.covered"))
        assertTrue(models.substringAfter("private fun SeriesCard(").substringBefore("\n}\n").contains("PackSeries.coveredBy("))
    }

    @Test fun `the tier names and the dialogs' lines are in English and Portuguese`() {
        for (dir in listOf("values", "values-pt")) {
            val s = File("../app/src/main/res/$dir/strings_native.xml").readText()
            for (k in listOf("native_packs_removeSmallerTitle", "native_packs_removeSmallerMessage", "native_packs_keepBoth", "native_packs_covered",
                "native_packs_coveredTitle", "native_packs_coveredMessage", "native_packs_coveredDownload", "native_packs_size",
                "native_packs_series_wiki__en", "native_packs_series_wiki__pt"))
                assertTrue("$dir $k", s.contains("<string name=\"$k\""))
            val strings = File("../app/src/main/res/$dir/strings.xml").readText()
            for (p in catalog.corpusCatalog.filter { it.series != null })
                assertTrue("$dir ${p.id} tier", strings.contains("<string name=\"packs_${p.id.replace("-", "__")}_tier\""))
        }
        val en = File("../app/src/main/res/values/strings_native.xml").readText()
        assertTrue(en.contains("{{big}} already has everything in {{small}}. Remove {{small}} and free {{size}}?"))
    }
}
