package team.sopa.boar.engine.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.chat.KeepGoing
import java.io.File

/** BOAR-250 item 2: a sum is never researched, so no file or article is cited for it. */
class BareSumTest {
    @Test fun `a sum alone, with or without its lead-in, in English and Portuguese`() {
        for (q in listOf("20% de 300", "Quanto é 20% de 300?", "15% of 200", "What is 15% of 200?", "2 + 2", "2+2=", "how much is 12 * 7", "calcule 100 ÷ 4",
            "10 - 3", "1.500,50 + 20", "(2 + 3) * 4", "12 times 7", "12 vezes 7", "100 dividido por 4", "3 x 4", "-2 + 3", "what is 2 + -3?", "2 * (-3)", "-20% of 300", "20% de -300"))
            assertTrue(q, BareSum.matches(q))
    }

    @Test fun `dates, ranges and questions with a subject are not sums`() {
        for (q in listOf("What is 9/11?", "what is 24/7", "1914-1918", "What happened in 1914 - 1918?", "How much is known about dark matter?", "How much is 20% of Brazil's population?",
            "20% de 300 pessoas votaram, por quê?", "World War 2", "2024", "", "What is 2 + 2 in the novel 1984?", "x + 2"))
            assertFalse(q, BareSum.matches(q))
    }

    @Test fun `a long pasted text is read fast`() {
        val t0 = System.nanoTime()
        assertFalse(BareSum.matches("1 + ".repeat(20_000) + "x"))
        assertTrue((System.nanoTime() - t0) / 1e6 < 500)
    }

    @Test fun `Research this is not offered under a sum`() {
        assertEquals(KeepGoing.Step.RESEARCH, KeepGoing.of(KeepGoing.Answer(style = "detailed"), emptyList()).step)
        assertEquals(null, KeepGoing.of(KeepGoing.Answer(style = "detailed", sum = true), emptyList()).step)
        val screen = File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()
        val group = screen.substringAfter("private fun KeepGoingGroup(", "").substringBefore("\n}\n")
        assertTrue(group.contains("sum = team.sopa.boar.engine.routing.BareSum.matches(question)"))
    }

    @Test fun `the chat does not research a sum, with the switch on or from an older answer`() {
        val vm = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(vm.contains("val deep = (deepNow ?: _state.value.deepResearch) && !personal && !team.sopa.boar.engine.routing.BareSum.matches(q)"))
    }
}
