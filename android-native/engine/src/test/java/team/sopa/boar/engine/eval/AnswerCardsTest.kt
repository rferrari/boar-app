package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Test
import team.sopa.boar.engine.eval.Scorecard.Verdict

/** adam's approved answer cards (30 Nov, files/settings-mockup/eval-answer-cards.html). */
class AnswerCardsTest {
    private fun line(topic: String) = Scorecard.TopicLine(topic, 0, 0, 0, 0)
    private fun row(q: String, topic: String, model: String, pass: String, v: Verdict) = Scorecard.RowResult(q, topic, model, pass, v, emptyList(), "")

    @Test fun `sources show once each, in the order retrieved`() {
        assertEquals(listOf("Brazil", "Electrical systems", "Mains electricity"),
            AnswerCards.chips(listOf("Brazil", "Electrical systems", "Mains electricity", " Mains electricity", "brazil", "")))
    }

    @Test fun `answers group by model and style, in run order, by topic inside, with the group's counts`() {
        val rows = listOf(
            row("a", "health", "qwen", "detailed", Verdict.PASS),
            row("b", "quick", "qwen", "detailed", Verdict.FAIL),
            row("c", "quick", "lfm", "detailed", Verdict.KNOWN),
            row("d", "health", "qwen", "detailed", Verdict.KNOWN),
            row("e", "quick", "qwen", "succinct", Verdict.TO_READ),
        )
        val card = Scorecard.Card(listOf(line("quick"), line("health")), emptyList(), rows)
        val groups = AnswerCards.groups(card)
        assertEquals(listOf("qwen" to "detailed", "lfm" to "detailed", "qwen" to "succinct"), groups.map { it.modelId to it.pass })
        // Topics in the scorecard's order (quick, then health), each answer keeping its place in the run.
        assertEquals(listOf(1, 0, 3), groups[0].places)
        assertEquals(Triple(1, 1, 1), Triple(groups[0].passed, groups[0].failed, groups[0].known))
        assertEquals(listOf(2), groups[1].places)
        assertEquals(Triple(0, 0, 1), Triple(groups[1].passed, groups[1].failed, groups[1].known))
        assertEquals(listOf(4), groups[2].places)
    }
}
