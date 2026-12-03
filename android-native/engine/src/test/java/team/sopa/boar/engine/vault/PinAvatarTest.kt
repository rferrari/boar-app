package team.sopa.boar.engine.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * adam, Dec 3: "on PIN, show the selected boar avatar". Every PIN screen that shows the face (lock, set, confirm, the
 * offer) wears the equipped boar, BOAR's own brand_pfp until one is equipped, and changes when another is equipped.
 */
class PinAvatarTest {
    private fun app(path: String) = java.io.File("../app/src/main/java/team/sopa/boar/$path").readText()

    @Test fun `the PIN screens show the equipped boar, falling back to brand_pfp`() {
        val pin = app("ui/security/PinScreens.kt")
        val face = "private fun pinFace(): Int = team.sopa.boar.appearance.TruffleVault.avatar(team.sopa.boar.appearance.LocalTruffle.current, R.drawable.brand_pfp)"
        assertTrue(pin.contains(face))
        // brand_pfp only as the fallback: no screen hardcodes it.
        assertFalse(pin.contains("painterResource(R.drawable.brand_pfp)"))
        assertEquals(1, pin.split("R.drawable.brand_pfp").size - 1)
        // The number pad (lock, set, confirm) and the offer both use it.
        assertTrue(pin.contains("fun PinPad(") && pin.contains("fun PinOffer("))
        val pad = pin.substringAfter("fun PinPad(").substringBefore("\n}\n")
        val offer = pin.substringAfter("fun PinOffer(").substringBefore("\n}\n")
        for (part in listOf(pad, offer)) assertTrue(part.contains("Image(painterResource(pinFace())"))
        assertTrue(pin.substringAfter("fun LockScreen(").substringBefore("\n}\n").contains("PinPad("))
        assertTrue(pin.substringAfter("fun PinSetup(").substringBefore("\n}\n").contains("PinPad("))
    }

    @Test fun `the equipped boar reaches the lock screen and follows a new equip`() {
        val main = app("MainActivity.kt")
        // From the vault's StateFlow, so equipping another boar recomposes the screens under it, the lock screen included.
        assertTrue(main.contains("val equipped by services.vault.icon.collectAsState()"))
        val mark = "CompositionLocalProvider(team.sopa.boar.appearance.LocalTruffle provides truffle)"
        assertTrue(main.contains(mark))
        assertTrue(main.substringAfter(mark).substringBefore("private companion object").contains("team.sopa.boar.ui.security.LockScreen("))
        // An id without art, or none, is BOAR's own picture for that spot.
        val vault = app("appearance/TruffleVault.kt")
        assertTrue(vault.contains("fun avatar(id: String?, original: Int): Int = id?.let { TruffleArt.byId[it]?.avatar } ?: original"))
    }
}
