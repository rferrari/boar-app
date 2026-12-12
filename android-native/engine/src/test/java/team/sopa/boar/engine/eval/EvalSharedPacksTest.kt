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
    }

    @Test fun `the run takes the app's packs before it borrows one and gives them back when its search closes`() {
        val body = section(runner, "private suspend fun openRetrieval(")
        val take = body.indexOf("services.takePacksForEval()")
        assertTrue(take in 0 until body.indexOf("services.sharedWikiPack(f, sha)"))
        assertTrue(body.contains("after = { emptyKb?.delete(); services.returnPacksFromEval() })"))
        val failed = body.substringAfter("if (!handedOver) {")
        assertTrue(failed.contains("closeables.forEach { runCatching { it.close() } }"))
        assertTrue(failed.contains("embedderOpened?.let { runCatching { it.close() } }"))
        assertTrue(failed.contains("services.returnPacksFromEval()"))
        assertTrue(body.contains("runCatching { services.sharedWikiPack(f, sha) }.getOrNull()"))
        assertTrue(section(services, "fun reloadPacks() {").contains("if (evalLeases > 0) openPacks?.let { retiredPacks += it }"))
        assertTrue(section(services, "@Synchronized fun returnPacksFromEval() {").contains("retiredPacks.forEach(::closePack)"))
    }

    @Test fun `a run that fails before its own try still closes its search`() {
        val marker = "// The search (and the app's packs it holds) closes even when the run fails before its own try below."
        assertTrue(runner.contains(marker))
        val guard = runner.substringAfter(marker).substringBefore("        try {\n            run@")
        assertTrue(guard.contains("listener.onStart(runId)"))
        assertTrue(guard.contains("retrieval?.close()\n            throw e"))
    }

    @Test fun `the runner reads the app's Portuguese names, never the asset again`() {
        val body = section(runner, "private suspend fun openRetrieval(")
        assertTrue(body.contains("services.lexicon"))
        assertFalse(body.contains("assets.open(\"lexicon/pt-en.json\")"))
    }

    @Test fun `a failed read of the Portuguese names is tried again, not kept as no names`() {
        assertTrue(services.contains("@Volatile private var loadedLexicon: Map<String, String>? = null"))
        assertTrue(services.contains(".getOrNull()?.also { loadedLexicon = it } ?: emptyMap()"))
        assertFalse(services.contains("val lexicon: Map<String, String> by lazy"))
    }

    @Test fun `the app shares a pack only when it was opened for the same search model`() {
        val body = section(services, "fun sharedWikiPack(file: File, searchSha: String): WikiPack? {")
        assertTrue(body.contains("if (searchSha != embeddingSha) return null"))
        assertTrue(section(services, "fun reloadPacks() {").contains("openWikiFiles = emptyMap()"))
        assertTrue(services.contains("@Synchronized fun sharedWikiPack("))
    }
}
