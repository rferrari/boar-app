package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The named-title gate per pack size: 0.5 from a million articles up (as before), 0.15 at core size and below. */
class NamedGatePolicyTest {
    @Test fun `full-Wikipedia packs keep 0_5`() {
        assertEquals(WikiPackText.NAMED_MIN_SHARE, WikiPackText.namedMinShare(1_000_000), 0.0)
        assertEquals(WikiPackText.NAMED_MIN_SHARE, WikiPackText.namedMinShare(6_900_000), 0.0)
        assertEquals(0.5, WikiPackText.NAMED_MIN_SHARE, 0.0)
    }

    @Test fun `core-size and topic packs use the small gate`() {
        assertEquals(0.15, WikiPackText.namedMinShare(49_156), 0.0)
        assertEquals(0.15, WikiPackText.namedMinShare(3_000), 0.0)
    }

    @Test fun `the gate grows with the pack's size in between`() {
        val sizes = listOf(50_000L, 100_000L, 200_000L, 500_000L, 999_999L)
        val gates = sizes.map { WikiPackText.namedMinShare(it) }
        assertTrue(gates.toString(), gates.zipWithNext().all { (a, b) -> b > a })
        assertTrue(gates.toString(), gates.drop(1).all { it > 0.15 && it < 0.5 })
    }

    @Test fun `a gate set by hand wins over the pack's size`() {
        val pack = WikiPackGateTest.packOf(49_156, "byhand")
        pack.tuning = pack.tuning.copy(namedMinShare = 0.5)
        assertTrue(pack.search(WikiPackGateTest.QUESTION).none { it.via == "title" })
    }
}
