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
 * F3, 1 Jan: a 4B read 24 against "30 to 100" as normal. BOAR's marks were given only with the files-only answers; a
 * question searched in the library and the files together had the results without them.
 */
class LabRangesBesideLibraryTest {
    private class Model : TextModel {
        val prompts = ArrayList<String>()
        override val hasChatTemplate = false
        override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean) = FormattedPrompt("", false, "", emptyList(), emptyList())
        override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> { prompts += prompt; return flowOf(GenerationEvent.Piece("24 ng/mL [1].")) }
        override fun cancel() {}
        override var onGenerated: ((GenerationMetrics) -> Unit)? = null
        override fun close() {}
    }

    private val rows = listOf("Ferritin | 300 ng/mL | 20 to 250 ng/mL", "Zinc | 90 µg/dL | 70 to 120 µg/dL", "Vitamin D | 24 ng/mL | 30 to 100 ng/mL")
    private val table = "Blood test results\n\n| Test | Result | Reference |\n|---|---|---|\n" + rows.joinToString("\n") { "| $it |" }
    private val file = Chunk("f", "blood", "blood-test-2026", table, collectionId = "mine")
    private val article = Chunk("w", "vitamin-d", "Vitamin D", "Vitamin D helps the body absorb calcium. It is made in the skin in sunlight.")
    private val noise = (1..60).joinToString("\n") { "Line $it of the clinic's opening hours and parking notes." }

    private fun staged(q: String, found: List<Chunk>): Pair<String, StagedEvent.Done> = runBlocking {
        val m = Model()
        val done = StagedAnswer({ _, _ -> found }, { "lookup" }, { false }).answer(StagedRequest(q, "You are BOAR.", "Short.", null, 512), { m }, { false })
            .toList().filterIsInstance<StagedEvent.Done>().single()
        m.prompts.single() to done
    }

    private fun plain(q: String, found: List<Chunk>): String = runBlocking {
        val m = Model()
        // As the chat calls it: the marks are on the passages before they are shortened.
        AnswerPipeline(m, { _, _ -> found.map { LabRanges.marked(it, false) } }, { "lookup" }, { false }).answer(AnswerRequest(q, "You are BOAR.", "Short.", 512)).toList()
        m.prompts.single()
    }

    @Test fun `a result found beside the library comes with its mark`() {
        for (prompt in listOf(staged("What is my vitamin D level?", listOf(article, file)).first, plain("What is my vitamin D level?", listOf(article, file)))) {
            assertTrue(prompt, prompt.contains("| Vitamin D | 24 ng/mL | 30 to 100 ng/mL | (BOAR: BELOW its range)"))
            assertTrue(prompt, prompt.contains("20 to 250 ng/mL | (BOAR: ABOVE its range)"))
        }
        assertTrue(staged("Qual é o meu nível de vitamina D?", listOf(article, file)).first.contains("| Vitamin D | 24 ng/mL | 30 to 100 ng/mL | (BOAR: ABAIXO da faixa)"))
    }

    @Test fun `a long file keeps the mark of each result it sends, and none of a result it doesn't`() {
        val long = file.copy(body = table.substringBefore("| Vitamin D") + "\n" + noise + "\n\n| Test | Result | Reference |\n|---|---|---|\n| Vitamin D | 24 ng/mL | 30 to 100 ng/mL |")
        for (prompt in listOf(staged("What is my vitamin D level?", listOf(article, long)).first, plain("What is my vitamin D level?", listOf(article, long)))) {
            assertTrue(prompt, prompt.contains("| Vitamin D | 24 ng/mL | 30 to 100 ng/mL | (BOAR: BELOW its range)"))
            assertEquals(prompt, rows.count { prompt.contains("| $it |") }, Regex("\\(BOAR: ").findAll(prompt).count())
        }
    }

    @Test fun `a result written twice has one mark each time`() {
        val twice = file.copy(body = table + "\n\nSummary\n\n| Test | Result | Reference |\n|---|---|---|\n| ${rows[2]} |")
        val prompt = staged("What is my vitamin D level?", listOf(article, twice)).first
        val parts = prompt.split("| ${rows[2]} |").drop(1)
        assertEquals(prompt, 2, parts.size)
        for (p in parts) assertTrue(prompt, p.startsWith(" (BOAR: BELOW its range)") && !p.removePrefix(" (BOAR: BELOW its range)").startsWith(" (BOAR:"))
    }

    @Test fun `a result written as a line and as a bullet has one mark each time`() {
        val line = "Vitamin D: 24 ng/mL (30 to 100 ng/mL)"
        val prompt = staged("What is my vitamin D level?", listOf(article, file.copy(body = "$line\n\nSummary\n\n- $line"))).first
        assertEquals(prompt, 2, Regex("\\(BOAR: ").findAll(prompt).count())
    }

    @Test fun `a part of the file added after the search has its marks too`() {
        val more = file.copy(chunkId = "f2", body = table)
        val r = LabRanges.shortened(listOf(article, file.copy(body = "Blood test results, page 1.")), false) { team.sopa.boar.engine.rag.Compress.Result(it + more, it.indices.toList(), 0, 0) }
        assertEquals(3, Regex("\\(BOAR: ").findAll(r.chunks.last().body).count())
    }

    @Test fun `the sources shown keep the marks, the quote cards only the file's words`() {
        val (prompt, done) = staged("What is my vitamin D level?", listOf(article, file))
        assertTrue(prompt.contains("(BOAR: BELOW its range)"))
        val shown = done.sources.single { it.collectionId != null }.body
        assertTrue(shown, shown.contains("BELOW its range") && !shown.contains("never compare numbers yourself"))
        assertTrue(done.keyFacts.none { "its range" in it.sentence })
    }

    @Test fun `no marks on the library, nor on a file without results`() {
        val lib = article.copy(body = table)
        assertFalse(staged("What is my vitamin D level?", listOf(lib)).first.contains("(BOAR:"))
        assertFalse(staged("What is my vitamin D dose?", listOf(article, file.copy(body = "Vitamin D 2,000 IU, one capsule a day."))).first.contains("(BOAR:"))
    }
}
