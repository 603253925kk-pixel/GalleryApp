package com.cjy.gallery.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class SortMode { DATE_NEW, DATE_OLD, NAME, SIZE }
enum class GroupMode { DAY, MONTH, NONE }
enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class CustomAlbum(val name: String, val relativePath: String)

/** User preferences + custom album registry + hidden-album PIN. */
object GalleryPrefs {
    private fun prefs(context: Context) =
        context.getSharedPreferences("gallery_prefs", Context.MODE_PRIVATE)

    fun gridColumns(context: Context): Int =
        prefs(context).getInt("grid_columns", 3).coerceIn(2, 6)

    fun setGridColumns(context: Context, v: Int) =
        prefs(context).edit().putInt("grid_columns", v.coerceIn(2, 6)).apply()

    fun sortMode(context: Context): SortMode =
        runCatching { SortMode.valueOf(prefs(context).getString("sort", "DATE_NEW")!!) }
            .getOrDefault(SortMode.DATE_NEW)

    fun setSortMode(context: Context, v: SortMode) =
        prefs(context).edit().putString("sort", v.name).apply()

    fun groupMode(context: Context): GroupMode =
        runCatching { GroupMode.valueOf(prefs(context).getString("group", "DAY")!!) }
            .getOrDefault(GroupMode.DAY)

    fun setGroupMode(context: Context, v: GroupMode) =
        prefs(context).edit().putString("group", v.name).apply()

    fun themeMode(context: Context): ThemeMode =
        runCatching { ThemeMode.valueOf(prefs(context).getString("theme", "DARK")!!) }
            .getOrDefault(ThemeMode.DARK)

    fun setThemeMode(context: Context, v: ThemeMode) =
        prefs(context).edit().putString("theme", v.name).apply()

    fun dynamicColor(context: Context): Boolean =
        prefs(context).getBoolean("dynamic_color", true)

    fun setDynamicColor(context: Context, v: Boolean) =
        prefs(context).edit().putBoolean("dynamic_color", v).apply()

    fun trashRetentionDays(context: Context): Int =
        prefs(context).getInt("trash_retention", 30)

    fun setTrashRetentionDays(context: Context, v: Int) =
        prefs(context).edit().putInt("trash_retention", v).apply()

    fun slideshowIntervalSec(context: Context): Int =
        prefs(context).getInt("slideshow_sec", 3).coerceIn(1, 30)

    fun setSlideshowIntervalSec(context: Context, v: Int) =
        prefs(context).edit().putInt("slideshow_sec", v.coerceIn(1, 30)).apply()

    // ---- Custom albums (registry so empty albums exist before any file lands) ----
    fun customAlbums(context: Context): List<CustomAlbum> {
        val raw = prefs(context).getString("custom_albums", "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                CustomAlbum(o.getString("name"), o.getString("path"))
            }
        }.getOrDefault(emptyList())
    }

    private fun saveCustomAlbums(context: Context, albums: List<CustomAlbum>) {
        val arr = JSONArray()
        albums.forEach {
            arr.put(JSONObject().put("name", it.name).put("path", it.relativePath))
        }
        prefs(context).edit().putString("custom_albums", arr.toString()).apply()
    }

    fun addCustomAlbum(context: Context, name: String): CustomAlbum {
        val clean = name.trim().replace(Regex("[/\\\\]"), "_")
        val album = CustomAlbum(clean, "Pictures/$clean/")
        val all = customAlbums(context).filter { it.relativePath != album.relativePath } + album
        saveCustomAlbums(context, all)
        return album
    }

    fun removeCustomAlbum(context: Context, relativePath: String) {
        saveCustomAlbums(context, customAlbums(context).filter { it.relativePath != relativePath })
    }

    // ---- Recent move targets: where the last moves landed ----
    // Slidebox-style quick row in the move picker: albums the user
    // most recently moved items into, newest first, so repeat moves
    // to the same album are one tap instead of a list hunt.
    data class MoveTargetStat(
        val name: String,
        val path: String,
        val count: Int,
        val lastMs: Long
    )

    fun moveTargetStats(context: Context): List<MoveTargetStat> {
        val raw = prefs(context).getString("recent_move_targets", "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                MoveTargetStat(
                    o.getString("name"),
                    o.getString("path"),
                    o.optInt("count", 1),
                    o.optLong("last", 0L)
                )
            }.sortedByDescending { it.lastMs }
        }.getOrDefault(emptyList())
    }

    // Synchronized: moves run on IO threads and this is a
    // read-modify-write of the stored JSON list.
    @Synchronized
    fun recordMoveTarget(context: Context, name: String, path: String) {
        val key = path.trimEnd('/')
        if (key.isEmpty()) return
        val now = System.currentTimeMillis()
        val all = moveTargetStats(context).toMutableList()
        val idx = all.indexOfFirst { it.path.trimEnd('/') == key }
        if (idx >= 0) {
            val old = all.removeAt(idx)
            all.add(0, old.copy(name = name, count = old.count + 1, lastMs = now))
        } else {
            all.add(0, MoveTargetStat(name, path, 1, now))
        }
        val arr = JSONArray()
        all.take(12).forEach {
            arr.put(
                JSONObject().put("name", it.name).put("path", it.path)
                    .put("count", it.count).put("last", it.lastMs)
            )
        }
        prefs(context).edit().putString("recent_move_targets", arr.toString()).apply()
    }

    /** Recent move destinations (name to path), newest first. */
    fun recentMoveTargets(context: Context, limit: Int = 6): List<Pair<String, String>> =
        moveTargetStats(context).take(limit).map { it.name to it.path }

    // ---- Organize progress: items already reviewed in organize mode ----
    // Keyed like thumbnails (id+size+date) so a MediaStore id reuse
    // cannot hide a different photo. Stored in a dedicated prefs
    // file: thousands of keys in the shared gallery_prefs XML would
    // slow every settings write and cold start.
    private fun organizedPrefs(context: Context) =
        context.getSharedPreferences("organized_progress", Context.MODE_PRIVATE)

    fun organizeKey(id: Long, sizeBytes: Long, dateAddedSec: Long): String =
        "${id}_${sizeBytes}_${dateAddedSec}"

    fun organizedKeys(context: Context): Set<String> =
        organizedPrefs(context).getStringSet("organized_keys", emptySet()) ?: emptySet()

    @Synchronized
    fun markOrganized(context: Context, key: String) {
        val cur = organizedKeys(context)
        if (key !in cur) {
            organizedPrefs(context).edit()
                .putStringSet("organized_keys", cur + key).apply()
        }
    }

    @Synchronized
    fun unmarkOrganized(context: Context, key: String) {
        val cur = organizedKeys(context)
        if (key in cur) {
            organizedPrefs(context).edit()
                .putStringSet("organized_keys", cur - key).apply()
        }
    }

    fun clearOrganized(context: Context) {
        organizedPrefs(context).edit().remove("organized_keys").apply()
    }

    // ---- Local favorites for files MediaStore does not index ----
    // Scanned (unindexed) files cannot carry IS_FAVORITE, so their
    // favorite state lives here, keyed by absolute path.
    fun localFavoritePaths(context: Context): Set<String> =
        organizedPrefs(context).getStringSet("local_favorites", emptySet()) ?: emptySet()

    @Synchronized
    fun setLocalFavorite(context: Context, path: String, favorite: Boolean) {
        val cur = localFavoritePaths(context)
        val next = if (favorite) cur + path else cur - path
        if (next != cur) {
            organizedPrefs(context).edit()
                .putStringSet("local_favorites", next).apply()
        }
    }

    fun renameCustomAlbum(context: Context, relativePath: String, newName: String) {
        val clean = newName.trim().replace(Regex("[/\\\\]"), "_")
        saveCustomAlbums(
            context,
            customAlbums(context).map {
                if (it.relativePath == relativePath) it.copy(name = clean) else it
            }
        )
    }

    // ---- Album cover choice: bucketId -> media id ----
    fun albumCoverId(context: Context, bucketId: Long): Long =
        prefs(context).getLong("cover_$bucketId", -1L)

    fun setAlbumCoverId(context: Context, bucketId: Long, mediaId: Long) =
        prefs(context).edit().putLong("cover_$bucketId", mediaId).apply()

    // ---- Hidden album PIN (fallback when biometric unavailable) ----
    fun hiddenPin(context: Context): String? =
        prefs(context).getString("hidden_pin", null)

    fun setHiddenPin(context: Context, pin: String?) {
        val e = prefs(context).edit()
        if (pin.isNullOrEmpty()) e.remove("hidden_pin") else e.putString("hidden_pin", pin)
        e.apply()
    }

    // ---- Playback AI enhancement default mode ----
    fun enhanceMode(context: Context): com.cjy.gallery.player.EnhanceMode =
        runCatching {
            com.cjy.gallery.player.EnhanceMode.valueOf(
                prefs(context).getString("enhance_mode", "OFF") ?: "OFF"
            )
        }.getOrDefault(com.cjy.gallery.player.EnhanceMode.OFF)

    fun setEnhanceMode(context: Context, mode: com.cjy.gallery.player.EnhanceMode) =
        prefs(context).edit().putString("enhance_mode", mode.name).apply()
}
