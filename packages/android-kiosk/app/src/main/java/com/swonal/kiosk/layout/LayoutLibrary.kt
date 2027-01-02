package com.swonal.kiosk.layout

import com.swonal.kiosk.model.WorkoutScreenStyle
import com.swonal.kiosk.theme.StrictJson
import com.swonal.kiosk.theme.ThemeApiResponse
import com.swonal.kiosk.theme.ThemeLibraryApi
import com.swonal.kiosk.theme.ThemeLibraryRules
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * This Tonal's own layout files, handled like the theme library (theme/ThemeLibrary.kt): the same paths, bodies, status
 * codes and version rule. A second, smaller copy of those rules rather than shared ones: the names and messages
 * differ, an answer here also says whether the screen can be drawn, and no home server holds layouts yet. It uses
 * the theme library's reading of a request body and its comparison of two files.
 */

/** One stored layout file. A deleted one stays as a tombstone (no [json]), so an older copy can't bring it back. */
data class LayoutRecord(
    val id: String,
    val version: Int,
    val name: String,
    val author: String,
    val json: String?,
    val deleted: Boolean,
    val updatedAt: String,
    val revision: Long
)

data class LayoutLibrarySnapshot(val revision: Long, val layouts: List<LayoutRecord>)

sealed class LayoutPutDecision {
    object Create : LayoutPutDecision()
    object Replace : LayoutPutDecision()
    object Unchanged : LayoutPutDecision()
    data class Conflict(val message: String) : LayoutPutDecision()
    object Full : LayoutPutDecision()
}

object LayoutLibraryRules {
    const val MAX_LAYOUTS = 24
    const val MAX_TOMBSTONES = 100

    const val BODY_ERROR = "body must be a JSON object with the layout file's text in \"json\""
    const val LIBRARY_FULL = "the layout library is full ($MAX_LAYOUTS layouts): delete one first"

    /** The layouts the app ships. */
    val RESERVED: Set<String> get() = WorkoutScreenStyle.ALL.map { it.id }.toSet()

    fun reserved(id: String) = "id \"$id\" belongs to a built-in layout"
    fun idMismatch(layoutId: String, urlId: String) = "the layout's id \"$layoutId\" doesn't match the address's \"$urlId\""
    fun notFound(id: String) = "no layout \"$id\" in the library"
    fun conflict(id: String, stored: Int) = "layout \"$id\" is already at version $stored: raise \"version\" above $stored to replace it"
    fun deletedConflict(id: String, stored: Int) =
        "layout \"$id\" was deleted at version $stored: raise \"version\" above $stored to add it again"

    fun decide(existing: LayoutRecord?, version: Int, canonical: String, liveCount: Int): LayoutPutDecision = when {
        existing == null -> if (liveCount >= MAX_LAYOUTS) LayoutPutDecision.Full else LayoutPutDecision.Create
        existing.deleted -> when {
            version <= existing.version -> LayoutPutDecision.Conflict(deletedConflict(existing.id, existing.version))
            liveCount >= MAX_LAYOUTS -> LayoutPutDecision.Full
            else -> LayoutPutDecision.Replace
        }
        version > existing.version -> LayoutPutDecision.Replace
        version == existing.version && existing.json != null && ThemeLibraryRules.canonicalOf(existing.json) == canonical ->
            LayoutPutDecision.Unchanged
        else -> LayoutPutDecision.Conflict(conflict(existing.id, existing.version))
    }
}

/** What this app makes of a layout file: whether it accepts it, and whether it can draw it. */
data class LayoutCheck(
    val layout: ScreenLayout?,
    val problems: List<String>,
    val warnings: List<String>,
    /** Why an accepted file can't be drawn yet ([ScreenArrangement]); null when it can, or isn't accepted. */
    val notDrawnBecause: String?
) {
    val drawn: Boolean get() = layout != null && notDrawnBecause == null

    companion object {
        /** Never throws: the text is a stranger's. */
        fun of(text: String): LayoutCheck = try {
            when (val parsed = ScreenLayoutCodec.parse(text)) {
                is LayoutParseResult.Rejected -> LayoutCheck(null, parsed.problems, parsed.warnings, null)
                is LayoutParseResult.Ok -> LayoutCheck(
                    parsed.layout, emptyList(), parsed.warnings,
                    (ScreenArrangement.of(parsed.layout) as? ScreenArrangement.Result.NotYet)?.reason
                )
            }
        } catch (e: Throwable) {
            LayoutCheck(null, listOf("This file couldn't be read."), emptyList(), null)
        }
    }
}

/**
 * A stored layout as this app sees it. [problem]: why it can't be picked, or null. [notYet]: the file is correct, and
 * this app can't draw it.
 */
data class LayoutLibraryEntry(val record: LayoutRecord, val name: String, val problem: String?, val notYet: Boolean = false) {
    val id: String get() = record.id

    companion object {
        /** Null for a deleted one: it isn't listed. */
        fun of(record: LayoutRecord, check: (String) -> LayoutCheck = LayoutCheck::of): LayoutLibraryEntry? {
            if (record.deleted) return null
            val checked = record.json?.let(check)
                ?: return LayoutLibraryEntry(record, record.name, "It has no file.")
            val layout = checked.layout
                ?: return LayoutLibraryEntry(record, record.name, checked.problems.firstOrNull() ?: "This file couldn't be read.")
            val problem = when {
                layout.id != record.id -> LayoutLibraryRules.idMismatch(layout.id, record.id)
                checked.notDrawnBecause != null -> "${checked.notDrawnBecause}."
                else -> null
            }
            return LayoutLibraryEntry(record, layout.name, problem, layout.id == record.id && checked.notDrawnBecause != null)
        }
    }
}

/** What Settings > Workout Screen > Layout goes through and says. */
object LayoutChoices {
    /** The built-ins in their order, then this Tonal's own that can be used, by name. */
    fun ids(library: List<LayoutLibraryEntry>): List<String> = WorkoutScreenStyle.ALL.map { it.id } +
        own(library).filter { it.problem == null }.map { it.id }

    fun after(current: String, library: List<LayoutLibraryEntry>): String {
        val ids = ids(library)
        return ids[(ids.indexOf(current) + 1) % ids.size]
    }

    /**
     * The lines under the row, or null for none: why the picked layout isn't the screen ([off]: the app turned it
     * off), and which others can't be picked. [pickedName]: what it was called, for one that has been deleted.
     * No [library]: not read yet, so nothing is known to be gone.
     */
    fun note(pickedId: String?, off: OwnLayoutOff?, library: List<LayoutLibraryEntry>?, pickedName: String? = null): String? {
        val lines = mutableListOf<String>()
        if (pickedId != null) {
            val entry = library?.firstOrNull { it.id == pickedId }
            // What is wrong with the file now comes before why it was turned off earlier.
            val why = when {
                entry == null && library != null -> "It was deleted."
                else -> entry?.problem?.let(::plain) ?: off?.text
            }
            if (why != null) lines += "${entry?.name ?: pickedName ?: pickedId}: $why The standard screen shows instead."
        }
        own(library.orEmpty()).filter { it.problem != null && it.id != pickedId }
            .forEach { lines += "Can't pick ${it.name}${if (it.notYet) " yet" else ""}: ${plain(it.problem!!)}" }
        return lines.joinToString("\n").ifEmpty { null }
    }

    /** The checker marks names with backticks, for a layout's author. A lifter reads them without. */
    private fun plain(text: String) = text.replace("`", "")

    private fun own(library: List<LayoutLibraryEntry>) = library.filter { it.id !in LayoutLibraryRules.RESERVED }
        .sortedWith(compareBy<LayoutLibraryEntry>({ it.name.lowercase(java.util.Locale.ROOT) }, { it.id }))
}

/** Storage for [LayoutLibraryApi]. [put] and [delete] check and write in one transaction. */
interface LayoutLibraryStore {
    suspend fun snapshot(): LayoutLibrarySnapshot
    suspend fun get(id: String): LayoutRecord?

    suspend fun put(
        write: LayoutRecord,
        decide: (existing: LayoutRecord?, liveCount: Int) -> LayoutPutDecision
    ): Pair<LayoutPutDecision, LayoutRecord?>

    /** Marks [id] deleted. Returns whether it changed and the entry after (null when there is none). */
    suspend fun delete(id: String): Pair<Boolean, LayoutRecord?>
}

/**
 * `/api/layouts`, as `/api/themes` answers ([ThemeLibraryApi]). A `PUT` and `validate` also say `drawn`, and
 * `notDrawnBecause` for a correct file this app can't draw yet: it is stored, and can't be picked.
 */
object LayoutLibraryApi {

    suspend fun list(store: LayoutLibraryStore): ThemeApiResponse {
        val snap = store.snapshot()
        return ThemeApiResponse(
            200,
            buildJsonObject {
                put("revision", snap.revision)
                put("maxLayouts", LayoutLibraryRules.MAX_LAYOUTS)
                put("layouts", buildJsonArray { snap.layouts.sortedBy { it.id }.forEach { add(recordJson(it)) } })
            }
        )
    }

    suspend fun get(store: LayoutLibraryStore, id: String): ThemeApiResponse {
        val record = store.get(id) ?: return error(404, "not_found", LayoutLibraryRules.notFound(id))
        return ThemeApiResponse(200, buildJsonObject { put("layout", recordJson(record)) })
    }

    suspend fun put(store: LayoutLibraryStore, urlId: String, body: String, nowIso: String): ThemeApiResponse {
        val json = ThemeLibraryApi.bodyJson(body) ?: return error(400, "bad_request", LayoutLibraryRules.BODY_ERROR)
        if (urlId in LayoutLibraryRules.RESERVED) return error(400, "reserved", LayoutLibraryRules.reserved(urlId))
        val check = LayoutCheck.of(json)
        val layout = check.layout
            ?: return error(400, "invalid", check.problems.joinToString(" "), check.problems, check.warnings)
        if (layout.id != urlId) return error(400, "id_mismatch", LayoutLibraryRules.idMismatch(layout.id, urlId))
        // A file the codec accepted is strict JSON.
        val canonical = ThemeLibraryRules.canonicalOf(json)!!
        val write = LayoutRecord(urlId, layout.version, layout.name, layout.author, json, false, nowIso, 0L)
        val (decision, record) = store.put(write) { existing, live ->
            LayoutLibraryRules.decide(existing, write.version, canonical, live)
        }
        return when (decision) {
            is LayoutPutDecision.Conflict -> error(409, "version_conflict", decision.message)
            LayoutPutDecision.Full -> error(409, "library_full", LayoutLibraryRules.LIBRARY_FULL)
            else -> ThemeApiResponse(
                if (decision == LayoutPutDecision.Create) 201 else 200,
                buildJsonObject {
                    put("layout", recordJson(record!!))
                    put("changed", decision != LayoutPutDecision.Unchanged)
                    put("warnings", strings(check.warnings))
                    drawn(check)
                }
            )
        }
    }

    suspend fun delete(store: LayoutLibraryStore, id: String): ThemeApiResponse {
        if (id in LayoutLibraryRules.RESERVED) return error(400, "reserved", LayoutLibraryRules.reserved(id))
        val (changed, record) = store.delete(id)
        if (record == null) return error(404, "not_found", LayoutLibraryRules.notFound(id))
        return ThemeApiResponse(200, buildJsonObject {
            put("layout", recordJson(record))
            put("changed", changed)
        })
    }

    fun validate(body: String): ThemeApiResponse {
        val json = ThemeLibraryApi.bodyJson(body) ?: return error(400, "bad_request", LayoutLibraryRules.BODY_ERROR)
        val check = LayoutCheck.of(json)
        val layout = check.layout
        return ThemeApiResponse(200, buildJsonObject {
            put("ok", layout != null)
            if (layout == null) put("error", check.problems.joinToString(" "))
            put("reasons", strings(check.problems))
            put("warnings", strings(check.warnings))
            if (layout != null) {
                put("layout", buildJsonObject {
                    put("id", layout.id)
                    put("version", layout.version)
                    put("name", layout.name)
                    put("author", layout.author)
                })
                drawn(check)
            }
        })
    }

    fun recordJson(r: LayoutRecord): JsonObject = buildJsonObject {
        put("id", r.id)
        put("version", r.version)
        put("name", r.name)
        put("author", r.author)
        put("updatedAt", r.updatedAt)
        put("deleted", r.deleted)
        put("revision", r.revision)
        put("json", if (r.deleted) JsonNull else JsonPrimitive(r.json))
    }

    fun error(
        status: Int,
        code: String,
        message: String,
        reasons: List<String> = listOf(message),
        warnings: List<String> = emptyList()
    ) = ThemeApiResponse(status, buildJsonObject {
        put("error", message)
        put("code", code)
        put("reasons", strings(reasons))
        put("warnings", strings(warnings))
    })

    private fun JsonObjectBuilder.drawn(check: LayoutCheck) {
        put("drawn", check.drawn)
        check.notDrawnBecause?.let { put("notDrawnBecause", it) }
    }

    private fun strings(items: List<String>): JsonArray = buildJsonArray { items.forEach { add(JsonPrimitive(it)) } }
}
