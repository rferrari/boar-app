package team.sopa.boar.engine.eval

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The search model bench ("embedBench", debug builds only): its request object, the questions, the summary, the output fields. */
class EmbedBenchTest {
    private fun cfg(json: String) = EmbedBench.parseConfig(Json.parseToJsonElement(json))

    private fun refused(json: String, field: String) {
        val e = runCatching { cfg(json) }.exceptionOrNull()
        assertTrue("$json -> $e", e is EvalRequestException && e.message.orEmpty().contains("\"$field\""))
    }

    @Test fun `an empty object is the app's search model, two threads, every passage, no search`() {
        val c = cfg("{}")
        assertEquals(EmbedBench.DEFAULT_MODEL, c.model)
        assertEquals(2, c.threads)
        assertNull(c.limit); assertNull(c.pack)
        assertEquals(EmbedBench.DEFAULT_QUESTIONS, c.questions)
    }

    @Test fun `every field is read`() {
        val c = cfg("""{"model":"embedding-test/embedding.gguf","threads":4,"limit":300,"pack":"et-l4-granite","questions":"embedding-test/q2.json"}""")
        assertEquals(EmbedBench.Config("embedding-test/embedding.gguf", 4, 300, "et-l4-granite", "embedding-test/q2.json"), c)
    }

    @Test fun `paths stay under files and bad values are refused by name`() {
        refused("""{"model":"../shared_prefs/x.gguf"}""", "model")
        refused("""{"model":"/data/local/tmp/x.gguf"}""", "model")
        refused("""{"model":"models/embedding.bin"}""", "model")
        refused("""{"model":"models//embedding.gguf"}""", "model")
        refused("""{"questions":"embedding-test/../../x.json"}""", "questions")
        refused("""{"threads":0}""", "threads")
        refused("""{"threads":"2"}""", "threads")
        refused("""{"limit":-1}""", "limit")
        refused("""{"pack":"corpus/et-l4"}""", "pack")
        refused("""{"model":3}""", "model")
        refused("""{"modle":"x.gguf"}""", "modle")
        assertFalse(EmbedBench.safeRelativePath(""))
        assertTrue(EmbedBench.safeRelativePath("embedding-test/embedding.gguf"))
    }

    @Test fun `the questions file gives each question in English then Portuguese`() {
        val qs = EmbedBench.questions("""{"version":1,"questions":[{"id":"q01","title":"Photosynthesis","en":"How do plants eat light?","pt":"Como as plantas comem luz?"},
            {"id":"q02","title":"Vaccine","en":"What does a vaccine do?","pt":"O que faz uma vacina?"}]}""")
        assertEquals(listOf("q01" to "en", "q01" to "pt", "q02" to "en", "q02" to "pt"), qs.map { it.id to it.lang })
        assertEquals("Como as plantas comem luz?", qs[1].text)
        assertEquals("Vaccine", qs[3].title)
        val bad = runCatching { EmbedBench.questions("""{"questions":[{"id":"q","title":"T","en":"E"}]}""") }.exceptionOrNull()
        assertTrue(bad?.message.orEmpty(), bad is IllegalArgumentException && bad.message!!.contains("\"pt\""))
    }

    @Test fun `the shipped test questions parse, 40 in each language`() {
        val qs = EmbedBench.questions(File("src/test/resources/embedding-test/questions.v1.json").readText())
        assertEquals(40, qs.count { it.lang == "en" })
        assertEquals(40, qs.count { it.lang == "pt" })
    }

    @Test fun `the summary counts recall at 4 per language with median times`() {
        val rows = listOf(
            EmbedBench.SearchRow("q1", "en", appHit = true, meaningHit = true, appMs = 10.0, meaningMs = 100.0),
            EmbedBench.SearchRow("q2", "en", appHit = false, meaningHit = true, appMs = 30.0, meaningMs = 300.0),
            EmbedBench.SearchRow("q1", "pt", appHit = false, meaningHit = false, appMs = 20.0, meaningMs = 200.0),
        )
        val s = EmbedBench.summary(listOf(5.0, 1.0, 3.0), listOf(40.0, 10.0), rows)
        assertEquals(3.0, s["queryEmbedMedianMs"])
        assertEquals(25.0, s["passageEmbedMedianMs"])
        @Suppress("UNCHECKED_CAST") val recall = s["recallAt4"] as Map<String, Map<String, Any?>>
        assertEquals(listOf("en", "pt"), recall.keys.toList())
        assertEquals(mapOf("app" to 1, "meaning" to 2, "of" to 2, "appMedianMs" to 20.0, "meaningMedianMs" to 200.0), recall["en"])
        assertEquals(0, recall["pt"]!!["app"])
        // Nothing measured: nothing said.
        assertEquals(emptyMap<String, Any?>(), EmbedBench.summary(emptyList(), emptyList(), emptyList()))
        assertNull(EmbedBench.median(emptyList()))
    }

    @Test fun `the output fields are the ones the runner writes, in order`() {
        val runner = File("../app/src/main/java/team/sopa/boar/eval/DeviceEvalRunner.kt").readText()
        val marker = "private suspend fun runEmbedBench("
        assertTrue(runner.contains(marker))
        val body = runner.substringAfter(marker).substringBefore("\n    }\n")
        val written = Regex("""out\["([A-Za-z0-9]+)"\]""").findAll(body).map { it.groupValues[1] }.distinct().toList()
        assertEquals(EmbedBench.OUTPUT_FIELDS, written)
        // And the guide lists every one.
        val guide = File("../../docs/DEVICE_EVALUATION.md").readText()
        for (f in EmbedBench.OUTPUT_FIELDS) assertTrue(f, guide.contains("`$f`"))
    }
}
