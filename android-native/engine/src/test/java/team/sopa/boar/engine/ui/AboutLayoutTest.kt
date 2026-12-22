package team.sopa.boar.engine.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** About as sections and rows (adam approved the mock-up, Nov 12; t9 1840). Read from the source. */
class AboutLayoutTest {
    private val about = java.io.File("../app/src/main/java/team/sopa/boar/ui/about/AboutScreen.kt").readText()
    private val debug = java.io.File("../app/src/main/java/team/sopa/boar/ui/about/AboutDebug.kt").readText()
    private fun res(d: String) = java.io.File("../app/src/main/res/$d/strings_native.xml").readText()
    private val screen = about.substringAfter("fun AboutScreen(").substringBefore("private fun Top(")

    @Test fun `the header, then the mark at 72 dp, the tagline and the version block`() {
        assertTrue(screen.contains("team.sopa.boar.ui.PageHeader(t(\"aboutScreen.title\"), onClose)"))
        assertTrue(screen.indexOf("Top(info, debug)") in 0 until screen.indexOf("AboutSection("))
        val top = about.substringAfter("private fun Top(").substringBefore("private fun Hairline(")
        assertTrue(top.contains("painterResource(R.drawable.boar_mark), null, Modifier.size(72.dp)"))
        assertTrue(top.indexOf("native.about.tagline") < top.indexOf("Hairline()"))
        // The thread is gone: no banner, no avatar column, no repeated name.
        for (gone in listOf("boar_banner", "private fun Post(", "private fun Profile(", "\"@boar_app\"", "Color(0xFF", "bgTerminal", "android.widget.Toast"))
            assertFalse(gone, about.contains(gone))
    }

    @Test fun `the sections in order`() {
        val order = listOf("native.about.section.what", "native.about.section.privacy", "native.about.section.measure", "native.about.section.links",
            "native.about.section.plugins", "native.about.packsTitle", "native.about.section.credits", "native.about.holdToCopy")
        val at = order.map { screen.indexOf(it) }
        assertTrue(at.toString(), at.all { it >= 0 } && at == at.sorted())
    }

    @Test fun `addresses are copy rows, tap and press and hold both copy, nothing opens`() {
        for (a in listOf("\"boarapp.com\"", "\"github.com/rferrari/boar-app\"", "\"x.com/boar_app\"", "\"farcaster.xyz/boarapp\"", "\"huggingface.co/datasets/BOAR-App/boar-knowledge-packs\""))
            assertTrue(a, Regex("CopyRow\\([^\\n]*$a").containsMatchIn(screen))
        val row = about.substringAfter("private fun CopyRow(").substringBefore("private fun NavRow(")
        assertTrue(row.contains("onClick = { copy(ctx, copyText, copied) }, onLongClick = { copy(ctx, copyText, copied) }"))
        assertTrue(row.contains("contentDescription = desc") && row.contains("native.about.copyAddress"))
        for (opens in listOf("Intent.ACTION_VIEW", "LocalUriHandler", "openUri", "startActivity")) assertFalse(opens, about.contains(opens))
        val copy = about.substringAfter("private fun copy(").substringBefore("\n}")
        assertTrue(copy.contains("setPrimaryClip") && copy.contains("team.sopa.boar.ui.Toasts.show(copied)"))
    }

    @Test fun `no core team section (adam, 12 Dec)`() {
        for (gone in listOf("native.about.teamTitle", "private val TEAM", "private fun TeamRow(")) assertFalse(gone, about.contains(gone))
        for (d in listOf("values", "values-pt")) assertFalse(d, res(d).contains("name=\"native_about_teamTitle\""))
    }

    @Test fun `a credit's name keeps its width next to a long licence list (Crypto, 12 Dec)`() {
        val credits = about.substringAfter("private fun Credits(").substringBefore("\n}\n")
        // The licence wraps under its share of the row; the name never squeezes to one letter a line.
        assertTrue(credits.contains("Text(name, style = Boar.type.subtext.copy(fontSize = 13.5.sp), color = c.textPrimary, modifier = Modifier.weight(1f))"))
        assertTrue(credits.contains("Text(license, style = Boar.type.subtext.copy(fontSize = 13.5.sp), color = c.textSecondary, textAlign = androidx.compose.ui.text.style.TextAlign.End, modifier = Modifier.widthIn(max = cap))"))
        // CodeRabbit, PR 193: at most half the row, so a narrow screen with large text keeps room for the name.
        assertTrue(credits.contains("val cap = minOf(maxWidth / 2, 160.dp)"))
    }

    @Test fun `the version block copies the bug report, and plugins have their own section`() {
        val top = about.substringAfter("private fun Top(").substringBefore("private fun Hairline(")
        assertTrue(top.contains("onLongClick = { copy(ctx, report, copied) }") && top.contains("LabHooks.enabledLabs()"))
        assertTrue(debug.contains("Plugins (") && debug.contains("Device: "))
        val plugins = about.substringAfter("private fun PluginsRow(").substringBefore("\n}")
        assertTrue(plugins.contains("native.about.noPlugins") && plugins.contains("native.about.plugins\", \"count\" to labs.size"))
    }

    @Test fun `claims and strings, English and Portuguese`() {
        val keys = listOf("section_what", "section_privacy", "section_measure", "section_links", "section_plugins", "section_credits",
            "privacy_model", "privacy_modelNote", "privacy_offline", "privacy_offlineNote", "privacy_connection", "privacy_connectionNote",
            "measure_receipt", "measure_receiptNote", "measure_eval", "measure_evalNote", "measure_budget", "measure_budgetNote",
            "sourceTitle", "sourceNote", "versionHold", "copyAddress", "siteTitle", "packsTitle", "packsBody")
        for (d in listOf("values", "values-pt")) {
            val s = res(d)
            for (k in keys) assertTrue("$d $k", s.contains("name=\"native_about_$k\""))
            for (gone in listOf("post_why", "post_offline", "post_receipt", "post_budget", "post_open", "post_packs", "post_team", "teamBody", "siteBody", "airGappedBody"))
                assertFalse("$d $gone", s.contains("name=\"native_about_$gone\""))
            assertFalse(d, s.contains("native_aboutScreen_benchmarkBody") || s.contains("[CHECK]"))
            assertEquals(d, 1, Regex("name=\"native_about_privacy_connectionNote\"[^>]*>[^<]*(evaluation results|resultados de avaliação)").findAll(s).count())
        }
        assertTrue(res("values").contains("No server receives your questions") && res("values").contains("Model Catalog, Models Evaluation"))
        val pt = java.io.File("../app/src/main/res/values-pt/strings.xml").readText()
        assertFalse(pt.contains("Build de release"))
    }
}
