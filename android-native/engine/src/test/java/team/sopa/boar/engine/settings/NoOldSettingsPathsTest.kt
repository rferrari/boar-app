package team.sopa.boar.engine.settings

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * t9 1945 (after #127, 2.1.0): no text the user reads names Settings › Advanced tweaks, Settings › Experimental or a
 * profile. Engine tweaks are Evaluation › Device setup now, in the Model Catalog; Boar Labs is Settings › Plugins.
 */
class NoOldSettingsPathsTest {
    // native_tweaks_title is the old page's title, read by nothing but an old instrumented test (SettingsDeviceTest).
    private val skip = setOf("native_tweaks_title")
    private val old = Regex("Advanced tweaks|Ajustes avançados|Ajustes avanzados|› *Experimental|Pro profile|perfil Pro", RegexOption.IGNORE_CASE)

    @Test fun `no user-visible string names Advanced tweaks, Settings Experimental or a profile`() {
        val bad = mutableListOf<String>()
        for (d in listOf("values", "values-pt")) for (f in java.io.File("../app/src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings") }) {
            for (m in Regex("<string name=\"([^\"]+)\"[^>]*>([^<]*)</string>").findAll(f.readText()))
                if (m.groupValues[1] !in skip && old.containsMatchIn(m.groupValues[2])) bad += "$d ${m.groupValues[1]}"
        }
        for (g in listOf("en.md", "pt.md")) if (old.containsMatchIn(java.io.File("../app/src/main/assets/boar-guide/$g").readText())) bad += "guide $g"
        assertTrue(bad.joinToString(), bad.isEmpty())
    }
}
