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

    private val asked = RemoteRoute.Earlier("user")
    private fun phone(style: String?, vararg docs: String?) = RemoteRoute.Earlier("assistant", style, docs.toList(), mayLeave = true)
    /** The chat's messages: each answer after its question. */
    private fun roles(vararg answers: RemoteRoute.Earlier) = sent(answers.flatMap { listOf(asked, it) })
    private fun sent(earlier: List<RemoteRoute.Earlier>) = RemoteRoute.turns("And in winter?", turns, earlier).map { it.role }
    private val alone = listOf("user")

    @Test fun `earlier turns go along`() {
        assertEquals(listOf("user", "assistant", "user"), roles(phone("succinct", "pack:wiki-essential-en-5500c-r2:a12", "seed-heat-pump")))
        assertEquals(listOf("user", "assistant", "user"), roles(phone(RemoteRoute.REMOTE, null)))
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

    // Validator, 24 Dec: a Personal Files question stopped before its first word left no answer to tell its style by, and
    // went out with the next question.
    @Test fun `a question that got no answer keeps the chat here`() {
        assertEquals(alone, sent(listOf(asked)))
        assertEquals(alone, sent(listOf(asked, asked, phone("succinct"))))
        assertEquals(alone, sent(listOf(asked, phone("succinct"), asked)))
        assertEquals(listOf("user", "assistant", "user"), sent(listOf(asked, phone("succinct"), asked, phone("detailed"))))
    }

    // Validator, 24 Dec: "Translate my blood test results into Portuguese" stayed for the user's file, but its answer cites
    // no source, so both went out with the next question.
    @Test fun `an answer not known to be free to leave keeps the chat here`() {
        assertEquals(alone, roles(phone("succinct").copy(mayLeave = false)))
        assertEquals(alone, roles(phone("succinct").copy(mayLeave = false), phone(RemoteRoute.REMOTE)))
        assertFalse(RemoteRoute.Earlier("assistant", "succinct").mayLeave)
    }

    // Validator, 24 Dec: only the question was kept here; the next one took it and its answer along.
    @Test fun `Deep Research, a recap and a plugin's answer don't go as history`() {
        assertEquals(alone, roles(phone("detailed").copy(path = "deep")))
        assertEquals(alone, roles(phone("succinct").copy(path = "chat")))
        assertEquals(alone, roles(phone("succinct").copy(tool = "calculator-battery"), phone("succinct")))
        assertEquals(listOf("user", "assistant", "user"), roles(phone("succinct").copy(path = "adaptive"), phone("detailed").copy(path = "staged")))
    }
}
