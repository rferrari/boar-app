package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The desktop runner's BOAR_DESKTOP_ARM: the app's path unless an arm is named; a request's searchArm S1 is honoured. */
class DesktopRunnerArmTest {
    @Test fun `no arm named runs the app's path`() {
        assertEquals("A", DesktopRunner.arm(null, null))
        assertEquals("A", DesktopRunner.arm("  ", "D"))
    }

    @Test fun `a request's Read more sources arm is used when the environment names none`() {
        assertEquals("S1-1000", DesktopRunner.arm(null, "S1-1000"))
        assertEquals("D", DesktopRunner.arm("d", "S1-1000"))
    }

    @Test fun `arm names are matched in any case`() {
        assertEquals("S1-1000", DesktopRunner.arm("s1-1000", null))
        assertEquals("N-1000", DesktopRunner.arm("n-1000", null))
        assertEquals("N", DesktopRunner.arm("N", null))
    }

    @Test fun `a dropped experiment is refused, not run as the app`() {
        for (old in listOf("B", "C", "E", "H", "S1-1500", "S2", "S3")) assertThrows(IllegalStateException::class.java) { DesktopRunner.arm(old, null) }
    }
}
