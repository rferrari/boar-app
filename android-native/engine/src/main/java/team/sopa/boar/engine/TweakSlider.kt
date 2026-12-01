package team.sopa.boar.engine

import kotlin.math.abs

/**
 * Phone setup's number rows (adam's approved mock-up, 30 Nov: files/settings-mockup/phone-setup-custom.html): an Auto
 * switch, and with Auto off a slider over the values the row always allowed, starting at the Auto value. Pure.
 */
object TweakSlider {
    /** The step nearest [target]. 0 in [steps] is No limit (the time limit): past every number, picked only for 0. */
    fun nearest(steps: List<Int>, target: Int): Int {
        val noLimit = 0 in steps
        fun rank(v: Int) = if (noLimit && v == 0) Long.MAX_VALUE / 2 else v.toLong()
        val goal = rank(target)
        return steps.indices.minByOrNull { abs(rank(steps[it]) - goal) } ?: 0
    }

    /** The row's value after its Auto switch: null (Auto) when on; off, the step nearest the Auto value. */
    fun switched(on: Boolean, steps: List<Int>, auto: Int): Int? = if (on) null else steps[nearest(steps, auto)]
}
