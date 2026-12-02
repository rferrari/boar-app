package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** adam, 1 Dec: a bench request's "searchArm" (D or S1-1000) overrides the sources the app would read; the rows say which ran. */
class SearchArmRequestTest {
    @Test fun `a request names D or S1-1000, anything else fails, and none leaves the run as before`() {
        assertEquals("S1-1000", DeviceEval.parseRequest("""{"requestId":"a1","models":["ling"],"searchArm":"S1-1000"}""").searchArm)
        assertEquals("D", DeviceEval.parseRequest("""{"requestId":"a2","models":["ling"],"searchArm":"D"}""").searchArm)
        assertNull(DeviceEval.parseRequest("""{"requestId":"a3","models":["ling"]}""").searchArm)
        val bad = runCatching { DeviceEval.parseRequest("""{"requestId":"a4","searchArm":"S2"}""") }.exceptionOrNull()
        assertTrue(bad?.message.orEmpty(), bad?.message?.contains("\"searchArm\" must be one of D, S1-1000") == true)
    }

    @Test fun `the runner passes it on, and every answer's row says which sources it read`() {
        val runner = java.io.File("../app/src/main/java/team/sopa/boar/eval/DeviceEvalRunner.kt").readText()
        assertTrue(runner.contains("searchArm = request.searchArm)"))
        // The app's choice unless the request overrides it: the switch on a 12 GB phone, Deep Research there.
        assertTrue(runner.contains("services.settings.readMoreSources"))
        assertTrue(runner.contains("searchArm ?: team.sopa.boar.engine.answer.SearchArm.forChat(readMore, totalRam, contextSize)"))
        assertTrue(runner.contains("searchArm ?: team.sopa.boar.engine.answer.SearchArm.forDeepResearch(totalRam, contextSize)"))
        for (row in listOf("private suspend fun deepRow(", "private suspend fun answerRow(", "private suspend fun stagedRow(")) {
            assertTrue(row, runner.contains(row))
            val body = runner.substringAfter(row).substringBefore("\n    private ")
            assertTrue(row, body.contains("\"searchArm\" to arm"))
        }
    }
}
