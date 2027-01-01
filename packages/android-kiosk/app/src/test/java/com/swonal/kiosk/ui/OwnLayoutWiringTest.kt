package com.swonal.kiosk.ui

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Unit tests can't construct an Activity, so this guards the source for how an own layout is started and changed. */
class OwnLayoutWiringTest {

    private fun source(path: String) = File("src/main/java/com/swonal/kiosk/$path").readText()
    private val activity = source("ui/MainActivity.kt")

    private fun function(signature: String) = activity.substringAfter(signature, "").substringBefore("\n    }")

    @Test
    fun `the start takes the copy in the settings, and never the database`() {
        val create = function("override fun onCreate(")
        val screen = create.substringAfter("app = application as SwonalApp").substringBefore("setContentView(binding.root)")
        assertTrue("val own = app.prefs.ownLayout.start()" in screen)
        assertTrue("own?.json ?: assets.open(screenStyle.asset)" in screen)
        listOf("layoutLibrary", "Store", "runBlocking").forEach { assertFalse(it in screen, it) }
        // Watched before it is built: building it may be what crashes.
        assertTrue(screen.indexOf("OwnLayoutCrashGuard.watch(") in 0 until screen.indexOf("WorkoutScreenArranger.arrange("))
    }

    @Test
    fun `the mark goes once the screen has stayed up, or is closed`() {
        assertTrue("if (ownScreen != null) window.decorView.postDelayed(ownLayoutSettled, OwnLayout.SETTLE_MS)" in activity)
        val destroy = function("override fun onDestroy()")
        assertTrue("removeCallbacks(ownLayoutSettled)" in destroy)
        assertTrue("if (OwnLayoutCrashGuard.release(this)) app.prefs.ownLayout.settled(closing = true)" in destroy)
    }

    @Test
    fun `a layout that couldn't be built is no longer watched or waited for`() {
        val broken = function("override fun onCreate(").substringAfter("if (screen.broken) {").substringBefore("setContentView")
        listOf(
            "turnOff(OwnLayoutOff.NOT_BUILT)", "OwnLayoutCrashGuard.release(this)", "settled(closing = true)", "ownScreen = null"
        ).forEach { assertTrue(it in broken, it) }
    }

    @Test
    fun `Settings picks through the repository, under the lock the library is published with`() {
        val settings = source("ui/dialogs/AppSettingsDialog.kt")
        assertTrue("repo.pickLayout(" in settings)
        assertFalse("ownLayout.pick(" in settings || "ownLayout.clear(" in settings)
        val repo = source("net/SwonalRepository.kt")
        assertTrue("fun pickLayout(id: String): Boolean = synchronized(layoutLock)" in repo)
        assertTrue("synchronized(layoutLock) {" in repo.substringAfter("internal fun publishLayouts(").substringBefore("\n    }"))
    }

    @Test
    fun `SAFETY a changed own layout waits for the same gate as a new pick`() {
        val rebuild = function("private fun rebuildForScreenLayout()")
        assertTrue("app.prefs.workoutScreenLayoutId == screenStyle.id && app.prefs.ownLayout.wanted() == ownScreen" in rebuild)
        // The one recreate() is behind the quiet time (WorkoutScreenStyleWiringTest).
        assertTrue("if (screenRebuildStarted) recreate()" in rebuild)
    }

    @Test
    fun `api layouts asks for the same sign-in as api themes`() {
        val server = source("server/EmbeddedSwonalServer.kt")
        val public = server.substringAfter("val publicApiPath = ").substringBefore("return router.dispatch")
        assertFalse("layouts" in public)
        assertTrue("\"layouts\" -> handleLayouts(session, m, segs)" in source("server/EmbeddedApiRouter.kt"))
    }
}
