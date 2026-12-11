package team.sopa.boar.engine.eval

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The eval runner searches through the app's own open packs and Portuguese names, not a second copy: two copies of every
 * pack and of the 173k names filled the 256 MB heap on the F3 with the English and Portuguese packs installed (Dec 11).
 * Source scans, as the app can't run here.
 */
class EvalSharedPacksTest {
    private val app = File("../app/src/main/java/team/sopa/boar")
    private val runner = File(app, "eval/DeviceEvalRunner.kt").readText()
    private val services = File(app, "app/BoarServices.kt").readText()

    private fun section(text: String, marker: String): String {
        assertTrue("missing: $marker", text.contains(marker))
        return text.substringAfter(marker).substringBefore("\n    }\n")
    }

    @Test fun `the runner takes the app's open pack before opening its own`() {
        val body = section(runner, "private suspend fun openRetrieval(")
        val shared = body.indexOf("services.sharedWikiPack(f, sha)")
        assertTrue(shared >= 0)
        assertTrue(shared < body.indexOf("WikiPack.open("))
        assertTrue(body.indexOf("services.awaitSearchWarmUp()") in 0 until shared)
    }

    @Test fun `the runner reads the app's Portuguese names, never the asset again`() {
        val body = section(runner, "private suspend fun openRetrieval(")
        assertTrue(body.contains("services.lexicon"))
        assertFalse(body.contains("assets.open(\"lexicon/pt-en.json\")"))
    }

    @Test fun `the app shares a pack only when it was opened for the same search model`() {
        val body = section(services, "fun sharedWikiPack(file: File, searchSha: String): WikiPack? {")
        assertTrue(body.contains("if (searchSha != embeddingSha) return null"))
        assertTrue(section(services, "fun reloadPacks() {").contains("openWikiFiles = emptyMap()"))
    }
}
