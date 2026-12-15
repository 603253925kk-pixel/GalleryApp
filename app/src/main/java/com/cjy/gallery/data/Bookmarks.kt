package com.cjy.gallery.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Video bookmarks (章节标记）: named positions inside a video, stored in
 * the "video_bookmarks" SharedPreferences as one JSONArray per mediaKey.
 * Use [MediaItem.cacheKey] as the mediaKey so bookmarks survive rescans
 * of the same file. All operations are synchronized on this object and
 * return lists sorted by position.
 */
object Bookmarks {

    data class Bookmark(val posMs: Long, val note: String, val ts: Long)

    private const val PREFS_NAME = "video_bookmarks"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** All bookmarks for [mediaKey], sorted by position. */
    fun list(context: Context, mediaKey: String): List<Bookmark> =
        synchronized(this) { read(context, mediaKey) }

    /**
     * Adds a bookmark at [posMs]. If a bookmark already exists at exactly
     * that position it is replaced (note and timestamp updated) instead
     * of duplicated.
     */
    fun add(context: Context, mediaKey: String, posMs: Long, note: String = "") {
        synchronized(this) {
            val pos = posMs.coerceAtLeast(0)
            val items = read(context, mediaKey).toMutableList()
            val bookmark = Bookmark(pos, note, System.currentTimeMillis())
            val idx = items.indexOfFirst { it.posMs == pos }
            if (idx >= 0) items[idx] = bookmark else items.add(bookmark)
            write(context, mediaKey, items)
        }
    }

    /** Removes the bookmark at [posMs]; no-op when there is none. */
    fun remove(context: Context, mediaKey: String, posMs: Long) {
        synchronized(this) {
            write(context, mediaKey, read(context, mediaKey).filter { it.posMs != posMs })
        }
    }

    /** Updates the note of the bookmark at [posMs]; no-op when absent. */
    fun updateNote(context: Context, mediaKey: String, posMs: Long, note: String) {
        synchronized(this) {
            write(
                context, mediaKey,
                read(context, mediaKey).map {
                    if (it.posMs == posMs) it.copy(note = note) else it
                }
            )
        }
    }

    private fun read(context: Context, mediaKey: String): List<Bookmark> {
        val raw = prefs(context).getString(mediaKey, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Bookmark(
                    posMs = o.optLong("pos"),
                    note = o.optString("note"),
                    ts = o.optLong("ts")
                )
            }.sortedBy { it.posMs }
        }.getOrDefault(emptyList())
    }

    private fun write(context: Context, mediaKey: String, items: List<Bookmark>) {
        val arr = JSONArray()
        items.sortedBy { it.posMs }.forEach { b ->
            arr.put(
                JSONObject()
                    .put("pos", b.posMs)
                    .put("note", b.note)
                    .put("ts", b.ts)
            )
        }
        prefs(context).edit().putString(mediaKey, arr.toString()).apply()
    }
}
