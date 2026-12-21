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
        val trashedAtMs: Long,
        /** Whole-folder entry (orphan game residue trashed as one). */
        val isFolder: Boolean = false,
        val fileCount: Int = 0,
        val totalBytes: Long = 0L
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
        File(context.getExternalFilesDir(null), "trash").apply {
            mkdirs()
            // Keep MediaStore out of the trash dir: trashed media
            // must never be re-indexed back into the library.
            runCatching {
                val nomedia = File(this, ".nomedia")
                if (!nomedia.exists()) nomedia.createNewFile()
            }
        }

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
                    trashedAtMs = o.optLong("t"),
                    isFolder = o.optBoolean("fd"),
                    fileCount = o.optInt("fc"),
                    totalBytes = o.optLong("tb")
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
                    .put("fd", e.isFolder)
                    .put("fc", e.fileCount)
                    .put("tb", e.totalBytes)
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
                sizeBytes = if (e.isFolder) e.totalBytes else file.length(),
                isFavorite = false,
                isTrashed = true,
                filePath = file.absolutePath,
                badge = if (e.isFolder) "文件夹" else null
            )
        }.sortedByDescending { it.dateTakenMs }

    /** The folder entry behind [item], when it is a folder trash item. */
    fun folderEntry(context: Context, item: MediaItem): Entry? =
        entries(context).firstOrNull { it.id == item.id && it.isFolder }

    fun isFolderItem(context: Context, item: MediaItem): Boolean =
        folderEntry(context, item) != null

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

    private fun dirStats(dir: File): Pair<Int, Long> {
        var count = 0
        var bytes = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile) {
                count++
                bytes += runCatching { f.length() }.getOrDefault(0L)
            }
        }
        return count to bytes
    }

    /** Move a file or directory tree; copy+verify fallback. */
    private fun moveTree(src: File, dst: File): Boolean {
        if (runCatching { src.renameTo(dst) }.getOrDefault(false)) return true
        // Cross-volume or rename refused: copy, verify, delete.
        val copied = runCatching {
            if (src.isDirectory) {
                src.copyRecursively(dst, overwrite = false)
            } else {
                src.inputStream().use { input ->
                    dst.outputStream().use { output -> input.copyTo(output) }
                }
            }
            val (srcCount, srcBytes) = if (src.isDirectory) {
                dirStats(src)
            } else 1 to src.length()
            val (dstCount, dstBytes) = if (dst.isDirectory) {
                dirStats(dst)
            } else 1 to dst.length()
            srcCount == dstCount && srcBytes == dstBytes
        }.getOrDefault(false)
        if (!copied) {
            runCatching { dst.deleteRecursively() }
            return false
        }
        val deleted = runCatching {
            if (src.isDirectory) src.deleteRecursively() else src.delete()
        }.getOrDefault(false)
        if (!deleted) {
            // Copy is safe in trash; a stubborn source tree would
            // duplicate content, so roll the copy back instead.
            runCatching { dst.deleteRecursively() }
            return false
        }
        return true
    }

    /** Drop MediaStore rows whose DATA lives under [dirPath]. */
    private fun deleteRowsUnder(context: Context, dirPath: String) {
        runCatching {
            val prefix = dirPath.trimEnd('/') + "/"
            val escaped = prefix
                .replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
            val collection = if (Build.VERSION.SDK_INT >= 29) {
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Files.getContentUri("external")
            }
            val uris = mutableListOf<Uri>()
            val args = if (Build.VERSION.SDK_INT >= 30) {
                Bundle().apply {
                    putInt(
                        MediaStore.QUERY_ARG_MATCH_TRASHED,
                        MediaStore.MATCH_INCLUDE
                    )
                    putString(
                        android.content.ContentResolver.QUERY_ARG_SQL_SELECTION,
                        "${MediaStore.Files.FileColumns.DATA} LIKE ? ESCAPE '\\'"
                    )
                    putStringArray(
                        android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                        arrayOf("$escaped%")
                    )
                }
            } else null
            val cursor = if (args != null) {
                context.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.Files.FileColumns._ID), args, null
                )
            } else {
                context.contentResolver.query(
                    collection,
                    arrayOf(MediaStore.Files.FileColumns._ID),
                    "${MediaStore.Files.FileColumns.DATA} LIKE ? ESCAPE '\\'",
                    arrayOf("$escaped%"), null
                )
            }
            cursor?.use { c ->
                while (c.moveToNext()) {
                    uris += android.content.ContentUris.withAppendedId(
                        collection, c.getLong(0)
                    )
                }
            }
            for (uri in uris) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= 30) {
                        val delArgs = Bundle().apply {
                            putInt(
                                MediaStore.QUERY_ARG_MATCH_TRASHED,
                                MediaStore.MATCH_INCLUDE
                            )
                        }
                        context.contentResolver.delete(uri, delArgs)
                    } else {
                        context.contentResolver.delete(uri, null, null)
                    }
                }
            }
        }
    }

    /**
     * Trash a whole folder (orphan game residue) as one trash
     * entry: the tree moves into the app trash dir intact —
     * media and engine files alike — so restore brings back
     * exactly what was there. MediaStore rows under the folder
     * are dropped after the move. Returns false without side
     * effects when the move cannot complete.
     */
    @Synchronized
    fun trashFolder(context: Context, dirPath: String): Boolean {
        val src = File(dirPath)
        if (!src.isDirectory) return false
        val (count, bytes) = dirStats(src)
        val trashName = "${System.currentTimeMillis()}_${src.name}"
        val dst = File(trashDir(context), trashName)
        if (!moveTree(src, dst)) return false
        deleteRowsUnder(context, dirPath)
        val entry = Entry(
            trashFileName = trashName,
            originalPath = dirPath,
            name = src.name,
            isVideo = false,
            durationMs = 0L,
            trashedAtMs = System.currentTimeMillis(),
            isFolder = true,
            fileCount = count,
            totalBytes = bytes
        )
        save(context, entries(context) + entry)
        return true
    }

    @Synchronized
    fun restore(context: Context, item: MediaItem): Boolean {
        val entry = findEntry(context, item) ?: return false
        val src = File(trashDir(context), entry.trashFileName)
        if (!src.exists()) return false
        if (entry.isFolder) return restoreFolder(context, entry, src)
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

    /**
     * Restore a trashed folder to its original path. When the
     * path exists again (the game was reinstalled/re-extracted),
     * contents merge in and name conflicts get a timestamp
     * suffix — nothing already there is overwritten.
     */
    private fun restoreFolder(context: Context, entry: Entry, src: File): Boolean {
        val dst = File(entry.originalPath)
        dst.parentFile?.mkdirs()
        val moved = if (!dst.exists()) {
            moveTree(src, dst)
        } else {
            // Merge: move each top-level child in.
            var ok = true
            val children = runCatching { src.listFiles() }.getOrNull()
                ?: return false
            for (child in children) {
                var target = File(dst, child.name)
                if (target.exists()) {
                    target = File(
                        dst, "${System.currentTimeMillis()}_${child.name}"
                    )
                }
                if (!moveTree(child, target)) {
                    ok = false
                    break
                }
            }
            if (ok) runCatching { src.deleteRecursively() }
            ok
        }
        if (!moved) return false
        save(context, entries(context).filter { it.id != entry.id })
        // Re-index restored media so the library picks it up.
        val mediaPaths = mutableListOf<String>()
        runCatching {
            dst.walkTopDown().forEach { f ->
                if (f.isFile && mediaPaths.size < 2000) {
                    val ext = FormatSupport.extOf(f.name)
                    if (ext in FormatSupport.imageExts ||
                        ext in FormatSupport.videoExts
                    ) {
                        mediaPaths += f.absolutePath
                    }
                }
            }
        }
        if (mediaPaths.isNotEmpty()) {
            MediaScannerConnection.scanFile(
                context, mediaPaths.toTypedArray(), null, null
            )
        }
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
                    trashedAtMs = o.optLong("t"),
                    isFolder = o.optBoolean("fd"),
                    fileCount = o.optInt("fc"),
                    totalBytes = o.optLong("tb")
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
            runCatching {
                if (file.isDirectory) file.deleteRecursively()
                else file.delete()
            }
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
            if (f.exists()) runCatching {
                if (f.isDirectory) f.deleteRecursively() else f.delete()
            }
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
                runCatching {
                    val f = File(trashDir(context), e.trashFileName)
                    if (f.isDirectory) f.deleteRecursively() else f.delete()
                }
                false
            } else true
        }
        save(context, kept)
    }
}
