package team.sopa.boar.engine.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Dec 8, F3 and the desktop runner: "Qual é a capital de Minas Gerais e quando ela foi fundada?" with the 11 Portuguese
 * packs sent ['Minas Gerais' x3, 'Escola de Minas de Ouro Preto'] and LFM3 answered Ouro Preto, 1876. Each pack keeps 2
 * passages per article, but the V24 rerank took the best 4 of the 24 from every pack together: the same article from
 * several packs filled the sources and Belo Horizonte, found by the search, never reached the prompt.
 */
class RerankArticleCapTest {
    private fun c(id: String, title: String) = Chunk(chunkId = id, docId = id, title = title, body = "$title $id")

    @Test fun `one article takes at most 2 of the sources, across packs`() {
        val ordered = listOf(
            c("pack:core:1", "Minas Gerais"), c("pack:geo:2", "Minas Gerais"), c("pack:hist:3", "minas gerais "),
            c("pack:core:4", "Belo Horizonte"), c("pack:school:5", "Escola de Minas de Ouro Preto"),
        )
        val kept = PassageRerank.capPerArticle(ordered, 4)
        assertEquals(listOf("pack:core:1", "pack:geo:2", "pack:core:4", "pack:school:5"), kept.map { it.chunkId })
    }

    @Test fun `passages over the cap still fill places nothing else takes`() {
        val ordered = listOf(c("a:1", "Minas Gerais"), c("b:2", "Minas Gerais"), c("c:3", "Minas Gerais"), c("d:4", "Belo Horizonte"))
        assertEquals(listOf("a:1", "b:2", "d:4", "c:3"), PassageRerank.capPerArticle(ordered, 4).map { it.chunkId })
    }

    @Test fun `the question's language fills first, its passages over the cap included`() {
        // CodeRabbit, PR 167 - another language's passages only fill places the question's language leaves (PackLanguageOrder).
        val ordered = listOf(
            c("pack:pt-a:1", "Minas Gerais"), c("pack:pt-b:2", "Minas Gerais"), c("pack:pt-c:3", "Minas Gerais"),
            c("pack:en:4", "Belo Horizonte"),
        )
        val kept = PassageRerank.capPerArticle(ordered, 4) { it.chunkId.startsWith("pack:en:") }
        assertEquals(listOf("pack:pt-a:1", "pack:pt-b:2", "pack:pt-c:3", "pack:en:4"), kept.map { it.chunkId })
        assertEquals(listOf("pack:pt-a:1", "pack:pt-b:2", "pack:pt-c:3"), PassageRerank.capPerArticle(ordered, 3) { it.chunkId.startsWith("pack:en:") }.map { it.chunkId })
    }

    @Test fun `the search's pool caps within the language order`() {
        val src = File("src/main/java/team/sopa/boar/engine/rag/Retriever.kt").readText()
        assertTrue(src.contains("private fun retrieveAll("))
        val body = src.substringAfter("private fun retrieveAll(").substringBefore("\n    private fun ")
        assertTrue(body.contains("topK) { order?.otherLanguage(it) == true }"))
    }

    @Test fun `the rerank applies the cap`() {
        val src = File("src/main/java/team/sopa/boar/engine/rag/PassageRerank.kt").readText()
        assertTrue(src.contains("fun rerank("))
        val body = src.substringAfter("fun rerank(").substringBefore("\n    }\n")
        assertTrue(body.contains("capPerArticle("))
    }

    @Test fun `the search's pool applies the cap, so the rerank sees other articles`() {
        // With 11 packs the English name "Minas Gerais" brought its article from every pack: Belo Horizonte never got in.
        val src = File("src/main/java/team/sopa/boar/engine/rag/Retriever.kt").readText()
        assertTrue(src.contains("private fun retrieveAll("))
        val body = src.substringAfter("private fun retrieveAll(").substringBefore("\n    private fun ")
        assertTrue(body.contains("PassageRerank.capPerArticle("))
    }
}
