package team.sopa.boar.engine.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * adam, Nov 28: "the plugin drawer show cohazard as off, lets remove that, dont need. on model catalog, lets send discover
 * and evaluations to bottom. rename Evaluation (for builders) to Models Evaluation"; "i miss the this phone, we can add
 * that on about & info as collapsed section".
 */
class SmallUiNov28Test {
    private val app = "../app/src"

    @Test fun `the plugin sheet lists no plugins as off`() {
        val hooks = File("$app/labs/java/team/sopa/boar/labs/LabHooks.kt").readText()
        val sheet = hooks.substringAfter("fun HeaderBadges(").substringBefore("fun enabledLabs(")
        assertFalse(sheet.contains("native.labs.headerSheetOff"))
        assertFalse(sheet.contains("native.labs.offTag"))
    }

    @Test fun `Discover and Models Evaluation come after the models`() {
        val s = File("$app/main/java/team/sopa/boar/ui/models/ModelsScreen.kt").readText()
        val list = s.indexOf("items(models, key = { it.id })")
        assertTrue(list > 0)
        assertTrue(s.indexOf("item { HfCta(onBrowse) }") > list)
        assertTrue(s.indexOf("item { EvaluationCard(open) }") > list)
    }

    @Test fun `About has This phone, folded, with the phone's rows`() {
        val s = File("$app/main/java/team/sopa/boar/ui/about/AboutScreen.kt").readText()
        assertTrue(s.contains("var phoneOpen by rememberSaveable { mutableStateOf(false) }"))
        assertTrue(s.contains("t(\"native.about.section.phone\")"))
        assertTrue(s.contains("team.sopa.boar.ui.eval.TelemetryRows(services)"))
        for ((d, want) in listOf("values" to "This phone", "values-pt" to "Este celular"))
            assertTrue(d, File("$app/main/res/$d/strings_native.xml").readText().contains("name=\"native_about_section_phone\" formatted=\"false\">$want<"))
    }
}
