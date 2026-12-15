package com.cjy.gallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local smart-search index (on-device only): OCR text + scene labels for
 * photos, subtitle cues (generated + sidecar) for videos, and recent
 * searches. Hidden-album media is excluded unless the user opts in.
 */
class SearchDb(context: Context) :
    SQLiteOpenHelper(context, "gallery_search.db", null, 1) {

    data class DialogueHit(
        val mediaKey: String,
        val startMs: Long,
        val endMs: Long,
        val text: String
    )

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE media_index(
                media_key TEXT PRIMARY KEY,
                name TEXT NOT NULL,
                is_video INTEGER NOT NULL,
                ocr_text TEXT NOT NULL DEFAULT '',
                labels TEXT NOT NULL DEFAULT '',
                source_hash TEXT NOT NULL DEFAULT '',
                indexed_at INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE subtitle_cues(
                media_key TEXT NOT NULL,
                start_ms INTEGER NOT NULL,
                end_ms INTEGER NOT NULL,
                text TEXT NOT NULL,
                translated TEXT NOT NULL DEFAULT '',
                source TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_cues_media ON subtitle_cues(media_key)")
        db.execSQL(
            """
            CREATE TABLE recent_searches(
                query TEXT PRIMARY KEY,
                ts INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

    fun sourceHash(mediaKey: String): String? {
        readableDatabase.query(
            "media_index", arrayOf("source_hash"), "media_key=?",
            arrayOf(mediaKey), null, null, null
        ).use { c -> return if (c.moveToFirst()) c.getString(0) else null }
    }

    fun putMediaIndex(
        mediaKey: String,
        name: String,
        isVideo: Boolean,
        ocrText: String,
        labels: String,
        sourceHash: String
    ) {
        val cv = ContentValues().apply {
            put("media_key", mediaKey)
            put("name", name)
            put("is_video", if (isVideo) 1 else 0)
            put("ocr_text", ocrText)
            put("labels", labels)
            put("source_hash", sourceHash)
            put("indexed_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "media_index", null, cv, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun replaceCues(
        mediaKey: String,
        cues: List<Triple<Long, Long, String>>,
        translated: List<String>,
        source: String
    ) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("subtitle_cues", "media_key=?", arrayOf(mediaKey))
            cues.forEachIndexed { i, (start, end, text) ->
                val cv = ContentValues().apply {
                    put("media_key", mediaKey)
                    put("start_ms", start)
                    put("end_ms", end)
                    put("text", text)
                    put("translated", translated.getOrElse(i) { "" })
                    put("source", source)
                }
                db.insert("subtitle_cues", null, cv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Escapes LIKE wildcards so user input matches literally (Chinese substring search is unaffected). */
    private fun likePattern(query: String): String {
        val escaped = query.trim()
            .replace("\\", "\\\\")
            .replace("%", "\\%")
            .replace("_", "\\_")
        return "%$escaped%"
    }

    /** Media keys whose name, OCR text, or labels match [query]. */
    fun searchMediaKeys(query: String, ocrOnly: Boolean = false): Set<String> {
        if (query.isBlank()) return emptySet()
        val q = likePattern(query)
        val sql = if (ocrOnly) {
            "SELECT media_key FROM media_index WHERE ocr_text LIKE ? ESCAPE '\\'"
        } else {
            "SELECT media_key FROM media_index WHERE name LIKE ? ESCAPE '\\' " +
                "OR ocr_text LIKE ? ESCAPE '\\' OR labels LIKE ? ESCAPE '\\'"
        }
        val args = if (ocrOnly) arrayOf(q) else arrayOf(q, q, q)
        val out = mutableSetOf<String>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(c.getString(0))
        }
        return out
    }

    fun searchDialogue(query: String, limit: Int = 100): List<DialogueHit> {
        if (query.isBlank()) return emptyList()
        val q = likePattern(query)
        val out = mutableListOf<DialogueHit>()
        readableDatabase.rawQuery(
            "SELECT media_key, start_ms, end_ms, text FROM subtitle_cues " +
                "WHERE text LIKE ? ESCAPE '\\' OR translated LIKE ? ESCAPE '\\' " +
                "ORDER BY media_key, start_ms LIMIT ?",
            arrayOf(q, q, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(DialogueHit(c.getString(0), c.getLong(1), c.getLong(2), c.getString(3)))
            }
        }
        return out
    }

    fun indexedCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM media_index", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun pruneMissing(existingKeys: Set<String>) {
        val db = writableDatabase
        val toDelete = mutableListOf<String>()
        db.rawQuery("SELECT media_key FROM media_index", null).use { c ->
            while (c.moveToNext()) {
                val k = c.getString(0)
                if (k !in existingKeys) toDelete.add(k)
            }
        }
        db.beginTransaction()
        try {
            toDelete.forEach { k ->
                db.delete("media_index", "media_key=?", arrayOf(k))
                db.delete("subtitle_cues", "media_key=?", arrayOf(k))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun addRecentSearch(query: String) {
        val q = query.trim()
        if (q.isEmpty()) return
        val cv = ContentValues().apply {
            put("query", q)
            put("ts", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(
            "recent_searches", null, cv, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun recentSearches(limit: Int = 12): List<String> {
        val out = mutableListOf<String>()
        readableDatabase.rawQuery(
            "SELECT query FROM recent_searches ORDER BY ts DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c -> while (c.moveToNext()) out.add(c.getString(0)) }
        return out
    }

    fun clearRecentSearches() {
        writableDatabase.delete("recent_searches", null, null)
    }
}
