package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import team.sopa.boar.engine.rag.ConversationHistory
import team.sopa.boar.engine.rag.ConversationTurn

/**
 * BOAR-38 (iOS test, 16 Nov): "Who was Marie Curie and what did she discover?" after a volcano question was searched with
 * the volcano question and found Plate tectonics. A pronoun that comes after the question's own name points at that name.
 */
class FollowUpOwnSubjectTest {
    private fun after(q: String) = ConversationHistory(turns = listOf(ConversationTurn("user", q), ConversationTurn("assistant", "…")))

    @Test fun `a pronoun after the question's own name doesn't pull in the previous question`() {
        val p = FollowUp.plan("Who was Marie Curie and what did she discover?", after("How do volcanoes form?"))
        assertNull(p.direct)
        assertEquals("How do volcanoes form? Who was Marie Curie and what did she discover?", p.fallback)
    }

    @Test fun `an acronym that is also a question word is a name (CodeRabbit)`() {
        val p = FollowUp.plan("What is WHO and what does it do?", after("How do volcanoes form?"))
        assertEquals(FollowUp.Plan(fallback = "How do volcanoes form? What is WHO and what does it do?"), p)
    }

    @Test fun `the same in Portuguese`() {
        val p = FollowUp.plan("Quem foi Santos Dumont e o que ele inventou?", after("Como se formam os vulcões?"))
        assertNull(p.direct)
    }

    @Test fun `a pronoun with no name before it still points back`() {
        val prev = "Who was Charles Darwin?"
        assertEquals(FollowUp.Plan(direct = "$prev What did he publish?", previous = prev), FollowUp.plan("What did he publish?", after(prev)))
        assertEquals(FollowUp.Plan(direct = "$prev And what did she think of Darwin?", previous = prev),
            FollowUp.plan("And what did she think of Darwin?", after(prev)))
        assertEquals(FollowUp.Plan(direct = "$prev He wrote what?", previous = prev), FollowUp.plan("He wrote what?", after(prev)))
    }

    @Test fun `a number, I, or a name in the pronoun's own clause is not the pronoun's subject (CodeRabbit)`() {
        val prev = "Who was Charles Darwin?"
        for (q in listOf("What are 3 of his books?", "Can I see his publications?")) assertEquals(q, FollowUp.Plan(direct = "$prev $q", previous = prev), FollowUp.plan(q, after(prev)))
        val bohr = "Who was Niels Bohr?"
        assertEquals(FollowUp.Plan(direct = "$bohr Did Einstein agree with him?", previous = bohr), FollowUp.plan("Did Einstein agree with him?", after(bohr)))
    }
}
