package team.sopa.boar.engine.eval

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * t9 2144, option (b): a topic's new version must not change the set version of a question it did not change. adam
 * compares models run on 2.1.0 (topic v1) with later runs; a bump that changes nothing in a question keeps it
 * comparable.
 */
class TopicSetVersionTest {
    private val dir = File("../app/src/main/assets/boar-data/topics")
    private val sets = EvalSets.parse(File("../app/src/main/assets/boar-data/eval-set.json").readText())
    private fun topic(id: String, v: Int) = BenchTopic.parse(File(dir, "$id.v$v.json").readText())

    @Test fun `a v1 question keeps its set version in v2`() {
        val bumped = dir.list()!!.mapNotNull { BenchTopic.fileName(it) }.filter { it.second == 2 }.map { it.first }
        assertTrue(bumped.isNotEmpty())
        for (id in bumped) {
            val v1 = topic(id, 1).queries(sets).associateBy { it.id }
            for (q in topic(id, 2).queries(sets)) {
                val old = v1[q.id] ?: continue
                assertEquals("$id ${q.id} text", old.query, q.query)
                assertEquals("$id ${q.id}", old.setVersion, q.setVersion)
            }
        }
    }

    @Test fun `a question the topic adds or changes carries the new version`() {
        val t = BenchTopic.parse("""{"id":"x","version":2,"title":"X","questions":[
            {"id":"a","query":"same","setVersion":"x-v1"},{"id":"b","query":"new"}]}""")
        val qs = t.queries(sets).associateBy { it.id }
        assertEquals("x-v1", qs.getValue("a").setVersion)
        assertEquals("x-v2", qs.getValue("b").setVersion)
    }

    @Test fun `the three v2 topics are reviewed`() {
        for (id in listOf("quick", "research", "health")) assertEquals(id, "reviewed by t9, 27 Nov", topic(id, 2).status)
    }
}
