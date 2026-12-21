package com.cjy.gallery.data

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Last-known media library persisted to disk so cold start renders
 * the grid immediately (stale-while-revalidate): the snapshot is
 * shown at once, then the real MediaStore reload + background scan
 * refresh it in place. Also stores the walk-gating fingerprint so
 * the full-storage walk only runs when something actually changed.
 */
object LibrarySnapshot {

    private fun file(context: Context): File =
        File(context.filesDir, "library-snapshot.json")

    fun save(context: Context, items: List<MediaItem>) {
        runCatching {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject()
                        .put("id", item.id)
                        .put("uri", item.uri.toString())
                        .put("name", item.name)
                        .put("video", item.isVideo)
                        .put("taken", item.dateTakenMs)
                        .put("added", item.dateAddedSec)
                        .put("bucket", item.bucketId)
                        .put("bucketName", item.bucketName)
                        .put("rel", item.relativePath)
                        .put("dur", item.durationMs)
                        .put("size", item.sizeBytes)
                        .put("fav", item.isFavorite)
                        .put("path", item.filePath ?: JSONObject.NULL)
                        .put("w", item.width)
                        .put("h", item.height)
                        .put("badge", item.badge ?: JSONObject.NULL)
                        .put("playable", item.playable)
                        .put("grd", item.gameResidueDir ?: JSONObject.NULL)
                        .put("grr", item.gameResidueRoot ?: JSONObject.NULL)
                        .put("prot", item.isProtected)
                )
            }
            file(context).writeText(arr.toString())
        }
    }

    fun load(context: Context): List<MediaItem> = runCatching {
        val f = file(context)
        if (!f.exists()) return emptyList()
        val arr = JSONArray(f.readText())
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                // Scanned files deleted outside the app must not
                // resurrect as broken tiles from the snapshot.
                // Only file:// (scanned) entries get the exists()
                // check — stat-ing every MediaStore row would slow
                // the cold start this snapshot exists to speed up,
                // and MediaStore rows are revalidated by reload().
                val path = if (o.isNull("path")) null else o.optString("path")
                if (path != null && o.optString("uri").startsWith("file:") &&
                    !File(path).exists()
                ) continue
                // Purge undecodable image stubs persisted by older
                // builds (width=0 rows from cache-stub files): they
                // render as eternal gray tiles.
                if (o.optString("uri").startsWith("file:") &&
                    !o.optBoolean("video") && o.optInt("w") <= 0 &&
                    FormatSupport.extOf(o.optString("name")) in
                    FormatSupport.bitmapFactoryExts
                ) continue
                // Purge cache-dir rows persisted before the
                // exclusion existed (.thumbnails & friends, from
                // either the walk or MediaStore): upgrading must
                // make them vanish, not linger until the next
                // full reload replaces the snapshot.
                if (FormatSupport.isExcludedPath(path) ||
                    FormatSupport.isExcludedPath(o.optString("rel"))
                ) continue
                add(
                    MediaItem(
                        id = o.optLong("id"),
                        uri = Uri.parse(o.optString("uri")),
                        name = o.optString("name"),
                        isVideo = o.optBoolean("video"),
                        // Future-dated rows persisted by older builds
                        // must not pin to the timeline top.
                        dateTakenMs = minOf(
                            o.optLong("taken"), System.currentTimeMillis()
                        ),
                        dateAddedSec = o.optLong("added"),
                        bucketId = o.optLong("bucket"),
                        bucketName = o.optString("bucketName"),
                        relativePath = o.optString("rel"),
                        durationMs = o.optLong("dur"),
                        sizeBytes = o.optLong("size"),
                        isFavorite = o.optBoolean("fav"),
                        isTrashed = false,
                        filePath = if (o.isNull("path")) null else o.optString("path"),
                        width = o.optInt("w"),
                        height = o.optInt("h"),
                        badge = if (o.isNull("badge")) null else o.optString("badge"),
                        playable = o.optBoolean("playable", true),
                        gameResidueDir = if (o.isNull("grd")) null
                        else o.optString("grd"),
                        gameResidueRoot = if (o.isNull("grr")) null
                        else o.optString("grr"),
                        isProtected = o.optBoolean("prot")
                    )
                )
            }
        }
    }.getOrDefault(emptyList())

    // ---- full-walk gating -------------------------------------------------

    private fun prefs(context: Context) =
        context.getSharedPreferences("scan_state", Context.MODE_PRIVATE)

    /**
     * Fingerprint of the MediaStore library (count + newest
     * dateAdded + total size). The expensive full-storage walk is
     * skipped when it matches the last walked fingerprint and the
     * walk is less than 6h old.
     */
    fun fingerprint(items: List<MediaItem>): String {
        // MediaStore items only: the walk fingerprint is stored with
        // scanned items merged in, but compared at launch against a
        // MediaStore-only list — counting scanned items made the
        // fingerprint mismatch every launch and re-ran the full walk.
        // Identify MediaStore items by content://media uri, NOT by
        // id sign: secondary volumes get negative synthetic ids.
        // Deliberately NOT total size: MediaStore revises SIZE as
        // its own metadata extraction completes, so a size-based
        // fingerprint drifted on its own and re-triggered full
        // walks while the user just sat in the gallery. Count +
        // newest dateAdded changes exactly when files arrive or
        // leave, which is what the walk exists to catch.
        val mediaStore = items.filter {
            it.uri.scheme == "content" && it.uri.authority == "media"
        }
        val maxAdded = mediaStore.maxOfOrNull { it.dateAddedSec } ?: 0L
        val maxId = mediaStore.maxOfOrNull { it.id } ?: 0L
        return "${mediaStore.size}|$maxAdded|$maxId"
    }

    fun shouldWalk(context: Context, items: List<MediaItem>): Boolean {
        val p = prefs(context)
        val lastWalk = p.getLong("last_walk_ms", 0L)
        if (lastWalk == 0L) return true // first launch
        val ageMs = System.currentTimeMillis() - lastWalk
        // Minimum interval: a burst of MediaStore changes (a batch
        // download, MediaStore indexing walked files) must not
        // chain walk after walk.
        if (ageMs < 30 * 60 * 1000L) return false
        if (ageMs > 6 * 60 * 60 * 1000L) return true
        return p.getString("walk_fingerprint", null) != fingerprint(items)
    }

    /**
     * Stamp the walk START. markWalked only ran at walk end, so
     * a walk cancelled midway (fold/unfold recreates the
     * Activity and kills the coroutine) left last_walk_ms at 0
     * and shouldWalk true forever — a full rescan on every
     * entry. Stamping at start bounds rescans to the normal
     * 30-minute minimum interval even when a walk dies young.
     */
    fun markWalkStarted(context: Context) {
        prefs(context).edit()
            .putLong("last_walk_ms", System.currentTimeMillis())
            .apply()
    }

    fun markWalked(context: Context, items: List<MediaItem>) {
        prefs(context).edit()
            .putLong("last_walk_ms", System.currentTimeMillis())
            .putString("walk_fingerprint", fingerprint(items))
            .apply()
    }
}
