package com.swonal.kiosk.layout

import com.swonal.kiosk.util.MemoryPreferences
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** The picked own layout: its copy, and what keeps a bad file from locking anyone out. */
class OwnLayoutTest {

    private val prefs = MemoryPreferences()
    private var time = 1_000_000L
    private var processes = 0
    private val own = OwnLayout(prefs, { time }, "process-0")
    private val file = TestLayouts.named("mine", "Mine")
    private var before: Thread.UncaughtExceptionHandler? = null

    @BeforeEach
    fun keepHandler() {
        before = Thread.getDefaultUncaughtExceptionHandler()
    }

    @AfterEach
    fun restoreHandler() {
        OwnLayoutCrashGuard.resetForTest()
        Thread.setDefaultUncaughtExceptionHandler(before)
    }

    /** A start of the app in a new process, as MainActivity makes it. */
    private fun restart() = OwnLayout(prefs, { time }, "process-${++processes}").start()

    private fun screen(json: String = file) = OwnScreen("mine", json)

    @Test
    fun `nothing is written for a lifter without a layout of their own`() {
        assertNull(own.start())
        own.settled()
        own.crashed(screen())
        own.clear()
        own.libraryChanged(listOf(TestLayouts.entry("mine")))
        assertTrue(prefs.all.isEmpty(), prefs.all.toString())
    }

    @Test
    fun `the copy is the screen, told apart by its content`() {
        own.pick("mine", file)
        assertEquals(OwnScreen("mine", file), restart())
        own.settled()
        own.libraryChanged(listOf(TestLayouts.entry("mine", "Renamed")))
        assertEquals(OwnScreen("mine", TestLayouts.named("mine", "Renamed")), own.wanted())
    }

    @Test
    fun `deleted or unusable, the choice is kept and a fixed file comes back by itself`() {
        own.pick("mine", file)
        listOf(emptyList(), listOf(TestLayouts.entry("mine", json = "{}")), listOf(TestLayouts.entry("mine", json = TestLayouts.notDrawn("mine")))).forEach {
            own.libraryChanged(it)
            assertNull(own.wanted())
            assertEquals("mine", own.pickedId)
            own.libraryChanged(listOf(TestLayouts.entry("mine", "Mine")))
            assertEquals(OwnScreen("mine", file), own.wanted())
        }
    }

    @Test
    fun `an app that stops before the screen is up turns the layout off at the next start`() {
        own.pick("mine", file)
        restart()
        assertNull(restart())
        assertEquals(OwnLayoutOff.STOPPED_STARTING, own.off)
        assertEquals("mine", own.pickedId)
        // And stays off.
        assertNull(restart())
        assertEquals(OwnLayoutOff.STOPPED_STARTING, own.off)
    }

    @Test
    fun `a screen that stayed up, or was closed, leaves no mark`() {
        own.pick("mine", file)
        restart()
        own.settled()
        assertEquals(OwnScreen("mine", file), restart())
        assertNull(own.off)
    }

    @Test
    fun `a deleted layout keeps its name`() {
        own.pick("mine", file, "Mine")
        own.libraryChanged(listOf(TestLayouts.entry("mine", "Renamed")))
        own.libraryChanged(emptyList())
        assertEquals("Renamed", own.pickedName)
        own.clear()
        assertNull(own.pickedName)
    }

    @Test
    fun `a new file gets its own start, the same file doesn't slip by`() {
        own.pick("mine", file)
        restart()
        // A new version arrives before that screen is up, and the app stops.
        val newer = TestLayouts.named("mine", "Mine 2", 2)
        own.libraryChanged(listOf(TestLayouts.entry("mine", json = newer)))
        assertEquals(screen(newer), restart())
        assertNull(own.off)
        // Gone and back with the same content: still that file.
        own.libraryChanged(emptyList())
        own.libraryChanged(listOf(TestLayouts.entry("mine", json = newer)))
        assertNull(restart())
        assertEquals(OwnLayoutOff.STOPPED_STARTING, own.off)
    }

    @Test
    fun `a second screen in the same process takes the mark over`() {
        own.pick("mine", file)
        assertEquals(screen(), own.start())
        assertEquals(screen(), own.start())
        assertNull(own.off)
        // The mark is still there for a process that ends before the screen is up.
        assertNull(restart())
        assertEquals(OwnLayoutOff.STOPPED_STARTING, own.off)
    }

    @Test
    fun `closing writes the mark away at once`() {
        own.pick("mine", file)
        own.start()
        own.settled()
        assertEquals("apply", prefs.lastWrite)
        own.start()
        own.settled(closing = true)
        assertEquals("commit", prefs.lastWrite)
    }

    @Test
    fun `a crash of an older file isn't counted against the new one`() {
        own.pick("mine", file)
        own.libraryChanged(listOf(TestLayouts.entry("mine", "Mine 2")))
        own.crashed(screen())
        assertNull(prefs.all["own_layout_crashed_at"])
    }

    @Test
    fun `two crashes within ten minutes turn it off`() {
        own.pick("mine", file)
        own.crashed(screen())
        assertNull(own.off)
        time += OwnLayout.CRASH_WINDOW_MS
        own.crashed(screen())
        assertNull(own.off)
        time += OwnLayout.CRASH_WINDOW_MS - 1
        own.crashed(screen())
        assertEquals(OwnLayoutOff.STOPPED_TWICE, own.off)
        assertNull(restart())
    }

    @Test
    fun `picking it again or a new file ends off, the same file doesn't`() {
        own.pick("mine", file)
        own.turnOff(OwnLayoutOff.STOPPED_TWICE)
        own.libraryChanged(listOf(TestLayouts.entry("mine", "Mine")))
        assertEquals(OwnLayoutOff.STOPPED_TWICE, own.off)
        own.libraryChanged(listOf(TestLayouts.entry("mine", "Mine 2")))
        assertNull(own.off)
        own.turnOff(OwnLayoutOff.STOPPED_TWICE)
        own.pick("mine", file)
        assertNull(own.off)
        assertEquals(OwnScreen("mine", file), own.wanted())
        // A crash before the pick is forgotten.
        own.crashed(screen())
        assertNull(own.off)
    }

    @Test
    fun `a built-in layout takes over from it`() {
        own.pick("mine", file)
        own.turnOff(OwnLayoutOff.NOT_BUILT)
        own.clear()
        assertNull(own.pickedId)
        assertNull(own.off)
        assertNull(own.wanted())
    }

    @Test
    fun `a crash is counted in front of the handler that was there, which still gets it`() {
        val handled = mutableListOf<Throwable>()
        val system = Thread.UncaughtExceptionHandler { _, e -> handled += e }
        Thread.setDefaultUncaughtExceptionHandler(system)
        OwnLayoutCrashGuard.resetForTest()
        own.pick("mine", file)
        val screen = Any()
        OwnLayoutCrashGuard.watch(screen, own, screen())
        val error = RuntimeException("boom")
        fun crash() = Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)
        // Two threads failing on the way down are one crash.
        repeat(2) { crash() }
        assertNull(own.off)
        assertEquals(2, handled.size)
        // The next process crashes too.
        OwnLayoutCrashGuard.resetForTest()
        Thread.setDefaultUncaughtExceptionHandler(system)
        OwnLayoutCrashGuard.watch(screen, own, screen())
        time += 60_000
        crash()
        assertEquals(OwnLayoutOff.STOPPED_TWICE, own.off)
        assertSame(error, handled.first())
        // A newer screen's watch isn't taken away by an older one closing.
        assertEquals(false, OwnLayoutCrashGuard.release(Any()))
        assertEquals(true, OwnLayoutCrashGuard.release(screen))
        own.pick("mine", file)
        crash()
        assertNull(prefs.all["own_layout_crashed_at"], "a built-in screen's crashes don't count")
        assertEquals(4, handled.size)
    }
}
