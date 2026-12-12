package team.sopa.boar.engine.answer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.ChatMessage
import team.sopa.boar.engine.FormattedPrompt
import team.sopa.boar.engine.GenerationEvent
import team.sopa.boar.engine.GenerationMetrics
import team.sopa.boar.engine.Sampling
import team.sopa.boar.engine.TextModel
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.models.SetupModel
import team.sopa.boar.engine.rag.Chunk
import team.sopa.boar.engine.rag.Compress
import team.sopa.boar.engine.rag.KnowledgeBase
import team.sopa.boar.engine.rag.MoreOfArticle

/**
 * Read more sources (adam, 1 Dec): S1-1000 only on a 12 GB phone, in the chat when the switch is on and in Deep Research;
 * everywhere else D, the prompt byte for byte as before.
 */
class ReadMoreSourcesTest {
    private val gb = 1024L * 1024 * 1024
    /** What Android reports on a 12 GB phone (X6) and on an 8 GB one (F3). */
    private val twelve = gb * 107 / 10
    private val eight = gb * 73 / 10

    private class Model : TextModel {
        val prompts = ArrayList<String>()
        override val hasChatTemplate = false
        override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean) = FormattedPrompt("", false, "", emptyList(), emptyList())
        override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> {
            prompts += prompt
            return flowOf(GenerationEvent.Piece("Magma rises [1]."))
        }
        override fun cancel() {}
        override var onGenerated: ((GenerationMetrics) -> Unit)? = null
        override fun close() {}
    }

    private val lead = Chunk("v0", "volcano", "Volcano", "A volcano forms where magma rises through the crust of a planet.")
    private val etna = Chunk("v1", "volcano", "Volcano", "Mount Etna in Sicily is one of the most active volcanoes and erupts every few years.")
    private val ring = Chunk("v2", "volcano", "Volcano", "The Ring of Fire around the Pacific holds most of the volcanoes on Earth.")

    /** A knowledge base with the Volcano article's three parts, and the reader over it. */
    private fun more(): MoreOfArticle {
        val kb = KnowledgeBase(JdbcSqlite())
        kb.insertChunk(lead, floatArrayOf(1f, 0f, 0f))
        kb.insertChunk(etna, floatArrayOf(0.6f, 0.8f, 0f))
        kb.insertChunk(ring, floatArrayOf(0.9f, 0.1f, 0f))
        return MoreOfArticle(kb, { emptyList() }, { floatArrayOf(1f, 0f, 0f) })
    }

    private val q = "How do volcanoes form?"

    private fun staged(arm: String?, more: MoreOfArticle = more()): Pair<Model, StagedEvent.Done> = runBlocking {
        val model = Model()
        val events = StagedAnswer({ _, _ -> listOf(lead) }, { "explanation" }, { false }, context = more.contextFor(arm))
            .answer(StagedRequest(q, "You are BOAR.", "Keep it short.", "Be thorough.", 512), { model }, { false }).toList()
        model to events.filterIsInstance<StagedEvent.Done>().single()
    }

    private fun plainStaged(): Pair<Model, StagedEvent.Done> = runBlocking {
        val model = Model()
        val events = StagedAnswer({ _, _ -> listOf(lead) }, { "explanation" }, { false })
            .answer(StagedRequest(q, "You are BOAR.", "Keep it short.", "Be thorough.", 512), { model }, { false }).toList()
        model to events.filterIsInstance<StagedEvent.Done>().single()
    }

    @Test fun `a phone qualifies from 10 GiB as Android reports it, the same rule as Ling's fine-from RAM`() {
        assertTrue(SearchArm.qualifies(twelve))
        assertFalse(SearchArm.qualifies(eight))
        assertFalse(SearchArm.qualifies(0))
        assertTrue(SearchArm.qualifies(SetupModel.RECOMMEND_DEFAULT_MIN_RAM_BYTES))
        assertFalse(SearchArm.qualifies(SetupModel.RECOMMEND_DEFAULT_MIN_RAM_BYTES - 1))
        // Ling-3.0-tiny's catalog entry says the same threshold, so both move together.
        val catalog = java.io.File("../app/src/main/assets/boar-data/catalog.json").readText()
        val ling = Regex("\"fineFromRamGiB\"\\s*-?\\s*:\\s*(\\d+)").find(catalog)?.groupValues?.get(1)?.toLong()
        assertEquals(SetupModel.RECOMMEND_DEFAULT_MIN_RAM_BYTES, ling!! * gb)
    }

    @Test fun `switch on and a 12 GB phone read S1-1000, an 8 GB phone or the switch off stay D`() {
        assertEquals(SearchArm.S1_1000, SearchArm.forChat("detailed", twelve))
        assertEquals(SearchArm.D, SearchArm.forChat("detailed", eight))
        assertEquals(SearchArm.D, SearchArm.forChat("succinct", twelve))
        assertEquals(SearchArm.D, SearchArm.forChat("succinct", eight))
        assertEquals(1000, SearchArm.budget(SearchArm.S1_1000))
        assertNull(SearchArm.budget(SearchArm.D))
    }

    // CodeRabbit: about 1,300 prompt tokens plus a 1,024-token answer don't fit a 2,048-token context.
    @Test fun `a context under 4096 tokens stays D, in the chat and in Deep Research`() {
        assertEquals(SearchArm.D, SearchArm.forChat("detailed", twelve, contextTokens = 2048))
        assertEquals(SearchArm.D, SearchArm.forDeepResearch(twelve, contextTokens = 3072))
        assertEquals(SearchArm.S1_1000, SearchArm.forChat("detailed", twelve, contextTokens = 4096))
        assertEquals(SearchArm.S1_1000, SearchArm.forDeepResearch(twelve, contextTokens = 8192))
    }

    @Test fun `Deep Research reads S1-1000 on a 12 GB phone whatever the switch, D below`() {
        assertEquals(SearchArm.S1_1000, SearchArm.forDeepResearch(twelve))
        assertEquals(SearchArm.D, SearchArm.forDeepResearch(eight))
        assertEquals(SearchArm.D, SearchArm.forDeepResearch(0))
    }

    @Test fun `D has no builder, so the default answer's sources and prompt are byte-identical to today`() {
        val more = more()
        assertNull(more.contextFor(SearchArm.D))
        assertNull(more.researchFor(SearchArm.D))
        val (today, todayDone) = plainStaged()
        for (arm in listOf(SearchArm.forChat("succinct", twelve), SearchArm.forChat("detailed", eight), SearchArm.forChat("succinct", eight))) {
            val (model, done) = staged(arm, more)
            assertEquals(today.prompts, model.prompts)
            assertEquals(todayDone.sources, done.sources)
        }
        assertEquals(Compress.forAnswer(q, listOf(lead), "explanation").chunks, todayDone.sources)
    }

    @Test fun `switch on, 12 GB - the staged answer reads more of the top article after today's sources`() {
        val (today, todayDone) = plainStaged()
        val (model, done) = staged(SearchArm.forChat("detailed", twelve))
        // Today's sources first, then the article's other parts (the closest to the question first in the fill, in article order in the prompt).
        assertEquals(todayDone.sources, done.sources.take(todayDone.sources.size))
        assertEquals(listOf("v1", "v2"), done.sources.drop(todayDone.sources.size).map { it.chunkId })
        assertTrue(model.prompts.single().contains("Mount Etna in Sicily"))
        assertTrue(model.prompts.single().contains("The Ring of Fire"))
        assertFalse(today.prompts.single().contains("Mount Etna in Sicily"))
    }

    @Test fun `switch on, 12 GB - the plain pipeline reads the same more sources`() = runBlocking {
        val model = Model()
        val events = AnswerPipeline(model, { _, _ -> listOf(lead) }, { "explanation" }, { false }, context = more().contextFor(SearchArm.forChat("detailed", twelve)))
            .answer(AnswerRequest(q, "You are BOAR.", "Be thorough.", 512)).toList()
        val sources = events.filterIsInstance<AnswerEvent.Sources>().single().chunks
        assertEquals(listOf("v1", "v2"), sources.map { it.chunkId }.filter { it != "v0" })
        assertTrue(model.prompts.single().contains("Mount Etna in Sicily"))
    }

    private class Recorder : StageGenerator {
        val calls = ArrayList<Pair<String, String>>()
        override suspend fun generate(system: String, user: String, nPredict: Int, temperature: Float, timeoutMs: Long?, onToken: ((String) -> Unit)?): GenResult {
            calls += system to user
            return GenResult(if (system.startsWith("You plan")) "How do volcanoes form from magma?\nWhere are most volcanoes on Earth?" else "Magma rises [1].")
        }
    }

    private fun research(totalRam: Long?): Recorder = runBlocking {
        val gen = Recorder()
        val more = totalRam?.let { more().researchFor(SearchArm.forDeepResearch(it)) }
        DeepResearch(gen, { _, _ -> listOf(lead) }, { null }, moreSources = more).run("How do volcanoes form and where are they?", null, null, 512)
        gen
    }

    @Test fun `Deep Research on a 12 GB phone reads more of the article in each sub-question, on 8 GB as today`() {
        val today = research(null)
        val small = research(eight)
        assertEquals(today.calls, small.calls)
        val big = research(twelve)
        val steps = big.calls.filter { it.second.contains("Context:") }
        assertEquals(2, steps.size)
        for ((_, user) in steps) {
            assertTrue(user, user.contains("Mount Etna in Sicily"))
            assertTrue(user, user.contains("The Ring of Fire"))
        }
        assertTrue(today.calls.none { it.second.contains("Mount Etna in Sicily") })
    }
}
