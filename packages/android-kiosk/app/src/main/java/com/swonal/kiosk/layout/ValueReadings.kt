package com.swonal.kiosk.layout

import com.swonal.kiosk.heartrate.DEFAULT_MAX_HR_BPM
import com.swonal.kiosk.heartrate.HeartRateLiveSnapshot
import com.swonal.kiosk.model.TelemetryFrame
import com.swonal.kiosk.model.Units
import com.swonal.kiosk.model.VbtMetrics
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The readings the channels take their values from, filled in place for every frame. NaN: there is none now, which is
 * never shown as 0. Speeds are as measured; [unit] is the lifter's, and [Units] converts where they are shown.
 */
class LiveReadings {
    var unit = "LB"
        private set
    private var speed = Double.NaN
    private var best = Double.NaN
    private var drop = Double.NaN
    private var left = Double.NaN
    private var right = Double.NaN
    private var balance = Double.NaN
    private var heart = Double.NaN
    private var maxHeart = DEFAULT_MAX_HR_BPM.toDouble()

    /** [live]: the telemetry is a live reading. [heartRate] counts only if it is [lifterId]'s, or nobody's. */
    fun set(
        live: Boolean,
        frame: TelemetryFrame,
        vbt: VbtMetrics,
        heartRate: HeartRateLiveSnapshot?,
        lifterId: String?,
        unit: String
    ) {
        this.unit = unit
        speed = if (live) vbt.currentVelocityCmSec else Double.NaN
        // Before the set has one there is no best, and before a first rep no drop from it.
        best = if (live && vbt.peakSetVelocityCmSec > 0.0) vbt.peakSetVelocityCmSec else Double.NaN
        drop = if (live && vbt.firstRepPeakCmSec > 0.0) vbt.velocityDropPct else Double.NaN
        left = if (live) abs(frame.leftCable.velocity) else Double.NaN
        right = if (live) abs(frame.rightCable.velocity) else Double.NaN
        balance = if (live) vbt.symmetry.positionDelta else Double.NaN
        val own = heartRate?.takeIf { lifterId == null || it.userId == null || it.userId == lifterId }
        heart = own?.bpm?.toDouble() ?: Double.NaN
        // The zones' last bound is 90% of the lifter's max.
        val zones = own?.zones
        maxHeart = if (zones != null) zones.lowerBounds[3] / 0.9 else DEFAULT_MAX_HR_BPM.toDouble()
    }

    fun raw(channel: LayoutChannel): Double = when (channel) {
        LayoutChannel.SPEED -> speed
        LayoutChannel.SPEED_BEST -> best
        LayoutChannel.SPEED_DROP -> drop
        LayoutChannel.LEFT_SPEED -> left
        LayoutChannel.RIGHT_SPEED -> right
        LayoutChannel.BALANCE -> balance
        LayoutChannel.HEART_RATE -> heart
    }

    /** What fills a bar of [channel], as [raw] counts; 0: nothing to measure against, so the bar is empty. */
    fun full(channel: LayoutChannel): Double = when (channel) {
        LayoutChannel.SPEED, LayoutChannel.SPEED_BEST -> if (best.isNaN()) 0.0 else best
        // One scale for both arms, also in two bars of their own.
        LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED -> if (best.isNaN()) 0.0 else maxOf(best, left, right)
        LayoutChannel.SPEED_DROP -> 100.0
        LayoutChannel.BALANCE -> BALANCE_FULL
        LayoutChannel.HEART_RATE -> maxHeart
    }

    private companion object {
        /** [com.swonal.kiosk.model.SymmetryMetrics]'s critical bound. */
        const val BALANCE_FULL = 80.0
    }
}

/**
 * What one `number` or `bar` shows now. [update] says whether that changed, and only then is a text made, so it can
 * be called for every frame.
 */
class ValueState(val item: LayoutItem.Widget) {
    val channels: Array<LayoutChannel> = item.of.toTypedArray()
    private val isBar = item.widget == LayoutWidget.BAR

    var label = item.label ?: ValueSize.defaultLabel(item.of)
        private set

    /** A number's text. */
    var text = NONE
        private set

    /** Each bar's fill, in thousandths. */
    val fill = IntArray(channels.size)

    /** A bar with no reading says "–": an empty one alone would read as zero. */
    var blank = true
        private set

    private val values = DoubleArray(channels.size) { Double.NaN }
    private var unit: String? = null
    private var shown = NO_VALUE

    fun update(readings: LiveReadings): Boolean {
        var changed = false
        val newUnit = unit != readings.unit
        if (newUnit) {
            unit = readings.unit
            val suffix = if (isBar) "" else suffix(channels[0], readings.unit)
            label = (item.label ?: ValueSize.defaultLabel(item.of)) + if (suffix.isEmpty()) "" else " · $suffix"
            changed = true
        }
        var full = 0.0
        for (i in channels.indices) {
            values[i] = readings.raw(channels[i])
            if (isBar) full = maxOf(full, readings.full(channels[i]))
        }
        if (isBar) {
            var none = true
            for (i in channels.indices) if (!values[i].isNaN()) none = false
            if (blank != none) {
                blank = none
                changed = true
            }
            for (i in channels.indices) {
                val value = values[i]
                val now = if (value.isNaN() || full <= 0.0) 0 else (value / full * 1000).roundToInt().coerceIn(0, 1000)
                if (fill[i] != now) {
                    fill[i] = now
                    changed = true
                }
            }
            return changed
        }
        val channel = channels[0]
        val value = values[0]
        val key = if (value.isNaN()) NO_VALUE
        else (converted(channel, value, readings.unit) * if (channel.scale.decimals == 0) 1 else 10).roundToInt()
        if (key != shown || newUnit) {
            shown = key
            text = format(channel, value, readings.unit)
            changed = true
        }
        return changed
    }

    /** What a screen reader is told when it asks: the label and the values as they are now. */
    fun spoken(): String = label + channels.indices.joinToString("") { i ->
        val name = if (channels.size > 1) " ${channels[i].tag}" else ""
        "$name ${format(channels[i], values[i], unit.orEmpty())}" +
            if (isBar && !values[i].isNaN()) " ${suffix(channels[i], unit.orEmpty())}".trimEnd() else ""
    }

    private fun converted(channel: LayoutChannel, value: Double, unit: String): Double =
        if (channel.scale == ChannelScale.SPEED) Units.convertVelocity(value, unit) else value

    private fun format(channel: LayoutChannel, value: Double, unit: String): String = when {
        value.isNaN() -> NONE
        // No longer than what the layout made room for.
        converted(channel, value, unit) > MOST -> channel.scale.longest
        channel.scale == ChannelScale.SPEED -> Units.formatVelocityValue(value, unit)
        else -> String.format(Locale.US, if (channel.scale.decimals == 0) "%.0f" else "%.1f", value)
    }

    private fun suffix(channel: LayoutChannel, unit: String): String = when (channel.scale) {
        ChannelScale.SPEED -> Units.velocityUnitLabel(unit)
        ChannelScale.PERCENT -> "%"
        ChannelScale.HEART -> "bpm"
        ChannelScale.BALANCE -> ""
    }

    companion object {
        const val NONE = "–"
        private const val NO_VALUE = Int.MIN_VALUE
        private const val MOST = 999.9
    }
}
