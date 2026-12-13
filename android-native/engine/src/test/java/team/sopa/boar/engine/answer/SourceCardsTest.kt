package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.rag.Chunk
import java.io.File

/**
 * adam, Dec 13: "normalize to the new cards style". My imports, Deep Research and answers with Staged off showed the old
 * 📚 block; every answer's sources now show as the staged quote cards, built from its own sources the way staged builds them.
 */
class SourceCardsTest {
    private fun c(title: String, body: String) = Chunk("id-$title", title, title, body)

    @Test fun `the sentences that answer become the cards, the other sources go behind more`() {
        val sources = listOf(
            c("Flight", "Booking ref 88. The flight number to Lisbon is TP 1234, leaving at 9:40."),
            c("Hotel", "The hotel is near Rossio. Breakfast is included."),
            c("Packing", "Bring an adapter."),
        )
        val (facts, more) = StagedAnswer.cards("What is the flight number to Lisbon?", sources)
        assertEquals(listOf(0), facts.map { it.source })
        assertTrue(facts.single().sentence.contains("TP 1234"))
        assertEquals(listOf(1, 2), more.map { it.source })
        assertEquals("Bring an adapter.", more.last().sentence)
    }

    @Test fun `no sentence matches, every source is behind more, none lost`() {
        val sources = listOf(c("Notes", "Alpha beta."), c("List", "Gamma delta."))
        val (facts, more) = StagedAnswer.cards("summarize", sources)
        assertTrue(facts.isEmpty())
        assertEquals(listOf(0, 1), more.map { it.source })
    }

    @Test fun `the chat shows the cards for every answer, never the old block`() {
        val screen = File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()
        assertFalse(screen.contains("SourcesAbove("))
        assertTrue(screen.contains("sourceCards(question, m.sources)"))
        val cards = File("../app/src/main/java/team/sopa/boar/chat/SourceCards.kt").readText()
        assertTrue(cards.contains("StagedAnswer.cards("))
    }
}
