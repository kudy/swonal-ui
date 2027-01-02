package com.swonal.kiosk.layout

import kotlin.math.ceil

/** What a renderer can draw by itself: one widget name, told apart by what it shows. */
data class ValueKey(val widget: LayoutWidget, val of: List<LayoutChannel>) : WidgetKey

/** What a widget is told apart by: its name, or for a renderer ([LayoutWidget.repeats]) its name and `of`. */
sealed interface WidgetKey {
    /** As a message says it. */
    val said: String
        get() = when (this) {
            is LayoutWidget -> "`$id`"
            is ValueKey -> "`${widget.id}` of " + ScreenLayoutCodec.oneOf(of.map { it.id }, "and", "`")
        }
}

/** Channels of one scale can share a bar. [decimals]: as a number shows them. */
enum class ChannelScale(val decimals: Int, val longest: String) {
    SPEED(1, "999.9"),
    PERCENT(0, "100"),
    BALANCE(1, "999.9"),
    HEART(0, "250")
}

/**
 * The live readings a layout can show, by the name the file uses. [title] is the label without one in the file, [tag]
 * names its line in a bar of two. [shows] and [full] (what fills a bar) are for the guide's table.
 */
enum class LayoutChannel(
    val id: String,
    val scale: ChannelScale,
    val title: String,
    val tag: String,
    val shows: String,
    val full: String
) {
    SPEED("speed", ChannelScale.SPEED, "Speed", "Now", "Live speed", "This set's best, or the live speed before there is one"),
    SPEED_BEST("speed.best", ChannelScale.SPEED, "Best speed", "Best", "The best of this set, kept after it until the weight is on again", "This set's best"),
    SPEED_DROP("speed.drop", ChannelScale.PERCENT, "Speed drop", "Drop", "How far the last rep fell below the first, %, kept the same way", "100%"),
    LEFT_SPEED("left.speed", ChannelScale.SPEED, "Left speed", "L", "The left arm's speed", "This set's best, or the faster arm"),
    RIGHT_SPEED("right.speed", ChannelScale.SPEED, "Right speed", "R", "The right arm's speed", "This set's best, or the faster arm"),
    BALANCE(
        "balance", ChannelScale.BALANCE, "Balance Δ", "Δ",
        "How far apart the two cables are, the Δ of the balance strip", "80, where the strip calls it critical"
    ),
    HEART_RATE("heart-rate", ChannelScale.HEART, "Heart rate", "HR", "Heart rate from a wearable, bpm", "The lifter's max heart rate");

    companion object {
        fun fromId(id: String): LayoutChannel? = values().firstOrNull { it.id == id }
    }
}

/**
 * The sizes a renderer is drawn at, in dp. They come from what the file says, never from a reading: the width needed
 * is that of the longest value in the tabular mono font (0.6 em a digit) and of the label (taken as 0.7 em a letter).
 */
object ValueSize {
    const val LABEL_TEXT = 13
    const val LABEL_LINE = 18
    const val VALUE_TEXT = 34
    const val VALUE_LINE = 42
    const val BAR = 12
    const val BAR_LINE = 18

    /** Room for a bar's tag, when there are two. */
    const val TAG_WIDTH = 40

    /** " · cm/s" after a number's label. */
    private const val UNIT_LETTERS = 7

    fun width(item: LayoutItem.Widget): Int {
        val number = item.widget == LayoutWidget.NUMBER
        val letters = (item.label ?: defaultLabel(item.of)).length + if (number) UNIT_LETTERS else 0
        val label = ceil(letters * LABEL_TEXT * 0.7).toInt()
        val value = if (number) ceil((item.of.maxOfOrNull { it.scale.longest.length } ?: 0) * VALUE_TEXT * 0.6).toInt() else 0
        return maxOf(item.version.minWidthDp, label, value)
    }

    fun height(item: LayoutItem.Widget): Int =
        if (item.widget == LayoutWidget.NUMBER) LABEL_LINE + VALUE_LINE else LABEL_LINE + BAR_LINE * maxOf(1, item.of.size)

    /** The label when the file gives none. Only speeds come in twos. */
    fun defaultLabel(of: List<LayoutChannel>): String = when (of.size) {
        0 -> ""
        1 -> of.single().title
        else -> "Speed"
    }
}
