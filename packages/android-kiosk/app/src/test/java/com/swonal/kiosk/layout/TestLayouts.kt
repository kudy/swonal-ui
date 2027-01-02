package com.swonal.kiosk.layout

import java.io.File

/** Layout files for the library tests: Flow under another id and name. */
object TestLayouts {
    fun named(id: String, name: String = id, version: Int = 1): String =
        File("src/main/assets/layouts/flow.json").readText()
            .replaceFirst("\"id\": \"flow\"", "\"id\": \"$id\"")
            .replaceFirst("\"name\": \"Flow\"", "\"name\": \"$name\"")
            .replaceFirst(Regex("\"version\": \\d+"), "\"version\": $version")

    /** Accepted by the checker, but not drawn yet. */
    fun notDrawn(id: String): String = named(id).replaceFirst("\"place\": \"middle\"", "\"place\": \"low\"")

    fun entry(id: String, name: String = id, json: String? = named(id, name)): LayoutLibraryEntry =
        LayoutLibraryEntry.of(LayoutRecord(id, 1, name, "", json, false, "2027-01-01T00:00:00.000Z", 1L))!!
}
