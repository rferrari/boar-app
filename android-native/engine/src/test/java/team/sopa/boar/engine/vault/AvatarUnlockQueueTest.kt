package team.sopa.boar.engine.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * adam on the X6 (Dec 8): a fresh Portuguese setup's first answer unlocked five boars in one message (mascot, Solar
 * Guardian, Retrowave, Magma, Quantum). One boar per event now; the rest wait their turn, and the rules were spread out.
 */
class AvatarUnlockQueueTest {
    private val day = LocalDate.of(2026, 12, 8)

    private fun start() = Vault.apply(Vault.State(), Vault.Facts(), day, 0L).first

    private fun firstAnswer(s: Vault.State) =
        Vault.apply(s, s.facts.copy(answers = 1, sourcedAnswers = 1, portuguese = true, bestTokPerSec = 16.8), day, 1L)

    @Test fun `a fast sourced Portuguese first answer unlocks only the mascot`() {
        val (_, fresh) = firstAnswer(start())
        assertEquals(listOf("mascot"), fresh)
    }

    @Test fun `the waiting boars come one per event, Magma before Quantum`() {
        var s = firstAnswer(start()).first
        val got = mutableListOf<String>()
        repeat(4) { i ->
            val (next, fresh) = Vault.apply(s, s.facts.copy(answers = s.facts.answers + 1), day, 2L + i)
            assertTrue(fresh.size <= 1)
            got += fresh
            s = next
        }
        assertTrue("volcanic" in got)
        assertTrue("quantum" in got)
        assertTrue(got.indexOf("volcanic") < got.indexOf("quantum"))
    }

    @Test fun `a waiting boar still comes after its rule stops holding`() {
        // PIN_DARK needs an airplane day today; the boar it queued must not be lost the next day.
        var s = firstAnswer(start()).first
        s = Vault.apply(s, s.facts.copy(pinOn = true, airplaneDays = listOf(day.toString())), day, 2L).first
        var day2 = day.plusDays(5)
        repeat(8) { i -> s = Vault.apply(s, s.facts.copy(answers = s.facts.answers + 1), day2, 10L + i).first }
        assertTrue("tactical_ii" in s.unlocked)
    }

    @Test fun `the Solar Guardian needs 10 answers with sources`() {
        assertEquals(Vault.Rule.SOURCED_10, Vault.RULES["guardian"])
        assertFalse(Vault.Rule.SOURCED_10.test(Vault.Facts(sourcedAnswers = 9), day))
        assertTrue(Vault.Rule.SOURCED_10.test(Vault.Facts(sourcedAnswers = 10), day))
    }

    @Test fun `Retrowave no longer comes from asking in Portuguese`() {
        assertEquals(Vault.Rule.ANSWERS_10, Vault.RULES["retrowave"])
        assertFalse(Vault.RULES.containsValue(Vault.Rule.PORTUGUESE))
    }

    @Test fun `every rule an avatar uses has a clue in English and Portuguese`() {
        for (dir in listOf("values", "values-pt")) {
            val xml = java.io.File("../app/src/main/res/$dir/strings_native.xml").readText()
            for (rule in Vault.RULES.values.toSet()) assertTrue("$dir ${rule.name}", xml.contains("name=\"native_rule_${rule.name}\""))
        }
    }
}
