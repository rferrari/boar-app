package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.Sampling
import java.io.File

/** adam, 2 Dec: "lower model temperature from 0.7 to temp 0.3". Answers sample at 0.3, from one constant. */
class AnswerTemperatureTest {
    @Test fun `answers sample at 0_3 by default`() {
        assertEquals(0.3f, Sampling.ANSWER_TEMPERATURE, 0f)
        assertEquals(Sampling.ANSWER_TEMPERATURE, Sampling().temperature, 0f)
    }

    @Test fun `the answer paths use the shared constant, none keeps 0_7`() {
        val dir = File("src/main/java/team/sopa/boar/engine/answer")
        for (name in listOf("AnswerPipeline.kt", "StagedAnswer.kt", "PlanExecutor.kt")) {
            val s = File(dir, name).also { assertTrue("$name exists", it.isFile) }.readText()
            assertTrue(name, s.contains("Sampling.ANSWER_TEMPERATURE"))
            assertFalse(name, s.contains("0.7f"))
        }
    }
}
