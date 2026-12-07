package team.sopa.boar.engine.labs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** BOAR-84 (iPhone test, 26 Nov): "pra qual lado fica o norte?" went to the model, not Nomad's compass. */
class NomadPhrasesTest {
    @Test fun `spoken Portuguese reaches the compass - pra, qual lado, de que lado`() {
        for (q in listOf(
            "pra qual lado fica o norte?", "Pra que lado fica o sul?", "para qual lado fica o leste", "qual lado fica o oeste?",
            "de que lado fica o norte?", "pra onde fica o norte?", "pra onde estou virado?", "pra que lado estou olhando",
            "para qual lado estou apontando?", "qual é o lado do norte?", "pra onde estou virada?",
        )) assertTrue(q, PluginAnswers.isDirectionQuestion(q))
    }

    @Test fun `the cardinal comes from the heading question, not an earlier word`() {
        val q = "Estou indo para o norte, pra qual lado fica o sul?"
        assertTrue(PluginAnswers.isDirectionQuestion(q))
        assertEquals(PluginAnswers.directionAnswer("pra qual lado fica o sul?", 30f, 0f), PluginAnswers.directionAnswer(q, 30f, 0f))
    }

    @Test fun `places and geography still go to the model`() {
        for (q in listOf("pra qual lado fica o norte do Brasil?", "de que lado fica o Norte Shopping?", "qual lado fica o sul de Minas?"))
            assertFalse(q, PluginAnswers.isDirectionQuestion(q))
    }
}
