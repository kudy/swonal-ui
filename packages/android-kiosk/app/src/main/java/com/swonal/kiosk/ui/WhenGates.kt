package com.swonal.kiosk.ui

import android.view.View
import com.swonal.kiosk.databinding.ActivityKioskBinding
import com.swonal.kiosk.layout.LayoutWidget
import com.swonal.kiosk.layout.ValueKey
import com.swonal.kiosk.layout.WidgetKey
import com.swonal.kiosk.layout.WhenCondition
import com.swonal.kiosk.layout.WhenRules
import com.swonal.kiosk.ui.views.RuleGate

/**
 * The widgets of an arranged screen that have a `when`, each behind a [RuleGate] where it is: in today's boxes or in
 * a built row. So balance and speed, which share one strip, can each have their own.
 */
class WhenGates(
    binding: ActivityKioskBinding,
    rules: Map<WidgetKey, Set<WhenCondition>>,
    armDemo: ArmDemoCell?,
    values: ValueHost? = null
) {
    val rules = WhenRules(rules)
    private val gates: Array<List<RuleGate>> = Array(this.rules.widgets.size) { i ->
        val key = this.rules.widgets[i]
        val own = when (key) {
            is LayoutWidget -> views(binding, key, armDemo)
            // A renderer has no view of today's screen: the ones built for it.
            is ValueKey -> values?.views(key).orEmpty()
        }
        own.map { view ->
            // The main column folds its rows by the view that is its child.
            RuleGate(view).also { binding.mainColumn.replaceRow(view, it) }
        }
    }
    private var shown = -1

    /** Opens and closes the gates to match [mask] ([WhenRules.shown]); the views are only touched when it changes. */
    fun show(mask: Int) {
        if (mask == shown) return
        shown = mask
        for (i in gates.indices) {
            val open = mask and (1 shl i) != 0
            for (j in gates[i].indices) gates[i][j].setOpen(open)
        }
    }

    private fun views(binding: ActivityKioskBinding, widget: LayoutWidget, armDemo: ArmDemoCell?): List<View> = when (widget) {
        // With the arm setup's space shared, the demo is the layer in it; else its whole slot, which nothing else hides.
        LayoutWidget.DEMO -> listOf(armDemo?.demo ?: binding.formDemoCard.parent as View)
        LayoutWidget.ARM_SETUP -> listOf(binding.btnArmSync)
        LayoutWidget.LAST_TIME -> listOf(binding.tvLastTime)
        LayoutWidget.RECORDS -> listOf(binding.prBadgePill.parent as View)
        LayoutWidget.SYMMETRY -> listOf(binding.symmetryColumn)
        LayoutWidget.ARM_GRAPHS -> listOf(binding.armGraphs)
        LayoutWidget.SPEED -> listOf(binding.velocityColumn)
        LayoutWidget.UP_NEXT -> listOf(binding.upNextCard)
        LayoutWidget.PROGRESS -> listOf(binding.routineProgressStrip)
        LayoutWidget.PROGRAM -> listOf(binding.programStrip)
        LayoutWidget.HEART_RATE -> listOf(binding.btnHeartRatePill)
        LayoutWidget.MUSIC -> listOf(binding.musicPlayerRow, binding.musicErrorRow)
        LayoutWidget.AUDIO -> listOf(binding.deviceVolumeRow)
        LayoutWidget.COACH -> listOf(binding.inlineCoachRow)
        // Required, or not in the rows: the file reader gives these no rule.
        LayoutWidget.EXERCISE, LayoutWidget.REPS, LayoutWidget.LOG_SET, LayoutWidget.REST, LayoutWidget.WEIGHT_STEPS,
        LayoutWidget.MODES, LayoutWidget.ATTACHMENT, LayoutWidget.NAVIGATE, LayoutWidget.FINISH, LayoutWidget.LIFTER,
        LayoutWidget.STATUS, LayoutWidget.MENU, LayoutWidget.CABLE_BARS -> error("${widget.id} can't have a rule")
        // Keyed by what they show ([ValueKey]).
        LayoutWidget.NUMBER, LayoutWidget.BAR -> error("${widget.id} is told apart by its `of`")
    }
}
