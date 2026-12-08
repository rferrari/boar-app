package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Test
import team.sopa.boar.engine.Sampling

/** adam, 2 Dec: "lower model temperature from 0.7 to temp 0.3". Answers sample at 0.3, from one constant. */
class AnswerTemperatureTest {
    @Test fun `answers sample at 0_3 by default`() {
        assertEquals(0.3f, Sampling.ANSWER_TEMPERATURE, 0f)
        assertEquals(Sampling.ANSWER_TEMPERATURE, Sampling().temperature, 0f)
    }
    // The answer paths read the level in use since Dec 8: AnswerCreativityTest.
}
