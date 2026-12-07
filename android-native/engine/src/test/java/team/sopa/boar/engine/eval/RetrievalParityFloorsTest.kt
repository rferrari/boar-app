package team.sopa.boar.engine.eval

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The adb retrieval diagnostic searches with the chat's floors, so its results match the chat (Exp 3, Dec 3). */
class RetrievalParityFloorsTest {
    private fun read(path: String) = File("../app/src/main/java/team/sopa/boar/$path").readText()

    @Test fun `the parity runner and the chat build their Retriever with the same floors`() {
        val services = read("app/BoarServices.kt")
        assertTrue(services.contains("val searchFloors: team.sopa.boar.engine.rag.SearchModelFloors get() = team.sopa.boar.engine.rag.SearchModelFloors.forModel(embeddingSha)"))
        assertTrue(services.contains("{ lexicon }, searchFloors)"))
        val parity = read("eval/RetrievalParityRunner.kt")
        assertTrue(parity.contains("Retriever(services.knowledgeBase"))
        assertTrue(parity.contains("services.searchFloors)"))
    }
}
