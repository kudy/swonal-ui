package com.swonal.kiosk.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** "L n · R n" under the count: which arm each counted rep was, or nothing at all. */
class PerArmCountTest {

    /** Drives the splitting as SwonalRepository does, one arm's rise and fall at a time. */
    private class Rig(private val goal: Int? = null) {
        val model = RepBarsModel()
        val tracker = SetRepTracker()
        private var timeMs = 1_000L
        private var left = 0.0
        private var right = 0.0
        private var board = 0
        private var weightOn = true
        private var lighter = 0

        private fun step() = goal?.let {
            RoutineStep(
                blockIndex = 0, blockType = "STRAIGHT", itemIndex = 0, exerciseId = "curl", setNumber = 1,
                totalSetsInItem = 3, targetReps = it, targetWeightLb = 20.0, mode = "standard", modifierPct = 0,
                restSeconds = 30
            )
        }

        fun sync() = model.sync(
            tracker.setReps, tracker.countedReps, tracker.generation, tracker.countId, lighter,
            if (lighter > 0) "burnout" else null, step(), tracker.carriedReps, tracker.pausedReps, adjustment = tracker.adjustment
        )

        fun frame() {
            timeMs += 39
            tracker.onFrame(board, "set", weightOn, goal, 20.0, "standard", 0)
            model.onSample(timeMs, weightOn, false, 20.0, left, right)
            sync()
        }

        fun still(frames: Int = 8) = repeat(frames) { frame() }

        private fun move(toLeft: Double, toRight: Double) {
            val fromLeft = left
            val fromRight = right
            for (i in 1..24) {
                if (i % 3 == 0) {
                    left = fromLeft + (toLeft - fromLeft) * i / 24
                    right = fromRight + (toRight - fromRight) * i / 24
                }
                frame()
            }
        }

        /** Up and down with [l], [r] or both (in tenths of an inch); [counts] is the board's count at the top. */
        fun rep(l: Double = 0.0, r: Double = 0.0, counts: Int? = null, asLighter: Boolean = false) {
            move(l, r)
            if (counts != null) {
                board = counts
                if (asLighter) lighter++
                frame()
            }
            move(0.0, 0.0)
            still()
        }

        fun l(counts: Int? = null) = rep(l = 100.0, counts = counts)
        fun r(counts: Int? = null) = rep(r = 100.0, counts = counts)

        fun pause() {
            weightOn = false
            board = 0
            still()
            weightOn = true
            still()
        }

        fun arms(shown: Int = tracker.setReps) = PerArmCount.of(model.state(), shown)?.let { it.left to it.right }
    }

    private fun rig(goal: Int? = null) = Rig(goal).also { it.still() }

    @Test
    fun `left right left right`() {
        val rig = rig()
        rig.l(1)
        assertEquals(1 to 0, rig.arms())
        rig.r(2)
        rig.l(3)
        rig.r(4)
        assertEquals(2 to 2, rig.arms())
    }

    @Test
    fun `the board's 0 to 2 at the top of the second rep is one each`() {
        val rig = rig()
        rig.l()
        assertNull(rig.arms(), "no reps yet")
        rig.r(2)
        assertEquals(1 to 1, rig.arms())
        rig.l(3)
        assertEquals(2 to 1, rig.arms())
    }

    @Test
    fun `a double left and one arm only`() {
        val double = rig()
        double.l(1)
        double.r(2)
        double.l(3)
        double.l(4)
        assertEquals(3 to 1, double.arms())

        val one = rig()
        one.r(1)
        one.r(2)
        one.r(3)
        assertEquals(0 to 3, one.arms())
    }

    @Test
    fun `a rep both cables did, a rep with no stroke and reps counted beside missed ones show the total only`() {
        val both = rig()
        both.l(1)
        both.rep(l = 100.0, r = 100.0, counts = 2)
        both.l(3)
        assertNull(both.arms(), "and for the rest of the set")

        val still = rig()
        still.l(1)
        still.rep(counts = 2)
        assertNull(still.arms())

        // Two lifts since the last count, one of them counted: which arm is not known
        val missed = rig()
        missed.l(1)
        missed.r()
        missed.l(2)
        assertNull(missed.arms())

        // Both the same arm: it is that arm, whichever was counted
        val same = rig()
        same.l(1)
        same.r(2)
        same.r()
        same.r(3)
        assertEquals(1 to 2, same.arms())
    }

    @Test
    fun `a first count of one during the other arm's lift is the lift already done`() {
        // The kiosk shows rep 1 from the cables once it is back down, when the other arm is nearly up. The V1's own
        // count never starts with 1.
        val rig = rig()
        rig.l()
        rig.r(1)
        assertEquals(1 to 0, rig.arms())
    }

    @Test
    fun `a lift the board missed before its 0 to 2 shows the total only, at the start and after a pause`() {
        for (last in listOf<Rig.(Int) -> Unit>({ l(it) }, { r(it) })) {
            val start = rig()
            start.l()
            start.r()
            start.last(2)
            assertNull(start.arms())

            val resumed = rig(goal = 20)
            resumed.l(1)
            resumed.r(2)
            resumed.pause()
            assertEquals(1 to 1, resumed.arms())
            resumed.l()
            resumed.r()
            resumed.last(2)
            assertNull(resumed.arms())
        }
    }

    @Test
    fun `both handles pulled out to the start position before the first reps are no rep`() {
        val rig = rig()
        rig.rep(l = 200.0, r = 200.0)
        rig.l()
        rig.r(2)
        assertEquals(1 to 1, rig.arms())
    }

    @Test
    fun `a correction by hand hides the split for the rest of the set, also when it cancels out`() {
        for (taps in listOf(listOf(1), listOf(-1), listOf(1, -1), listOf(-1, 1))) {
            val rig = rig()
            rig.l(1)
            rig.r(2)
            taps.forEach {
                assertTrue(rig.tracker.adjust(it))
                rig.sync()
            }
            assertNull(rig.arms(), "$taps")
            rig.l(3)
            assertNull(rig.arms(), "$taps, later reps")
            // A new set starts clean
            rig.tracker.reset()
            rig.sync()
            rig.still()
            rig.l(4)
            assertEquals(1 to 0, rig.arms(), "$taps, next set")
        }
    }

    @Test
    fun `a pause keeps both arm counts, a new set starts at nothing`() {
        val rig = rig(goal = 20)
        rig.l(1)
        rig.r(2)
        rig.l(3)
        rig.pause()
        assertEquals(2 to 1, rig.arms())
        rig.r(1)
        assertEquals(2 to 2, rig.arms())
        rig.tracker.reset()
        rig.sync()
        assertNull(rig.arms())
        rig.still()
        rig.r(2)
        assertEquals(0 to 1, rig.arms())
    }

    @Test
    fun `lighter reps counted beside the number leave the split off`() {
        val rig = rig()
        rig.l(1)
        rig.rep(r = 100.0, counts = 2, asLighter = true)
        // The card's number is the full reps (1), with "+1 Burnout" beside it
        assertNull(rig.arms(shown = 1))
        assertNull(rig.arms(shown = 2))
        // The first rep was lighter: its arm is never shown for the one full rep, whichever flow comes first
        val first = rig()
        first.rep(l = 100.0, counts = 1, asLighter = true)
        assertNull(first.arms(shown = 1))
    }

    @Test
    fun `alternating moves on handles only`() {
        assertTrue(PerArmCount.applies("alternating", "HANDLES"))
        assertFalse(PerArmCount.applies("alternating", "ROPE"))
        assertFalse(PerArmCount.applies("alternating", "BAR"))
        assertFalse(PerArmCount.applies("together", "HANDLES"))
        assertFalse(PerArmCount.applies("one-side", "HANDLES"))
        assertFalse(PerArmCount.applies(null, null))
        val counts = PerArmCount.Counts(10, 10)
        assertEquals("L 10 · R 10", counts.text)
        assertEquals("Left 10, right 10", counts.spoken)
    }
}
