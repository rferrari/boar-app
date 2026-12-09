package team.sopa.boar.engine.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.time.LocalDate

/**
 * adam on the F3 (Dec 3): the first answer showed "Guardião Solar", not the mascot. Since Dec 8 the Solar Guardian needs
 * 10 answers with sources, and one event unlocks one boar, so a first answer with sources shows the mascot alone.
 */
class FirstAnswerUnlockTest {
    @Test fun `a first answer with sources unlocks the mascot alone`() {
        val day = LocalDate.of(2026, 12, 3)
        val before = Vault.apply(Vault.State(), Vault.Facts(), day, 0L).first
        val (after, fresh) = Vault.apply(before, before.facts.copy(answers = 1, sourcedAnswers = 1), day, 1L)
        assertEquals(listOf("mascot"), fresh)
        assertFalse("guardian" in after.unlocked)
    }
}
