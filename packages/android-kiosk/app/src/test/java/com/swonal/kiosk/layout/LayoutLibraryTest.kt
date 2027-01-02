package com.swonal.kiosk.layout

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The library's rules, what can be picked, and what the Settings row goes through. */
class LayoutLibraryTest {

    private fun record(version: Int, json: String? = TestLayouts.named("a", version = version), deleted: Boolean = false) =
        LayoutRecord("a", version, "A", "", json, deleted, "2027-01-01T00:00:00.000Z", 1L)

    private fun canonical(json: String) = com.swonal.kiosk.theme.ThemeLibraryRules.canonicalOf(json)!!

    @Test
    fun `the version rule is the theme library's`() {
        val live = record(2)
        val same = canonical(live.json!!)
        assertEquals(LayoutPutDecision.Create, LayoutLibraryRules.decide(null, 1, same, 0))
        assertEquals(LayoutPutDecision.Full, LayoutLibraryRules.decide(null, 1, same, 24))
        assertEquals(LayoutPutDecision.Replace, LayoutLibraryRules.decide(live, 3, "{}", 24))
        assertEquals(LayoutPutDecision.Unchanged, LayoutLibraryRules.decide(live, 2, same, 24))
        assertTrue(LayoutLibraryRules.decide(live, 2, "{}", 1) is LayoutPutDecision.Conflict)
        assertTrue(LayoutLibraryRules.decide(live, 1, same, 1) is LayoutPutDecision.Conflict)
        val gone = live.copy(deleted = true, json = null)
        assertEquals(LayoutPutDecision.Conflict(LayoutLibraryRules.deletedConflict("a", 2)), LayoutLibraryRules.decide(gone, 2, same, 0))
        assertEquals(LayoutPutDecision.Replace, LayoutLibraryRules.decide(gone, 3, same, 0))
        assertEquals(LayoutPutDecision.Full, LayoutLibraryRules.decide(gone, 3, same, 24))
    }

    @Test
    fun `the built-in layouts' ids are taken`() {
        assertEquals(setOf("standard", "flow"), LayoutLibraryRules.RESERVED)
    }

    @Test
    fun `a stored file is checked again, and says why it can't be picked`() {
        assertNull(TestLayouts.entry("a", "Mine").problem)
        assertEquals("Mine", TestLayouts.entry("a", "Mine").name)
        val low = TestLayouts.entry("a", json = TestLayouts.notDrawn("a"))
        assertTrue(low.notYet && "`low`" in low.problem!!, low.problem)
        assertTrue(TestLayouts.entry("a", json = "{}").problem!!.isNotEmpty())
        assertTrue(TestLayouts.entry("a", json = "[".repeat(20_000)).problem!!.isNotEmpty())
        assertEquals("It has no file.", TestLayouts.entry("a", json = null).problem)
        assertTrue("doesn't match" in TestLayouts.entry("a", json = TestLayouts.named("b")).problem!!)
        assertNull(LayoutLibraryEntry.of(record(1, null, deleted = true)))
    }

    private val library = listOf(
        TestLayouts.entry("zed", "Zed"),
        TestLayouts.entry("broken", "Broken", "{}"),
        TestLayouts.entry("mine", "arms")
    )

    @Test
    fun `with no layouts of its own the row goes through the built-in ones, as before`() {
        assertEquals("flow", LayoutChoices.after("standard", emptyList()))
        assertEquals("standard", LayoutChoices.after("flow", emptyList()))
        assertNull(LayoutChoices.note(null, null, emptyList()))
    }

    @Test
    fun `own layouts come after the built-in ones by name, and one that can't be used is passed over`() {
        assertEquals(listOf("standard", "flow", "mine", "zed"), LayoutChoices.ids(library))
        assertEquals("mine", LayoutChoices.after("flow", library))
        assertEquals("standard", LayoutChoices.after("zed", library))
        // The picked one was deleted.
        assertEquals("standard", LayoutChoices.after("gone", library))
        assertTrue(LayoutChoices.note(null, null, library)!!.startsWith("Can't pick Broken: "))
    }

    @Test
    fun `a lifter reads it once, without backticks`() {
        val low = listOf(TestLayouts.entry("low", json = TestLayouts.notDrawn("low").replace("\"name\": \"low\"", "\"name\": \"Low One\"")))
        assertEquals("Can't pick Low One yet: a weight control placed low isn't drawn yet.", LayoutChoices.note(null, null, low))
        assertEquals(
            "Low One: a weight control placed low isn't drawn yet. The standard screen shows instead.",
            LayoutChoices.note("low", null, low)
        )
        // A file with a mistake is not a matter of time.
        assertTrue(LayoutChoices.note(null, null, library)!!.startsWith("Can't pick Broken: "))
        assertTrue("`" !in LayoutChoices.note(null, null, library)!!)
        assertEquals("Mine: It was deleted. The standard screen shows instead.", LayoutChoices.note("gone", null, emptyList(), "Mine"))
    }

    @Test
    fun `before the library has been read, no layout is called deleted`() {
        assertNull(LayoutChoices.note("mine", null, null, "Mine"))
        assertTrue(OwnLayoutOff.STOPPED_TWICE.text in LayoutChoices.note("mine", OwnLayoutOff.STOPPED_TWICE, null, "Mine")!!)
    }

    @Test
    fun `a file that is gone or unusable now is said before why it was turned off`() {
        assertTrue("It was deleted." in LayoutChoices.note("gone", OwnLayoutOff.STOPPED_TWICE, library)!!)
        val broken = LayoutChoices.note("broken", OwnLayoutOff.NOT_BUILT, library)!!
        assertTrue(OwnLayoutOff.NOT_BUILT.text !in broken && broken.startsWith("Broken: "), broken)
    }

    @Test
    fun `the row says why the picked layout isn't on the screen`() {
        assertEquals(1, LayoutChoices.note("mine", null, library)!!.lines().size)
        assertEquals(
            "arms: Turned off after the app stopped twice. The standard screen shows instead.",
            LayoutChoices.note("mine", OwnLayoutOff.STOPPED_TWICE, library)!!.lines().first()
        )
        assertEquals("gone: It was deleted. The standard screen shows instead.", LayoutChoices.note("gone", null, library)!!.lines().first())
        val broken = LayoutChoices.note("broken", null, library)!!
        assertTrue(broken.startsWith("Broken: ") && broken.lines().size == 1, broken)
    }
}
