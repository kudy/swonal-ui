package com.swonal.kiosk.ui.views

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.swonal.kiosk.layout.LayoutWidget
import com.swonal.kiosk.layout.LiveReadings
import com.swonal.kiosk.layout.ValueSize
import com.swonal.kiosk.layout.ValueState
import com.swonal.kiosk.model.ColorMath
import com.swonal.kiosk.theme.SwonalFonts
import com.swonal.kiosk.theme.SwonalPalette

/**
 * A layout's `number` or `bar`. It draws its own text, so a value that changes thirty times a second redraws this one
 * view and lays nothing out again; its size is the layout's ([ValueSize]). It sends no accessibility events: a screen
 * reader gets the value when it looks.
 */
@SuppressLint("ViewConstructor")
class ValueView(context: Context, val state: ValueState) : View(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = value * density

    // In dp, not sp: the lines and the checker's sizes are, and a larger system font would be cut off.
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(ValueSize.LABEL_TEXT) }
    private val valuePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = dp(ValueSize.VALUE_TEXT)
        fontFeatureSettings = "tnum"
        // Not the theme's: the layout counts on the width of these digits.
        typeface = SwonalFonts.monoExtraBold(context)
    }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var label = ""
    private var labelOf: String? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    fun show(readings: LiveReadings) {
        if (!state.update(readings)) return
        if (labelOf != state.label) fitLabel()
        invalidate()
    }

    private fun fitLabel() {
        labelOf = state.label
        label = if (width == 0) state.label
        else TextUtils.ellipsize(state.label, labelPaint, width.toFloat(), TextUtils.TruncateAt.END).toString()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fitLabel()

    fun applyPalette(p: SwonalPalette) {
        labelPaint.color = p.textMuted
        valuePaint.color = p.textPrimary
        track.color = ColorMath.withAlpha(p.textMuted, 0.25f)
        fill.color = if (p.isDark) p.accentPrimary else p.accentInk
        invalidate()
    }

    /** [bold]: the theme's, for the words. */
    fun applyTypeface(bold: Typeface) {
        labelPaint.typeface = bold
        labelOf = null
        fitLabel()
        invalidate()
    }

    /** The middle of a line of [heightDp] from [top], as the text's baseline. */
    private fun baseline(top: Float, heightDp: Int, paint: Paint) = top + (dp(heightDp) - paint.ascent() - paint.descent()) / 2

    override fun onDraw(canvas: Canvas) {
        canvas.drawText(label, 0f, baseline(0f, ValueSize.LABEL_LINE, labelPaint), labelPaint)
        var top = dp(ValueSize.LABEL_LINE)
        if (state.item.widget == LayoutWidget.NUMBER) {
            canvas.drawText(state.text, 0f, baseline(top, ValueSize.VALUE_LINE, valuePaint), valuePaint)
            return
        }
        val two = state.channels.size > 1
        val left = if (two) dp(ValueSize.TAG_WIDTH) else 0f
        val round = dp(ValueSize.BAR) / 2
        for (i in state.channels.indices) {
            if (two) canvas.drawText(state.channels[i].tag, 0f, baseline(top, ValueSize.BAR_LINE, labelPaint), labelPaint)
            // Without a reading the track ends early, with "–" after it.
            val end = if (state.missing[i]) width - dp(NONE_WIDTH) else width.toFloat()
            if (state.missing[i]) {
                val dash = baseline(top, ValueSize.BAR_LINE, labelPaint)
                canvas.drawText(ValueState.NONE, width - labelPaint.measureText(ValueState.NONE), dash, labelPaint)
            }
            rect.set(left, top + (dp(ValueSize.BAR_LINE) - dp(ValueSize.BAR)) / 2, end, 0f)
            rect.bottom = rect.top + dp(ValueSize.BAR)
            canvas.drawRoundRect(rect, round, round, track)
            if (state.fill[i] > 0) {
                rect.right = left + (width - left) * state.fill[i] / 1000f
                canvas.drawRoundRect(rect, round, round, fill)
            }
            top += dp(ValueSize.BAR_LINE)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.text = state.spoken()
    }

    private companion object {
        const val NONE_WIDTH = 20
    }
}
