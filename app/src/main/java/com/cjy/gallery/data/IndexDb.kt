package com.cjy.gallery.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.security.MessageDigest

/**
 * Lightweight SQLite index cache for fast repeat scans.
 * Keyed by absolute path; stores size/mtime for stat-compare plus
 * lazily computed hashes (SHA-256 for exact dupes, pHash for similar).
 */
class IndexDb(context: Context) : SQLiteOpenHelper(context, "gallery_index.db", null, 4) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE files(
                path TEXT PRIMARY KEY,
                size INTEGER NOT NULL,
                mtime INTEGER NOT NULL,
                is_video INTEGER NOT NULL,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                width INTEGER NOT NULL DEFAULT 0,
                height INTEGER NOT NULL DEFAULT 0,
                sha256 TEXT,
                phash INTEGER,
                vphash TEXT,
                playable INTEGER NOT NULL DEFAULT 1,
                blur REAL,
                ahash TEXT,
                drive_id TEXT,
                drive_md5 TEXT,
                drive_ms INTEGER,
                photos_ms INTEGER
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_files_sha ON files(sha256)")
        db.execSQL("CREATE INDEX idx_files_size ON files(size)")
        db.execSQL("ALTER TABLE files ADD COLUMN ms_id INTEGER")
        db.execSQL("CREATE INDEX idx_files_msid ON files(ms_id)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        if (old < 2) {
            // v2: cached smart-cleanup analysis (blur score, video avg-hash).
            runCatching { db.execSQL("ALTER TABLE files ADD COLUMN blur REAL") }
            runCatching { db.execSQL("ALTER TABLE files ADD COLUMN ahash TEXT") }
        }
        if (old < 3) {
            // v3 (build-40): per-file cloud backup state so incremental
            // backups skip already-backed files without re-hashing.
            runCatching { db.execSQL("ALTER TABLE files ADD COLUMN drive_id TEXT") }
            runCatching { db.execSQL("ALTER TABLE files ADD COLUMN drive_md5 TEXT") }
            runCatching { db.execSQL("ALTER TABLE files ADD COLUMN drive_ms INTEGER") }
            runCatching { db.execSQL("ALTER TABLE files ADD COLUMN photos_ms INTEGER") }
        }
        if (old < 4) {
            // v4: MediaStore id so fingerprints key on id+size+mtime
            // and survive rescans (build-47 precompute fix).
            runCatching { db.execSQL("ALTER TABLE files ADD COLUMN ms_id INTEGER") }
            runCatching { db.execSQL("CREATE INDEX idx_files_msid ON files(ms_id)") }
        }
    }

    data class Entry(
        val path: String,
        val size: Long,
        val mtime: Long,
        val isVideo: Boolean,
        val durationMs: Long,
        val width: Int,
        val height: Int,
        val sha256: String?,
        val phash: Long?,
        val vphash: String?,
        val playable: Boolean,
        /** Cached Laplacian-variance blur score; -1.0 = undecodable. */
        val blur: Double? = null,
        /** Cached video average-hash fingerprint "h1,h2,h3"; "" = failed. */
        val ahash: String? = null,
        /** Drive file id once backed up (build-40 backup state). */
        val driveId: String? = null,
        /** MD5 of the backed-up Drive copy. */
        val driveMd5: String? = null,
        /** When the Drive backup of this file completed (epoch ms). */
        val driveMs: Long? = null,
        /** When the Google Photos backup of this file completed. */
        val photosMs: Long? = null,
        /** MediaStore _ID when known (v4); fingerprint identity anchor. */
        val msId: Long? = null
    ) {
        /** Cached fingerprints are valid only for the same size+mtime. */
        fun freshFor(size: Long, mtime: Long): Boolean =
            this.size == size && (mtime <= 0 || this.mtime == mtime)
    }

    fun get(path: String): Entry? {
        readableDatabase.query(
            "files", null, "path=?", arrayOf(path), null, null, null
        ).use { c ->
            if (!c.moveToFirst()) return null
            return Entry(
                path = c.getString(0),
                size = c.getLong(1),
                mtime = c.getLong(2),
                isVideo = c.getInt(3) == 1,
                durationMs = c.getLong(4),
                width = c.getInt(5),
                height = c.getInt(6),
                sha256 = if (c.isNull(7)) null else c.getString(7),
                phash = if (c.isNull(8)) null else c.getLong(8),
                vphash = if (c.isNull(9)) null else c.getString(9),
                playable = c.getInt(10) == 1,
                blur = if (c.columnCount > 11 && !c.isNull(11)) c.getDouble(11) else null,
                ahash = if (c.columnCount > 12 && !c.isNull(12)) c.getString(12) else null,
                driveId = if (c.columnCount > 13 && !c.isNull(13)) c.getString(13) else null,
                driveMd5 = if (c.columnCount > 14 && !c.isNull(14)) c.getString(14) else null,
                driveMs = if (c.columnCount > 15 && !c.isNull(15)) c.getLong(15) else null,
                photosMs = if (c.columnCount > 16 && !c.isNull(16)) c.getLong(16) else null,
                msId = if (c.columnCount > 17 && !c.isNull(17)) c.getLong(17) else null
            )
        }
    }

    fun put(e: Entry) {
        val cv = ContentValues().apply {
            put("path", e.path)
            put("size", e.size)
            put("mtime", e.mtime)
            put("is_video", if (e.isVideo) 1 else 0)
            put("duration_ms", e.durationMs)
            put("width", e.width)
            put("height", e.height)
            e.sha256?.let { put("sha256", it) }
            e.phash?.let { put("phash", it) }
            e.vphash?.let { put("vphash", it) }
            put("playable", if (e.playable) 1 else 0)
            e.blur?.let { put("blur", it) }
            e.ahash?.let { put("ahash", it) }
            e.driveId?.let { put("drive_id", it) }
            e.driveMd5?.let { put("drive_md5", it) }
            e.driveMs?.let { put("drive_ms", it) }
            e.photosMs?.let { put("photos_ms", it) }
        }
        // Build-40: CONFLICT_REPLACE would wipe backup marks the
        // caller didn't carry (scanner Entries don't know them).
        // Preserve any existing backup columns the new Entry omits.
        if (e.driveId == null && e.driveMs == null && e.photosMs == null) {
            get(e.path)?.let { old ->
                old.driveId?.let { cv.put("drive_id", it) }
                old.driveMd5?.let { cv.put("drive_md5", it) }
                old.driveMs?.let { cv.put("drive_ms", it) }
                old.photosMs?.let { cv.put("photos_ms", it) }
            }
        }
        // Build-47 precompute fix: scanner Entries carry no
        // fingerprints, and CONFLICT_REPLACE used to erase every
        // cached hash on each rescan — analysis then recomputed
        // the whole library on every open and never finished.
        // Preserve fingerprints while size+mtime are unchanged;
        // a changed file drops them (stale) via freshFor checks.
        get(e.path)?.let { old ->
            if (old.freshFor(e.size, e.mtime)) {
                if (e.sha256 == null) old.sha256?.let { cv.put("sha256", it) }
                if (e.phash == null) old.phash?.let { cv.put("phash", it) }
                if (e.vphash == null) old.vphash?.let { cv.put("vphash", it) }
                if (e.blur == null) old.blur?.let { cv.put("blur", it) }
                if (e.ahash == null) old.ahash?.let { cv.put("ahash", it) }
            }
            if (e.msId == null) old.msId?.let { cv.put("ms_id", it) }
        }
        e.msId?.let { cv.put("ms_id", it) }
        writableDatabase.insertWithOnConflict(
            "files", null, cv, SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    /**
     * Records a completed Drive backup for [path] (build-40). Uses
     * UPDATE so scan data is never clobbered; inserts a minimal row
     * when the file was never scanned into the index.
     */
    fun markDriveBacked(path: String, size: Long, driveId: String, md5: String) {
        val cv = ContentValues().apply {
            put("drive_id", driveId)
            put("drive_md5", md5)
            put("drive_ms", System.currentTimeMillis())
        }
        val db = writableDatabase
        if (db.update("files", cv, "path=?", arrayOf(path)) == 0) {
            cv.put("path", path)
            cv.put("size", size)
            cv.put("mtime", 0L)
            cv.put("is_video", 0)
            db.insertWithOnConflict("files", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    /** Records a completed Google Photos backup for [path] (build-40). */
    fun markPhotosBacked(path: String, size: Long) {
        val cv = ContentValues().apply {
            put("photos_ms", System.currentTimeMillis())
        }
        val db = writableDatabase
        if (db.update("files", cv, "path=?", arrayOf(path)) == 0) {
            cv.put("path", path)
            cv.put("size", size)
            cv.put("mtime", 0L)
            cv.put("is_video", 0)
            db.insertWithOnConflict("files", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
        }
    }

    /**
     * Insert a minimal row for [item] when the scanner never put
     * one (MediaStore-only items). Without this, updateHash /
     * updateAnalysis UPDATEs hit zero rows and fingerprints were
     * recomputed on every analysis pass (build-47 fix).
     */
    fun ensureRow(item: MediaItem) {
        val path = item.filePath ?: return
        if (get(path) != null) return
        val f = File(path)
        put(
            Entry(
                path = path,
                size = item.size,
                mtime = if (f.exists()) f.lastModified() else item.dateAddedSec * 1000,
                isVideo = item.isVideo,
                durationMs = item.durationMs,
                width = item.width,
                height = item.height,
                sha256 = null, phash = null, vphash = null,
                playable = item.playable,
                msId = item.id
            )
        )
    }

    /** Current on-disk mtime for [item] (0 when unknown). */
    fun mtimeOf(item: MediaItem): Long {
        val path = item.filePath ?: return 0L
        val f = File(path)
        return if (f.exists()) f.lastModified() else 0L
    }

    fun updateHash(path: String, sha256: String?, phash: Long?, vphash: String?) {
        val cv = ContentValues()
        sha256?.let { cv.put("sha256", it) }
        phash?.let { cv.put("phash", it) }
        vphash?.let { cv.put("vphash", it) }
        if (cv.size() > 0) {
            val db = writableDatabase
            if (db.update("files", cv, "path=?", arrayOf(path)) == 0) {
                cv.put("path", path)
                cv.put("size", File(path).length())
                cv.put("mtime", File(path).lastModified())
                cv.put("is_video", 0)
                db.insertWithOnConflict("files", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
    }

    fun updateAnalysis(path: String, blur: Double?, ahash: String?) {
        val cv = ContentValues()
        blur?.let { cv.put("blur", it) }
        ahash?.let { cv.put("ahash", it) }
        if (cv.size() > 0) {
            val db = writableDatabase
            if (db.update("files", cv, "path=?", arrayOf(path)) == 0) {
                cv.put("path", path)
                cv.put("size", File(path).length())
                cv.put("mtime", File(path).lastModified())
                cv.put("is_video", 0)
                db.insertWithOnConflict("files", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
    }

    /** Force a full re-analysis: drop every cached hash/score. */
    fun clearAnalysis() {
        writableDatabase.execSQL(
            "UPDATE files SET sha256=NULL, phash=NULL, vphash=NULL, blur=NULL, ahash=NULL"
        )
    }

    fun all(): List<Entry> {
        val out = mutableListOf<Entry>()
        readableDatabase.query("files", null, null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Entry(
                        path = c.getString(0),
                        size = c.getLong(1),
                        mtime = c.getLong(2),
                        isVideo = c.getInt(3) == 1,
                        durationMs = c.getLong(4),
                        width = c.getInt(5),
                        height = c.getInt(6),
                        sha256 = if (c.isNull(7)) null else c.getString(7),
                        phash = if (c.isNull(8)) null else c.getLong(8),
                        vphash = if (c.isNull(9)) null else c.getString(9),
                        playable = c.getInt(10) == 1,
                        blur = if (c.columnCount > 11 && !c.isNull(11)) c.getDouble(11) else null,
                        ahash = if (c.columnCount > 12 && !c.isNull(12)) c.getString(12) else null,
                        driveId = if (c.columnCount > 13 && !c.isNull(13)) c.getString(13) else null,
                        driveMd5 = if (c.columnCount > 14 && !c.isNull(14)) c.getString(14) else null,
                        driveMs = if (c.columnCount > 15 && !c.isNull(15)) c.getLong(15) else null,
                        photosMs = if (c.columnCount > 16 && !c.isNull(16)) c.getLong(16) else null,
                        msId = if (c.columnCount > 17 && !c.isNull(17)) c.getLong(17) else null
                    )
                )
            }
        }
        return out
    }

    /**
     * Drop index rows under excluded cache directories
     * (FormatSupport.excludedDirNames). Rows written before the
     * exclusion existed would otherwise keep re-seeding gray
     * cache tiles on every walk. Returns rows deleted.
     */
    fun purgeExcluded(): Int {
        val db = writableDatabase
        val doomed = mutableListOf<String>()
        db.query("files", arrayOf("path"), null, null, null, null, null).use { c ->
            while (c.moveToNext()) {
                val p = c.getString(0)
                if (FormatSupport.isExcludedPath(p)) doomed.add(p)
            }
        }
        if (doomed.isEmpty()) return 0
        db.beginTransaction()
        try {
            doomed.forEach { db.delete("files", "path=?", arrayOf(it)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return doomed.size
    }

    fun deleteMissing(existingPaths: Set<String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val allPaths = mutableListOf<String>()
            db.query("files", arrayOf("path"), null, null, null, null, null).use { c ->
                while (c.moveToNext()) allPaths.add(c.getString(0))
            }
            allPaths.filter { it !in existingPaths }.forEach { p ->
                db.delete("files", "path=?", arrayOf(p))
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}

object Hashing {
    fun sha256(file: File): String? {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().buffered().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val r = input.read(buf)
                    if (r < 0) break
                    md.update(buf, 0, r)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        }
    }

    /** 64-bit perceptual hash (DCT pHash) of a bitmap. */
    fun phash(bitmap: android.graphics.Bitmap): Long {
        val size = 32
        val small = android.graphics.Bitmap.createScaledBitmap(bitmap, size, size, true)
        val gray = Array(size) { DoubleArray(size) }
        for (y in 0 until size) {
            for (x in 0 until size) {
                val p = small.getPixel(x, y)
                gray[y][x] = 0.299 * android.graphics.Color.red(p) +
                    0.587 * android.graphics.Color.green(p) +
                    0.114 * android.graphics.Color.blue(p)
            }
        }
        // DCT
        val dct = Array(size) { DoubleArray(size) }
        for (v in 0 until size) {
            for (u in 0 until size) {
                var sum = 0.0
                for (y in 0 until size) {
                    for (x in 0 until size) {
                        sum += gray[y][x] *
                            kotlin.math.cos((2 * x + 1) * u * Math.PI / (2 * size)) *
                            kotlin.math.cos((2 * y + 1) * v * Math.PI / (2 * size))
                    }
                }
                dct[v][u] = sum
            }
        }
        val low = mutableListOf<Double>()
        for (v in 0 until 8) for (u in 0 until 8) {
            if (v == 0 && u == 0) continue
            low.add(dct[v][u])
        }
        val sorted = low.sorted()
        val median = sorted[sorted.size / 2]
        var hash = 0L
        var bit = 0
        for (v in 0 until 8) for (u in 0 until 8) {
            if (v == 0 && u == 0) continue
            if (dct[v][u] > median) hash = hash or (1L shl bit)
            bit++
        }
        return hash
    }

    fun hamming(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)
}
