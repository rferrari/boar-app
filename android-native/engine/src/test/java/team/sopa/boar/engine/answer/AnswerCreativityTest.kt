package team.sopa.boar.engine.answer

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import team.sopa.boar.engine.settings.AppSettings
import java.io.File

/**
 * adam, Dec 8: "temperature as a creative on chat settings", a few levels, the default low so the model invents less;
 * the user can turn it up for more creative answers. Precise 0.2, Balanced 0.3 (the default, measured Dec 2: no
 * looping answers, fewer unsupported numbers than 0.7), Creative 0.7 (BOAR's answers before).
 */
class AnswerCreativityTest {
    @After fun reset() { AnswerTemperature.use(null) }

    @Test fun `three levels, Balanced 0_3 by default`() {
        assertEquals(listOf("precise", "balanced", "creative"), AnswerTemperature.Level.entries.map { it.id })
        assertEquals(listOf(0.2f, 0.3f, 0.7f), AnswerTemperature.Level.entries.map { it.temperature })
        assertEquals(AnswerTemperature.Level.BALANCED, AnswerTemperature.DEFAULT)
        assertEquals(0.3f, AnswerTemperature.current, 0f)
        assertEquals(AnswerTemperature.Level.CREATIVE, AnswerTemperature.Level.of("creative"))
        assertEquals(AnswerTemperature.DEFAULT, AnswerTemperature.Level.of("bogus"))
        assertEquals(AnswerTemperature.DEFAULT, AnswerTemperature.Level.of(null))
    }

    @Test fun `the level in use sets the answers' temperature`() {
        AnswerTemperature.use("creative")
        assertEquals(0.7f, AnswerTemperature.current, 0f)
        AnswerTemperature.use("precise")
        assertEquals(0.2f, AnswerTemperature.current, 0f)
        AnswerTemperature.use(null)
        assertEquals(0.3f, AnswerTemperature.current, 0f)
    }

    @Test fun `the setting is stored, Balanced is stored as nothing, and Reset clears it`() {
        val f = File.createTempFile("settings", ".json").apply { delete(); deleteOnExit() }
        val s = AppSettings(f)
        assertNull(s.answerCreativity)
        s.answerCreativity = "creative"
        assertEquals("creative", AppSettings(f).answerCreativity)
        s.answerCreativity = "balanced"
        assertNull(AppSettings(f).answerCreativity)
        assertTrue("answerCreativity" in AppSettings.PREFERENCE_KEYS)
    }

    @Test fun `the answer paths read the level in use, none a fixed temperature`() {
        val dir = File("src/main/java/team/sopa/boar/engine/answer")
        for (name in listOf("AnswerPipeline.kt", "StagedAnswer.kt", "PlanExecutor.kt")) {
            val s = File(dir, name).also { assertTrue("$name exists", it.isFile) }.readText()
            assertTrue(name, s.contains("AnswerTemperature.current"))
            assertFalse(name, s.contains("Sampling.ANSWER_TEMPERATURE"))
        }
    }

    @Test fun `the chat applies the level before each answer, the evaluation runs at the default`() {
        val chat = File("../app/src/main/java/team/sopa/boar/chat/ChatViewModel.kt").readText()
        assertTrue(chat.contains("AnswerTemperature.use(settings.answerCreativity)"))
        val eval = File("../app/src/main/java/team/sopa/boar/eval/DeviceEvalRunner.kt").readText()
        assertTrue(eval.contains("AnswerTemperature.use(null)"))
        val screen = File("../app/src/main/java/team/sopa/boar/ui/settings/SettingsScreen.kt").readText()
        assertTrue(screen.contains("native.settings.creativity"))
        for (res in listOf("values", "values-pt")) {
            val xml = File("../app/src/main/res/$res/strings_native.xml").readText()
            for (k in listOf("creativity", "creativityNote", "creativity_precise", "creativity_balanced", "creativity_creative"))
                assertTrue("$res $k", xml.contains("name=\"native_settings_$k\""))
        }
    }
}
