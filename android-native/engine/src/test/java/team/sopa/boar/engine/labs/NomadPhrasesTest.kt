package team.sopa.boar.engine.labs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** BOAR-84 (iPhone test, 26 Nov): "pra qual lado fica o norte?" went to the model, not Nomad's compass. */
class NomadPhrasesTest {
    @Test fun `spoken Portuguese reaches the compass - pra, qual lado, de que lado`() {
        for (q in listOf(
            "pra qual lado fica o norte?", "Pra que lado fica o sul?", "para qual lado fica o leste", "qual lado fica o oeste?",
            "de que lado fica o norte?", "pra onde fica o norte?", "pra onde estou virado?", "pra que lado estou olhando",
            "para qual lado estou apontando?", "qual é o lado do norte?",
        )) assertTrue(q, PluginAnswers.isDirectionQuestion(q))
    }

    @Test fun `places and geography still go to the model`() {
        for (q in listOf("pra qual lado fica o norte do Brasil?", "de que lado fica o Norte Shopping?", "qual lado fica o sul de Minas?"))
            assertFalse(q, PluginAnswers.isDirectionQuestion(q))
    }
}
