package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * X6, 30 Nov (adam: "pt search fix"): "Compare a Revolução Francesa e a Revolução Industrial." found no sources: search
 * read it as English and never looked up the English names (French Revolution, Industrial Revolution).
 */
class PtSearchGateTest {
    private val lexicon = mapOf("revolução francesa" to "French Revolution", "revolucao francesa" to "French Revolution",
        "revolução industrial" to "Industrial Revolution", "revolucao industrial" to "Industrial Revolution")

    @Test fun `a Portuguese comparison searches with the English names it mentions`() {
        val q = "Compare a Revolução Francesa e a Revolução Industrial."
        assertTrue(RagPure.searchesInPortuguese(q))
        assertEquals(setOf("French Revolution", "Industrial Revolution"), PtLexicon.englishNamesIn(q, lexicon).toSet())
    }

    @Test fun `an English question naming a Portuguese place still searches in English`() {
        assertFalse(RagPure.searchesInPortuguese("What happened in São Paulo in 1932?"))
    }
}
