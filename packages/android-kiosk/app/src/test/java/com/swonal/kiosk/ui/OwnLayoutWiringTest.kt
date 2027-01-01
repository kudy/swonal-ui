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
        assertTrue("if (own != null) window.decorView.postDelayed(ownLayoutSettled, OwnLayout.SETTLE_MS)" in activity)
        val destroy = function("override fun onDestroy()")
        assertTrue("removeCallbacks(ownLayoutSettled)" in destroy)
        assertTrue("if (OwnLayoutCrashGuard.release(this)) app.prefs.ownLayout.settled()" in destroy)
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
