package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.answer.StagedAnswer
import team.sopa.boar.engine.db.JdbcSqlite
import team.sopa.boar.engine.routing.LabTools
import java.io.File

/**
 * adam, Dec 15: Facts never answers in BOAR's place. A question it matches gets the table's line as one more source,
 * with a card, kept whole in the prompt and counted by the number check.
 */
class FactsAsSourceTest {
    private val facts = Facts(File("../app/src/labs/plugins/facts/res/raw/lab_facts_facts_v1.json").readText())
    private val lab by lazy { File("../app/src/labs/plugins/facts/java/team/sopa/boar/labs/facts/FactsLab.kt").readText() }

    private fun library(title: String, body: String) = Chunk("wiki-$title", "wiki-$title", title, body)

    @Test fun `a matched question gets one dated Wikidata source naming what it is about`() {
        val s = LabTools.factsSource(facts, "What is the population of Brazil?")!!
        assertEquals(Facts.DOC_ID, s.docId)
        assertEquals("Wikidata: Brazil", s.title)
        assertTrue(s.body, s.body.contains("214.2 million (2026)"))
        assertEquals("Wikidata (CC0), offline table as of 2026-10-06", s.source)
        val cmp = LabTools.factsSource(facts, "Does Brazil have more people than Russia?")!!
        assertEquals("Wikidata: Brazil and Russia", cmp.title)
        assertTrue(cmp.body, cmp.body.contains("214.2 million") && cmp.body.contains("146.1 million"))
        // Two countries with no single property asked: their figures, as before.
        assertEquals("Wikidata: Brazil and Russia", LabTools.factsSource(facts, "Compare Brazil and Russia")!!.title)
    }

    @Test fun `no source for a question Facts doesn't match, a Portuguese one, a health one or a seed phrase one`() {
        for (q in listOf("What is photosynthesis?", "Qual é a população do Brasil?", "What is the population of Brazil? I have chest pain and need a doctor",
                "Should I type my seed phrase to see the population of Brazil?"))
            assertNull(q, LabTools.factsSource(facts, q))
    }

    @Test fun `the plugin adds the source and never answers in BOAR's place`() {
        assertFalse(lab.contains("override val answerTool"))
        assertTrue(lab.contains("LabTools.factsSource(table, query, "))
        assertFalse(lab.contains("countryContext("))
    }

    @Test fun `the table line is kept whole when the sources are cut to fit`() {
        val src = LabTools.factsSource(facts, "Does Brazil have more people than Russia?")!!
        val long = (1..6).map { i -> library("Brazil $i", (1..12).joinToString(" ") { "Brazil has many people and a large population in sentence $it of part $i." }) }
        val kept = Compress.forAnswer("Does Brazil have more people than Russia?", long + src, "lookup").chunks
        val table = kept.single { it.docId == Facts.DOC_ID }
        // Whole: every word kept (Compress folds line breaks into spaces, as for every source).
        assertEquals(src.body.split(Regex("\\s+")), table.body.split(Regex("\\s+")))
    }

    @Test fun `the number check counts the table's numbers`() {
        val src = LabTools.factsSource(facts, "Does Brazil have more people than Russia?")!!
        val answer = "Yes. Brazil has 214.2 million people and Russia 146.1 million [1]."
        assertEquals(emptyList<String>(), StagedAnswer.unsupportedNumbers(answer, listOf("${src.title}\n${src.body}")))
    }

    @Test fun `its card opens in the reader with the table's line`() {
        val src = LabTools.factsSource(facts, "What is the population of Brazil?")!!
        val a = SourceArticle.read(src.docId, src.title, KnowledgeBase(JdbcSqlite()), emptyList(), passage = src.body)
        assertNotNull(a)
        assertEquals("Wikidata: Brazil", a!!.title)
        assertEquals(src.body, a.text)
        assertEquals(src.source, a.source)
        val reader = File("../app/src/main/java/team/sopa/boar/ui/chat/SourceReader.kt").readText()
        assertTrue(reader.contains("SourceArticle.read(docId, title, services.knowledgeBase, services.packs, passage = passage)"))
    }

    @Test fun `stages get twice the passages and keep their half plus one source`() {
        val asked = mutableListOf<Pair<Int, Int>>()
        fun retrieve(k: Int, ownPlace: Int) = (1..k).map { library("t$it", "b") }.also { asked += k to ownPlace }
        val extra = library("extra", "x")
        val out = StagedSearch.run("q", 4, ownOnly = false, stages = listOf({ _, c, k -> c.take(k) + extra })) { k, own -> retrieve(k, own) }
        assertEquals(listOf(8 to 4), asked)
        assertEquals(5, out.size)
        assertEquals("wiki-extra", out.last().chunkId)
        // A stage that fails is skipped; with no stage the search is the plain one.
        // A failing stage is skipped: the search keeps its own, at most topK plus one, as before.
        assertEquals(5, StagedSearch.run("q", 4, false, listOf({ _, _, _ -> error("boom") })) { k, own -> retrieve(k, own) }.size)
        asked.clear()
        assertEquals(4, StagedSearch.run("q", 4, false, emptyList()) { k, own -> retrieve(k, own) }.size)
        assertEquals(listOf(4 to 4), asked)
    }

    @Test fun `My imports never gets a stage's source`() {
        var called = false
        val out = StagedSearch.run("What is the population of Brazil?", 4, ownOnly = true, stages = listOf({ _, c, _ -> called = true; c })) { k, _ ->
            (1..k).map { library("own$it", "b") } }
        assertFalse(called)
        assertEquals(4, out.size)
    }

    @Test fun `the chat and the benchmark both search through it, the benchmark with the request's plugins`() {
        val services = File("../app/src/main/java/team/sopa/boar/app/BoarServices.kt").readText()
        assertTrue(services.contains("StagedSearch.run(query, topK, params.ownOnly"))
        val bench = File("../app/src/main/java/team/sopa/boar/eval/DeviceEvalRunner.kt").readText()
        assertTrue(bench.contains("StagedSearch.run(query, k, params.ownOnly") && bench.contains("runStages = labs?.mapNotNull { it.searchStage }"))
    }

    // CodeRabbit on #197: with many countries the table line passed the whole-file cap (120 tokens) and lost its last
    // countries and its source line, in the chat and in Deep Research's sub-questions.
    private val many = "Compare Brazil, Russia, Canada, India, Australia, Japan and France"
    private fun wholeTable(kept: List<Chunk>, src: Chunk) {
        val table = kept.single { it.docId == Facts.DOC_ID }
        assertEquals(src.body.split(Regex("\\s+")), table.body.split(Regex("\\s+")))
    }

    @Test fun `a table line naming seven countries reaches the answer whole`() {
        val src = LabTools.factsSource(facts, many)!!
        assertTrue(src.body, src.body.contains("France") && src.body.contains("Wikidata (CC0)"))
        val long = (1..6).map { i -> library("Country $i", (1..12).joinToString(" ") { "Brazil and France have many people in sentence $it of part $i." }) }
        wholeTable(Compress.forAnswer(many, long + src, "lookup").chunks, src)
    }

    @Test fun `Deep Research keeps the table line whole in a sub-question`() {
        val src = LabTools.factsSource(facts, many)!!
        val long = (1..6).map { i -> library("Country $i", (1..12).joinToString(" ") { "Brazil and France have many people in sentence $it of part $i." }) }
        wholeTable(team.sopa.boar.engine.routing.ResearchContext.compressContext(many, long + src, tokenBudget = 900).chunks, src)
    }

    // CodeRabbit on #197: the old instant answer checked the earlier user turns for health; the source does too.
    @Test fun `a health conversation gets no source, even when the question names a country`() {
        val q = "What is the population of Brazil?"
        assertNotNull(LabTools.factsSource(facts, q))
        assertNull(LabTools.factsSource(facts, q, listOf("I have chest pain and need a doctor")))
        val lab = File("../app/src/labs/plugins/facts/java/team/sopa/boar/labs/facts/FactsLab.kt").readText()
        assertTrue(lab.contains("LabTools.factsSource(table, query, team.sopa.boar.plugins.PipelineStages.userTurns)"))
        val chat = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(chat.contains("team.sopa.boar.plugins.PipelineStages.userTurns = prior.filter { it.role == \"user\" }.map { it.text }"))
        for (d in listOf("values", "values-pt")) {
            val how = File("../app/src/labs/plugins/facts/res/$d/strings_lab_facts.xml").readText()
            assertTrue(d, how.contains("A health conversation") || how.contains("Uma conversa sobre saúde"))
        }
    }
}
