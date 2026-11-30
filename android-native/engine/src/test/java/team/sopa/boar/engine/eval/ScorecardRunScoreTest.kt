package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import team.sopa.boar.engine.eval.Scorecard.Verdict

/**
 * adam, Nov 28, on the X6 wizard: "i miss the saved runs score card ... and i would like to see the all questions grouped
 * by theme" (proposal: each saved run shows passed/checked with the trend against the previous run).
 */
class ScorecardRunScoreTest {
    private fun line(topic: String, passed: Int, checked: Int) = Scorecard.TopicLine(topic, passed, checked, 0, checked)
    private fun row(q: String, topic: String, v: Verdict) = Scorecard.RowResult(q, topic, "m", "succinct", v, emptyList(), "")
    private fun card(vararg lines: Scorecard.TopicLine, rows: List<Scorecard.RowResult> = emptyList()) = Scorecard.Card(lines.toList(), emptyList(), rows)

    @Test fun `a run's score adds its topics, and its trend compares with the run before`() {
        val now = card(line("quick", 7, 8), line("health", 3, 4))
        assertEquals(Scorecard.RunScore(10, 12, null), Scorecard.runScore(now))
        assertEquals(Scorecard.Trend.UP, Scorecard.runScore(now, card(line("quick", 5, 8), line("health", 3, 4))).trend)
        assertEquals(Scorecard.Trend.DOWN, Scorecard.runScore(now, card(line("quick", 8, 8), line("health", 4, 4))).trend)
        assertEquals(Scorecard.Trend.SAME, Scorecard.runScore(now, card(line("quick", 10, 12))).trend)
        // Nothing checked: no score to show.
        assertNull(Scorecard.runScore(card(line("cards", 0, 0))).trend)
        assertEquals(0, Scorecard.runScore(card(line("cards", 0, 0))).checked)
    }

    @Test fun `answers group by topic in the scorecard's order, each keeping its place in the run`() {
        val rows = listOf(row("a", "quick", Verdict.PASS), row("b", "health", Verdict.FAIL), row("c", "quick", Verdict.TO_READ))
        val groups = Scorecard.byTopic(card(line("quick", 1, 1), line("health", 0, 1), rows = rows))
        assertEquals(listOf("quick", "health"), groups.map { it.first.topic })
        assertEquals(listOf(0, 2), groups[0].second)
        assertEquals(listOf(1), groups[1].second)
    }
}
