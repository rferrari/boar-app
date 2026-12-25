package team.sopa.boar.engine.labs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.answer.AnswerLanguage
import team.sopa.boar.engine.routing.CalcShortcut
import java.io.File
import java.util.TimeZone

/** BOAR-250 item 3 (BOAR-99): the plugins' instant answers are written in the language the model would answer in. */
class InstantAnswerLanguageTest {
    @After fun reset() { AnswerLanguage.appLanguage = null }

    private val utc = TimeZone.getTimeZone("UTC")
    private fun moon(q: String) = PluginAnswers.moonAnswer(q, 1_797_000_000_000L, utc)

    @Test fun `a Portuguese question gets Portuguese in an English app`() {
        AnswerLanguage.appLanguage = "en"
        val south = PluginAnswers.directionAnswer("de que lado fica o sul?", 90f, 0f)
        assertTrue(south, south.contains("O sul fica a 90° à direita"))
    }

    @Test fun `an English question gets English in a Portuguese app`() {
        AnswerLanguage.appLanguage = "pt"
        assertTrue(PluginAnswers.directionAnswer("which way is south?", 90f, 0f).contains("South is 90° to your right"))
        assertTrue(moon("what phase is the moon tonight?").startsWith("The moon is"))
        assertTrue(PluginAnswers.phoneAnswer("how hot is my phone?", PluginAnswers.PhoneNow(81, true, 39.4, null, null, null)).contains("battery"))
    }

    @Test fun `a phrase that can't tell follows the app`() {
        AnswerLanguage.appLanguage = "pt"
        assertTrue(moon("fase da lua").startsWith("A lua está"))
        AnswerLanguage.appLanguage = "en"
        assertTrue(moon("moon phase").startsWith("The moon is"))
    }

    @Test fun `the labs pass the chat's earlier turns, so the conversation decides before the app`() {
        for ((f, call) in listOf("compass/java/team/sopa/boar/labs/compass/CompassLab.kt" to "directionAnswer(query, heading, tilt, ",
            "lunar/java/team/sopa/boar/labs/lunar/LunarLab.kt" to "moonAnswer(query, System.currentTimeMillis(), earlier = ",
            "pulse/java/team/sopa/boar/labs/pulse/DevicePulseLab.kt" to "PhoneReads.phone(ctx), "))
            assertTrue(f, File("../app/src/labs/plugins/$f").readText().contains(call))
    }

    @Test fun `sums keep their instant answer and their number format in a Portuguese app`() {
        val before = listOf("how long to drive 240 miles at 60 mph", "What is 1,500 °C in Fahrenheit?", "26 miles in km").map { CalcShortcut.answer(it) }
        AnswerLanguage.appLanguage = "pt"
        assertEquals(before, listOf("how long to drive 240 miles at 60 mph", "What is 1,500 °C in Fahrenheit?", "26 miles in km").map { CalcShortcut.answer(it) })
        assertTrue(before.all { it != null })
    }

    @Test fun `a clearly Portuguese conversion is answered in Portuguese`() =
        assertTrue(CalcShortcut.answer("10 km em milhas")!!.text, CalcShortcut.answer("10 km em milhas")!!.text.contains("6,21 milhas"))
}
