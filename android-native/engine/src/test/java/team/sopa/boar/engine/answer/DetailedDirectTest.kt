package team.sopa.boar.engine.answer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.FormattedPrompt
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.Sampling
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.rag.Chunk
import java.io.File

/**
 * Arm D as Detailed's default (adam, 1 Dec; desktop benchmark: never worse than the staged Detailed, half the words and
 * time, fewer confidently wrong answers): the Detailed prompt's first rule and reminder, and one generation per answer.
 */
class DetailedDirectTest {
    private val p = Personalities.parse(File("../app/src/main/assets/boar-data/personalities.json").readText())
    private val firstRule = "Start with a direct answer in 1–2 sentences, then only the detail the sources support, at most 150 words. " +
        "Stop when the sources run out."
    private val reminder = "Direct answer first. Only what the sources support, at most 150 words."
    private val doWhatAsked = "Always do what the user asks: write code, give examples, make tables, and calculate from numbers given in the question."

    @Test fun `Detailed's first rule is the direct answer with at most 150 words, for every model`() {
        for (small in listOf(false, true)) {
            val (prompt, styleReminder) = p.promptFor("detailed", null, smallModel = small)
            val lines = prompt.lines()
            assertEquals("You are Boar, an offline research assistant on this phone.", lines[0])
            assertEquals(firstRule, lines[1])
            assertEquals(reminder, styleReminder)
            assertFalse(prompt.contains("100–200"))
            // The other rules are kept.
            assertTrue(prompt.contains("\n- Use the sources below. Quote numbers, names, dates and technical terms exactly as the sources write them."))
            assertTrue(prompt.contains("\n- Cite each source you use by its number, like [1]."))
        }
    }

    @Test fun `the big model keeps its do-what-the-user-asks line as it was, the small one doesn't have it`() {
        val big = p.promptFor("detailed", null, smallModel = false).first
        val small = p.promptFor("detailed", null, smallModel = true).first
        assertEquals(doWhatAsked, big.lines().last())
        assertEquals(small + "\n" + doWhatAsked, big)
    }

    @Test fun `the Portuguese table has the new Detailed texts`() {
        for (small in listOf(false, true)) {
            val (prompt, styleReminder) = p.promptFor("detailed", null, smallModel = small)
            val pt = StylePt.of(prompt)!!
            assertNotEquals(prompt, pt)
            assertTrue(pt.lines()[1].contains("no máximo 150 palavras"))
            assertEquals("Resposta direta primeiro. Só o que as fontes sustentam, em no máximo 150 palavras.", StylePt.of(styleReminder))
        }
        assertTrue(StylePt.of(p.promptFor("detailed", null).first)!!.endsWith("Sempre faça o que o usuário pede: escreva código, dê exemplos, monte tabelas e calcule a partir dos números dados na pergunta."))
    }

    private class Model(private val reply: String) : TextModel {
        val prompts = ArrayList<String>()
        val budgets = ArrayList<Int>()
        override val hasChatTemplate = false
        override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean) = FormattedPrompt("", false, "", emptyList(), emptyList())
        override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> {
            prompts += prompt
            budgets += sampling.nPredict
            return flowOf(GenerationEvent.Piece(reply))
        }
        override fun cancel() {}
        override var onGenerated: ((GenerationMetrics) -> Unit)? = null
        override fun close() {}
    }

    private val volcano = Chunk("v1", "volcano", "Volcano", "A volcano forms where magma rises through the crust. Mount Etna is 3,357 m high.")
    private fun staged() = StagedAnswer({ _, _ -> listOf(volcano) }, { "explanation" }, { false })

    @Test fun `a Detailed answer is one generation with the style's reminder and the whole budget`() = runBlocking {
        val (system, styleReminder) = p.promptFor("detailed", null)
        val shortReminder = p.promptFor("succinct", null).second
        val model = Model("Magma rises through the crust [1]. Etna is 3,357 m high [1].")
        val events = staged().answer(StagedRequest("How do volcanoes form?", system, shortReminder, styleReminder, 1024), { model }, { false }).toList()
        assertEquals(1, model.prompts.size)
        assertEquals(listOf(1024), model.budgets)
        assertTrue(model.prompts[0].contains("(Response style: $reminder)"))
        // The sources still come first, and the numbers are still checked.
        assertEquals(StagedStep.SOURCES, events.filterIsInstance<StagedEvent.Step>().first().step)
        assertTrue(events.indexOfFirst { it is StagedEvent.Cards } < events.indexOfFirst { it is StagedEvent.Piece })
        val done = events.filterIsInstance<StagedEvent.Done>().single()
        assertEquals("Magma rises through the crust [1]. Etna is 3,357 m high [1].", done.text)
        assertEquals(emptyList<String>(), done.unsupported)
    }

    @Test fun `a short answer is one generation at the short cap with Succinct's reminder`() = runBlocking {
        val shortReminder = p.promptFor("succinct", null).second!!
        val model = Model("Magma rises [1].")
        staged().answer(StagedRequest("How do volcanoes form?", "You are BOAR.", shortReminder, null, 1024), { model }, { false }).toList()
        assertEquals(listOf(StagedAnswer.INTRO_TOKENS), model.budgets)
        assertTrue(model.prompts[0].contains("(Response style: $shortReminder)"))
    }

    @Test fun `the chat and the bench runner write a staged answer the same way, with no details turn`() {
        val vm = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        val runner = File("../app/src/main/java/team/sopa/boar/eval/DeviceEvalRunner.kt").readText()
        assertFalse(vm.contains("StagedStep.DETAILS"))
        assertTrue(vm.contains("StagedRequest(q, toolPrompt, shortReminder, styleReminder, budget,"))
        assertTrue(runner.contains("StagedRequest(q.query, systemPrompt, shortReminder, styleReminder.takeIf { personalityId != \"succinct\" }, maxTokens"))
        assertFalse(runner.contains("stagedDetailsFirstMs"))
    }
}
