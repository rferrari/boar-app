package team.sopa.boar.engine.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * adam on the F3 (Dec 3): the first answer showed "Guardião Solar", not the mascot. Both unlock on a first answer with
 * sources; they come out in Vault.RULES order, mascot first, and the app shows them in one message (TruffleVault.fresh).
 */
class FirstAnswerUnlockTest {
    @Test fun `a first answer with sources unlocks the mascot first, then the Solar Guardian`() {
        val day = LocalDate.of(2026, 12, 3)
        val before = Vault.apply(Vault.State(), Vault.Facts(), day, 0L).first
        val (_, fresh) = Vault.apply(before, before.facts.copy(answers = 1, sourcedAnswers = 1), day, 1L)
        assertEquals("mascot", fresh.first())
        assertTrue("guardian" in fresh)
        // The app keeps them together for one message.
        val vault = java.io.File("../app/src/main/java/team/sopa/boar/appearance/TruffleVault.kt").readText()
        assertTrue(vault.contains("Channel<List<String>>"))
    }
}
