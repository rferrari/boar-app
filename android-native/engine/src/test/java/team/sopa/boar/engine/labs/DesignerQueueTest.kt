package team.sopa.boar.engine.labs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** adam, 27 Nov: "we should also queue designer prompts inputs", as the chat queues questions. */
class DesignerQueueTest {
    @Test fun `words queue in order with their style, blank and over the cap are refused`() {
        var q = emptyList<DesignerQueue.Item>()
        q = DesignerQueue.add(q, "a cat", "engraving", id = 1)
        q = DesignerQueue.add(q, "  ", "engraving", id = 2)
        q = DesignerQueue.add(q, "a fox ", "neon", id = 3)
        assertEquals(listOf("a cat" to "engraving", "a fox" to "neon"), q.map { it.subject to it.style })
        repeat(20) { q = DesignerQueue.add(q, "x$it", null, id = 10L + it) }
        assertEquals(DesignerQueue.MAX, q.size)
    }

    @Test fun `the next one is the first, removing one or all works`() {
        val q = listOf(DesignerQueue.Item(1, "a", null), DesignerQueue.Item(2, "b", null), DesignerQueue.Item(3, "c", null))
        val (next, rest) = DesignerQueue.next(q)!!
        assertEquals("a", next.subject)
        assertEquals(listOf("b", "c"), rest.map { it.subject })
        assertEquals(listOf("a", "c"), DesignerQueue.remove(q, 2).map { it.subject })
        assertNull(DesignerQueue.next(emptyList()))
    }

    @Test fun `the page queues while it draws and starts the next when a drawing ends`() {
        val dir = "../app/src/labs/plugins/designer/java/team/sopa/boar/labs/designer"
        val screen = java.io.File("$dir/ImageLabScreen.kt").readText()
        val vm = java.io.File("$dir/ImageLab.kt").readText()
        assertTrue(screen.contains("onSend = { if (busy) { vm.enqueue(subject); subject = \"\" } else vm.generate(subject)"))
        assertTrue(screen.contains("queues = true") && screen.contains("DesignerQueueStrip(state.queued"))
        assertTrue(vm.contains("fun enqueue(subject: String)") && vm.contains("private fun startNext()"))
        // Every run's end (a drawing, the variations, a Stop) starts the next one in line.
        assertTrue(Regex("startNext\\(\\)").findAll(vm).count() >= 4)
        for (d in listOf("values", "values-pt")) {
            val x = java.io.File("../app/src/labs/plugins/designer/res/$d/strings_lab_image.xml").readText()
            assertTrue(d, x.contains("name=\"native_labs_image_queueNote\"") && x.contains("name=\"native_labs_image_clearQueue\""))
        }
    }
}
