package com.litmus.screenrest.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

class ScreenDatabase(context: Context) :
    SQLiteOpenHelper(context, DATABASE_NAME, null, DATABASE_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE screen_sessions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                screen_off_ms INTEGER NOT NULL UNIQUE,
                screen_on_ms INTEGER,
                review_status INTEGER NOT NULL DEFAULT 0,
                source TEXT NOT NULL DEFAULT 'usage_stats',
                created_ms INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX idx_screen_sessions_on ON screen_sessions(screen_on_ms)"
        )
        db.execSQL(
            "CREATE INDEX idx_screen_sessions_status ON screen_sessions(review_status)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun processScreenOff(timestampMs: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            if (!hasSessionStartingAt(db, timestampMs) && findOpenSession(db) == null) {
                val values = ContentValues().apply {
                    put("screen_off_ms", timestampMs)
                    put("review_status", ReviewStatus.PENDING.value)
                    put("source", "usage_stats")
                    put("created_ms", System.currentTimeMillis())
                }
                db.insertWithOnConflict(
                    "screen_sessions",
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun processScreenOn(timestampMs: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val open = findOpenSession(db)
            if (open != null && timestampMs >= open.second) {
                val values = ContentValues().apply {
                    put("screen_on_ms", timestampMs)
                }
                db.update(
                    "screen_sessions",
                    values,
                    "id = ?",
                    arrayOf(open.first.toString())
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun sessions(): List<ScreenSession> {
        val result = mutableListOf<ScreenSession>()
        readableDatabase.query(
            "screen_sessions",
            SESSION_COLUMNS,
            null,
            null,
            null,
            null,
            "screen_off_ms ASC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += ScreenSession(
                    id = cursor.getLong(0),
                    screenOffMs = cursor.getLong(1),
                    screenOnMs = if (cursor.isNull(2)) null else cursor.getLong(2),
                    reviewStatus = ReviewStatus.from(cursor.getInt(3)),
                    source = cursor.getString(4)
                )
            }
        }
        return result
    }

    @Synchronized
    fun updateReviewStatus(id: Long, status: ReviewStatus) {
        val values = ContentValues().apply {
            put("review_status", status.value)
        }
        writableDatabase.update(
            "screen_sessions",
            values,
            "id = ?",
            arrayOf(id.toString())
        )
    }

    @Synchronized
    fun updateReviewStatuses(
        ids: Collection<Long>,
        status: ReviewStatus
    ): Int {
        if (ids.isEmpty()) return 0

        val db = writableDatabase
        val values = ContentValues().apply {
            put("review_status", status.value)
        }
        var updated = 0
        db.beginTransaction()
        try {
            ids.distinct().chunked(MAX_IDS_PER_UPDATE).forEach { chunk ->
                val placeholders = chunk.joinToString(",") { "?" }
                val arguments = chunk.map(Long::toString).toTypedArray()
                updated += db.update(
                    "screen_sessions",
                    values,
                    "id IN ($placeholders) AND review_status = ${ReviewStatus.PENDING.value}",
                    arguments
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return updated
    }

    @Synchronized
    fun mergeSessions(sessions: List<ScreenSession>): Int {
        val db = writableDatabase
        var merged = 0
        db.beginTransaction()
        try {
            sessions.forEach { session ->
                val existingId = findSessionId(db, session.screenOffMs)
                val values = ContentValues().apply {
                    if (session.screenOnMs != null) {
                        put("screen_on_ms", session.screenOnMs)
                    }
                    put("review_status", session.reviewStatus.value)
                    put("source", session.source)
                }
                if (existingId == null) {
                    values.put("screen_off_ms", session.screenOffMs)
                    if (session.screenOnMs == null) {
                        values.putNull("screen_on_ms")
                    }
                    values.put("created_ms", System.currentTimeMillis())
                    db.insertOrThrow("screen_sessions", null, values)
                } else {
                    db.update(
                        "screen_sessions",
                        values,
                        "id = ?",
                        arrayOf(existingId.toString())
                    )
                }
                merged++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return merged
    }

    @Synchronized
    fun diagnosticSummary(): DiagnosticSummary {
        readableDatabase.rawQuery(
            """
            SELECT
                COUNT(*),
                SUM(CASE WHEN review_status = 0 AND screen_on_ms IS NOT NULL THEN 1 ELSE 0 END),
                SUM(CASE WHEN review_status = 1 THEN 1 ELSE 0 END),
                SUM(CASE WHEN screen_on_ms IS NULL THEN 1 ELSE 0 END)
            FROM screen_sessions
            """.trimIndent(),
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                return DiagnosticSummary(
                    total = cursor.getInt(0),
                    pending = cursor.getInt(1),
                    rest = cursor.getInt(2),
                    open = cursor.getInt(3)
                )
            }
        }
        return DiagnosticSummary()
    }

    private fun hasSessionStartingAt(db: SQLiteDatabase, timestampMs: Long): Boolean =
        db.rawQuery(
            "SELECT 1 FROM screen_sessions WHERE screen_off_ms = ? LIMIT 1",
            arrayOf(timestampMs.toString())
        ).use { it.moveToFirst() }

    private fun findSessionId(db: SQLiteDatabase, timestampMs: Long): Long? =
        db.rawQuery(
            "SELECT id FROM screen_sessions WHERE screen_off_ms = ? LIMIT 1",
            arrayOf(timestampMs.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }

    private fun findOpenSession(db: SQLiteDatabase): Pair<Long, Long>? =
        db.rawQuery(
            """
            SELECT id, screen_off_ms
            FROM screen_sessions
            WHERE screen_on_ms IS NULL
            ORDER BY screen_off_ms DESC
            LIMIT 1
            """.trimIndent(),
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) to cursor.getLong(1) else null
        }

    companion object {
        private const val DATABASE_NAME = "screen_rest.db"
        private const val DATABASE_VERSION = 1
        private const val MAX_IDS_PER_UPDATE = 900
        private val SESSION_COLUMNS = arrayOf(
            "id",
            "screen_off_ms",
            "screen_on_ms",
            "review_status",
            "source"
        )
    }
}
