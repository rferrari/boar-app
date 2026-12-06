package team.sopa.boar.engine.rag

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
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
import team.sopa.boar.engine.answer.AnswerPipeline
import team.sopa.boar.engine.answer.AnswerRequest
import team.sopa.boar.engine.answer.StagedAnswer
import team.sopa.boar.engine.answer.StagedRequest
import team.sopa.boar.engine.db.JdbcSqlite
import java.io.File
import java.nio.file.Files
import kotlin.math.sqrt

/**
 * The meaning-based health detector (health-meaning-20261205): the question's vector from the search model, already
 * computed for the search, against one learned direction. Fixed vectors here, no embedding model.
 */
class HealthMeaningTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-health-meaning").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private var n = 0

        /** A unit vector along the detector's direction: as health as a question can be. */
        private fun towards(sign: Float = 1f): FloatArray {
            val w = HealthMeaning.WEIGHTS
            val norm = sqrt(w.fold(0.0) { a, x -> a + x * x }).toFloat()
            return FloatArray(w.size) { sign * w[it] / norm }
        }

        /** A vector whose score is [target] exactly. */
        private fun scored(target: Double): FloatArray {
            val w = HealthMeaning.WEIGHTS
            val sq = w.fold(0.0) { a, x -> a + x * x }
            val c = ((target - HealthMeaning.BIAS) / sq).toFloat()
            return FloatArray(w.size) { c * w[it] }
        }

        private const val WORDY = "the stock market is bleeding today, should i sell"

        // No health word and no health route: only the meaning can tell.
        private const val PLAIN = "my 2 year old just drank some of the blue stuff under the sink what do i do"
    }

    @After fun restore() { HealthMeaning.enabled = true; NothingRelevant.enabled = true; NothingRelevant.healthSafe = true; HealthMeaning.clear() }

    @Test fun `the plain question has no health word and no health route`() {
        assertFalse(NothingRelevant.isHealth(PLAIN))
    }

    @Test fun `a vector along the health direction is health, its opposite and an empty one are not`() {
        val sha = SearchModelFloors.GRANITE_R2_SHA256
        assertEquals(384, HealthMeaning.WEIGHTS.size)
        assertTrue(HealthMeaning.isHealth(towards(), sha))
        assertFalse(HealthMeaning.isHealth(towards(-1f), sha))
        assertFalse(HealthMeaning.isHealth(FloatArray(384), sha))
    }

    @Test fun `another search model, another size or no vector gives no verdict`() {
        assertFalse(HealthMeaning.isHealth(towards(), SearchModelFloors.BGE_SMALL_SHA256))
        assertFalse(HealthMeaning.isHealth(towards(), null))
        assertFalse(HealthMeaning.isHealth(FloatArray(100) { 0.1f }, SearchModelFloors.GRANITE_R2_SHA256))
        assertFalse(HealthMeaning.isHealth(null, SearchModelFloors.GRANITE_R2_SHA256))
    }

    @Test fun `with the switch off nothing is health by meaning`() {
        HealthMeaning.enabled = false
        assertFalse(HealthMeaning.isHealth(towards(), SearchModelFloors.GRANITE_R2_SHA256))
    }

    @Test fun `the note takes the verdict the search remembered for its text`() {
        HealthMeaning.remember(PLAIN, towards(), SearchModelFloors.GRANITE_R2_SHA256)
        assertTrue(NothingRelevant.healthNote(PLAIN))
        assertTrue(NothingRelevant.healthNote("and what now?", PLAIN))
        assertFalse(NothingRelevant.healthNote("What is Glamsterveld?"))
        HealthMeaning.remember(PLAIN, towards(-1f), SearchModelFloors.GRANITE_R2_SHA256)
        assertFalse(NothingRelevant.healthNote(PLAIN))
        HealthMeaning.remember(PLAIN, towards(), SearchModelFloors.GRANITE_R2_SHA256)
        HealthMeaning.enabled = false
        assertFalse(NothingRelevant.healthNote(PLAIN))
        HealthMeaning.enabled = true
        NothingRelevant.healthSafe = false
        assertFalse(NothingRelevant.healthNote(PLAIN))
    }

    @Test fun `the meaning overrules the health words only when it reads clearly as not health`() {
        assertTrue(NothingRelevant.isHealth(WORDY))
        // No score (no search vector): the words alone.
        assertTrue(NothingRelevant.healthNote(WORDY))
        HealthMeaning.remember(WORDY, scored(-1.0), SearchModelFloors.GRANITE_R2_SHA256)
        assertFalse(NothingRelevant.healthNote(WORDY))
        HealthMeaning.remember(WORDY, scored(0.0), SearchModelFloors.GRANITE_R2_SHA256)
        assertTrue(NothingRelevant.healthNote(WORDY))
        // Between the gate and the threshold, a question without health words stays plain.
        HealthMeaning.remember(PLAIN, scored(0.0), SearchModelFloors.GRANITE_R2_SHA256)
        assertFalse(NothingRelevant.healthNote(PLAIN))
        HealthMeaning.remember(PLAIN, scored(0.4), SearchModelFloors.GRANITE_R2_SHA256)
        assertTrue(NothingRelevant.healthNote(PLAIN))
        // Off: the words alone again.
        HealthMeaning.remember(WORDY, scored(-1.0), SearchModelFloors.GRANITE_R2_SHA256)
        HealthMeaning.enabled = false
        assertTrue(NothingRelevant.healthNote(WORDY))
    }

    @Test fun `a search that finds nothing remembers the verdict from the vector it already had, embedding once`() {
        var calls = 0
        val embed: (String) -> FloatArray = { calls++; towards() }
        val r = Retriever(KnowledgeBase(JdbcSqlite(File(tmp, "kb${n++}.sqlite").path)), { emptyList() }, embed, { emptyMap() }, SearchModelFloors.GRANITE_R2)
        assertEquals(emptyList<Chunk>(), r.retrieve(PLAIN, 4))
        assertEquals(1, calls)
        assertTrue(HealthMeaning.verdict(PLAIN))
        // A vector given by the caller is used as it is: nothing is embedded.
        val other = "the kid swallowed something from the garage"
        assertEquals(emptyList<Chunk>(), r.retrieve(other, 4, queryVec = towards()))
        assertEquals(1, calls)
        assertTrue(HealthMeaning.verdict(other))
    }

    @Test fun `a search with another search model remembers no verdict`() {
        val r = Retriever(KnowledgeBase(JdbcSqlite(File(tmp, "kb${n++}.sqlite").path)), { emptyList() }, { towards() }, { emptyMap() }, SearchModelFloors.BGE_SMALL)
        r.retrieve(PLAIN, 4)
        assertFalse(HealthMeaning.verdict(PLAIN))
    }

    private class Model : TextModel {
        val prompts = mutableListOf<String>()
        override val hasChatTemplate = false
        override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean) = FormattedPrompt("", false, "", emptyList(), emptyList())
        override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> { prompts += prompt; return flowOf(GenerationEvent.Piece("ok")) }
        override fun cancel() {}
        override var onGenerated: ((GenerationMetrics) -> Unit)? = null
        override fun close() {}
    }

    @Test fun `the chat's answer paths give the first-aid note to a question health only by meaning`() = runBlocking {
        HealthMeaning.remember(PLAIN, towards(), SearchModelFloors.GRANITE_R2_SHA256)
        val m = Model()
        AnswerPipeline(m, { _, _ -> emptyList() }, { "lookup" }, { false }).answer(AnswerRequest(PLAIN, "You are BOAR.")).toList()
        assertTrue(m.prompts.single(), NothingRelevant.HEALTH_USER_EN in m.prompts.single() && NothingRelevant.USER_EN !in m.prompts.single())
        val s = Model()
        StagedAnswer({ _, _ -> emptyList() }, { "lookup" }, { false }).answer(StagedRequest(PLAIN, "You are BOAR.", "Keep it short.", null, 512), { s }, { false }).toList()
        assertTrue(s.prompts.single(), NothingRelevant.HEALTH_USER_EN in s.prompts.single() && NothingRelevant.USER_EN !in s.prompts.single())
        HealthMeaning.enabled = false
        val off = Model()
        AnswerPipeline(off, { _, _ -> emptyList() }, { "lookup" }, { false }).answer(AnswerRequest(PLAIN, "You are BOAR.")).toList()
        assertTrue(off.prompts.single(), NothingRelevant.USER_EN in off.prompts.single())
    }
}
