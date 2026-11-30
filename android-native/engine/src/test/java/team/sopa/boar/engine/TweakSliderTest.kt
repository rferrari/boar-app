package team.sopa.boar.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Phone setup › Custom (adam's approved mock-up, 30 Nov: files/settings-mockup/phone-setup-custom.html). */
class TweakSliderTest {
    private val ctx = listOf(2048, 3072, 4096, 8192, 16384)
    private val timeLimit = listOf(120, 300, 600, 1200, 0)

    @Test fun `the slider starts at the step nearest the Auto value`() {
        assertEquals(2, TweakSlider.nearest(ctx, 4096))
        assertEquals(1, TweakSlider.nearest(ctx, 3000))
        assertEquals(0, TweakSlider.nearest(listOf(1, 2, 3, 4), 0))
        assertEquals(3, TweakSlider.nearest(listOf(1, 2, 3, 4), 6))
        // No limit (0) sits past every number: 7 minutes is nearest 5, never "No limit".
        assertEquals(1, TweakSlider.nearest(timeLimit, 420))
        assertEquals(3, TweakSlider.nearest(timeLimit, 5000))
    }

    @Test fun `a value the slider already has shows on its own step`() {
        assertEquals(4, TweakSlider.nearest(timeLimit, 0))
        assertEquals(0, TweakSlider.nearest(ctx, 2048))
    }

    @Test fun `the Auto switch gives Auto when on, and the step nearest Auto when turned off`() {
        assertNull(TweakSlider.switched(on = true, steps = ctx, auto = 4096))
        assertEquals(4096, TweakSlider.switched(on = false, steps = ctx, auto = 4096))
        assertEquals(300, TweakSlider.switched(on = false, steps = timeLimit, auto = 420))
    }

    @Test fun `the preset picker starts with Balanced (Auto) and holds every preset once`() {
        assertEquals(TweakPreset.PATH, TweakPreset.MENU.first())
        assertEquals(TweakPreset.entries.toSet(), TweakPreset.MENU.toSet())
        assertEquals(TweakPreset.entries.size, TweakPreset.MENU.size)
    }

    @Test fun `a row changed from a preset makes it Custom, and Reset all brings Balanced (Auto) back`() {
        val forage = TweakPreset.FORAGE.applyTo(EngineTweaks())
        assertEquals(TweakPreset.FORAGE, TweakPreset.of(forage))
        assertNull(TweakPreset.of(forage.copy(threads = 3)))
        // Auto turned off on Balanced sets the Auto value by hand: that is Custom too, as in the mock-up.
        assertNull(TweakPreset.of(EngineTweaks().copy(contextTokens = TweakSlider.switched(on = false, steps = ctx, auto = 4096))))
        assertEquals(TweakPreset.PATH, TweakPreset.of(EngineTweaks()))
    }
}
