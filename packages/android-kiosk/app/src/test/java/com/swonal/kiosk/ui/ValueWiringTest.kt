package com.swonal.kiosk.ui

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Unit tests can't construct views, so this guards the source for how a layout's numbers and bars are fed and drawn. */
class ValueWiringTest {

    private fun source(path: String) = File("src/main/java/com/swonal/kiosk/$path").readText()
    private val activity = source("ui/MainActivity.kt")
    private val view = source("ui/views/ValueView.kt")
    private val host = source("ui/ValueHost.kt")

    private fun function(signature: String) = activity.substringAfter(signature, "").substringBefore("\n    }")

    @Test
    fun `only a live reading reaches them, decided as for the other widgets`() {
        val update = function("private fun updateValues()")
        assertTrue("val live = !frame.snapshot && !frame.linkLost && repo.armReadingsLive()" in update)
        assertTrue("readings.set(live, frame, repo.vbtFlow.value," in update)
        assertFalse("weight" in update.lowercase())
    }

    @Test
    fun `they are fed on every frame, with a new heart rate, and when readings only go old`() {
        assertTrue("screen.gates != null || screen.values != null)" in activity)
        assertTrue("updateValues()" in activity.substringAfter("renderVbtHotPath(vbt, repo.uiStateFlow.value)").substringBefore("}"))
        assertTrue("updateValues()" in activity.substringAfter("renderHeartRatePill(visibleHeartRate(live)").substringBefore("}"))
        assertTrue("updateValues()" in activity.substringAfter("updateWhenRules()\n                            ").substringBefore("delay("))
    }

    @Test
    fun `a new value redraws its view and lays nothing out`() {
        val show = view.substringAfter("fun show(readings: LiveReadings)").substringBefore("\n    }")
        assertTrue("if (!state.update(readings)) return" in show)
        listOf("requestLayout", "TextView(", "setText", "sendAccessibilityEvent", "announceForAccessibility", "contentDescription")
            .forEach { assertFalse(it in view, it) }
        assertFalse("requestLayout" in host)
        val draw = view.substringAfter("override fun onDraw(").substringBefore("\n    }")
        listOf("Paint(", "RectF(", "format(", "\"$").forEach { assertFalse(it in draw, it) }
    }

    @Test
    fun `they take the theme's colors and font, and send nothing to the motor`() {
        assertTrue("screen.values?.applyPalette(p)" in function("private fun applyPaletteToAllViews("))
        assertTrue("screen.values?.applyTypeface(" in function("private fun applyUiFonts("))
        assertTrue("accentPrimary" in view && "accentInk" in view)
        listOf("repo", "setOnClickListener", "Color.parseColor", "#").forEach {
            assertFalse(it in view.replace("report", ""), it)
            assertFalse(it in host, it)
        }
    }
}
