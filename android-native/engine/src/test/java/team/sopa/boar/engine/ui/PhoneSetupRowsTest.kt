package team.sopa.boar.engine.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Phone setup › Custom in the row pattern (adam's approved mock-up, 30 Nov: files/settings-mockup/phone-setup-custom.html). */
class PhoneSetupRowsTest {
    private val app = "../app/src/main"
    private val setup = File("$app/java/team/sopa/boar/ui/eval/DeviceSetup.kt").readText()
    private val rows: String
        get() {
            assertTrue(setup.contains("internal fun EngineRows("))
            return setup.substringAfter("internal fun EngineRows(").substringBefore("\n}\n")
        }

    @Test fun `numbers get an Auto switch and a slider, choices a picker, no chips left`() {
        for (k in listOf("threads", "threadsBatch", "context", "batch", "microBatch", "timeout"))
            assertTrue(k, rows.contains("AutoSliderRow(t(\"native.tweaks.$k\")") || rows.contains("AutoSliderRow(\n        t(\"native.tweaks.$k\")"))
        for (k in listOf("cores", "kv", "flash", "repack", "thinking", "moe"))
            assertTrue(k, rows.contains("ValueRow(t(\"native.tweaks.$k\")"))
        for (k in listOf("cpuBuild", "load", "presets")) assertTrue(k, rows.contains("ValueRow(\n        t(\"native.tweaks.$k\")"))
        assertTrue(rows.contains("SwitchRow(t(\"native.tweaks.strict\")"))
        assertFalse(rows.contains("Choices("))
    }

    @Test fun `the preset is a picker on top, Balanced first, Custom when a row differs`() {
        assertTrue(rows.contains("TweakPreset.MENU.map"))
        assertTrue(rows.contains("otherwise = t(\"native.tweaks.presetCustomName\")"))
        assertTrue(rows.indexOf("native.tweaks.presets") < rows.indexOf("native.tweaks.threads\""))
        // Fastest's heat card stays.
        assertTrue(rows.contains("t(\"native.tweaks.runWarning\")"))
    }

    @Test fun `three groups in order, then Reset all as a bordered button`() {
        val speed = rows.indexOf("native.tweaks.groupSpeed")
        val memory = rows.indexOf("native.tweaks.groupMemory")
        val answers = rows.indexOf("native.tweaks.groupAnswers")
        assertTrue(speed in 0 until memory && memory < answers)
        assertTrue(rows.indexOf("native.tweaks.cpuBuild\"") in speed until memory)
        assertTrue(rows.indexOf("native.tweaks.context\"") in memory until answers)
        assertTrue(rows.indexOf("native.tweaks.timeout\"") > answers)
        assertTrue(rows.contains("RowButton(t(\"native.tweaks.resetAll\"), enabled = !tw.isAuto) { save(EngineTweaks()) }"))
    }

    @Test fun `its words are in English and Portuguese`() {
        for (d in listOf("values", "values-pt")) {
            val x = File("$app/res/$d/strings_native.xml").readText()
            for (k in listOf("valueAuto", "autoDot", "presetCustomName", "groupSpeed", "groupMemory", "groupAnswers"))
                assertTrue("$d $k", x.contains("name=\"native_tweaks_$k\""))
        }
    }
}
