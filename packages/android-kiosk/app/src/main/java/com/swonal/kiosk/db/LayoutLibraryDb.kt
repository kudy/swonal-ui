package com.swonal.kiosk.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import com.swonal.kiosk.layout.LayoutLibraryRules
import com.swonal.kiosk.layout.LayoutLibrarySnapshot
import com.swonal.kiosk.layout.LayoutLibraryStore
import com.swonal.kiosk.layout.LayoutPutDecision
import com.swonal.kiosk.layout.LayoutRecord
import com.swonal.kiosk.util.IsoTime

// --- This Tonal's own layout files (table layout_library) ---

private const val LAYOUT_COLUMNS = "id, version, name, author, json, deleted, updated_at, revision"

private fun SwonalDatabase.readLayoutRow(s: SQLiteStatement) = LayoutRecord(
    id = s.getText(0),
    version = s.getLong(1).toInt(),
    name = s.getText(2),
    author = s.getText(3),
    json = getNullableText(s, 4),
    deleted = s.getLong(5) != 0L,
    updatedAt = s.getText(6),
    revision = s.getLong(7)
)

private fun SwonalDatabase.layoutUnlocked(c: SQLiteConnection, id: String): LayoutRecord? =
    c.prepare("SELECT $LAYOUT_COLUMNS FROM layout_library WHERE id = ?").useStmt { s ->
        s.bindText(1, id)
        if (s.step()) readLayoutRow(s) else null
    }

private fun layoutRevisionUnlocked(c: SQLiteConnection): Long =
    c.prepare("SELECT COALESCE(MAX(revision), 0) FROM layout_library").useStmt { s -> if (s.step()) s.getLong(0) else 0L }

private fun liveLayoutCountUnlocked(c: SQLiteConnection): Int =
    c.prepare("SELECT COUNT(*) FROM layout_library WHERE deleted = 0").useStmt { s -> if (s.step()) s.getLong(0).toInt() else 0 }

private fun writeLayoutUnlocked(c: SQLiteConnection, r: LayoutRecord) {
    c.prepare(
        """
        INSERT INTO layout_library($LAYOUT_COLUMNS) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
        ON CONFLICT(id) DO UPDATE SET version = excluded.version, name = excluded.name, author = excluded.author,
            json = excluded.json, deleted = excluded.deleted, updated_at = excluded.updated_at, revision = excluded.revision
        """.trimIndent()
    ).useStmt { s ->
        s.bindText(1, r.id)
        s.bindLong(2, r.version.toLong())
        s.bindText(3, r.name)
        s.bindText(4, r.author)
        if (r.json == null) s.bindNull(5) else s.bindText(5, r.json)
        s.bindLong(6, if (r.deleted) 1L else 0L)
        s.bindText(7, r.updatedAt)
        s.bindLong(8, r.revision)
        s.step()
    }
}

/** Forgets the oldest tombstones beyond [LayoutLibraryRules.MAX_TOMBSTONES]. */
private fun purgeLayoutTombstonesUnlocked(c: SQLiteConnection) {
    c.prepare(
        """
        DELETE FROM layout_library WHERE deleted = 1 AND id NOT IN (
            SELECT id FROM layout_library WHERE deleted = 1 ORDER BY revision DESC LIMIT ?
        )
        """.trimIndent()
    ).useStmt { s ->
        s.bindLong(1, LayoutLibraryRules.MAX_TOMBSTONES.toLong())
        s.step()
    }
}

class DbLayoutLibraryStore(private val db: SwonalDatabase) : LayoutLibraryStore {
    override suspend fun snapshot(): LayoutLibrarySnapshot = db.withDb { c ->
        val layouts = c.prepare("SELECT $LAYOUT_COLUMNS FROM layout_library ORDER BY id").useStmt { s ->
            buildList { while (s.step()) add(db.run { readLayoutRow(s) }) }
        }
        LayoutLibrarySnapshot(layouts.maxOfOrNull { it.revision } ?: 0L, layouts)
    }

    override suspend fun get(id: String): LayoutRecord? = db.withDb { c -> db.run { layoutUnlocked(c, id) } }

    override suspend fun put(
        write: LayoutRecord,
        decide: (existing: LayoutRecord?, liveCount: Int) -> LayoutPutDecision
    ): Pair<LayoutPutDecision, LayoutRecord?> = db.withTx { c ->
        val existing = db.run { layoutUnlocked(c, write.id) }
        when (val decision = decide(existing, liveLayoutCountUnlocked(c))) {
            LayoutPutDecision.Create, LayoutPutDecision.Replace -> {
                val stored = write.copy(revision = layoutRevisionUnlocked(c) + 1)
                writeLayoutUnlocked(c, stored)
                decision to stored
            }
            else -> decision to existing
        }
    }

    override suspend fun delete(id: String): Pair<Boolean, LayoutRecord?> = db.withTx { c ->
        val existing = db.run { layoutUnlocked(c, id) } ?: return@withTx false to null
        if (existing.deleted) return@withTx false to existing
        val tombstone = existing.copy(
            json = null,
            deleted = true,
            updatedAt = IsoTime.nowIso(),
            revision = layoutRevisionUnlocked(c) + 1
        )
        writeLayoutUnlocked(c, tombstone)
        purgeLayoutTombstonesUnlocked(c)
        true to tombstone
    }
}
