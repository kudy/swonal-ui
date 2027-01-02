package com.swonal.kiosk.layout

import android.content.SharedPreferences
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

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
 * - [start] writes a mark before an own layout is built and [settled] removes it. A mark left by an earlier process
 *   means the app never got that far: the layout is turned off, if its file is still the one that was started.
 * - Two crashes within [CRASH_WINDOW_MS] while it shows ([crashed]) turn it off.
 *
 * Off keeps the choice and the file. Picking it again, or another file under the same id, ends it.
 */
class OwnLayout(
    private val prefs: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
    /** Tells this process's marks from an earlier one's: a second screen in one process proves nothing. */
    private val process: String = PROCESS
) {

    val pickedId: String? get() = prefs.getString(ID, null)

    /** What the picked one was last called, so that it still has a name once deleted. */
    val pickedName: String? get() = prefs.getString(NAME, null)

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
        val mark = prefs.getString(MARK, null)?.split('\n')
        var screen = wanted()
        if (screen != null && mark != null && mark != markOf(screen) && mark.drop(1) == markOf(screen).drop(1)) {
            // An earlier process started this same file and never got it up.
            turnOff(OwnLayoutOff.STOPPED_STARTING)
            screen = null
        }
        if (screen == null) {
            if (mark != null) prefs.edit().remove(MARK).commit()
            return null
        }
        // On disk before a line of it is built: what follows may take the process with it.
        prefs.edit().putString(MARK, markOf(screen).joinToString("\n")).commit()
        return screen
    }

    /**
     * The screen has stayed up, or ([closing]) was closed in the usual way. Closing writes at once: the process may
     * end right after.
     */
    @Synchronized
    fun settled(closing: Boolean = false) {
        if (!prefs.contains(MARK)) return
        val edit = prefs.edit().remove(MARK)
        if (closing) edit.commit() else edit.apply()
    }

    /** The app is about to stop while [screen] shows. A newer file than that isn't blamed. */
    @Synchronized
    fun crashed(screen: OwnScreen) {
        if (screen.id != pickedId || screen.json != prefs.getString(COPY, null)) return
        val time = now()
        val last = prefs.getLong(CRASHED_AT, 0L)
        prefs.edit().putLong(CRASHED_AT, time).commit()
        if (last != 0L && time - last in 0 until CRASH_WINDOW_MS) turnOff(OwnLayoutOff.STOPPED_TWICE)
    }

    private fun markOf(screen: OwnScreen) = listOf(
        process,
        screen.id,
        MessageDigest.getInstance("SHA-256").digest(screen.json.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(Locale.US, it) }
    )

    @Synchronized
    fun turnOff(why: OwnLayoutOff) {
        prefs.edit().putString(OFF, why.name).commit()
    }

    @Synchronized
    fun pick(id: String, json: String, name: String = id) {
        prefs.edit().putString(ID, id).putString(NAME, name).putString(COPY, json).remove(OFF).remove(MARK).remove(CRASHED_AT).apply()
    }

    /** A built-in layout was picked. */
    @Synchronized
    fun clear() {
        if (pickedId == null) return
        prefs.edit().remove(ID).remove(NAME).remove(COPY).remove(OFF).remove(MARK).remove(CRASHED_AT).apply()
    }

    /** The library as it is now: the copy follows the picked file, and is gone while that can't be used. */
    @Synchronized
    fun libraryChanged(library: List<LayoutLibraryEntry>) {
        val id = pickedId ?: return
        val entry = library.firstOrNull { it.id == id }
        if (entry != null && entry.name != pickedName) prefs.edit().putString(NAME, entry.name).apply()
        val json = entry?.takeIf { it.problem == null }?.record?.json
        if (json == prefs.getString(COPY, null)) return
        val edit = prefs.edit()
        // A new file gets a new chance.
        if (json == null) edit.remove(COPY) else edit.putString(COPY, json).remove(OFF).remove(CRASHED_AT)
        edit.apply()
    }

    companion object {
        const val CRASH_WINDOW_MS = 10 * 60 * 1000L

        private val PROCESS = UUID.randomUUID().toString()

        /** How long a screen has to be up before its layout is taken to start well. */
        const val SETTLE_MS = 20_000L

        private const val ID = "own_layout_id"
        private const val NAME = "own_layout_name"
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
    private class Shown(val owner: Any, val layout: OwnLayout, val screen: OwnScreen)

    @Volatile
    private var shown: Shown? = null
    private var installed = false

    /** Several threads can fail on the way down; that is one crash. */
    private val counted = AtomicBoolean()

    @Synchronized
    fun watch(owner: Any, layout: OwnLayout, screen: OwnScreen) {
        shown = Shown(owner, layout, screen)
        if (installed) return
        installed = true
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // Nothing here may keep the crash from being handled.
            try {
                shown?.let { if (counted.compareAndSet(false, true)) it.layout.crashed(it.screen) }
            } catch (ignored: Throwable) {
            }
            next?.uncaughtException(thread, error)
        }
    }

    /** As in a new process, for a test that has put its own handler in place. */
    @Synchronized
    internal fun resetForTest() {
        installed = false
        shown = null
        counted.set(false)
    }

    /** [owner]'s screen is gone. False when it isn't the one being watched (a newer screen is). */
    @Synchronized
    fun release(owner: Any): Boolean {
        if (shown?.owner !== owner) return false
        shown = null
        return true
    }
}
