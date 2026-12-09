package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * BOAR 2.3 item C: the chat sends the search's best passage whole when it fits the answer's budget, and compresses the
 * others into what is left. Compress kept only sentences sharing a word with the question, and the key fact's sentence
 * often shares none. Desktop measurement (phase1-20261209, arm whole1): every key fact in the prompt 14 → 16 of 26.
 */
class TopPassageWholeTest {
    private fun chunk(id: String, title: String, body: String) = Chunk(chunkId = id, docId = id, title = title, body = body)

    private val q = "How do monsoons form?"
    private val top = chunk(
        "a", "Monsoon",
        "A monsoon is a seasonal change in wind direction and rainfall. The land heats faster than the sea in summer, because " +
            "soil and rock hold less heat than deep water does. Warm air rises over the hot land and leaves low pressure behind it. " +
            "Moist air then flows in from the ocean to replace it, carrying water picked up over thousands of kilometres. " +
            "As that air climbs over hills and mountains it cools, and the water falls as heavy rain for weeks or months. " +
            "In winter the pattern turns around: the land cools first and dry air blows out towards the sea.",
    )
    private val other = chunk(
        "b", "Rice",
        "Rice is grown in flooded fields. Monsoons decide the planting dates. Farmers sow before the rains. " +
            "Rice is the staple food of Asia. It needs warm weather. Harvests come in autumn.",
    )

    @Test fun `the best passage is sent whole when it fits`() {
        assertTrue("today's Compress cuts it", Compress.forAnswer(q, listOf(top, other), "explanation").chunks.first().body != top.body)
        val r = Compress.forAnswerTopWhole(q, listOf(top, other), "explanation")
        assertEquals(top.body, r.chunks.first().body)
        assertEquals("a", r.chunks.first().chunkId)
    }

    @Test fun `the others are compressed into what is left`() {
        val r = Compress.forAnswerTopWhole(q, listOf(top, other), "explanation")
        val rest = Compress.compress(q, listOf(other), tokenBudget = Compress.FAST_OTHER_TOKENS - Compress.approxTokens("${top.title}\n${top.body}"))
        assertEquals(rest.chunks.map { it.body }, r.chunks.drop(1).map { it.body })
        assertEquals(listOf(0, 1), r.keptIndices)
    }

    @Test fun `the prompt stays within the budget`() {
        val r = Compress.forAnswerTopWhole(q, listOf(top, other), "lookup")
        assertTrue(r.tokensAfter.toString(), r.tokensAfter <= Compress.FAST_LOOKUP_TOKENS)
    }

    @Test fun `a best passage over the budget is compressed as before`() {
        val long = top.copy(body = List(200) { "Sentence $it about the monsoon wind and rain." }.joinToString(" "))
        assertEquals(Compress.forAnswer(q, listOf(long, other), "lookup"), Compress.forAnswerTopWhole(q, listOf(long, other), "lookup"))
    }

    @Test fun `no passages, nothing sent`() {
        assertEquals(0, Compress.forAnswerTopWhole(q, emptyList(), "lookup").chunks.size)
    }
}
