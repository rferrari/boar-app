package team.sopa.boar.engine.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** adam, Nov 28: "boarverse as on/off on display theme can be hidden. on by default". */
class BoarverseOnTest {
    private val vault = File("../app/src/main/java/team/sopa/boar/appearance/TruffleVault.kt").readText()

    @Test fun `the switch is hidden and Boarverse is on`() {
        assertTrue(vault.contains("const val SWITCH_SHOWN = false"))
        // Hidden: on for everyone in builds with Boar Labs; shown again, its saved choice, on by default.
        assertTrue(vault.contains("MutableStateFlow(team.sopa.boar.BuildConfig.EXPERIMENTAL_FEATURES && (!SWITCH_SHOWN || prefs.getBoolean(\"experimental.on\", true)))"))
    }
}
