package com.swonal.kiosk.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** `number` and `bar` in a layout file. */
class ValueLayoutTest {

    private fun file(lower: String, moments: String = "") =
        """{ "format": "swonal-layout", "schemaVersion": 1, "id": "t", "name": "T", "version": 1, "screens": { "workout": {
           "weightControl": { "style": "classic", "place": "middle" },
           "areas": { "top": ["lifter", "menu", "status"], "upper": ["exercise"], "edges": "cable-bars",
           "lower": ["weight-steps", ["reps", "log-set", "finish"], { "panel": "Modes", "opens": ["modes", "attachment"] }, "navigate", "rest", $lower] }$moments } } }"""

    private fun ok(text: String) = when (val r = ScreenLayoutCodec.parse(text)) {
        is LayoutParseResult.Ok -> r
        is LayoutParseResult.Rejected -> throw AssertionError(r.problems.joinToString("\n"))
    }

    private fun problems(lower: String) = (ScreenLayoutCodec.parse(file(lower)) as LayoutParseResult.Rejected).problems

    private fun renderers(text: String) = ok(text).layout.guided.at(LayoutMoment.SETUP).items.flatMap { it.reached }
        .filter { it.widget.repeats }

    private fun built(text: String) = ScreenArrangement.of(ok(text).layout).let { it as? ScreenArrangement.Result.Built ?: throw AssertionError(it.toString()) }

    @Test
    fun `a number and a bar are read with their channels and labels, more than once`() {
        val items = renderers(
            file(
                """{ "widget": "number", "of": "speed", "label": "Velocity" }, [{ "widget": "number", "of": ["heart-rate"] },
                   { "widget": "bar", "of": ["left.speed", "right.speed"] }], { "widget": "bar", "of": "balance" }"""
            )
        )
        assertEquals(
            listOf(
                LayoutWidget.NUMBER to listOf(LayoutChannel.SPEED), LayoutWidget.NUMBER to listOf(LayoutChannel.HEART_RATE),
                LayoutWidget.BAR to listOf(LayoutChannel.LEFT_SPEED, LayoutChannel.RIGHT_SPEED), LayoutWidget.BAR to listOf(LayoutChannel.BALANCE)
            ),
            items.map { it.widget to it.of }
        )
        assertEquals(listOf("Velocity", null, null, null), items.map { it.label })
    }

    @Test
    fun `a channel this swonal doesn't have skips the widget and is named`() {
        val plain = ok(file(""""heart-rate""""))
        val r = ok(file(""""heart-rate", { "widget": "bar", "of": ["left.speed", "left.range"] }"""))
        assertEquals(plain.layout.guided, r.layout.guided)
        val said = (r.warnings - plain.warnings.toSet()).single()
        assertTrue("no channel `left.range`, so the `bar` was skipped." in said, said)
        val typo = ok(file("""{ "widget": "number", "of": "sped" }""")).warnings
        assertTrue(typo.any { "`sped`" in it && "Did you mean `speed`?" in it }, typo.toString())
    }

    @Test
    fun `what can't be drawn is a problem in plain words`() {
        fun says(widget: String, part: String) =
            assertTrue(problems(widget).any { part in it }, "$widget: ${problems(widget)}")
        says(""""number"""", "`number` needs `of`: a channel, such as \"speed\".")
        says("""{ "widget": "bar" }""", "`bar` needs `of`: a channel, or a list of two")
        says("""{ "widget": "bar", "of": [] }""", "needs `of`")
        says("""{ "widget": "number", "of": 3 }""", "needs `of`")
        says("""{ "widget": "number", "of": { "sum": "speed" } }""", "needs `of`")
        says("""{ "widget": "number", "of": ["speed", "speed.best"] }""", "`number` shows one channel, and `of` names 2.")
        says("""{ "widget": "bar", "of": ["speed", "speed.best", "left.speed"] }""", "one or two channels, and `of` names 3.")
        says("""{ "widget": "bar", "of": ["speed", "speed"] }""", "names `speed` twice")
        says("""{ "widget": "bar", "of": ["speed", "heart-rate"] }""", "aren't measured on one scale")
        says("""{ "widget": "number", "of": "speed", "label": "" }""", "label")
        says("""{ "widget": "number", "of": "speed", "label": 5 }""", "label")
        says("""{ "widget": "number", "of": "speed", "label": "${"x".repeat(17)}" }""", "label")
    }

    @Test
    fun `the same renderer with the same of is there once at a moment, with another of as often as it fits`() {
        val speed = """{ "widget": "number", "of": "speed" }"""
        val said = problems("""$speed, { "widget": "number", "of": "speed", "label": "Again" }""")
        assertTrue(said.any { it.startsWith("`number` of `speed` is in the layout more than once at ") }, said.toString())
        ok(file("""$speed, { "widget": "number", "of": "speed.best" }, { "widget": "bar", "of": "speed" }"""))
        ok(file(""""heart-rate"""", """, "moments": { "set": { "bottom": [$speed] }, "ready": { "bottom": [$speed] } }"""))
    }

    /** Side by side too: a row's columns are part of its items. */
    @Test
    fun `twice in one row is found, for a renderer and for a required widget`() {
        val speed = """{ "widget": "number", "of": "speed" }"""
        val renderer = problems("[$speed, $speed]")
        assertTrue(renderer.any { it.startsWith("`number` of `speed` is in the layout more than once") }, renderer.toString())
        val required = problems("""["reps", "heart-rate"]""")
        assertTrue(required.any { it.startsWith("`reps` is in the layout more than once") }, required.toString())
    }

    @Test
    fun `an unknown key stays a warning, and other widgets have no of`() {
        val r = ok(file("""{ "widget": "number", "of": "speed", "size": "large" }, { "widget": "heart-rate", "of": "speed" }"""))
        assertTrue(r.warnings.any { "`size`" in it }, r.warnings.toString())
        assertTrue(r.warnings.any { "`of`" in it && "heart-rate" in it }, r.warnings.toString())
    }

    @Test
    fun `each has its own when`() {
        val r = ok(
            file(
                """{ "widget": "number", "of": "speed", "when": "arms-off" }, { "widget": "number", "of": "speed.best" },
                   { "widget": "bar", "of": "speed", "when": "even-lift" }"""
            )
        )
        assertEquals(
            mapOf<WidgetKey, Set<WhenCondition>>(
                ValueKey(LayoutWidget.NUMBER, listOf(LayoutChannel.SPEED)) to setOf(WhenCondition.ARMS_OFF),
                ValueKey(LayoutWidget.BAR, listOf(LayoutChannel.SPEED)) to setOf(WhenCondition.EVEN_LIFT)
            ),
            r.layout.rules
        )
        assertEquals(r.layout.rules, (ScreenArrangement.of(r.layout) as ScreenArrangement.Result.Built).rules)
    }

    @Test
    fun `they are built, in rows that fold like balance and speed, or in a panel`() {
        val rows = built(file("""[{ "widget": "number", "of": "speed" }, { "widget": "number", "of": "speed.best" }]""")).plan
        val row = rows.below.single { LayoutWidget.NUMBER in it.widgets }
        assertEquals(listOf(LayoutWidget.NUMBER, LayoutWidget.NUMBER), row.widgets)
        assertTrue(row.framed && row.foldRank != null)
        assertTrue(LayoutWidget.NUMBER !in rows.omitted && LayoutWidget.BAR !in rows.omitted)
        built(file("""{ "panel": "Numbers", "opens": [{ "widget": "number", "of": "speed" }, { "widget": "bar", "of": "speed" }] }"""))
        val top = ScreenLayoutCodec.parse(file(""""heart-rate"""").replace("\"menu\",", """"menu", { "widget": "number", "of": "speed" },"""))
        assertTrue(top is LayoutParseResult.Rejected, top.toString())
    }

    /** The size is the file's: the longest value and the label, whatever is read later. */
    @Test
    fun `the checker measures them with the longest text they can show`() {
        fun size(widget: String) = renderers(file(widget)).single().let { it.minWidthDp to it.minHeightDp }
        assertEquals(120 to 60, size("""{ "widget": "number", "of": "speed.drop", "label": "x" }"""))
        assertEquals(146 to 60, size("""{ "widget": "number", "of": "balance" }"""))
        assertEquals(210 to 60, size("""{ "widget": "number", "of": "speed", "label": "${"x".repeat(16)}" }"""))
        assertEquals(200 to 36, size("""{ "widget": "bar", "of": "speed" }"""))
        assertEquals(200 to 54, size("""{ "widget": "bar", "of": ["left.speed", "right.speed"] }"""))
        // Three of the widest still fit a row.
        val three = (0..2).joinToString { """{ "widget": "number", "of": "${LayoutChannel.values()[it].id}", "label": "${"x".repeat(16)}" }""" }
        ok(file("[$three]"))
    }

    @Test
    fun `the guide's examples are read as it says`() {
        val block = File("../../../docs/LAYOUTS.md").readText().substringAfter("### Numbers and bars").substringAfter("```\n").substringBefore("```")
        val items = block.trim().lines().joinToString(", ")
        assertEquals(2, renderers(file(items)).size)
    }

    @Test
    fun `a layout without them is read and drawn as before`() {
        listOf("standard", "flow").forEach { name ->
            val layout = ok(File("src/main/assets/layouts/$name.json").readText()).layout
            assertTrue(layout.guided.at(LayoutMoment.SETUP).items.flatMap { it.reached }.none { it.of.isNotEmpty() || it.label != null })
        }
    }
}
