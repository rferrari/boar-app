package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The debug bench tools are debug-build only (BuildConfig.DEBUG is true in debug and devtest, false in release): every
 * entry point checks it before doing anything, so a release build never reaches them, even over adb, and never reads
 * files/embedding-test/. Source scans, as the app can't run here.
 */
class DebugBenchGateTest {
    private val app = File("../app/src/main/java/team/sopa/boar")
    private fun src(path: String) = File(app, path).readText()
    private val runner = src("eval/DeviceEvalRunner.kt")
    private val gate = "team.sopa.boar.BuildConfig.DEBUG"

    /** The text of the function or block that starts with [marker], up to its closing brace at [indent]. */
    private fun section(text: String, marker: String, indent: String = "    "): String {
        assertTrue("missing: $marker", text.contains(marker))
        return text.substringAfter(marker).substringBefore("\n$indent}\n")
    }

    @Test fun `a release build refuses every debug field before the request runs`() {
        val body = section(runner, "private suspend fun runRequest(request: EvalRequest) {")
        val check = "if (debugOnly.isNotEmpty() && !$gate) {"
        assertTrue(body.contains("val debugOnly = DeviceEval.debugOnlyFields(request)"))
        assertTrue(body.contains(check))
        val refusal = body.substringAfter(check).substringBefore("\n        }\n")
        assertTrue(refusal.contains("\"state\" to \"failed\"") && refusal.contains("are for debug builds only"))
        assertTrue(refusal.trimEnd().endsWith("return"))
        // The check comes first: before embedBench, the installed models and the run.
        val at = body.indexOf(check)
        for (later in listOf("request.embedBench", "installedModels()", "BenchSearch(", "packProblem(", "runConfigs(")) {
            assertTrue(later, body.contains(later) && body.indexOf(later) > at)
        }
        assertEquals(1, Regex("""runEmbedBench\(""").findAll(body).count())
    }

    @Test fun `debugOnlyFields names every debug field of a request`() {
        val all = DeviceEval.parseRequest("""{"requestId":"r","retrieval":"meaning-all","packs":["p"],"knowledgeBase":false,
            "pipeline":"legacy","questions":[{"id":"q","query":"Q?","expectedKbTitles":["T"]}]}""")
        assertEquals(setOf("retrieval", "packs", "knowledgeBase", "expectedKbTitles"), DeviceEval.debugOnlyFields(all).toSet())
        assertEquals(listOf("embedBench"), DeviceEval.debugOnlyFields(DeviceEval.parseRequest("""{"requestId":"r","embedBench":{}}""")))
        // Every EvalRequest field documented as debug-only is one debugOnlyFields checks.
        val request = File("src/main/java/team/sopa/boar/engine/eval/DeviceEval.kt").readText()
        val fields = section(request, "data class EvalRequest(", "")
        val debugFields = Regex("""Debug builds only[^/]*?\*/\s*val (\w+)""").findAll(fields).map { it.groupValues[1] }.toList()
        assertEquals(listOf("packs", "knowledgeBase", "embedBench"), debugFields)
        val names = section(request, "fun debugOnlyFields(r: EvalRequest): List<String> = listOfNotNull(", "    ")
        for (f in debugFields) assertTrue(f, names.contains("r.$f != null"))
    }

    @Test fun `embedBench checks the build again before it loads anything`() {
        val body = section(runner, "private suspend fun runEmbedBench(requestId: String, cfg: EmbedBench.Config) = withContext(Dispatchers.IO) {")
        val first = body.lines().map { it.trim() }.first { it.isNotEmpty() }
        assertEquals("check($gate) { \"embedBench is for debug builds only\" }", first)
    }

    @Test fun `the timings probe exists only in a debug build, and without it the search is the retriever as before`() {
        val open = section(runner, "private suspend fun openRetrieval(")
        assertTrue(open.contains("val probe = if ($gate) SearchProbe() else null"))
        // The rows' search runs the stages around raw(), and raw() is the retriever as before without the probe.
        val search = section(runner, "private fun raw(query: String, k: Int, params: team.sopa.boar.engine.rag.RetrievalParams, ownPlace: Int)", "        ")
        // The rest of the signature's line, then the body's first line.
        val first = search.lines().drop(1).map { it.trim() }.first { it.isNotEmpty() }
        assertEquals("val p = probe ?: return retriever.retrieve(query, k, params = params, ownPlace = ownPlace)", first)
        val fields = section(runner, "fun probeFields(): List<Pair<String, kotlinx.serialization.json.JsonElement>> {", "        ")
        assertTrue(fields.trim().startsWith("val p = probe ?: return emptyList()"))
        // Every row's search goes through it; the retriever is never called around it.
        assertEquals(0, Regex("""retrieval\?\.retriever\?\.retrieve\(""").findAll(runner).count())
    }

    @Test fun `only the switch reads files embedding-test, and only in a debug build`() {
        val switch = src("app/EmbeddingTestSwitch.kt")
        val file = section(switch, "fun file(filesDir: File): File? =", "")
        assertTrue(file.trim().startsWith("if ($gate) File(filesDir, PATH).takeIf { it.isFile } else null"))
        assertTrue(switch.contains("const val PATH = \"embedding-test/embedding.gguf\""))
        // The chat and the bench take the file from the switch, nowhere else.
        val services = src("app/BoarServices.kt")
        assertTrue(services.contains("private val testEmbedder: File? = EmbeddingTestSwitch.file(files)"))
        assertTrue(runner.contains("team.sopa.boar.app.EmbeddingTestSwitch.file(files)?.let"))
        // No other app code names the folder (comments may; a string literal may not). The embedBench questions' default
        // path (EmbedBench.DEFAULT_QUESTIONS) is read only after runEmbedBench's own check.
        val others = app.walkTopDown().filter { it.extension == "kt" && it.name != "EmbeddingTestSwitch.kt" }
            .filter { it.readText().contains("\"embedding-test") }.map { it.name }.toList()
        assertEquals(emptyList<String>(), others)
    }

    @Test fun `no screen reaches the debug tools - adb requests only`() {
        val screens = app.walkTopDown().filter { it.extension == "kt" && it.name != "DeviceEvalRunner.kt" }.map { it.name to it.readText() }.toList()
        for (word in listOf("embedBench", "EmbedBench", "MeaningScan", "BenchSearch", "debugOnlyFields", "MEANING_ALL")) {
            assertEquals(word, emptyList<String>(), screens.filter { it.second.contains(word) }.map { it.first })
        }
    }
}
