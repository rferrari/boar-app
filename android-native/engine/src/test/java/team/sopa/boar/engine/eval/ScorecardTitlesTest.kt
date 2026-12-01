package team.sopa.boar.engine.eval

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.eval.BenchPresetsTest.Companion.topics

/** Wizard spec step 2: scorecard lines carry the topic's title; a topic the app no longer has reads "Older questions". */
class ScorecardTitlesTest {
    private fun row(topic: String, q: String) = JsonObject(mapOf("topic" to JsonPrimitive(topic), "queryId" to JsonPrimitive(q),
        "modelId" to JsonPrimitive("m"), "outcome" to JsonPrimitive("success"), "style" to JsonPrimitive("succinct")))

    @Test fun `a line has its topic's titles, and an old topic has none`() {
        val card = Scorecard.of(listOf(row("quick", "quick-1"), row("vitalik", "vitalik-zuzalu")), topics)
        val quick = card.topics.first { it.topic == "quick" }
        assertEquals(topics.getValue("quick").title, quick.title)
        assertEquals(topics.getValue("quick").titlePt, quick.titlePt)
        assertNull(card.topics.first { it.topic == "vitalik" }.title)
    }

    @Test fun `the page shows the title, or Older questions`() {
        val screen = java.io.File("../app/src/main/java/team/sopa/boar/ui/eval/EvaluationScreen.kt").readText()
        assertTrue(screen.contains("(if (pt) line.titlePt else null) ?: line.title ?: t(\"native.eval.olderQuestions\")"))
        for ((d, want) in listOf("values" to "Older questions", "values-pt" to "Perguntas antigas")) {
            val x = java.io.File("../app/src/main/res/$d/strings_native.xml").readText()
            assertTrue(d, x.contains("name=\"native_eval_olderQuestions\" formatted=\"false\">$want<"))
        }
    }
}
