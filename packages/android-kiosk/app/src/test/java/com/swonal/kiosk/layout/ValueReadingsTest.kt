package com.swonal.kiosk.layout

import com.swonal.kiosk.heartrate.HeartRateLiveSnapshot
import com.swonal.kiosk.heartrate.HeartRateZones
import com.swonal.kiosk.model.CableData
import com.swonal.kiosk.model.TelemetryFrame
import com.swonal.kiosk.model.VbtMetrics
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ValueReadingsTest {

    private val readings = LiveReadings()
    private val frame = TelemetryFrame(leftCable = CableData(velocity = -50.8), rightCable = CableData(velocity = 25.4))
    private val vbt = VbtMetrics(currentVelocityCmSec = 38.1, peakSetVelocityCmSec = 76.2, firstRepPeakCmSec = 70.0, velocityDropPct = 12.4)
    private val heart = HeartRateLiveSnapshot(bpm = 142, zone = 3, zoneName = "Aerobic", userId = "a", updatedAt = "")

    private fun set(
        live: Boolean = true,
        unit: String = "LB",
        vbt: VbtMetrics = this.vbt,
        heartRate: HeartRateLiveSnapshot? = heart,
        lifter: String? = "a"
    ) = readings.set(live, frame, vbt, heartRate, lifter, unit)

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
    fun `without a live reading there is a dash and an empty bar, not 0 and not the last number`() {
        set()
        val speed = number(LayoutChannel.SPEED)
        val arms = bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED)
        assertFalse(arms.blank)
        set(live = false, heartRate = null)
        assertTrue(speed.update(readings))
        assertTrue(arms.update(readings))
        assertEquals("–", speed.text)
        assertEquals(listOf(0, 0), arms.fill.toList())
        assertTrue(arms.blank)
        LayoutChannel.values().forEach {
            assertEquals("–", number(it).text, it.id)
            assertTrue(bar(it).blank, it.id)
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
    fun `another lifter's watch shows nothing`() {
        set(lifter = "b")
        assertEquals("–", number(LayoutChannel.HEART_RATE).text)
        set(heartRate = heart.copy(userId = null), lifter = "b")
        assertEquals("142", number(LayoutChannel.HEART_RATE).text)
    }

    @Test
    fun `each channel says what fills its bar, and both arms share it`() {
        set()
        assertEquals(500, bar(LayoutChannel.SPEED).fill[0])
        // 50.8 and 25.4 of the best, 76.2: in one bar each, or in two of their own.
        assertEquals(listOf(667, 333), bar(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED).fill.toList())
        assertEquals(333, bar(LayoutChannel.RIGHT_SPEED).fill[0])
        set(vbt = vbt.copy(peakSetVelocityCmSec = 25.4))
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
        set(vbt = vbt.copy(currentVelocityCmSec = 38.11))
        assertFalse(speed.update(readings))
        assertTrue(text === speed.text)
        set(vbt = vbt.copy(currentVelocityCmSec = 99999.0))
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
