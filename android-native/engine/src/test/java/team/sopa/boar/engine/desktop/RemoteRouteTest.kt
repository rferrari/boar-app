package team.sopa.boar.engine.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.answer.PersonalFiles
import team.sopa.boar.engine.rag.ConversationTurn
import team.sopa.boar.engine.rag.DocumentImport

/** Which questions may leave the phone for the paired computer, and what goes with them. */
class RemoteRouteTest {
    private fun asks(tool: String? = null, skipTools: Boolean = false, deep: Boolean = false, personal: Boolean = false, recap: Boolean = false) =
        RemoteRoute.asks(tool, skipTools, deep, personal, recap)

    @Test fun `an ordinary question goes to the computer`() = assertTrue(asks())

    @Test fun `a plugin's result stays on the phone, the CO safety answer above all`() {
        assertFalse(asks(tool = "safety-fact-co-hazard"))
        assertFalse(asks(tool = "calculator-battery"))
    }

    @Test fun `Deep Research, Personal Files, a recap and Ask BOAR stay on the phone`() {
        assertFalse(asks(deep = true))
        assertFalse(asks(personal = true))
        assertFalse(asks(recap = true))
        assertFalse(asks(skipTools = true))
    }

    private val turns = listOf(ConversationTurn("user", "What is a heat pump?"), ConversationTurn("assistant", "It moves heat."))

    private fun phone(style: String?, vararg docs: String?) = RemoteRoute.Earlier(style, docs.toList())
    private fun roles(vararg earlier: RemoteRoute.Earlier) = RemoteRoute.turns("And in winter?", turns, earlier.toList()).map { it.role }
    private val alone = listOf("user")

    @Test fun `earlier turns go along`() {
        assertEquals(listOf("user", "assistant", "user"), roles(phone("succinct", "pack:wiki-essential-en-5500c-r2:a12", "seed-heat-pump")))
        assertEquals(listOf("user", "assistant", "user"), roles(RemoteRoute.Earlier(RemoteRoute.REMOTE, listOf(null))))
        assertEquals("And in winter?", RemoteRoute.turns("And in winter?", emptyList(), emptyList()).single().text)
    }

    @Test fun `a chat that used Personal Files sends the question alone`() {
        assertTrue(PersonalFiles.isOn(PersonalFiles.STYLE))
        assertEquals(alone, roles(phone("succinct"), phone(PersonalFiles.STYLE), phone("succinct")))
    }

    @Test fun `so does one where any style cited an imported file`() {
        // The id DocumentImport really writes, not one made up here.
        val own = DocumentImport.plan("col-1", listOf(DocumentImport.Doc("Blood test 2026", "blood.pdf", "LDL 162 mg/dL"))).chunks.first().docId
        assertEquals(alone, roles(phone("detailed", "pack:wiki-essential-en-5500c-r2:a12", own)))
    }

    @Test fun `and one with an answer whose style isn't known`() = assertEquals(alone, roles(phone("succinct"), phone(null)))
}
