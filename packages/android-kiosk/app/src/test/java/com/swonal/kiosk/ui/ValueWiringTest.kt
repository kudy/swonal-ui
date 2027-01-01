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
        assertTrue("live, frame, repo.vbtFlow.value," in update)
        // The frame call, with the screen's other live parts.
        assertTrue("updateWhenRules()\n        updateValues()\n" in activity)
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
    fun `the heart rate is the pill's own, through one gate`() {
        assertTrue("visibleHeartRate(repo.liveHeartRateFlow.value)" in function("private fun updateValues()"))
        assertTrue("live?.takeIf { it.isFor(app.repository.uiStateFlow.value.activeUser?.id) }" in activity)
        assertTrue("renderHeartRatePill(visibleHeartRate(live)" in activity)
        // No second way of its own.
        assertFalse("userId" in source("layout/ValueReadings.kt"))
    }

    @Test
    fun `a renderer's column starts at the top of its row`() {
        val card = source("ui/WorkoutScreenBuilder.kt").substringAfter("private fun card(row: PlanRow)").substringBefore("\n    }")
        assertTrue("if (items.any { (it as? LayoutItem.Widget)?.widget?.repeats == true }) gravity = Gravity.TOP" in card)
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
