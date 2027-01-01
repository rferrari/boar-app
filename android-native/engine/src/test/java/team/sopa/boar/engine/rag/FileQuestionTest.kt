package team.sopa.boar.engine.rag

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** BOAR-262: which questions are about the user's files as files, in every answer style. */
class FileQuestionTest {
    private fun file(name: String) = OwnFiles.File("c-doc0-$name", name, 3)
    private val housing = file("housing-summary-plain-text.txt")
    private val insurance = file("car-insurance.pdf")
    private val blood = file("blood-test-2026.txt")
    private val files = listOf(housing, insurance, blood)

    @Test fun `the list of files`() {
        for (q in listOf("Which files did I import?", "What files do I have?", "List my files", "Show me all my imports", "How many documents did I import?",
            "What did I import?", "Quais arquivos eu importei?", "Liste meus arquivos", "Quantos arquivos eu tenho?", "Mostre minhas importações", "Que arquivos eu importei?"))
            assertEquals(q, FileQuestion.ListFiles, FileQuestion.of(q, files))
        // Also without files: the answer says there are none.
        assertEquals(FileQuestion.ListFiles, FileQuestion.of("Which files did I import?", emptyList()))
    }

    @Test fun `one file by name`() {
        for (q in listOf("Summarize my housing file", "Summarize my housing summary file", "What does my housing file say about limits?", "What does the housing file say about rent?",
            "Summarize housing-summary-plain-text.txt", "Resuma meu arquivo housing", "O que diz o arquivo sobre housing?", "According to my housing file, how do I join a trust?"))
            assertEquals(q, FileQuestion.Named(housing), FileQuestion.of(q, files))
        assertEquals(FileQuestion.Named(insurance), FileQuestion.of("When does my car insurance document end?", files))
        assertEquals(FileQuestion.Named(blood), FileQuestion.of("What does my blood test say?", files))
        assertEquals(FileQuestion.Named(blood), FileQuestion.of("Summarize my blood test", files))
    }

    @Test fun `the files as a whole, or something in them`() {
        for (q in listOf("Summarize my files", "What are the main points of my documents?", "Which of my files mentions rent?", "Do I have a file about my health?", "What do my files say about taxes?",
            "Compare my housing file with my insurance document", "Resuma meus arquivos", "O que dizem meus documentos sobre aluguel?", "Tenho algum arquivo sobre o carro?", "Quais dos meus arquivos falam de aluguel?"))
            assertEquals(q, FileQuestion.Files, FileQuestion.of(q, files))
    }

    @Test fun `normal questions search everything`() {
        for (q in listOf("What is a community land trust?", "What is car insurance?", "When does my car insurance expire?", "How do I lower my car insurance?", "Which documents do I need for a passport?",
            "How do I delete my files on Linux?", "How do I import my files?", "Where can I find my imports?", "Why are my PDF files so large?", "Do I have to file taxes?", "How many notes are in an octave?",
            "My laptop has many files, is that bad?", "What is a PDF file?", "List all files in Linux", "What is My imports?", "Compare my housing file with Wikipedia", "Is my cholesterol high?",
            "Como eu importo meus arquivos?", "Quais documentos preciso para o passaporte?", "O que é um arquivo PDF?", "Como funciona Minhas importações?"))
            assertEquals(q, FileQuestion.None, FileQuestion.of(q, files))
        assertEquals(FileQuestion.None, FileQuestion.of("Summarize my notes: " + "milk and eggs, ".repeat(30), files))
    }

    @Test fun `a file by its whole name and another by words are both read`() {
        for (q in listOf("Compare housing-summary-plain-text.txt with my car insurance document", "Compare my car insurance file with housing-summary-plain-text.txt"))
            assertEquals(q, FileQuestion.Files, FileQuestion.of(q, files))
        assertEquals(FileQuestion.Named(housing), FileQuestion.of("Summarize my file housing-summary-plain-text.txt", files))
    }

    @Test fun `text given with the question is not looked for in the files`() {
        for (q in listOf("Summarize my notes: milk and eggs", "Resuma minhas notas: leite e ovos"))
            for (f in listOf(files, emptyList())) assertEquals(q, FileQuestion.None, FileQuestion.of(q, f))
        for (q in listOf("Summarize my notes", "Tell me about my files: what do they say on rent?")) assertEquals(q, FileQuestion.Files, FileQuestion.of(q, files))
    }

    @Test fun `a follow-up stays on the file`() {
        val asked = listOf("Summarize my housing file")
        assertEquals(FileQuestion.Named(housing), FileQuestion.of("What does it say about limits?", files, asked))
        assertEquals(FileQuestion.Named(housing), FileQuestion.of("And the costs?", files, asked))
        assertEquals(FileQuestion.Named(housing), FileQuestion.of("And does it mention rent?", files, asked + "What does it say about limits?"))
        assertEquals(FileQuestion.Named(housing), FileQuestion.of("Continue", files, asked))
        assertEquals(FileQuestion.Named(housing), FileQuestion.of("E o que ele diz sobre aluguel?", files, asked))
        // A question with its own subject, or one that asks for the library, leaves it.
        assertEquals(FileQuestion.None, FileQuestion.of("What is gravity?", files, asked))
        assertEquals(FileQuestion.None, FileQuestion.of("Who was Marie Curie and what did she discover?", files, asked))
        assertEquals(FileQuestion.None, FileQuestion.of("What does Wikipedia say about it?", files, asked))
        assertEquals(FileQuestion.None, FileQuestion.of("What does it cost?", files, listOf("What is a heat pump?")))
    }

    @Test fun `no bundled question is taken for one about files, whatever the files are called`() {
        val awkward = listOf("python.pdf", "car-insurance.pdf", "water.txt", "burn.txt", "history.md", "bitcoin.pdf", "brasil.txt", "sangue.pdf", "health-plan.txt").map(::file)
        val data = File("../app/src/main/assets/boar-data")
        val questions = ArrayList<String>()
        fun collect(e: JsonElement) {
            when (e) {
                is JsonObject -> e.forEach { (k, v) -> if (k == "query" && v is JsonPrimitive) questions += v.content else collect(v) }
                is JsonArray -> e.forEach(::collect)
                else -> Unit
            }
        }
        (listOf(File(data, "eval-set.json")) + File(data, "topics").listFiles()!!.toList()).forEach { collect(Json.parseToJsonElement(it.readText())) }
        assertTrue("${questions.size}", questions.size > 100)
        assertEquals(emptyList<String>(), questions.distinct().filter { FileQuestion.of(it, awkward) != FileQuestion.None })
    }

    @Test fun `the list as text`() {
        assertEquals("You haven't imported any files yet. To add some, open Knowledge → My imports in the menu.", FileQuestion.listText(emptyList(), emptyList(), false))
        assertEquals("You have 2 imported files:\n\n- a.txt\n- b.pdf", FileQuestion.listText(listOf(file("a.txt"), file("a.txt"), file("b.pdf")), emptyList(), false))
        assertEquals("Você tem 1 arquivo importado:\n\n- a.txt\n\nDesligados, então não pesquiso neles (ligue em Conhecimento → Minhas importações):\n\n- b.pdf",
            FileQuestion.listText(listOf(file("a.txt")), listOf(file("b.pdf")), true))
        assertTrue(FileQuestion.listText((1..25).map { file("f$it.txt") }, emptyList(), false).endsWith("- f20.txt\n- and 5 more"))
    }
}
