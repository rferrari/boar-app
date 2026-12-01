package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Wizard spec step 2 (2.2.0, BOAR-97): the six extra questions are spread by subject into existing topics and lose the
 * name they carried (ids extra-*, category and set "extra"). adb asks for them as "extra".
 */
class EvalExtraQuestionsTest {
    private val sets = EvalSets.parse(File("../app/src/main/assets/boar-data/eval-set.json").readText())
    private val topicDir = File("../app/src/main/assets/boar-data/topics")
    private val topics = BenchTopic.newest(topicDir.list()!!.toList()).map { BenchTopic.parse(File(topicDir, it).readText()) }.associateBy { it.id }
    private val six = listOf("extra-about-x", "extra-zk-snark", "extra-quadratic-funding", "extra-far-uvc", "extra-zuzalu", "extra-vegan-buenos-aires")

    @Test fun `the six are extra - ids, category and set version`() {
        assertEquals(six, sets.extraSets.map { it.id })
        assertTrue(sets.extraSets.all { it.category == "extra" && it.setVersion == "extra-1" })
    }

    @Test fun `each sits in the topic of its subject, and the old topic is gone`() {
        assertTrue(topics.keys.toString(), "vitalik" !in topics.keys)
        fun has(topic: String, vararg ids: String) {
            val t = topics.getValue(topic)
            assertEquals(topic, 2, t.version)
            val got = t.queries(sets).map { it.id }
            for (id in ids) assertTrue("$topic $id", id in got && t.questions.first { it.id == id }.fromSet)
        }
        has("research", "extra-zk-snark", "extra-quadratic-funding")
        has("health", "extra-far-uvc")
        has("quick", "extra-about-x", "extra-zuzalu", "extra-vegan-buenos-aires")
    }

    @Test fun `adb asks for them as extra`() {
        val r = DeviceEval.resolve(DeviceEval.parseRequest("{\"requestId\":\"x\",\"queries\":[\"extra\"]}"),
            listOf(ModelRef("m", "M")), sets.evalSet, "Adaptive", sets.extraSets)
        assertEquals(six, (r as Resolved.Ok).queries.map { it.id })
    }

    @Test fun `no eval asset, eval code or string names him`() {
        val files = listOf(File("../app/src/main/assets/boar-data/eval-set.json")) + topicDir.listFiles()!! +
            File("../app/src/main/java/team/sopa/boar/eval").listFiles()!! + File("../app/src/main/java/team/sopa/boar/ui/eval").listFiles()!! +
            File("src/main/java/team/sopa/boar/engine/eval").listFiles()!! +
            listOf("values", "values-pt").flatMap { d -> File("../app/src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings") } }
        val hits = files.filter { it.isFile && it.readText().contains("vitalik", ignoreCase = true) }.map { it.name }
        assertTrue(hits.toString(), hits.isEmpty())
    }
}
