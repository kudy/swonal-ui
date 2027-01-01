package com.swonal.kiosk.layout

import android.content.SharedPreferences

/** The own layout a screen is built from: told apart by what is in it, not by its id alone. */
data class OwnScreen(val id: String, val json: String)

/** Why the app turned the picked layout off, as Settings says it. */
enum class OwnLayoutOff(val text: String) {
    STOPPED_STARTING("Turned off after the app stopped while starting it."),
    STOPPED_TWICE("Turned off after the app stopped twice."),
    NOT_BUILT("Turned off because the app couldn't build it.")
}

/**
 * The picked own layout, kept with the settings so that the start never waits for the database: its id, a copy of its
 * file, and what keeps a bad file from locking anyone out. A built-in layout uses none of this.
 *
 * - [start] writes a mark before an own layout is built and [settled] removes it. A mark found at a start means the
 *   app never got that far: the layout is turned off.
 * - Two crashes within [CRASH_WINDOW_MS] while it shows ([crashed]) turn it off.
 *
 * Off keeps the choice and the file. Picking it again, or another file under the same id, ends it.
 */
class OwnLayout(private val prefs: SharedPreferences, private val now: () -> Long = System::currentTimeMillis) {

    val pickedId: String? get() = prefs.getString(ID, null)

    val off: OwnLayoutOff? get() = prefs.getString(OFF, null)?.let { name -> OwnLayoutOff.values().firstOrNull { it.name == name } }

    /** The screen to show now, or null for the built-in one. */
    @Synchronized
    fun wanted(): OwnScreen? {
        val id = pickedId ?: return null
        val copy = prefs.getString(COPY, null) ?: return null
        return if (off == null) OwnScreen(id, copy) else null
    }

    /** [wanted], for a screen about to be built. */
    @Synchronized
    fun start(): OwnScreen? {
        val mark = prefs.getString(MARK, null)
        if (mark != null) {
            if (mark == pickedId && off == null) turnOff(OwnLayoutOff.STOPPED_STARTING)
            prefs.edit().remove(MARK).commit()
        }
        val screen = wanted() ?: return null
        // On disk before a line of it is built: what follows may take the process with it.
        prefs.edit().putString(MARK, screen.id).commit()
        return screen
    }

    /** The screen has stayed up, or was closed in the usual way. */
    @Synchronized
    fun settled() {
        if (prefs.contains(MARK)) prefs.edit().remove(MARK).apply()
    }

    /** The app is about to stop while [id] shows. */
    @Synchronized
    fun crashed(id: String) {
        if (id != pickedId) return
        val time = now()
        val last = prefs.getLong(CRASHED_AT, 0L)
        prefs.edit().putLong(CRASHED_AT, time).commit()
        if (last != 0L && time - last in 0 until CRASH_WINDOW_MS) turnOff(OwnLayoutOff.STOPPED_TWICE)
    }

    @Synchronized
    fun turnOff(why: OwnLayoutOff) {
        prefs.edit().putString(OFF, why.name).commit()
    }

    @Synchronized
    fun pick(id: String, json: String) {
        prefs.edit().putString(ID, id).putString(COPY, json).remove(OFF).remove(MARK).remove(CRASHED_AT).apply()
    }

    /** A built-in layout was picked. */
    @Synchronized
    fun clear() {
        if (pickedId == null) return
        prefs.edit().remove(ID).remove(COPY).remove(OFF).remove(MARK).remove(CRASHED_AT).apply()
    }

    /** The library as it is now: the copy follows the picked file, and is gone while that can't be used. */
    @Synchronized
    fun libraryChanged(library: List<LayoutLibraryEntry>) {
        val id = pickedId ?: return
        val json = library.firstOrNull { it.id == id && it.problem == null }?.record?.json
        if (json == prefs.getString(COPY, null)) return
        val edit = prefs.edit()
        // A new file gets a new chance.
        if (json == null) edit.remove(COPY) else edit.putString(COPY, json).remove(OFF).remove(CRASHED_AT)
        edit.apply()
    }

    companion object {
        const val CRASH_WINDOW_MS = 10 * 60 * 1000L

        /** How long a screen has to be up before its layout is taken to start well. */
        const val SETTLE_MS = 20_000L

        private const val ID = "own_layout_id"
        private const val COPY = "own_layout_json"
        private const val OFF = "own_layout_off"
        private const val MARK = "own_layout_starting"
        private const val CRASHED_AT = "own_layout_crashed_at"
    }
}

/**
 * Counts a crash against the own layout on screen. The app has no handler of its own, so this goes in front of
 * Android's and then hands over to it: the crash is reported and the process ends as before. Installed the first time
 * an own layout shows.
 */
object OwnLayoutCrashGuard {
    private class Shown(val owner: Any, val layout: OwnLayout, val id: String)

    @Volatile
    private var shown: Shown? = null
    private var installed = false

    @Synchronized
    fun watch(owner: Any, layout: OwnLayout, id: String) {
        shown = Shown(owner, layout, id)
        if (installed) return
        installed = true
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Nothing here may keep the crash from being handled.
            try {
                shown?.let { it.layout.crashed(it.id) }
            } catch (ignored: Throwable) {
            }
            next?.uncaughtException(thread, error)
        }
    }

    /** A test that put its own handler in place has the guard go in front of it. */
    @Synchronized
    internal fun reinstallForTest() {
        installed = false
        shown = null
    }

    /** [owner]'s screen is gone. False when it isn't the one being watched (a newer screen is). */
    @Synchronized
    fun release(owner: Any): Boolean {
        if (shown?.owner !== owner) return false
        shown = null
        return true
    }
}
