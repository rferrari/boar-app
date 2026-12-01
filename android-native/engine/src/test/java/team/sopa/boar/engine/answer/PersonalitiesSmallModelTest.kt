package team.sopa.boar.engine.answer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PersonalitiesSmallModelTest {
    private val p = Personalities.parse(File("../app/src/main/assets/boar-data/personalities.json").readText())

    @Test fun `a small model gets Detailed without the do-what-the-user-asks sentence`() {
        val (small, smallReminder) = p.promptFor("detailed", null, smallModel = true)
        val (big, _) = p.promptFor("detailed", null, smallModel = false)
        assertFalse(small.contains("Always do what the user asks"))
        assertTrue(big.contains("Always do what the user asks"))
        // Prompt v2.1, then arm D (adam, 1 Dec): both start with who BOAR is, the same rules; only the big model keeps "do what the user asks".
        assertTrue(small.startsWith("You are Boar, an offline research assistant on this phone."))
        assertTrue(big.startsWith(small))
        assertTrue(smallReminder!!.startsWith("Direct answer first. Only what the sources support, at most 150 words."))
    }

    @Test fun `styles without small-model texts are the same for every model`() {
        assertEquals(p.promptFor("succinct", null, smallModel = true), p.promptFor("succinct", null, smallModel = false))
        assertEquals("mine" to null, p.promptFor("custom", "mine", smallModel = true))
    }
}
