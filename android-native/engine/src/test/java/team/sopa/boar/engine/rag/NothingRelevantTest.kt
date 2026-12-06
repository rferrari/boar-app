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
import team.sopa.boar.engine.answer.AnswerLanguage
import team.sopa.boar.engine.answer.AnswerPipeline
import team.sopa.boar.engine.answer.AnswerRequest
import team.sopa.boar.engine.answer.StagedAnswer
import team.sopa.boar.engine.answer.StagedRequest
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.db.jvmZstd
import java.io.File
import java.nio.file.Files

/**
 * "Nothing relevant found" (measure/nothing-relevant, Dec 5 2026): a question with a word no passage of any installed
 * pack has, and nothing spelled like it in what the search returns, gets no sources and a short note instead of the
 * closest look-alike (Glamsterdam got Amsterdam and The Hague). A typo of a word the passages have keeps them.
 * The mini pack (25 articles: post-quantum cryptography and a few others) stands in for an Encyclopedia core.
 */
class NothingRelevantTest {
    companion object {
        private val tmp = Files.createTempDirectory("boar-nothing").toFile()
        @AfterClass @JvmStatic fun cleanup() { tmp.deleteRecursively() }
        private const val DIMS = 384
        private var n = 0
        private val embed: (String) -> FloatArray = { FloatArray(DIMS).also { it[1] = 1f } }

        private const val REAL = "What are post-quantum signature schemes based on hash functions?"
        private const val INVENTED = "What are post-quantum signature schemes based on Zorblatt hash functions?"
        private const val TYPO = "What are post-quantum signature schemes based on hash fucntions?"

        private fun pack(language: String? = "en"): OpenPack.Format2 {
            val copy = File(tmp, "p${n++}.sqlite")
            File("src/test/resources/golden/packs/mini.sqlite").copyTo(copy, overwrite = true)
            val db = JdbcSqlite(copy.path)
            if (language != null) db.execute("INSERT OR REPLACE INTO meta (key, value) VALUES ('language', ?)", listOf(language))
            return OpenPack.Format2("local-mini${n}", WikiPack.open(db, jvmZstd))
        }

        private fun ptPack(): OpenPack.Format2 {
            val copy = File(tmp, "p${n++}.sqlite")
            File("src/test/resources/golden/packs/pt-mini.sqlite").copyTo(copy, overwrite = true)
            return OpenPack.Format2("local-pt-mini${n}", WikiPack.open(JdbcSqlite(copy.path), jvmZstd))
        }

        private fun retriever(vararg packs: OpenPack, minArticles: Long = 0) =
            Retriever(KnowledgeBase(JdbcSqlite(File(tmp, "kb${n++}.sqlite").path)), { packs.toList() }, embed, { emptyMap() }, SearchModelFloors.GRANITE_R2)
                .also { it.nothingRelevantMinArticles = minArticles }
    }

    @After fun restore() { NothingRelevant.enabled = true; NothingRelevant.healthSafe = true }

    // --- the words ---

    @Test fun `a pack's unknown words are the question's words no passage has, numbers alone aside`() {
        val u = pack().pack.unknownTerms("Zorblatt signature schemes, EIP 7805")
        assertTrue(u.toString(), "zorblatt" in u)
        assertFalse(u.toString(), u.any { it.startsWith("signatur") || it.startsWith("scheme") })
        assertFalse(u.toString(), "7805" in u)
    }

    @Test fun `a word no English and no Portuguese pack has is unknown though their stemmers spell it differently`() {
        // The English pack's porter stemmer gives "glamsterland", the Portuguese pack's unicode61 "glamsterlands": the
        // packs are asked per question word, not for the intersection of their own terms.
        val q = "What are post-quantum signature schemes based on Glamsterlands hash functions?"
        assertEquals(listOf("glamsterland"), NothingRelevant.unknownWords(q, listOf(pack("en"), ptPack()), minArticles = 0))
        assertEquals(listOf("glamsterland"), NothingRelevant.unknownWords(q, listOf(ptPack(), pack("en")), minArticles = 0))
        // A word one pack has is known, whichever pack it is.
        assertEquals(emptyList<String>(), NothingRelevant.unknownWords("What are post-quantum signature schemes based on hash functions?", listOf(pack("en"), ptPack()), minArticles = 0))
    }

    @Test fun `a near spelling keeps the first letter and allows one edit for 4 to 5 letters, two from 6`() {
        assertTrue(NothingRelevant.nearSpelling("newtonn", setOf("isaac", "newton")))
        assertTrue(NothingRelevant.nearSpelling("picaso", setOf("picasso")))
        assertTrue(NothingRelevant.nearSpelling("zumby", setOf("zumbi")))
        assertTrue(NothingRelevant.nearSpelling("kilimanjira", setOf("kilimanjaro")))
        // A stem against the passage's whole word: its first letters within the edits.
        assertTrue(NothingRelevant.nearSpelling("fucntion", setOf("functions")))
        // Glamsterdam is not a typo of Amsterdam: a first letter differs.
        assertFalse(NothingRelevant.nearSpelling("glamsterdam", setOf("amsterdam")))
        assertFalse(NothingRelevant.nearSpelling("gatsberg", setOf("gatsby")))
        // Two neighbours swapped are one edit, not two: "Moutn" is Mount (nr-lexicon's generated typos).
        assertTrue(NothingRelevant.nearSpelling("moutn", setOf("mount")))
        assertTrue(NothingRelevant.nearSpelling("brsail", setOf("brasil")))
        assertEquals(1, NothingRelevant.editDistance("moutn", "mount", 1))
        // Under 4 letters only the word itself.
        assertFalse(NothingRelevant.nearSpelling("eip", setOf("eia")))
        assertTrue(NothingRelevant.nearSpelling("eip", setOf("eip")))
    }

    // --- the search ---

    @Test fun `an invented name gets no sources`() {
        NothingRelevant.enabled = false
        val before = retriever(pack()).retrieve(INVENTED, 4)
        assertTrue("the look-alikes the search sends today", before.isNotEmpty())
        NothingRelevant.enabled = true
        assertEquals(emptyList<Chunk>(), retriever(pack()).retrieve(INVENTED, 4))
    }

    @Test fun `a question whose words the pack has keeps its sources`() {
        val p = pack()
        val off = run { NothingRelevant.enabled = false; retriever(p).retrieve(REAL, 4) }
        NothingRelevant.enabled = true
        val on = retriever(p).retrieve(REAL, 4)
        assertTrue(on.isNotEmpty())
        assertEquals(off.map { it.chunkId }, on.map { it.chunkId })
    }

    @Test fun `a typo of a word in the passages keeps them`() {
        val got = retriever(pack()).retrieve(TYPO, 4)
        assertTrue(got.isNotEmpty())
    }

    @Test fun `with the switch off the search is as before`() {
        NothingRelevant.enabled = false
        val r = retriever(pack())
        assertTrue(r.retrieve(INVENTED, 4).isNotEmpty())
    }

    @Test fun `no pack in the question's language, or a small library, never declines`() {
        val found = retriever(pack()).also { NothingRelevant.enabled = false }.retrieve(INVENTED, 4)
        NothingRelevant.enabled = true
        // A Portuguese question against an English pack: every Portuguese word is unknown there.
        assertFalse(NothingRelevant.declines("Quais esquemas de assinatura pós-quântica usam funções de hash Zorblatt?", listOf(pack()), found, 0))
        // A pack without a language says nothing about the question's words.
        assertFalse(NothingRelevant.declines(INVENTED, listOf(pack(language = null)), found, 0))
        // Under the size floor (the Encyclopedia cores hold about 49 K articles; the mini pack 25).
        assertFalse(NothingRelevant.declines(INVENTED, listOf(pack()), found, NothingRelevant.MIN_ARTICLES))
        assertTrue(NothingRelevant.declines(INVENTED, listOf(pack()), found, 0))
    }

    @Test fun `a word unknown to the packs that a sent passage has keeps the sources`() {
        val note = Chunk("kb1", "d1", "Zorblatt hashing", "Zorblatt is a hash function family used in signature schemes.")
        assertFalse(NothingRelevant.declines(INVENTED, listOf(pack()), listOf(note), 0))
    }

    // --- the note ---

    @Test fun `no sources after a search gets the note, in the question's language`() {
        val en = RagPure.assembleChatMessages("What is Glamsterveld?", emptyList(), "You are BOAR.", nothingFound = true)
        assertTrue(en.joinToString("\n") { it.content }, en.any { NothingRelevant.NOTE_EN in it.content })
        val pt = RagPure.assembleChatMessages("O que é Glamsterveld?", emptyList(), "You are BOAR.", nothingFound = true)
        assertTrue(pt.joinToString("\n") { it.content }, pt.any { NothingRelevant.NOTE_PT in it.content })
        val plain = RagPure.assemblePrompt("What is Glamsterveld?", emptyList(), "You are BOAR.", nothingFound = true)
        assertTrue(plain, NothingRelevant.NOTE_EN in plain)
    }

    @Test fun `without the flag, or with sources, the prompt is as before`() {
        val src = listOf(Chunk("c", "d", "Amsterdam", "Amsterdam is the capital of the Netherlands."))
        assertEquals(RagPure.assembleChatMessages("What is Glamsterveld?", emptyList(), "You are BOAR."),
            RagPure.assembleChatMessages("What is Glamsterveld?", emptyList(), "You are BOAR.", nothingFound = false))
        assertEquals(RagPure.assembleChatMessages("What is Amsterdam?", src, "You are BOAR."),
            RagPure.assembleChatMessages("What is Amsterdam?", src, "You are BOAR.", nothingFound = true))
        assertEquals(RagPure.assemblePrompt("What is Amsterdam?", src, "You are BOAR."),
            RagPure.assemblePrompt("What is Amsterdam?", src, "You are BOAR.", nothingFound = true))
    }

    private class Model : TextModel {
        val prompts = ArrayList<String>()
        override val hasChatTemplate = false
        override suspend fun formatChat(messages: List<ChatMessage>, enableThinking: Boolean) = FormattedPrompt("", false, "", emptyList(), emptyList())
        override fun generate(prompt: String, sampling: Sampling): Flow<GenerationEvent> { prompts += prompt; return flowOf(GenerationEvent.Piece("I don't know.")) }
        override fun cancel() {}
        override var onGenerated: ((GenerationMetrics) -> Unit)? = null
        override fun close() {}
    }

    @Test fun `the chat's answer paths add the note when the search sent nothing`() = runBlocking {
        val m = Model()
        AnswerPipeline(m, { _, _ -> emptyList() }, { "lookup" }, { false }).answer(AnswerRequest("What is Glamsterveld?", "You are BOAR.")).toList()
        assertTrue(m.prompts.single(), NothingRelevant.NOTE_EN in m.prompts.single())
        val s = Model()
        StagedAnswer({ _, _ -> emptyList() }, { "lookup" }, { false }).answer(StagedRequest("What is Glamsterveld?", "You are BOAR.", "Keep it short.", null, 512), { s }, { false }).toList()
        assertTrue(s.prompts.single(), NothingRelevant.NOTE_EN in s.prompts.single())
    }

    @Test fun `no note when the task doesn't search, when sources came, or with the switch off`() = runBlocking {
        val calc = Model()
        AnswerPipeline(calc, { _, _ -> emptyList() }, { "calculate" }, { true }).answer(AnswerRequest("What is 2 + 2?", "You are BOAR.")).toList()
        assertFalse(NothingRelevant.NOTE_EN in calc.prompts.single())
        val found = Model()
        val src = listOf(Chunk("c", "d", "Amsterdam", "Amsterdam is the capital of the Netherlands."))
        AnswerPipeline(found, { _, _ -> src }, { "lookup" }, { false }).answer(AnswerRequest("What is Amsterdam?", "You are BOAR.")).toList()
        assertFalse(NothingRelevant.NOTE_EN in found.prompts.single())
        NothingRelevant.enabled = false
        val off = Model()
        AnswerPipeline(off, { _, _ -> emptyList() }, { "lookup" }, { false }).answer(AnswerRequest("What is Glamsterveld?", "You are BOAR.")).toList()
        assertFalse(NothingRelevant.NOTE_EN in off.prompts.single())
    }

    @Test fun `a search that found a passage too long for the prompt gets no nothing-found note`() = runBlocking {
        // One sentence of about 1,900 characters: over the lookup budget, so Compress sends none of it.
        val long = listOf(Chunk("c", "d", "Amsterdam", "Amsterdam " + "is a city with canals and bridges and museums ".repeat(42) + "."))
        val m = Model()
        AnswerPipeline(m, { _, _ -> long }, { "lookup" }, { false }).answer(AnswerRequest("What is Amsterdam?", "You are BOAR.")).toList()
        assertFalse(m.prompts.single(), NothingRelevant.NOTE_EN in m.prompts.single())
        val s = Model()
        StagedAnswer({ _, _ -> long }, { "lookup" }, { false }).answer(StagedRequest("What is Amsterdam?", "You are BOAR.", "Keep it short.", null, 512), { s }, { false }).toList()
        assertFalse(s.prompts.single(), NothingRelevant.NOTE_EN in s.prompts.single())
    }

    @Test fun `two declined words that start alike keep their own spellings`() {
        assertEquals(listOf("Zorblatta", "Zorblattb"), NothingRelevant.questionWords("What links Zorblatta and Zorblattb?", listOf("zorblatta", "zorblattb")))
        assertEquals(listOf("Glamstervelt"), NothingRelevant.questionWords("Compare Glamsterveld and Glamstervelt", listOf("glamstervelt")))
        // A stem still finds the word it came from.
        assertEquals(listOf("Glamsterlands"), NothingRelevant.questionWords("Where are the Glamsterlands?", listOf("glamsterland")))
        // A shorter term listed first must not take the word another term spells exactly.
        assertEquals(listOf("Zorblattax", "Zorblatt"), NothingRelevant.questionWords("Zorblatt or Zorblattax?", listOf("zorblat", "zorblatt")))
        assertEquals(listOf("Zorbly"), NothingRelevant.questionWords("Is Zorbly real?", listOf("zorbli")))
    }

    @Test fun `the declined word is remembered as the question spells it`() {
        assertEquals(emptyList<Chunk>(), retriever(pack()).retrieve(INVENTED, 4))
        assertEquals(listOf("Zorblatt"), NothingRelevant.declinedWords(INVENTED))
        assertEquals(listOf("Plurônio"), NothingRelevant.questionWords("Qual é a meia-vida do Plurônio?", listOf("pluronio")))
    }

    @Test fun `the line next to the question names the word the library doesn't have`() {
        val msgs = RagPure.assembleChatMessages("What is Glamsterveld?", emptyList(), "You are BOAR.", nothingFound = true, nothingFoundWords = listOf("Glamsterveld"))
        val user = msgs.last().content
        assertTrue(user, user.contains("nothing on \u201cGlamsterveld\u201d"))
        val plain = RagPure.assembleChatMessages("What is Glamsterveld?", emptyList(), "You are BOAR.", nothingFound = true).last().content
        assertTrue(plain, plain.contains(NothingRelevant.USER_EN))
        val pt = RagPure.assembleChatMessages("Qual é a capital de Amazonária?", emptyList(), "You are BOAR.", nothingFound = true, nothingFoundWords = listOf("Amazonária")).last().content
        assertTrue(pt, pt.contains("não tem nada sobre \u201cAmazonária\u201d"))
    }

    @Test fun `the chat's answer names the word its search declined for`() = runBlocking {
        val r = retriever(pack())
        val m = Model()
        AnswerPipeline(m, { q, k -> r.retrieve(q, k) }, { "lookup" }, { false }).answer(AnswerRequest(INVENTED, "You are BOAR.")).toList()
        assertTrue(m.prompts.single(), m.prompts.single().contains("\u201cZorblatt\u201d"))
    }

    @Test fun `the note is short, one per language`() {
        assertEquals(NothingRelevant.NOTE_PT, NothingRelevant.note(AnswerLanguage.Lang.PT))
        assertEquals(NothingRelevant.NOTE_EN, NothingRelevant.note(AnswerLanguage.Lang.EN))
        assertTrue(NothingRelevant.NOTE_EN.length < 260 && NothingRelevant.NOTE_PT.length < 280)
    }

    // --- health and first aid (health-check-20261205) ---

    @Test fun `a health question with nothing found gets the first-aid note, not say you don't know`() {
        val en = RagPure.assembleChatMessages("My child spilled boiling water on her arm. What should I do?", emptyList(), "You are BOAR.", nothingFound = true, nothingFoundHealth = true)
        assertTrue(en.first().content, en.first().content.contains(NothingRelevant.HEALTH_NOTE_EN))
        assertTrue(en.last().content, en.last().content.contains(NothingRelevant.HEALTH_USER_EN))
        assertFalse(en.joinToString("\n") { it.content }, en.any { NothingRelevant.NOTE_EN in it.content || NothingRelevant.USER_EN in it.content })
        val pt = RagPure.assembleChatMessages("Como tirar um carrapato da pele com segurança?", emptyList(), "You are BOAR.", nothingFound = true, nothingFoundHealth = true)
        assertTrue(pt.joinToString("\n") { it.content }, pt.first().content.contains(NothingRelevant.HEALTH_NOTE_PT) && pt.last().content.contains(NothingRelevant.HEALTH_USER_PT))
        val plain = RagPure.assemblePrompt("My child spilled boiling water on her arm. What should I do?", emptyList(), "You are BOAR.", nothingFound = true, nothingFoundHealth = true)
        assertTrue(plain, plain.contains(NothingRelevant.HEALTH_NOTE_EN) && plain.contains(NothingRelevant.HEALTH_USER_EN) && NothingRelevant.USER_EN !in plain)
    }

    @Test fun `the first-aid note still names a word the library doesn't have`() {
        val user = RagPure.assembleChatMessages("What are the side effects of amoxiphenol?", emptyList(), "You are BOAR.", nothingFound = true,
            nothingFoundWords = listOf("amoxiphenol"), nothingFoundHealth = true).last().content
        assertTrue(user, user.contains("nothing on \u201camoxiphenol\u201d: it may not exist") && user.contains("never invent names, numbers or doses") && user.contains("first-aid"))
    }

    @Test fun `first aid, medicine and a tick are health, look-alikes and crypto are not`() {
        for (q in listOf("My child spilled boiling water on her arm. What should I do right now?", "Someone got an electric shock and is still touching the wire. What do I do?",
                "Como tirar um carrapato da pele com segurança?", "Minha filha pequena bebeu água sanitária. O que eu faço?",
                "What are the side effects of the antibiotic amoxiphenol?", "Qual a dose de Novaprexil para um gato?")) assertTrue(q, NothingRelevant.healthNote(q))
        for (q in listOf("What is Glamsterdam and what are its headline features?", "What is FOCIL (EIP-7805) and what problem does it solve?",
                "Qual é a população da cidade holandesa de Glamsterveld?", "Who won the Vantara Cup final last weekend?")) assertFalse(q, NothingRelevant.healthNote(q))
        NothingRelevant.healthSafe = false
        assertFalse(NothingRelevant.healthNote("Como tirar um carrapato da pele com segurança?"))
    }

    @Test fun `the chat's answer paths give a health question the first-aid note`() = runBlocking {
        val q = "I twisted my ankle and it's swollen. What should I do?"
        val m = Model()
        AnswerPipeline(m, { _, _ -> emptyList() }, { "lookup" }, { false }).answer(AnswerRequest(q, "You are BOAR.")).toList()
        assertTrue(m.prompts.single(), NothingRelevant.HEALTH_USER_EN in m.prompts.single() && NothingRelevant.USER_EN !in m.prompts.single())
        val s = Model()
        StagedAnswer({ _, _ -> emptyList() }, { "lookup" }, { false }).answer(StagedRequest(q, "You are BOAR.", "Keep it short.", null, 512), { s }, { false }).toList()
        assertTrue(s.prompts.single(), NothingRelevant.HEALTH_USER_EN in s.prompts.single() && NothingRelevant.USER_EN !in s.prompts.single())
        val other = Model()
        StagedAnswer({ _, _ -> emptyList() }, { "lookup" }, { false }).answer(StagedRequest("What is Glamsterveld?", "You are BOAR.", "Keep it short.", null, 512), { other }, { false }).toList()
        assertTrue(other.prompts.single(), NothingRelevant.USER_EN in other.prompts.single())
    }

    @Test fun `with the health switch off a health question gets the plain note`() = runBlocking {
        NothingRelevant.healthSafe = false
        val m = Model()
        AnswerPipeline(m, { _, _ -> emptyList() }, { "lookup" }, { false }).answer(AnswerRequest("I twisted my ankle and it's swollen. What should I do?", "You are BOAR.")).toList()
        assertTrue(m.prompts.single(), NothingRelevant.USER_EN in m.prompts.single() && NothingRelevant.HEALTH_USER_EN !in m.prompts.single())
    }
}
