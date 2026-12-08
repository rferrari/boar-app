package team.sopa.boar.engine.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.answer.Summarize
import java.io.File

/**
 * BOAR-133 (bielcx, Dec 2): the iPhone test of BOAR Simple found engine rules the Android shares (two ported here; "teste" as a greeting is not: adam, Dec 8, no more words on the greeting list to cover a prompt problem); the iOS fix is
 * sopa-agency/boar-ios-app#78, ported here.
 */
class ChatRulesTest {
    @Test fun `a reply to small talk offers nothing to keep going with`() {
        for (style in listOf("succinct", "detailed")) {
            val n = KeepGoing.of(KeepGoing.Answer(style = style, hasSources = true, smallTalk = true), listOf("A", "B"))
            assertNull(style, n.step)
            assertTrue(style, n.followUps.isEmpty())
        }
        // A question still gets Continue.
        assertEquals(KeepGoing.Step.CONTINUE, KeepGoing.of(KeepGoing.Answer(style = "succinct"), emptyList()).step)
    }

    @Test fun `the chat passes small talk to the keep going table`() {
        val screen = File("../app/src/main/java/team/sopa/boar/ui/chat/ChatScreen.kt").readText()
        assertTrue(screen.contains("KeepGoing.Answer("))
        val call = screen.substringAfter("KeepGoing.Answer(").substringBefore("), follow)")
        assertTrue(call.contains("smallTalk = team.sopa.boar.engine.routing.ShortAnswer.isSmallTalk(question)"))
    }

    @Test fun `words run together in a title get their spaces back`() {
        assertEquals("Great Wall History Moon", Summarize.cleanTitle("GreatWallHistoryMoon"))
        assertEquals("História Do Brasil Colonial", Summarize.cleanTitle("HistóriaDoBrasilColonial"))
        for (t in listOf("iPhone Battery Tips", "McDonald Menu Prices", "NASA Moon Landing", "Great Wall History"))
            assertEquals(t, Summarize.cleanTitle(t))
    }
}
