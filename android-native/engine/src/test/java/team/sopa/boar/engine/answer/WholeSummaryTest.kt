package team.sopa.boar.engine.answer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.FormattedPrompt
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.Sampling
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.rag.Chunk

/**
 * "Summarize my files" with nine files in the prompt was answered "I couldn't find this in your imports" by both 1.7B
 * models (F3, 31 Dec; 23 of 48 on the desktop): a plain summary has nothing to look for, so the prompt must not offer that line.
 */
class WholeSummaryTest {
    private class Model(override val hasChatTemplate: Boolean) : TextModel {
        val prompts = ArrayList<String>()
        override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean) =
            FormattedPrompt(messages.joinToString("\n") { it.content }, false, "", emptyList(), emptyList())
        override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> {
            prompts += prompt
            return flowOf(GenerationEvent.Piece("A summary [1]."))
        }
        override fun cancel() {}
        override var onGenerated: ((GenerationMetrics) -> Unit)? = null
        override fun close() {}
    }

    private fun prompt(question: String, template: Boolean): String = runBlocking {
        val m = Model(template)
        val pipeline = AnswerPipeline(m, { _, _ -> listOf(Chunk("c", "d", "budget", "Rent: 1,250 EUR.", collectionId = "x")) }, { "lookup" }, { false })
        pipeline.answer(PersonalFiles.request(AnswerRequest(question, "Be brief."), 4096)).toList()
        m.prompts.single()
    }

    private val offers = listOf("say exactly", "diga exatamente", PersonalFiles.NOT_FOUND, PersonalFiles.NOT_FOUND_PT)

    @Test fun `a plain summary is never offered the not-found line`() {
        for (t in listOf(true, false)) for (q in listOf("Summarize my files", "Give me an overview of my documents", "Summarize my housing file", "Summarize all of my files", "Give me a summary of my files", "Resumo de todos os meus arquivos", "Give me an overview of what's in my files", "Resuma meus arquivos", "Faça um resumo dos meus documentos")) {
            val p = prompt(q, t)
            for (o in offers) assertFalse("$q, template $t, offers: $o", p.contains(o))
            assertTrue(q, p.contains("Use only the context below, from the user's own files"))
        }
    }

    @Test fun `Portuguese keeps its language and citation line`() {
        assertTrue(prompt("Resuma meus arquivos", true).contains("Responda em Português e cite o arquivo pelo número, como [1]."))
    }

    @Test fun `a question that looks for something keeps the line, also when it says summarize`() {
        for (t in listOf(true, false)) for (q in listOf("What does my housing file say about car theft?", "Summarize what my housing file says about car theft",
            "Give me a summary of car theft in my housing file", "Summarize my files' flood exclusions", "Summarize the flood exclusions of my insurance file", "Resuma as exclusões do meu arquivo de seguro", "Resuma o que meu arquivo diz sobre roubo de carro", "According to my health plan file, how much is a dentist visit?")) {
            assertTrue("$q, template $t", prompt(q, t).contains(PersonalFiles.NOT_FOUND))
        }
    }

    @Test fun `nothing found is still the fixed line`() = runBlocking {
        val m = Model(true)
        val done = AnswerPipeline(m, { _, _ -> emptyList() }, { "lookup" }, { false })
            .answer(PersonalFiles.request(AnswerRequest("Summarize my files", "Be brief."), 4096)).toList().filterIsInstance<AnswerEvent.Done>().single()
        assertEquals(PersonalFiles.NOT_FOUND, done.text)
        assertTrue(m.prompts.isEmpty())
    }

    @Test fun `a summary of something in a file called by its name keeps the line`() {
        for (q in listOf("Summarize the exclusions in car-insurance.pdf", "Resuma as exclusões em seguro.pdf")) assertFalse(q, PersonalFiles.summaryOfWhole(q))
        for (q in listOf("Summarize car-insurance.pdf", "Give me a summary of car-insurance.pdf")) assertTrue(q, PersonalFiles.summaryOfWhole(q))
    }
}
