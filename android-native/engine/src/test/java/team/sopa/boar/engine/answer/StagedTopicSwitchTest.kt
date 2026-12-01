package team.sopa.boar.engine.answer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.FormattedPrompt
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.Sampling
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.rag.ConversationHistory
import team.sopa.boar.engine.rag.ConversationTurn

/**
 * BOAR-78 (F3, 25 Nov): the details step wrote on the earlier topic when the chat switched topic. Since Dec 1 a staged
 * answer is one generation, so there is no step to drift: each case is answered once.
 */
class StagedTopicSwitchTest {
    private class Model(private val stop: String, private vararg val replies: String) : TextModel {
        val prompts = ArrayList<String>()
        val budgets = ArrayList<Int>()
        override val hasChatTemplate = false
        override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean) = FormattedPrompt("", false, "", emptyList(), emptyList())
        override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> {
            prompts += prompt
            budgets += sampling.nPredict
            return flowOf(GenerationEvent.Piece(replies[prompts.size - 1]),
                GenerationEvent.Done(GenerationMetrics(0, 0, 0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, stop, null)))
        }
        override fun cancel() {}
        override var onGenerated: ((GenerationMetrics) -> Unit)? = null
        override fun close() {}
    }

    private val countries = ConversationHistory(null, listOf(
        ConversationTurn("user", "Compare the population and area of Brazil and Russia"),
        ConversationTurn("assistant", "Russia is larger in area; Brazil has more people [1]."),
    ))
    private val brazil = Chunk("b1", "brazil", "Brazil", "Brazil's capital is Brasília. Brazil has 203 million people.")

    private fun run(q: String, history: ConversationHistory?, model: Model, found: List<Chunk>, irrelevant: Boolean = false) = runBlocking {
        StagedAnswer({ _, _ -> found }, { if (irrelevant) "calculate" else "explanation" }, { irrelevant })
            .answer(StagedRequest(q, "You are BOAR.", "Keep it short.", "Be thorough.", 512, history), { model }, { false }).toList()
    }

    @Test fun `a new topic with no sources is one answer (the F3 case)`() {
        val model = Model("eos", "20% de 300 é 60.")
        val events = run("quanto e 20% de 300", countries, model, emptyList(), irrelevant = true)
        assertEquals(1, model.prompts.size)
        assertEquals("20% de 300 é 60.", events.filterIsInstance<StagedEvent.Done>().single().text)
    }

    @Test fun `a long answer is written in one go with the whole budget, never continued from the earlier topic`() {
        val model = Model("length", "def sort(xs):\n    return sorted(xs)")
        run("write a python function to sort a list", countries, model, emptyList(), irrelevant = true)
        assertEquals(1, model.prompts.size)
        assertEquals(listOf(512), model.budgets)
    }

    private fun runFound(q: String, model: Model, found: (String) -> List<Chunk>) = runBlocking {
        StagedAnswer({ s, _ -> found(s) }, { "explanation" }, { false })
            .answer(StagedRequest(q, "You are BOAR.", "Keep it short.", "Be thorough.", 512, countries), { model }, { false }).toList()
    }

    @Test fun `a follow-up is searched with the earlier question and answered once`() {
        val model = Model("eos", "A capital do Brasil é Brasília [1].")
        // Its own words find nothing; the earlier question's do.
        val events = runFound("e a capital?", model) { s -> if ("Brazil" in s) listOf(brazil) else emptyList() }
        assertEquals(1, model.prompts.size)
        assertEquals(listOf("brazil"), events.filterIsInstance<StagedEvent.Done>().single().sources.map { it.docId })
    }
}
