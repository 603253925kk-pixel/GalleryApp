package com.cjy.gallery.data

import android.content.Context
import android.os.Environment

/**
 * Collection protection （合集保护， 2026-12-21): folders the user
 * marks as protected collections. Their media never enters the
 * organize queue — organize moves are real file moves, and one
 * tap on an album chip once emptied the user's 屁眼类合集 into
 * Movies/黄片. Protected files still show in the grid (with a
 * lock badge); moving or deleting one from the grid asks for
 * confirmation first.
 *
 * Single judgement entry point: [isProtected] by path prefix.
 * Tagging happens once at library load ([applyTo]); the organize
 * queue filter and the move/delete guards read the tag (with an
 * [isProtected] fallback for stale snapshots).
 */
object ProtectedFolders {

    private const val KEY = "protected_folders"
    private const val KEY_INIT = "protected_folders_init"

    private fun prefs(context: Context) =
        context.getSharedPreferences("gallery_prefs", Context.MODE_PRIVATE)

    /** The preset protected folder (user can remove it). */
    fun defaultPath(): String =
        Environment.getExternalStorageDirectory().absolutePath +
            "/Download/屁眼类合集"

    /** Normalize /sdcard ↔ external-storage-root and trailing '/'. */
    fun normalize(path: String): String {
        var p = path.trim().trimEnd('/')
        val root = Environment.getExternalStorageDirectory().absolutePath
        if (p == "/sdcard") p = root
        else if (p.startsWith("/sdcard/")) p = root + p.removePrefix("/sdcard")
        return p
    }

    /**
     * Protected folder paths (absolute, normalized). First read
     * seeds the preset （屁眼类合集）; after that the stored set is
     * authoritative, including an explicitly emptied one.
     */
    fun paths(context: Context): List<String> {
        val p = prefs(context)
        if (!p.getBoolean(KEY_INIT, false)) {
            val preset = listOf(defaultPath())
            p.edit()
                .putBoolean(KEY_INIT, true)
                .putStringSet(KEY, preset.toSet())
                .apply()
            return preset
        }
        return (p.getStringSet(KEY, emptySet()) ?: emptySet())
            .map { normalize(it) }.sorted()
    }

    fun add(context: Context, path: String) {
        val next = (paths(context) + normalize(path)).distinct()
        prefs(context).edit().putStringSet(KEY, next.toSet()).apply()
    }

    fun remove(context: Context, path: String) {
        val next = paths(context) - normalize(path)
        prefs(context).edit().putStringSet(KEY, next.toSet()).apply()
    }

    /** True when [path] lives inside a protected folder. */
    fun isProtected(context: Context, path: String?): Boolean =
        folderOf(context, path) != null

    /** Which protected folder [path] belongs to, if any. */
    fun folderOf(context: Context, path: String?): String? =
        folderOfIn(paths(context), path)

    /** [folderOf] against a pre-fetched folder list (hot paths). */
    fun folderOfIn(dirs: List<String>, path: String?): String? {
        if (path.isNullOrEmpty() || dirs.isEmpty()) return null
        val p = normalize(path)
        return dirs.firstOrNull { dir -> p == dir || p.startsWith("$dir/") }
    }

    /**
     * Tag protected items and refresh the scan-report protection
     * line （跳过 N 个文件 · M 个文件夹）. Returns the tagged list
     * (same order, nothing removed — protection only excludes
     * items from the organize queue, never from the library).
     */
    fun applyTo(context: Context, items: List<MediaItem>): List<MediaItem> {
        val dirs = paths(context)
        if (dirs.isEmpty()) {
            ScanReport.updateProtectionStats(context, 0, 0)
            return items.map {
                if (it.isProtected) it.copy(isProtected = false) else it
            }
        }
        var skipped = 0
        val matchedDirs = HashSet<String>()
        val out = items.map { item ->
            val folder = folderOfIn(dirs, item.filePath)
            if (folder != null) {
                skipped++
                matchedDirs += folder
                if (item.isProtected) item else item.copy(isProtected = true)
            } else {
                if (item.isProtected) item.copy(isProtected = false) else item
            }
        }
        ScanReport.updateProtectionStats(context, skipped, matchedDirs.size)
        return out
    }
}
