package com.swonal.kiosk.layout

import com.swonal.kiosk.heartrate.DEFAULT_MAX_HR_BPM
import com.swonal.kiosk.heartrate.HeartRateLiveSnapshot
import com.swonal.kiosk.model.TelemetryFrame
import com.swonal.kiosk.model.Units
import com.swonal.kiosk.model.VbtMetrics
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The readings the channels take their values from, filled in place for every frame. NaN: there is none now, which is
 * never shown as 0. Speeds are in inches per second; [unit] is the lifter's, and [Units] converts where they are
 * shown.
 *
 * A set's best and drop are its result, and [com.swonal.kiosk.model.VbtTracker] clears them as the weight goes off:
 * they are kept here until the weight is on again, or for another exercise or lifter.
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

    private var keptBest = Double.NaN
    private var keptDrop = Double.NaN
    private var keptLifter: String? = null
    private var keptExercise: String? = null

    /** As the last live reading had it. */
    private var weightOn = false

    /** [live]: the telemetry is a live reading. [heartRate]: only what this lifter may be shown. */
    fun set(
        live: Boolean,
        frame: TelemetryFrame,
        vbt: VbtMetrics,
        heartRate: HeartRateLiveSnapshot?,
        lifterId: String?,
        exerciseId: String?,
        unit: String
    ) {
        this.unit = unit
        if (lifterId != keptLifter || exerciseId != keptExercise) {
            keptLifter = lifterId
            keptExercise = exerciseId
            forgetSet()
        }
        // Before the set has one there is no best, and before a first rep no drop from it.
        val nowBest = if (live && vbt.peakSetSpeedInS > 0.0) vbt.peakSetSpeedInS else Double.NaN
        val nowDrop = if (live && vbt.firstRepPeak > 0.0) vbt.velocityDropPct else Double.NaN
        if (live) {
            if (frame.weightEnabled && !weightOn) forgetSet()
            weightOn = frame.weightEnabled
            // Only ever a value over a value: the tracker's cleared numbers can arrive before the weight reads off.
            if (weightOn) {
                if (!nowBest.isNaN()) keptBest = nowBest
                if (!nowDrop.isNaN()) keptDrop = nowDrop
            }
        }
        speed = if (live) vbt.currentSpeedInS else Double.NaN
        best = if (weightOn && !live) Double.NaN else keptBest
        drop = if (weightOn && !live) Double.NaN else keptDrop
        left = if (live) Units.cableSpeedInS(frame.leftCable) else Double.NaN
        right = if (live) Units.cableSpeedInS(frame.rightCable) else Double.NaN
        balance = if (live) vbt.symmetry.positionDelta else Double.NaN
        heart = heartRate?.bpm?.toDouble() ?: Double.NaN
        // The zones' last bound is 90% of the lifter's max.
        val zones = heartRate?.zones
        maxHeart = if (zones != null) zones.lowerBounds[3] / 0.9 else DEFAULT_MAX_HR_BPM.toDouble()
    }

    private fun forgetSet() {
        keptBest = Double.NaN
        keptDrop = Double.NaN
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
        // Before the set has a best, what is moving is the scale.
        LayoutChannel.SPEED, LayoutChannel.SPEED_BEST -> maxOf(orZero(best), orZero(speed))
        // One scale for both arms, also in two bars of their own.
        LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED -> maxOf(orZero(best), orZero(left), orZero(right))
        LayoutChannel.SPEED_DROP -> 100.0
        LayoutChannel.BALANCE -> BALANCE_FULL
        LayoutChannel.HEART_RATE -> maxHeart
    }

    private fun orZero(value: Double) = if (value.isNaN()) 0.0 else value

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
    val missing = BooleanArray(channels.size) { true }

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
            for (i in channels.indices) {
                val value = values[i]
                if (missing[i] != value.isNaN()) {
                    missing[i] = value.isNaN()
                    changed = true
                }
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
