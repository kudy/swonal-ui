package com.swonal.kiosk.model

import java.util.Locale

/**
 * "L 10 · R 10" beside the rep count of an alternating move: how the shown count splits between the arms, by
 * which cable moved for each counted rep ([RepBarsState]). Display only: what is counted, logged and saved
 * stays the total. Anything in doubt shows the total alone.
 */
object PerArmCount {
    /**
     * Alternating moves on two handles only: each cable is one arm. With a rope or a bar both cables are one
     * implement, so a cable says nothing about an arm. One-side moves are not split here.
     */
    fun applies(sides: String?, accessory: String?): Boolean =
        sides == ExerciseFields.SIDES_ALTERNATING && accessory?.uppercase(Locale.US) == Accessories.HANDLES

    /**
     * Left and right reps of [shown], the count on screen, or null when only the total may show: no reps, the set
     * was corrected by hand, a rep without one clear arm, reps an assist made lighter (counted beside [shown]), or
     * the two not adding up to it.
     */
    fun of(state: RepBarsState, shown: Int): Counts? {
        if (state.corrected || state.lighterReps > 0 || shown <= 0 || state.reps.size != shown) return null
        val left = state.reps.count { it.arm == Arm.LEFT }
        val right = state.reps.count { it.arm == Arm.RIGHT }
        return if (left + right == shown) Counts(left, right) else null
    }

    data class Counts(val left: Int, val right: Int) {
        val text: String get() = "L $left · R $right"
        val spoken: String get() = "Left $left, right $right"
    }
}
