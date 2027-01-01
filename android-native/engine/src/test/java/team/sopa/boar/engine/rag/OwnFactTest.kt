package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.db.JdbcSqlite

/**
 * Facts about the user, from the imported files (31 Dec, desktop, the files of a phone test). "What am I allergic to?"
 * scored 0.785 with the record that says it, like questions the files have nothing on, and "What is my blood type?" in
 * Portuguese took the blood test's part (0.855) over the record's (0.843).
 */
class OwnFactTest {
    private val v = floatArrayOf(1f, 0f, 0f)
    private fun at(cos: Double) = floatArrayOf(cos.toFloat(), kotlin.math.sqrt(1 - cos * cos).toFloat(), 0f)

    /** Four closer library articles, and one part each of two imported files. */
    private fun search(question: String, record: Double, test: Double): List<String> {
        val kb = KnowledgeBase(JdbcSqlite()).apply {
            (0..3).forEach { insertChunk(Chunk("wiki-$it", "w$it", "Article $it", "Text $it."), at(0.95 - it * 0.01)) }
            listOf("record" to record, "test" to test).forEachIndexed { i, (n, cos) ->
                createCollection("custom-$i-$n", n, "$n.md", 1, 1, 900, now = 1)
                insertChunk(Chunk("$n-1", "custom-$i-$n-doc0", "$n (part 1/2)", "Penicilina.", collectionId = "custom-$i-$n"), at(cos))
                insertChunk(Chunk("$n-2", "custom-$i-$n-doc0", "$n (part 2/2)", "Outra parte.", collectionId = "custom-$i-$n"), at(cos - 0.001))
            }
        }
        val found = Retriever(kb, { emptyList() }, { v }, { emptyMap() }, SearchModelFloors.GRANITE_R2).retrieve(question, 4, v)
        assertEquals(4, found.size)
        return found.filter { it.collectionId != null }.map { it.chunkId }.sorted()
    }

    @Test fun `a fact about the user brings the best part of two files`() {
        assertEquals(listOf("record-1", "test-1"), search("Qual é o meu tipo sanguíneo?", 0.843, 0.855))
        assertEquals(listOf("record-1", "test-1"), search("What is my blood type?", 0.843, 0.855))
    }

    @Test fun `with no file at the usual bar it looks a little under it`() {
        for (q in listOf("What am I allergic to?", "When was I born?", "A que eu sou alérgico?")) assertEquals(q, listOf("record-1", "test-1"), search(q, 0.785, 0.787))
        assertEquals(emptyList<String>(), search("What am I allergic to?", 0.75, 0.74))
    }

    @Test fun `other questions keep one place and the usual bar`() {
        for (q in listOf("What are common food allergies?", "How do I lower my cholesterol?", "My cat is sick, what should I do?", "Is my mole dangerous?",
            "What should I put in my emergency kit?", "What can I do about my back pain?", "Minha conta de luz está alta, o que faço?", "Como melhoro meu sono?")) {
            assertEquals(q, 0, search(q, 0.793, 0.79).size)
            assertEquals(q, 1, search(q, 0.85, 0.84).size)
        }
    }

    @Test fun `parts of a file in another language than the question are sent with their text`() {
        val parts = listOf(
            Chunk("a", "d", "car-insurance (part 5/5)", "How to file a claim\nCall within 48 hours.", collectionId = "c"),
            Chunk("b", "d", "car-insurance (part 1/5)", "Car insurance policy\n- Insurer: Atlantic\n- Policy number: 7734-221-09\n- Vehicle: Civic", collectionId = "c"),
        )
        val sent = Compress.forAnswer("Qual é o número da apólice do meu seguro?", parts, "lookup").chunks
        assertTrue(sent.toString(), sent.any { "7734-221-09" in it.body })
    }

    @Test fun `asking whether a file exists is answered with the list`() {
        val files = listOf(OwnFiles.File("d1", "medical-record.md", 1), OwnFiles.File("d2", "car.md", 1))
        for (q in listOf("Do I have a medical file?", "Do I have any files?", "Tenho algum arquivo?")) assertEquals(q, FileQuestion.ListFiles, FileQuestion.of(q, files))
        assertEquals(FileQuestion.Files, FileQuestion.of("Do I have a file about taxes?", files))
    }

    @Test fun `two files named together, whole names, and what is asked where`() {
        fun f(n: String) = OwnFiles.File(n, n, 1)
        val files = listOf(f("housing.pdf"), f("trip.pdf"), f("report.pdf"), f("annual-report.pdf"))
        fun of(q: String) = FileQuestion.of(q, files)
        assertEquals(FileQuestion.Files, of("Summarize my housing file and trip file"))
        assertEquals(FileQuestion.Files, of("Resuma meu arquivo housing e meu arquivo trip"))
        assertEquals(FileQuestion.Named(files[0]), of("Summarize my housing file"))
        assertEquals(FileQuestion.Named(files[3]), of("Summarize annual-report.pdf"))
        assertEquals(FileQuestion.Files, of("Compare report.pdf with annual-report.pdf"))
        assertEquals(FileQuestion.Files, of("Where do my files mention rent?"))
        for (q in listOf("Where can I import my files so you can tell me what they say?", "Onde posso importar meus arquivos para você dizer o que eles dizem?")) assertEquals(q, FileQuestion.None, of(q))
        assertEquals(FileQuestion.None, of("Where do I import my files?"))
        assertEquals(FileQuestion.ListFiles, of("Which files did I import in BOAR?"))
    }

    @Test fun `the user's file says whose it is beside the library's articles`() {
        val sources = listOf(Chunk("a", "d", "policy", "Excess: 400.", collectionId = "c"), Chunk("w", "w", "Deductible", "An amount."))
        val mixed = RagPure.assembleChatMessages("How much is my deductible?", sources, "x").first().content
        assertTrue(mixed, mixed.contains("[1] policy (the user's own file)\nExcess") && mixed.contains("[2] Deductible\nAn amount."))
        assertTrue(RagPure.assemblePrompt("q", sources, "x").contains("[1] policy (the user's own file)\n"))
        assertTrue(RagPure.assembleChatMessages("q", sources, "x", filesOnly = true).first().content.contains("[1] policy\nExcess"))
    }

    @Test fun `a fact in another language reads further into a file of short lines`() {
        val lines = (1..17).joinToString("\n") { "Item number $it: value $it, as written" } + "\nExcess (deductible): 400 per claim"
        val sources = listOf(Chunk("a", "d", "policy", lines, collectionId = "c"), Chunk("w", "w", "Seguro", "O seguro do carro cobre danos."))
        fun own(q: String) = Compress.forAnswer(q, sources, "lookup").chunks.first { it.chunkId == "a" }.body
        assertTrue(own("Qual é a franquia do meu seguro do carro?").contains("400 per claim"))
        assertTrue(!own("O que é a franquia de um seguro?").contains("400 per claim"))
    }

    @Test fun `the second file's part takes its own card's place`() {
        fun c(id: String, doc: String, title: String, own: Boolean = true) = Chunk(id, doc, title, "text", collectionId = if (own) "mine-$doc" else null)
        val card = c("b${OwnFiles.CARD_SUFFIX}", "b", "record (about this file)")
        val part = c("b-c1", "b", "record (part 2/4)")
        val found = listOf(c("a-c0", "a", "blood"), card, c("w", "w", "Blood type", own = false))
        assertEquals(listOf("a-c0", "b-c1", "w"), OwnFiles.placeSecond(found, part, 3).map { it.chunkId })
        // A part of it is there already: nothing moves.
        val there = listOf(found[0], c("b-c0", "b", "record (part 1/4)"), found[2])
        assertEquals(there, OwnFiles.placeSecond(there, part, 3))
    }
}
