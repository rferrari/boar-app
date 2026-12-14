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

    // F3, Dec 13: a PDF's "Objectives" heading became the whole card. A heading of one or two words takes the next
    // sentence of its passage with it.
    @Test fun `a heading alone is never the card, it takes its next sentence`() {
        val pdf = c("sample-5-page-pdf-a4-size", "Objectives\n1. To introduce the SmartHome Hub and its key features.\n2. To present market research findings.")
        val (facts, _) = StagedAnswer.cards("whats the objectives?", listOf(pdf))
        val card = facts.single().sentence
        assertTrue(card, card.startsWith("Objectives") && card.contains("SmartHome Hub"))
        assertTrue(StagedAnswer.factOf("whats the objectives?", pdf).contains("SmartHome Hub"))
    }

    // CodeRabbit on PR 195: "Key Features" then "1." stopped the card at the list number.
    @Test fun `a heading before a numbered list takes the first item, not only its number`() {
        val pdf = c("sample-5-page-pdf-a4-size", "Key Features\n1. Universal Compatibility: Works with all major smart home brands.\n2. Voice Control: Hands-free.")
        val card = StagedAnswer.cards("whats the key features?", listOf(pdf)).first.single().sentence
        assertTrue(card, card.startsWith("Key Features") && card.contains("Universal Compatibility"))
        assertTrue(StagedAnswer.factOf("whats the key features?", pdf).contains("Universal Compatibility"))
    }

    @Test fun `a real sentence stays as it is`() {
        val src = c("Flight", "The flight number to Lisbon is TP 1234.")
        assertEquals("The flight number to Lisbon is TP 1234.", StagedAnswer.cards("flight number to Lisbon", listOf(src)).first.single().sentence)
    }

    // adam, Dec 13: the note under the cards is short, and no longer says what the cards are not.
    @Test fun `the note under the cards is short`() {
        fun note(lang: String) = java.io.File("../app/src/main/res/values$lang/strings_native.xml").readLines().single { "native_staged_factsNote" in it }
        assertTrue(note(""), note("").contains(">Quoted from sources, tap to read it.<"))
        assertTrue(note("-pt"), note("-pt").contains(">Citado das fontes, toque para ler.<"))
    }
}
