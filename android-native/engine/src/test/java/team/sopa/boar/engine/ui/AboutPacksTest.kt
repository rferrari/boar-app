package team.sopa.boar.engine.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * About's knowledge packs (adam, 22 Dec): the packs come from BOAR-App/boar-knowledge-packs, not r4to's old dataset, and
 * the credits show the packs that are only CC BY-SA 4.0 as one line instead of one line per pack.
 */
class AboutPacksTest {
    private val about = java.io.File("../app/src/main/java/team/sopa/boar/ui/about/AboutScreen.kt").readText()
    private fun res(d: String) = java.io.File("../app/src/main/res/$d/strings_native.xml").readText()

    @Test fun `the packs row points at the dataset the app downloads from`() {
        assertTrue(about.contains("CopyRow(t(\"native.about.packsBody\"), \"huggingface.co/datasets/BOAR-App/boar-knowledge-packs\", first = true)"))
        assertFalse(about.contains("r4topunk/boar-packs"))
        for (d in listOf("values", "values-pt")) assertFalse(d, res(d).contains("R4to"))
    }

    @Test fun `packs that are only CC BY-SA 4_0 are one credit line with their count`() {
        val credits = about.substringAfter("private fun Credits(").substringBefore("\n}\n")
        assertTrue(credits.contains("val (shareAlike, rest) = listed.partition { it.kind == team.sopa.boar.engine.models.AssetKind.CORPUS && AboutCredits.onlyShareAlike(it.license) }"))
        assertTrue(credits.contains("t(\"native.about.creditPacks\", \"n\" to shareAlikePacks) to \"CC BY-SA 4.0\""))
        assertTrue(credits.contains("AboutCredits.extra() + packs + models"))
        for (d in listOf("values", "values-pt")) assertTrue(d, Regex("name=\"native_about_creditPacks\"[^>]*>[^<]*\\{\\{n\\}\\}").containsMatchIn(res(d)))
    }

    @Test fun `only a licence that is CC BY-SA 4_0 alone counts as share-alike only`() {
        val credits = java.io.File("../app/src/main/java/team/sopa/boar/ui/about/AboutCredits.kt").readText()
        assertTrue(credits.contains("fun onlyShareAlike(license: String): Boolean = SHARE_ALIKE_ONLY.matches(license.trim())"))
        assertTrue(credits.contains("private val SHARE_ALIKE_ONLY = Regex(\"\"\"CC BY-SA 4\\.0(?: \\(Wikipedia\\))?\"\"\")"))
    }
}
