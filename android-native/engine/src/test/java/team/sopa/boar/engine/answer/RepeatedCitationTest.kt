package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * adam on the X6 (Dec 8): LFM3-BR ended an answer "…principalmente o Aedes aegypti [1]. [1]". A marker that repeats
 * the one just before it, across a full stop or side by side, is shown once. Different numbers stay.
 */
class RepeatedCitationTest {
    @Test fun `a marker repeated after the full stop is dropped`() {
        assertEquals("Transmitida pelo Aedes aegypti [1].", AnswerText.cleanCitations("Transmitida pelo Aedes aegypti [1]. [1]", 3))
    }

    @Test fun `a marker repeated side by side is shown once`() {
        assertEquals("Causada por um vírus [2].", AnswerText.cleanCitations("Causada por um vírus [2] [2].", 3))
    }

    @Test fun `different markers stay`() {
        assertEquals("Um fato [1][2]. Outro fato [2].", AnswerText.cleanCitations("Um fato [1][2]. Outro fato [2].", 3))
        assertEquals("Um fato [1][2].", AnswerText.cleanCitations("Um fato [1]. [2]", 3))
    }

    @Test fun `a marker left after the last full stop moves inside it`() {
        assertEquals("Ela morreu em 1934 [1].", AnswerText.cleanCitations("Ela morreu em 1934. [1]", 3))
        // adam on the X6 (Dec 9): "O que é o BOAR?" ended "…no topo do menu [3]. [2]".
        assertEquals("No topo do menu [3][2].", AnswerText.cleanCitations("No topo do menu [3]. [2]", 3))
        assertEquals("Uma pergunta [1]?", AnswerText.cleanCitations("Uma pergunta? [1]", 3))
    }

    @Test fun `a repeat and a trailing marker together end with one full stop (CodeRabbit)`() {
        assertEquals("Um fato [1][2].", AnswerText.cleanCitations("Um fato [1]. [1]. [2]", 3))
    }

    @Test fun `an ellipsis or mixed marks move with the marker as one run (CodeRabbit)`() {
        assertEquals("Espera [1]...", AnswerText.cleanCitations("Espera... [1]", 3))
        assertEquals("Sério [2]?!", AnswerText.cleanCitations("Sério?! [2]", 3))
    }

    @Test fun `a marker after a full stop inside the text stays where it is`() {
        assertEquals("Primeiro fato. [1] Segundo fato [2].", AnswerText.cleanCitations("Primeiro fato. [1] Segundo fato [2].", 3))
    }

    @Test fun `the repeat inside the text is dropped too`() {
        assertEquals("Primeiro [1]. Segundo [2].", AnswerText.cleanCitations("Primeiro [1]. [1] Segundo [2].", 3))
    }

    @Test fun `a space before the full stop doesn't hide the repeat (CodeRabbit)`() {
        assertEquals("Um fato [1].", AnswerText.cleanCitations("Um fato [1] . [1]", 3))
    }

    @Test fun `the repeat takes its own full stop with it (CodeRabbit)`() {
        assertEquals("Um fato [1].", AnswerText.cleanCitations("Um fato [1]. [1].", 3))
    }
}
