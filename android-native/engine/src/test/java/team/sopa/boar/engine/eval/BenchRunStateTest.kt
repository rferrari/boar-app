package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchRunStateTest {
    @Test fun `a running run has no header, so last line N ago stays`() {
        assertNull(BenchRunState("running", completed = 12, total = 60).header())
        assertNull(BenchRunState("accepted", total = 60).header())
        assertFalse(BenchRunState("running", completed = 12, total = 60).ended)
    }

    @Test fun `a done run reads Finished with its count and time`() {
        val s = BenchRunState("done", completed = 60, total = 60, endedAt = "14 02")
        assertTrue(s.finished)
        assertEquals("● Finished · 60/60 · 14 02", s.header())
    }

    @Test fun `failures show after a finished run`() {
        assertEquals("● Finished · 60/60 · 14 02 · 3 failed", BenchRunState("done", 60, 60, failures = 3, endedAt = "14 02").header())
    }

    @Test fun `a run that failed reads Stopped with its reason`() {
        assertEquals("● Stopped · 41/60 · out of memory", BenchRunState("failed", 41, 60, error = "out of memory\nat x").header())
    }

    @Test fun `a cancelled run reads Stopped, not Finished`() {
        val s = BenchRunState("done", 41, 60, stopped = true, endedAt = "14 02")
        assertFalse(s.finished)
        assertEquals("● Stopped · 41/60 · stopped · 14 02", s.header())
    }

    // adam, 30 Nov: "i miss a progress bar there".
    @Test fun `the bar shows answers done of the run, and its line says how many`() {
        val s = BenchRunState("running", completed = 12, total = 60)
        assertEquals(0.2f, s.progress!!, 0.0001f)
        assertEquals("12/60 · 20%", s.progressLine())
    }

    @Test fun `no total yet means no bar`() {
        assertNull(BenchRunState("accepted").progress)
        assertNull(BenchRunState("accepted").progressLine())
    }

    // adam, 1 Dec: show what the run uses, read-only, in words a user can follow.
    @Test fun `the run's engine setup reads as one plain line`() {
        val p = team.sopa.boar.engine.EngineParams(nCtx = 4096, nBatch = 512, threads = 4, cpus = "4-7")
        assertEquals("Auto · 4 threads on cores 4-7 · context 4096 · prompt batch 512 · KV cache F16 · flash attention AUTO",
            BenchRunState.setupLine(p, auto = true))
        assertEquals("Custom · 2 threads on any core · context 2048 · prompt batch 128 · KV cache F16 · flash attention AUTO",
            BenchRunState.setupLine(team.sopa.boar.engine.EngineParams(nCtx = 2048, nBatch = 128, threads = 2), auto = false))
    }
}
