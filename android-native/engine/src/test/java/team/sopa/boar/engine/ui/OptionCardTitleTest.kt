package team.sopa.boar.engine.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Evaluation, How to evaluate, on the F3 (15 Dec): Complete's time, "~1 h 49 min + Deep Research (not timed yet)", took
 * the row and the title broke into "Comple" and "te". The number on the right wraps within a capped width instead.
 */
class OptionCardTitleTest {
    @Test fun `an option card's trailing text wraps in a capped width so the title keeps its words`() {
        val src = File("../app/src/main/java/team/sopa/boar/ui/setup/SetupScreen.kt").readText()
        val marker = "internal fun OptionCard("
        assertTrue(src.contains(marker))
        val card = src.substringAfter(marker).substringBefore("\n}\n")
        val trailing = card.lines().first { it.contains("trailing?.let") }
        assertTrue(trailing, trailing.contains("widthIn(max = TRAILING_MAX)"))
        assertTrue(trailing, trailing.contains("TextAlign.End"))
        assertTrue(src.contains("private val TRAILING_MAX = 140.dp"))
    }
}
