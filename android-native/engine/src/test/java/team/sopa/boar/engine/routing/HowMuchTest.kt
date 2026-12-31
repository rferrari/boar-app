package team.sopa.boar.engine.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "How much is my car insurance deductible?" was taken as a sum, so nothing was searched (desktop, 31 Dec). */
class HowMuchTest {
    @Test fun `how much is something is arithmetic only with a number`() {
        for (q in listOf("How much is my car insurance deductible?", "According to my health plan file, how much is a dentist visit?", "How much is a light year?"))
            assertTrue(q, !Classify.isRetrievalIrrelevant(Classify.classifyTask(q)))
        for (q in listOf("how much is 12 * 7", "How much is 20 percent of 300?", "How much is two plus two?")) assertEquals(q, TaskType.CALCULATE, Classify.classifyTask(q))
    }
}
