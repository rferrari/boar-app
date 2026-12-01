package team.sopa.boar.engine.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The type scale keeps its hierarchy at every text size (adam, 1 Dec; t9 2106): at Large the small styles had collapsed
 * to 19 sp beside a 20 sp body, at Compact all to 11.
 */
class TypeScaleTest {
    private val table = mapOf(
        "ui.title" to listOf(14, 16, 20), "ui.body" to listOf(14, 16, 20), "ui.subtext" to listOf(12, 14, 17),
        "ui.caption" to listOf(11, 12, 15), "ui.micro" to listOf(11, 11, 14),
    )

    @Test fun `each style has t9's size at Compact, Standard and Large`() {
        for ((style, sizes) in table) for ((i, scale) in listOf("compact", "standard", "large").withIndex())
            assertEquals("$style at $scale", sizes[i], TypeScale.size(style, scale))
    }

    @Test fun `micro, caption, subtext and body stay in order at every size, nothing under 11`() {
        for (scale in listOf("compact", "standard", "large")) {
            val (m, c, s, b) = listOf("ui.micro", "ui.caption", "ui.subtext", "ui.body").map { TypeScale.size(it, scale) }
            assertTrue("$scale $m $c $s $b", m <= c && c < s && s < b)
            for (style in TypeScale.STYLES) assertTrue("$style at $scale", TypeScale.size(style, scale) >= 11)
        }
    }

    @Test fun `mono and the big titles follow the same rule`() {
        assertEquals(12, TypeScale.size("mono.xs", "standard"))
        assertEquals(15, TypeScale.size("mono.xs", "large"))
        assertEquals(24, TypeScale.size("ui.titleLg", "large"))
        assertEquals(18, TypeScale.size("ui.titleLg", "compact"))
    }
}
