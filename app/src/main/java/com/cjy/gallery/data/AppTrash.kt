package com.cjy.gallery.data

import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * App-level trash (build-44): files moved into the app trash dir
 * when MediaStore trashing cannot be verified (unindexed scanned
 * files, Files-collection rows the platform refuses to trash).
 * Entries are tracked in a JSON manifest so the trash tab can list,
 * restore and permanently delete them alongside MediaStore trash.
 * Nothing here permanently deletes except [deleteForever], which is
 * only reachable from the trash screen's confirmed delete.
 */
object AppTrash {

    data class Entry(
        val trashFileName: String,
        val originalPath: String,
        val name: String,
        val isVideo: Boolean,
        val durationMs: Long,
        val trashedAtMs: Long
    ) {
        val id: Long get() = stableId(trashFileName)
    }

    fun stableId(key: String): Long {
        var h = -3750763034362895579L
        for (ch in "apptrash/$key") {
            h = h xor ch.code.toLong()
            h *= 1099511628211L
        }
        return if (h == Long.MIN_VALUE) -1L else -kotlin.math.abs(h)
    }

    fun trashDir(context: Context): File =
        File(context.getExternalFilesDir(null), "trash").apply { mkdirs() }

    private fun manifestFile(context: Context): File =
        File(context.filesDir, "app-trash.json")

    @Synchronized
    fun entries(context: Context): List<Entry> {
        val f = manifestFile(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(
                    trashFileName = o.getString("f"),
                    originalPath = o.getString("p"),
                    name = o.getString("n"),
                    isVideo = o.optBoolean("v"),
                    durationMs = o.optLong("d"),
                    trashedAtMs = o.optLong("t")
                )
            }.filter { File(trashDir(context), it.trashFileName).exists() }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun save(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject()
                    .put("f", e.trashFileName)
                    .put("p", e.originalPath)
                    .put("n", e.name)
                    .put("v", e.isVideo)
                    .put("d", e.durationMs)
                    .put("t", e.trashedAtMs)
            )
        }
        manifestFile(context).writeText(arr.toString())
    }

    /**
     * Match by trash-entry id (items loaded from the trash list)
     * OR by original path (the pre-trash item, e.g. organize
     * undo): entry ids derive from the trash file name, so the
     * original item's id never matches and undo-restore used to
     * fall through to MediaStore resolution and fail.
     */
    fun findEntry(context: Context, item: MediaItem): Entry? =
        entries(context).firstOrNull {
            it.id == item.id || it.originalPath == item.filePath
        }

    fun isAppTrashItem(context: Context, item: MediaItem): Boolean =
        findEntry(context, item) != null

    fun loadItems(context: Context): List<MediaItem> =
        entries(context).map { e ->
            val file = File(trashDir(context), e.trashFileName)
            MediaItem(
                id = e.id,
                uri = Uri.fromFile(file),
                name = e.name,
                isVideo = e.isVideo,
                dateTakenMs = e.trashedAtMs,
                dateAddedSec = e.trashedAtMs / 1000,
                bucketId = -1L,
                bucketName = "回收站",
                relativePath = e.originalPath.substringBeforeLast('/', ""),
                durationMs = e.durationMs,
                sizeBytes = file.length(),
                isFavorite = false,
                isTrashed = true,
                filePath = file.absolutePath
            )
        }.sortedByDescending { it.dateTakenMs }

    /**
     * Move [item]'s file into the app trash dir. When [mediaStoreUri]
     * is given, the MediaStore row is removed after the file is safe
     * (the copy in app trash is the recoverable original). Returns
     * false without side effects when the move cannot complete.
     */
    @Synchronized
    fun moveIn(context: Context, item: MediaItem, mediaStoreUri: Uri? = null): Boolean {
        val srcPath = item.filePath ?: return false
        val src = File(srcPath)
        if (!src.exists()) return false
        val dir = trashDir(context)
        val trashName = "${System.currentTimeMillis()}_${src.name}"
        val dst = File(dir, trashName)
        val moved = runCatching {
            if (src.renameTo(dst)) {
                true
            } else {
                src.inputStream().use { input ->
                    dst.outputStream().use { output -> input.copyTo(output) }
                }
                dst.length() == src.length() && src.delete()
            }
        }.getOrDefault(false)
        if (!moved || !dst.exists()) {
            runCatching { dst.delete() }
            return false
        }
        // File is safe in app trash; now drop the MediaStore row so
        // the item leaves the library. Row delete after the file
        // moved only removes the stale row.
        if (mediaStoreUri != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 30) {
                    val args = Bundle().apply {
                        putInt(
                            MediaStore.QUERY_ARG_MATCH_TRASHED,
                            MediaStore.MATCH_INCLUDE
                        )
                    }
                    context.contentResolver.delete(mediaStoreUri, args)
                } else {
                    context.contentResolver.delete(mediaStoreUri, null, null)
                }
            }
        }
        val entry = Entry(
            trashFileName = trashName,
            originalPath = srcPath,
            name = item.name,
            isVideo = item.isVideo,
            durationMs = item.durationMs,
            trashedAtMs = System.currentTimeMillis()
        )
        save(context, entries(context) + entry)
        return true
    }

    @Synchronized
    fun restore(context: Context, item: MediaItem): Boolean {
        val entry = findEntry(context, item) ?: return false
        val src = File(trashDir(context), entry.trashFileName)
        if (!src.exists()) return false
        val dst = File(entry.originalPath)
        dst.parentFile?.mkdirs()
        val target = if (dst.exists()) {
            File(dst.parentFile, "${System.currentTimeMillis()}_${dst.name}")
        } else dst
        val moved = runCatching {
            if (src.renameTo(target)) {
                true
            } else {
                src.inputStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                target.length() == src.length() && src.delete()
            }
        }.getOrDefault(false)
        if (!moved) return false
        save(context, entries(context).filter { it.id != entry.id })
        MediaScannerConnection.scanFile(
            context, arrayOf(target.absolutePath), null, null
        )
        return true
    }

    /** Manifest entries including ones whose file already vanished. */
    @Synchronized
    private fun rawEntries(context: Context): List<Entry> {
        val f = manifestFile(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Entry(
                    trashFileName = o.getString("f"),
                    originalPath = o.getString("p"),
                    name = o.getString("n"),
                    isVideo = o.optBoolean("v"),
                    durationMs = o.optLong("d"),
                    trashedAtMs = o.optLong("t")
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Permanent delete — trash screen only, behind its confirm
     * dialog. Orphan-tolerant (build-45): a missing manifest entry
     * or an already-vanished file counts as deleted and the
     * manifest is cleaned, so a stale entry can never wedge the
     * trash list. Returns false only when the file still exists
     * after the delete attempt.
     */
    @Synchronized
    fun deleteForever(context: Context, item: MediaItem): Boolean {
        val dir = trashDir(context)
        val entry = rawEntries(context).firstOrNull { it.id == item.id }
        val file = entry?.let { File(dir, it.trashFileName) }
            ?: item.filePath?.let { File(it) }
                ?.takeIf { it.parentFile?.absolutePath == dir.absolutePath }
        if (file != null && file.exists()) {
            runCatching { file.delete() }
        }
        val gone = file == null || !file.exists()
        save(
            context,
            rawEntries(context).filter {
                it.id != item.id && File(dir, it.trashFileName).exists()
            }
        )
        return gone
    }

    /**
     * Delete every app-trash entry, skipping-and-cleaning orphans
     * instead of aborting. Returns the number of entries whose
     * file could not be removed.
     */
    @Synchronized
    fun deleteForeverAll(context: Context): Int {
        val dir = trashDir(context)
        val kept = rawEntries(context).filter { e ->
            val f = File(dir, e.trashFileName)
            if (f.exists()) runCatching { f.delete() }
            f.exists()
        }
        save(context, kept)
        return kept.size
    }

    /** Drop manifest entries (and files) older than [retentionMs]. */
    @Synchronized
    fun purgeExpired(context: Context, retentionMs: Long) {
        val now = System.currentTimeMillis()
        val kept = entries(context).filter { e ->
            if (now - e.trashedAtMs > retentionMs) {
                runCatching { File(trashDir(context), e.trashFileName).delete() }
                false
            } else true
        }
        save(context, kept)
    }
}
