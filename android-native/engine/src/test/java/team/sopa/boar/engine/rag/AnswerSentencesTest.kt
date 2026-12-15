package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The 2.3 search gate (Dec 15, PT 29 questions on the Encyclopedia pack): with 4 sentences per passage an answer sent
 * about 360 to 550 of its 700 tokens, and the trim dropped the key fact for 5 questions. 6 sentences per passage gave
 * 16 of 26 instead of 14, with every held-out set up or level; 8 gave nothing more.
 */
class AnswerSentencesTest {
    private val query = "Amazon river length"
    private val text = (1..9).joinToString(" ") { "The Amazon river length was measured in survey $it." }

    @Test fun `an answer keeps up to 6 sentences of one passage`() {
        val kept = Compress.forAnswer(query, listOf(Chunk("c1", "d1", "Amazon River", text)), "explanation").chunks.single().body
        assertEquals(kept, 6, Regex("survey \\d").findAll(kept).count())
    }

}
