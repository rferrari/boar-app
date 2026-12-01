package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Test

/** Back on the evaluation run screen (adam, 30 Nov: "the back button doesn't work while running"). */
class RunBackTest {
    @Test fun `while a run goes, Back stays and says to stop first`() {
        assertEquals(RunBack.Action.STOP_FIRST, RunBack.onBack(running = true))
    }

    @Test fun `after Stop or when the run ends, Back leaves`() {
        assertEquals(RunBack.Action.LEAVE, RunBack.onBack(running = false))
    }
}
