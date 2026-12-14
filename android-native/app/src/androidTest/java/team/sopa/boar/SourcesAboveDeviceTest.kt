package team.sopa.boar

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import team.sopa.boar.chat.ChatState
import team.sopa.boar.chat.Source
import team.sopa.boar.chat.UiMessage
import team.sopa.boar.ui.I18n
import team.sopa.boar.ui.chat.ChatScreen
import team.sopa.boar.ui.theme.BoarTheme

/**
 * The sources of an answer on the phone: the quote cards over the answer (one design for every answer since Dec 13,
 * in place of the B+ block of Nov 10). They stay when the answer starts, fold from their heading, keep the other
 * sources behind "+N sources", and a tap on a card opens its source. Draws ChatScreen from a state, no model.
 */
@RunWith(AndroidJUnit4::class)
class SourcesAboveDeviceTest {
    @get:Rule val compose = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private fun t(key: String, vararg args: Pair<String, Any?>) = I18n.t(ctx, key, *args)

    private fun source(i: Int) = Source("Article $i", "corpus", 0.8, docId = "doc$i",
        body = "Canberra was chosen in 190$i as a compromise between Sydney and Melbourne.")

    private fun chat(sources: List<Source>, text: String, answering: Boolean) = ChatState(
        sessionId = "s",
        messages = listOf(UiMessage("q", "user", "Why was Canberra built?"), UiMessage("a", "assistant", text, sources)),
        answeringId = if (answering) "a" else null,
    )

    private val read = mutableListOf<Source>()

    private fun draw(state: () -> ChatState) = compose.setContent {
        BoarTheme { ChatScreen(state(), onSend = {}, onStop = {}, onNewChat = {}, onMenu = {}, onSetTone = {}, onSetDeepResearch = {}, onRate = { _, _ -> },
            onReadSource = { read += it }) }
    }

    private fun heading(count: Int) = t("native.staged.facts", "count" to count)
    private fun card(i: Int) = compose.onNodeWithText("— Article $i", useUnmergedTree = true)

    @Test fun theCardsStayWhenTheAnswerStarts() {
        var state by mutableStateOf(chat(listOf(source(1), source(2)), "", answering = true))
        draw { state }
        compose.onNodeWithText(heading(2)).assertExists()
        // The answer starts streaming, then finishes: the cards are still there each time.
        state = chat(listOf(source(1), source(2)), "Canberra was a compromise [1].", answering = true)
        compose.waitForIdle()
        compose.onNodeWithText(heading(2)).assertExists()
        state = chat(listOf(source(1), source(2)), "Canberra was a compromise between Sydney and Melbourne [1].", answering = false)
        compose.waitForIdle()
        compose.onNodeWithText(heading(2)).assertExists()
        card(1).assertExists()
        // Neither of the older designs is drawn: the block above, the list under the answer.
        compose.onNodeWithText(t("native.sources.title", "count" to 2), substring = true).assertDoesNotExist()
        compose.onNodeWithText(t("sourceFootnotes.title")).assertDoesNotExist()
    }

    @Test fun theHeadingFoldsTheCardsAndOpensThemAgain() {
        draw { chat(listOf(source(1)), "An answer [1].", answering = false) }
        card(1).assertExists()
        compose.onNodeWithText(heading(1)).performClick()
        compose.waitForIdle()
        card(1).assertDoesNotExist()
        compose.onNodeWithText(heading(1), substring = true).performClick()
        compose.waitForIdle()
        card(1).assertExists()
    }

    @Test fun theOtherSourcesAreBehindMoreSources() {
        draw { chat((1..5).map { source(it) }, "An answer [1].", answering = false) }
        compose.waitForIdle()
        // Three quotes, and the other two one tap away.
        assertEquals(3, (1..5).count { compose.onAllNodesWithText("— Article $it", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() })
        compose.onNodeWithText(t("native.staged.moreSources", "count" to 2), substring = true).performClick()
        compose.waitForIdle()
        for (i in 1..5) card(i).assertExists()
        compose.onNodeWithText(t("native.staged.lessSources")).performClick()
        compose.waitForIdle()
        assertEquals(3, (1..5).count { compose.onAllNodesWithText("— Article $it", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() })
    }

    @Test fun aTapOnACardOpensItsSource() {
        draw { chat(listOf(source(1)), "An answer [1].", answering = false) }
        card(1).performClick()
        compose.waitForIdle()
        assertEquals(listOf("doc1"), read.map { it.docId })
    }
}
