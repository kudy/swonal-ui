package com.swonal.kiosk.layout

import com.swonal.kiosk.heartrate.HeartRateLiveSnapshot
import com.swonal.kiosk.heartrate.HeartRateZones
import com.swonal.kiosk.heartrate.isFor
import com.swonal.kiosk.model.CableData
import com.swonal.kiosk.model.TelemetryFrame
import com.swonal.kiosk.model.VbtMetrics
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ValueReadingsTest {

    private val readings = LiveReadings()
    // The velocities are no real speeds, so none of them may show up.
    private val frame = TelemetryFrame(
        leftCable = CableData(velocity = -88.0, speedInS = 20.0),
        rightCable = CableData(velocity = 44.0, speedInS = 10.0)
    )
    private val vbt = VbtMetrics(
        currentVelocity = 66.0, peakSetVelocity = 132.0, firstRepPeak = 120.0,
        currentSpeedInS = 15.0, peakSetSpeedInS = 30.0, velocityDropPct = 12.4
    )
    private val heart = HeartRateLiveSnapshot(bpm = 142, zone = 3, zoneName = "Aerobic", userId = "a", updatedAt = "")

    private fun set(
        live: Boolean = true,
        unit: String = "LB",
        vbt: VbtMetrics = this.vbt,
        heartRate: HeartRateLiveSnapshot? = heart,
        lifter: String? = "a",
        exercise: String? = "curl",
        on: Boolean = true
    ) = readings.set(live, frame.copy(weightEnabled = on), vbt, heartRate, lifter, exercise, unit)

    private fun state(widget: LayoutWidget, vararg of: LayoutChannel, label: String? = null) =
        ValueState(LayoutItem.Widget(widget, of = of.toList(), label = label))

    private fun number(channel: LayoutChannel) = state(LayoutWidget.NUMBER, channel).also { it.update(readings) }

    private fun bar(vararg of: LayoutChannel) = state(LayoutWidget.BAR, *of).also { it.update(readings) }

    @Test
    fun `numbers are in the lifter's unit`() {
        set()
        assertEquals("15.0", number(LayoutChannel.SPEED).text)
        assertEquals("Speed · in/s", number(LayoutChannel.SPEED).label)
        assertEquals("30.0", number(LayoutChannel.SPEED_BEST).text)
        assertEquals("20.0", number(LayoutChannel.LEFT_SPEED).text)
        assertEquals("10.0", number(LayoutChannel.RIGHT_SPEED).text)
        assertEquals("12", number(LayoutChannel.SPEED_DROP).text)
        assertEquals("142", number(LayoutChannel.HEART_RATE).text)
        assertEquals("0.0", number(LayoutChannel.BALANCE).text)
        val speed = number(LayoutChannel.SPEED)
        set(unit = "KG")
        assertTrue(speed.update(readings))
        assertEquals("38.1", speed.text)
        assertEquals("Speed · cm/s", speed.label)
    }

    @Test
    fun `an older daemon sends no speed, so the arms show the estimate`() {
        val older = TelemetryFrame(leftCable = CableData(velocity = -100.0), rightCable = CableData(velocity = 50.0))
        readings.set(true, older, vbt, heart, "a", "curl", "LB")
        assertEquals("20.0", number(LayoutChannel.LEFT_SPEED).text)
        assertEquals("10.0", number(LayoutChannel.RIGHT_SPEED).text)
    }

    @Test
    fun `without a live reading there is a dash and an empty bar, not 0 and not the last number`() {
        set()
        val speed = number(LayoutChannel.SPEED)
        val arms = bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED)
        assertEquals(listOf(false, false), arms.missing.toList())
        set(live = false, heartRate = null)
        assertTrue(speed.update(readings))
        assertTrue(arms.update(readings))
        assertEquals("–", speed.text)
        assertEquals(listOf(0, 0), arms.fill.toList())
        assertEquals(listOf(true, true), arms.missing.toList())
        LayoutChannel.values().forEach {
            assertEquals("–", number(it).text, it.id)
            assertTrue(bar(it).missing[0], it.id)
        }
        // A new screen's first reading may be none.
        assertEquals("–", state(LayoutWidget.NUMBER, LayoutChannel.SPEED).also { it.update(LiveReadings()) }.text)
    }

    @Test
    fun `before a set has a best or a first rep there is none to show`() {
        set(vbt = VbtMetrics())
        assertEquals("0.0", number(LayoutChannel.SPEED).text)
        assertEquals("–", number(LayoutChannel.SPEED_BEST).text)
        assertEquals("–", number(LayoutChannel.SPEED_DROP).text)
        assertEquals(0, bar(LayoutChannel.SPEED).fill[0])
    }

    @Test
    fun `a moving arm before the set has a best is not an empty bar`() {
        set(vbt = VbtMetrics(currentSpeedInS = 15.0))
        assertEquals(listOf(1000, 500), bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED).fill.toList())
        assertEquals(1000, bar(LayoutChannel.SPEED).fill[0])
    }

    @Test
    fun `in a bar of two, the one without a reading says so itself`() {
        set(vbt = VbtMetrics())
        val both = bar(LayoutChannel.SPEED, LayoutChannel.SPEED_BEST)
        assertEquals(listOf(false, true), both.missing.toList())
    }

    /** The tracker clears a set's best and drop the moment the weight goes off, just when the lifter looks. */
    @Test
    fun `the finished set's best and drop stay until the weight is on again`() {
        set()
        val best = number(LayoutChannel.SPEED_BEST)
        val drop = number(LayoutChannel.SPEED_DROP)
        fun shown() = listOf(best, drop).map { it.update(readings); it.text }
        set(on = false, vbt = VbtMetrics())
        assertEquals(listOf("30.0", "12"), shown())
        set(on = false, live = false, vbt = VbtMetrics())
        assertEquals(listOf("30.0", "12"), shown())
        set(vbt = VbtMetrics())
        assertEquals(listOf("–", "–"), shown())
        // A set without a rep leaves nothing of the one before it.
        set(on = false, vbt = VbtMetrics())
        assertEquals(listOf("–", "–"), shown())
    }

    /** The frame and the tracker's numbers are read one after the other, so the last "on" can come with cleared ones. */
    @Test
    fun `numbers cleared a moment before the weight reads off are not lost`() {
        set()
        set(vbt = VbtMetrics())
        assertEquals("30.0", number(LayoutChannel.SPEED_BEST).text, "no dash in between")
        assertEquals("12", number(LayoutChannel.SPEED_DROP).text)
        set(on = false, vbt = VbtMetrics())
        assertEquals("30.0", number(LayoutChannel.SPEED_BEST).text)
    }

    @Test
    fun `another exercise or lifter has no finished set`() {
        listOf(Pair("b", "curl"), Pair("a", "row")).forEach { (lifter, exercise) ->
            set()
            set(on = false, vbt = VbtMetrics(), lifter = lifter, exercise = exercise)
            assertEquals("–", number(LayoutChannel.SPEED_BEST).text, "$lifter $exercise")
            assertEquals("–", number(LayoutChannel.SPEED_DROP).text)
        }
    }

    @Test
    fun `without a live reading an unfinished set shows nothing`() {
        set()
        set(live = false)
        assertEquals("–", number(LayoutChannel.SPEED_BEST).text)
    }

    @Test
    fun `a watch is shown to its own lifter, and one without an owner to anyone`() {
        assertTrue(heart.isFor("a"))
        assertFalse(heart.isFor("b"))
        assertTrue(heart.isFor(null))
        assertTrue(heart.copy(userId = null).isFor("b"))
        assertTrue(heart.copy(userId = null).isFor(null))
    }

    @Test
    fun `each channel says what fills its bar, and both arms share it`() {
        set()
        assertEquals(500, bar(LayoutChannel.SPEED).fill[0])
        // 20 and 10 of the best, 30: in one bar each, or in two of their own.
        assertEquals(listOf(667, 333), bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED).fill.toList())
        assertEquals(333, bar(LayoutChannel.RIGHT_SPEED).fill[0])
        set(vbt = vbt.copy(peakSetSpeedInS = 10.0))
        // An arm faster than the best average is the full length, so the two still compare.
        assertEquals(listOf(1000, 500), bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED).fill.toList())
        assertEquals(500, bar(LayoutChannel.RIGHT_SPEED).fill[0])
        set()
        assertEquals(124, bar(LayoutChannel.SPEED_DROP).fill[0])
        assertEquals(747, bar(LayoutChannel.HEART_RATE).fill[0])
        set(heartRate = heart.copy(zones = HeartRateZones.fromMaxHr(160)))
        assertEquals(888, bar(LayoutChannel.HEART_RATE).fill[0])
    }

    @Test
    fun `a text is made only when what is shown changes`() {
        set()
        val speed = state(LayoutWidget.NUMBER, LayoutChannel.SPEED, label = "Velocity")
        assertTrue(speed.update(readings))
        assertEquals("Velocity · in/s", speed.label)
        val text = speed.text
        set(vbt = vbt.copy(currentSpeedInS = 15.004))
        assertFalse(speed.update(readings))
        assertTrue(text === speed.text)
        set(vbt = vbt.copy(currentSpeedInS = 99999.0))
        speed.update(readings)
        assertEquals("999.9", speed.text)
    }

    @Test
    fun `a screen reader is told the label and the values`() {
        set()
        assertEquals("Speed · in/s 15.0", number(LayoutChannel.SPEED).spoken())
        assertEquals("Speed L 20.0 in/s R 10.0 in/s", bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED).spoken())
        set(live = false)
        assertEquals("Speed L – R –", bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED).spoken())
    }
}
