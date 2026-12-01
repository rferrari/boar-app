package team.sopa.boar.engine.ui

import kotlin.math.ceil
import kotlin.math.floor

/**
 * BOAR's text sizes in sp at each Settings text size (adam, 1 Dec; t9 2106). One base set (Standard) times the text-size
 * factor, rounded away from Standard (up at Large, down at Compact), never under [FLOOR]. Before, a floor ran before the
 * factor on token sets that were already scaled, so Large was scaled twice and the small styles collapsed onto the body.
 */
object TypeScale {
    const val FLOOR = 11

    /** Standard sizes: body 16, subtext 14, caption 12, micro 11; titles and mono as the app showed them at Standard. */
    private val BASE = mapOf(
        "ui.micro" to 11, "ui.caption" to 12, "ui.subtext" to 14, "ui.body" to 16, "ui.bodyLg" to 17,
        "ui.titleSm" to 16, "ui.title" to 16, "ui.titleLg" to 20, "ui.headline" to 24,
        "mono.xs" to 12, "mono.sm" to 13, "mono.base" to 14, "mono.md" to 16, "mono.lg" to 18,
    )
    val STYLES: Set<String> get() = BASE.keys

    fun factor(scale: String?): Float = when (scale) { "compact" -> 0.9f; "large" -> 1.2f; else -> 1f }

    /** [style]'s size at [scale]; an unknown style is 16 (the body) at Standard. */
    fun size(style: String, scale: String?): Int {
        val base = BASE[style] ?: 16
        val scaled = base * factor(scale)
        val rounded = when (scale) { "large" -> ceil(scaled - 1e-4f); "compact" -> floor(scaled + 1e-4f); else -> scaled }.toInt()
        return maxOf(FLOOR, rounded)
    }
}
