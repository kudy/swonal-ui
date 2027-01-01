package com.swonal.kiosk.ui

import android.graphics.Typeface
import com.swonal.kiosk.layout.LiveReadings
import com.swonal.kiosk.layout.ValueKey
import com.swonal.kiosk.theme.SwonalPalette
import com.swonal.kiosk.ui.views.ValueView

/** A built screen's numbers and bars. It is told the readings, and they show them: nothing else. */
class ValueHost(private val views: List<ValueView>) {
    fun show(readings: LiveReadings) {
        for (i in views.indices) views[i].show(readings)
    }

    fun views(key: ValueKey): List<ValueView> = views.filter { it.state.item.key == key }

    fun applyPalette(p: SwonalPalette) = views.forEach { it.applyPalette(p) }

    fun applyTypeface(bold: Typeface, digits: Typeface) = views.forEach { it.applyTypeface(bold, digits) }
}
