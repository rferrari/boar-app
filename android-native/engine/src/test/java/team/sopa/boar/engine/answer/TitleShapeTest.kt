package team.sopa.boar.engine.answer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * BOAR-168 item 2 (Biel, Dec 2026): LFM3 titled chats with markdown ("**Leão e tigre**") or with the answer itself
 * ("Não, não é recomendado..."). A title is a name for the chat, never an answer and never markdown.
 */
class TitleShapeTest {
    private fun gen(text: String) = StageGenerator { _, _, _, _, _, _ -> GenResult(text) }

    @Test fun `bold, heading and code marks come off a title`() = runBlocking {
        assertEquals("Leão e tigre", Summarize.title(gen("**Leão e tigre**"), "Diferença entre leão e tigre"))
        assertEquals("Great Wall history", Summarize.title(gen("# Great Wall history"), "Tell me about the Great Wall"))
        assertEquals("Kotlin coroutines", Summarize.title(gen("`Kotlin coroutines`"), "How do coroutines work?"))
        assertEquals("Leão e tigre", Summarize.cleanTitle("__Leão e tigre__"))
    }

    @Test fun `a title that answers the question falls back to the question`() = runBlocking {
        assertEquals("É bom tomar café à noite", Summarize.title(gen("Não, não é recomendado tomar café"), "É bom tomar café à noite?"))
        assertEquals("Is it safe to swim after", Summarize.title(gen("Yes, it is safe to swim"), "Is it safe to swim after eating?"))
        assertEquals("O Brasil é grande", Summarize.title(gen("**Sim.** O Brasil é o maior país"), "O Brasil é grande?"))
        assertEquals("Is it safe to swim after", Summarize.title(gen("\"Yes, it is safe to swim\""), "Is it safe to swim after eating?"))
    }

    @Test fun `a title longer than a name falls back to the question`() = runBlocking {
        assertEquals("Why do we have seasons", Summarize.title(gen("The seasons happen because the Earth is tilted on its axis"), "Why do we have seasons?"))
    }

    @Test fun `titles that only start with those words stay`() = runBlocking {
        assertEquals("No Man's Sky guide", Summarize.title(gen("No Man's Sky guide"), "How do I start No Man's Sky?"))
        assertEquals("Simone Biles career", Summarize.title(gen("Simone Biles career"), "Who is Simone Biles?"))
    }
}
