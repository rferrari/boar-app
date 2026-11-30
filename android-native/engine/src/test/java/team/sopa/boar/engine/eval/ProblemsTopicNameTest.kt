package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** adam, 30 Nov: the topic reads "Known problem prompts"; only its names change, its id stays "problems". */
class ProblemsTopicNameTest {
    @Test fun `the problems topic is named Known problem prompts in English and Portuguese`() {
        val t = BenchTopic.parse(File("../app/src/main/assets/boar-data/topics/problems.v1.json").readText())
        assertEquals("problems", t.id)
        assertEquals("Known problem prompts", t.title)
        assertEquals("Prompts de problemas conhecidos", t.titlePt)
    }
}
