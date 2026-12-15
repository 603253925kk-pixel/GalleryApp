package com.cjy.gallery.data

import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class MediaItem(
    val id: Long,
    val uri: Uri,
    val name: String,
    val isVideo: Boolean,
    val dateTakenMs: Long,
    val dateAddedSec: Long,
    val bucketId: Long,
    val bucketName: String,
    val relativePath: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val isFavorite: Boolean,
    val isTrashed: Boolean,
    val filePath: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val badge: String? = null,
    val playable: Boolean = true
) {
    val displayDateMs: Long get() = if (dateTakenMs > 0) dateTakenMs else dateAddedSec * 1000
    val size: Long get() = sizeBytes
    val dateAdded: Long get() = dateAddedSec
    /** Stable key for subtitle cache: id + size + date. */
    val cacheKey: String get() = "$id-$sizeBytes-$dateAddedSec-${filePath ?: uri}"
}

data class Album(
    val bucketId: Long,
    val name: String,
    val count: Int,
    val coverUri: Uri?,
    val relativePath: String
)

object MediaRepository {

    private val PROJECTION = arrayOf(
        MediaStore.Files.FileColumns._ID,
        MediaStore.Files.FileColumns.DISPLAY_NAME,
        MediaStore.Files.FileColumns.MEDIA_TYPE,
        MediaStore.Files.FileColumns.DATE_TAKEN,
        MediaStore.Files.FileColumns.DATE_ADDED,
        MediaStore.Files.FileColumns.BUCKET_ID,
        MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME,
        MediaStore.Files.FileColumns.RELATIVE_PATH,
        MediaStore.Files.FileColumns.DURATION,
        MediaStore.Files.FileColumns.SIZE,
        MediaStore.Files.FileColumns.IS_FAVORITE,
        MediaStore.Files.FileColumns.IS_TRASHED,
        MediaStore.Files.FileColumns.DATA,
        MediaStore.MediaColumns.WIDTH,
        MediaStore.MediaColumns.HEIGHT
    )

    private fun collectionUri(): Uri =
        if (Build.VERSION.SDK_INT >= 29) {
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Files.getContentUri("external")
        }

    /**
     * All external volumes (primary + SD/USB). Querying each named
     * volume covers secondary storage that VOLUME_EXTERNAL misses.
     */
    private fun volumeUris(context: Context): List<Uri> {
        if (Build.VERSION.SDK_INT < 29) return listOf(collectionUri())
        val names = runCatching {
            MediaStore.getExternalVolumeNames(context)
        }.getOrDefault(emptySet())
        if (names.isEmpty()) return listOf(collectionUri())
        return names.map { MediaStore.Files.getContentUri(it) }
    }

    /** Counters from the most recent MediaStore load (scan report). */
    @Volatile
    var lastMediaStoreCount: Int = 0
        private set

    @Volatile
    var lastNoneRecovered: Int = 0
        private set

    suspend fun loadMedia(context: Context, trashedOnly: Boolean = false): List<MediaItem> =
        loadMediaResult(context, trashedOnly).getOrDefault(emptyList())

    /** M15: Result variant so the UI can show an error/retry state. */
    suspend fun loadMediaResult(
        context: Context,
        trashedOnly: Boolean = false
    ): Result<List<MediaItem>> = withContext(Dispatchers.IO) {
        runCatching { loadMediaInternal(context, trashedOnly) }
    }

    private fun loadMediaInternal(context: Context, trashedOnly: Boolean): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        val seenPaths = HashSet<String>()
        var noneRecovered = 0
        // Index cache for mpv-format duration backfill (best-effort).
        val indexCache = runCatching { IndexDb(context) }.getOrNull()
        // No MEDIA_TYPE filter: MediaStore types exotic containers
        // (rmvb/vob/flv/m3u8/...) as NONE, which the old filter hid.
        // Classification happens in code by extension + header sniff.
        val args = Bundle().apply {
            putStringArray(
                ContentResolverQueryArgs.QUERY_ARG_SORT_COLUMNS,
                arrayOf(MediaStore.Files.FileColumns.DATE_TAKEN, MediaStore.Files.FileColumns.DATE_ADDED)
            )
            putInt(
                ContentResolverQueryArgs.QUERY_ARG_SORT_DIRECTION,
                ContentResolverQueryArgs.QUERY_SORT_DIRECTION_DESCENDING
            )
            if (Build.VERSION.SDK_INT >= 30) {
                putInt(
                    MediaStore.QUERY_ARG_MATCH_TRASHED,
                    if (trashedOnly) MediaStore.MATCH_ONLY else MediaStore.MATCH_EXCLUDE
                )
            }
        }
        for ((volumeIndex, volumeUri) in volumeUris(context).withIndex()) {
            context.contentResolver.query(volumeUri, PROJECTION, args, null)?.use { c ->
                val idIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns._ID)
                val nameIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DISPLAY_NAME)
                val typeIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.MEDIA_TYPE)
                val takenIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_TAKEN)
                val addedIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DATE_ADDED)
                val bucketIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_ID)
                val bucketNameIdx =
                    c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
                val relIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.RELATIVE_PATH)
                val durIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.DURATION)
                val sizeIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.SIZE)
                val favIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.IS_FAVORITE)
                val trashIdx = c.getColumnIndexOrThrow(MediaStore.Files.FileColumns.IS_TRASHED)
                val dataIdx = c.getColumnIndex(MediaStore.Files.FileColumns.DATA)
                val wIdx = c.getColumnIndex(MediaStore.MediaColumns.WIDTH)
                val hIdx = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT)
                while (c.moveToNext()) {
                    val name = c.getString(nameIdx) ?: continue
                    val dataPath = if (dataIdx >= 0 && !c.isNull(dataIdx)) {
                        c.getString(dataIdx)
                    } else null
                    if (dataPath != null && !seenPaths.add(dataPath)) continue
                    val mediaType = c.getInt(typeIdx)
                    var isVideo: Boolean
                    var recovered = false
                    when (mediaType) {
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> isVideo = true
                        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> isVideo = false
                        else -> {
                            // MEDIA_TYPE_NONE etc.: classify by extension,
                            // then by header sniff when a path is readable.
                            var ext = FormatSupport.extOf(name)
                            isVideo = ext in FormatSupport.videoExts
                            var isImage = ext in FormatSupport.imageExts
                            if (!isVideo && !isImage) {
                                if (ext in FormatSupport.knownNonMediaExts) continue
                                val sniffed = dataPath?.let {
                                    FormatSupport.sniffExt(java.io.File(it))
                                } ?: continue
                                ext = sniffed
                                isVideo = ext in FormatSupport.videoExts
                                isImage = ext in FormatSupport.imageExts
                                if (!isVideo && !isImage) continue
                            }
                            recovered = true
                        }
                    }
                    if (recovered) noneRecovered++
                    val rawId = c.getLong(idIdx)
                    // _IDs are only unique within one volume; secondary
                    // volumes get stable negative ids so grid keys and
                    // selection sets can never collide with the primary.
                    val id = if (volumeIndex == 0) rawId
                    else stableNegativeId("$volumeUri/$rawId")
                    val base = when {
                        recovered -> volumeUri
                        isVideo -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        else -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    }
                    val ext = FormatSupport.extOf(name)
                    val playable = if (isVideo) FormatSupport.isPlayableVideo(name) else true
                    val relPath = c.getString(relIdx) ?: ""
                    val bucketName = c.getString(bucketNameIdx)
                        ?: relPath.trim('/').substringAfterLast('/').ifEmpty { null }
                        ?: dataPath?.substringBeforeLast('/')?.substringAfterLast('/')
                        ?: "未知相册"
                    // MediaStore reports duration 0 for containers it
                    // cannot decode （兼容引擎 formats); backfill from
                    // the libmpv-probed index cache when available.
                    var durationMs = if (c.isNull(durIdx)) 0 else c.getLong(durIdx)
                    var itemW = if (wIdx >= 0 && !c.isNull(wIdx)) c.getInt(wIdx) else 0
                    var itemH = if (hIdx >= 0 && !c.isNull(hIdx)) c.getInt(hIdx) else 0
                    if (isVideo && durationMs == 0L && dataPath != null &&
                        ext in FormatSupport.mpvVideoExts
                    ) {
                        indexCache?.get(dataPath)?.let { e ->
                            if (e.durationMs > 0) durationMs = e.durationMs
                            if (itemW == 0) itemW = e.width
                            if (itemH == 0) itemH = e.height
                        }
                    }
                    items.add(
                        MediaItem(
                            id = id,
                            uri = ContentUris.withAppendedId(base, rawId),
                            name = name,
                            isVideo = isVideo,
                            dateTakenMs = if (c.isNull(takenIdx)) 0 else c.getLong(takenIdx),
                            dateAddedSec = c.getLong(addedIdx),
                            bucketId = c.getLong(bucketIdx),
                            bucketName = bucketName,
                            relativePath = relPath,
                            durationMs = durationMs,
                            sizeBytes = c.getLong(sizeIdx),
                            isFavorite = c.getInt(favIdx) == 1,
                            isTrashed = c.getInt(trashIdx) == 1,
                            filePath = dataPath,
                            width = itemW,
                            height = itemH,
                            badge = when {
                                ext in FormatSupport.mpvVideoExts -> "兼容引擎"
                                isVideo && !playable -> "可能无法播放"
                                else -> null
                            },
                            playable = playable
                        )
                    )
                }
            }
        }
        if (!trashedOnly) {
            lastMediaStoreCount = items.size
            lastNoneRecovered = noneRecovered
        }
        runCatching { indexCache?.close() }
        return items.sortedByDescending { it.displayDateMs }
    }

    fun albumsOf(items: List<MediaItem>): List<Album> =
        items.groupBy { it.bucketId }.map { (bucketId, list) ->
            Album(
                bucketId = bucketId,
                name = list.first().bucketName,
                count = list.size,
                coverUri = list.first().uri,
                relativePath = list.first().relativePath
            )
        }.sortedByDescending { it.count }

    // -----------------------------------------------------------------
    // MediaStore consent requests, hardened (build-39 regression fix).
    //
    // Crash 2026-12-15 (build-38): createDeleteRequest threw
    // IllegalArgumentException "Invalid Uri:
    // content://media/external/images/media/220653" from the trash
    // screen's permanent-delete tap. Two root causes:
    //  1. MediaStore's request validation rejects URIs whose rows it
    //     cannot see with default query args — already-trashed items
    //     are invisible to that validation, so permanently deleting
    //     from the trash always threw.
    //  2. Any stale/scanned URI (file://, vanished rows, Files-
    //     collection URIs for typed media) poisons the whole batch.
    // Every create*Request below therefore: (a) re-derives canonical
    // URIs from live rows (trashed rows included), dropping URIs that
    // no longer resolve; (b) is wrapped so it can never throw into the
    // UI; (c) falls back to direct resolver ops, surfacing a
    // RecoverableSecurityException's consent PendingIntent when the
    // platform demands user approval.
    // -----------------------------------------------------------------

    private data class ResolvedRow(val uri: Uri, val isTrashed: Boolean)

    /** Resolves [uri] to a canonical MediaStore item URI, or null. */
    private fun resolveRow(context: Context, uri: Uri): ResolvedRow? {
        val resolver = context.contentResolver
        val candidate: Uri = when {
            uri.scheme == "content" && uri.authority == "media" -> uri
            uri.scheme == "file" -> {
                val path = uri.path ?: return null
                lookupUriByPath(context, path) ?: return null
            }
            else -> return null
        }
        val projection = arrayOf(
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns.IS_TRASHED,
            MediaStore.MediaColumns.VOLUME_NAME
        )
        val row = runCatching {
            val cursor = if (Build.VERSION.SDK_INT >= 30) {
                val args = Bundle().apply {
                    putInt(
                        MediaStore.QUERY_ARG_MATCH_TRASHED,
                        MediaStore.MATCH_INCLUDE
                    )
                }
                resolver.query(candidate, projection, args, null)
            } else {
                resolver.query(candidate, projection, null, null, null)
            }
            cursor?.use { c ->
                if (!c.moveToFirst()) return@use null
                val id = c.getLong(0)
                val type = c.getInt(1)
                val trashed = c.getInt(2) == 1
                val volume = if (Build.VERSION.SDK_INT >= 29) {
                    c.getString(3)?.takeIf { it.isNotEmpty() }
                        ?: MediaStore.VOLUME_EXTERNAL
                } else "external"
                val base = when (type) {
                    MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ->
                        MediaStore.Images.Media.getContentUri(volume)
                    MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ->
                        MediaStore.Video.Media.getContentUri(volume)
                    else -> MediaStore.Files.getContentUri(volume)
                }
                ResolvedRow(ContentUris.withAppendedId(base, id), trashed)
            }
        }.getOrNull()
        return row
    }

    private fun lookupUriByPath(context: Context, path: String): Uri? =
        runCatching {
            val uri = if (Build.VERSION.SDK_INT >= 29) {
                MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
            } else {
                MediaStore.Files.getContentUri("external")
            }
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Files.FileColumns._ID),
                "${MediaStore.Files.FileColumns.DATA} = ?",
                arrayOf(path),
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    ContentUris.withAppendedId(uri, c.getLong(0))
                } else null
            }
        }.getOrNull()

    /** Canonical, live-row URIs only; unresolvable ones are dropped. */
    private fun sanitizeRequestUris(context: Context, uris: List<Uri>): List<ResolvedRow> =
        uris.mapNotNull { resolveRow(context, it) }
            .distinctBy { it.uri }

    private fun recoverableIntent(e: Exception): PendingIntent? =
        (e as? android.app.RecoverableSecurityException)?.userAction?.actionIntent

    /** Returns a PendingIntent the caller must launch, or null if done directly. */
    fun trashRequest(context: Context, uris: List<Uri>, trash: Boolean): PendingIntent? {
        val rows = sanitizeRequestUris(context, uris)
        if (rows.isEmpty()) return null
        val canonical = rows.map { it.uri }
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                return MediaStore.createTrashRequest(context.contentResolver, canonical, trash)
            }.onFailure {
                android.util.Log.w("MediaRepository", "createTrashRequest failed", it)
            }
            // Fallback: direct IS_TRASHED update (app-owned / manage-media),
            // or the recoverable-consent intent when approval is required.
            val values = ContentValues().apply {
                put(MediaStore.Files.FileColumns.IS_TRASHED, if (trash) 1 else 0)
            }
            var consent: PendingIntent? = null
            canonical.forEach { uri ->
                try {
                    context.contentResolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    if (consent == null) consent = recoverableIntent(e)
                }
            }
            return consent
        }
        // API 29 fallback: direct delete only when un-trashing is impossible; delete outright
        if (trash) {
            canonical.forEach { runCatching { context.contentResolver.delete(it, null, null) } }
        }
        return null
    }

    fun favoriteRequest(context: Context, uris: List<Uri>, favorite: Boolean): PendingIntent? {
        val rows = sanitizeRequestUris(context, uris)
        if (rows.isEmpty()) return null
        val canonical = rows.map { it.uri }
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                return MediaStore.createFavoriteRequest(
                    context.contentResolver, canonical, favorite
                )
            }.onFailure {
                android.util.Log.w("MediaRepository", "createFavoriteRequest failed", it)
            }
        }
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.IS_FAVORITE, if (favorite) 1 else 0)
        }
        var consent: PendingIntent? = null
        canonical.forEach { uri ->
            try {
                context.contentResolver.update(uri, values, null, null)
            } catch (e: Exception) {
                if (consent == null) consent = recoverableIntent(e)
            }
        }
        return consent
    }

    fun deleteRequest(context: Context, uris: List<Uri>): PendingIntent? {
        val rows = sanitizeRequestUris(context, uris)
        if (rows.isEmpty()) return null
        if (Build.VERSION.SDK_INT < 30) {
            rows.forEach {
                runCatching { context.contentResolver.delete(it.uri, null, null) }
            }
            return null
        }
        // Trashed rows are invisible to createDeleteRequest's internal
        // validation ("Invalid Uri" crash), so delete those directly
        // with MATCH_INCLUDE; consent comes back as a
        // RecoverableSecurityException intent when approval is needed.
        var consent: PendingIntent? = null
        val live = rows.filter { !it.isTrashed }.map { it.uri }
        rows.filter { it.isTrashed }.forEach { row ->
            val intent = directDelete(context, row.uri)
            if (consent == null) consent = intent
        }
        if (live.isNotEmpty()) {
            runCatching {
                return MediaStore.createDeleteRequest(context.contentResolver, live)
            }.onFailure {
                android.util.Log.w("MediaRepository", "createDeleteRequest failed", it)
            }
            live.forEach { uri ->
                val intent = directDelete(context, uri)
                if (consent == null) consent = intent
            }
        }
        return consent
    }

    /** Direct delete that can see trashed rows; returns consent intent if required. */
    private fun directDelete(context: Context, uri: Uri): PendingIntent? {
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                val args = Bundle().apply {
                    putInt(
                        MediaStore.QUERY_ARG_MATCH_TRASHED,
                        MediaStore.MATCH_INCLUDE
                    )
                }
                context.contentResolver.delete(uri, args)
            } else {
                context.contentResolver.delete(uri, null, null)
            }
            null
        } catch (e: Exception) {
            android.util.Log.w("MediaRepository", "direct delete failed for $uri", e)
            recoverableIntent(e)
        }
    }

    /**
     * Move items to a relative path (album). Tries direct update first;
     * if the platform requires consent, returns a write-request PendingIntent
     * after staging the update in [pendingMove] so the caller can retry.
     *
     * L8: runs on IO; the staged move is tagged with a request id so only
     * the consent result for *this* request can trigger the retry, and a
     * cancelled consent clears it instead of firing on the next grant.
     */
    data class PendingMove(val requestId: Long, val uris: List<Uri>, val path: String)

    @Volatile
    var pendingMove: PendingMove? = null
        private set

    private val moveSeq = java.util.concurrent.atomic.AtomicLong(0)

    suspend fun moveToAlbum(
        context: Context,
        uris: List<Uri>,
        relativePath: String
    ): PendingIntent? = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, relativePath)
        }
        var needsConsent = false
        uris.forEach { uri ->
            try {
                val rows = context.contentResolver.update(uri, values, null, null)
                if (rows == 0) needsConsent = true
            } catch (e: SecurityException) {
                needsConsent = true
            }
        }
        if (!needsConsent) return@withContext null
        if (Build.VERSION.SDK_INT >= 30) {
            // Same hardening as the other requests: canonical URIs only,
            // and a failed request degrades to "no consent" instead of
            // crashing the caller (build-39).
            val canonical = sanitizeRequestUris(context, uris).map { it.uri }
            if (canonical.isEmpty()) return@withContext null
            pendingMove = PendingMove(moveSeq.incrementAndGet(), canonical, relativePath)
            runCatching {
                MediaStore.createWriteRequest(context.contentResolver, canonical)
            }.onFailure {
                android.util.Log.w("MediaRepository", "createWriteRequest failed", it)
                pendingMove = null
            }.getOrNull()
        } else null
    }

    /** Retry only if [requestId] is the staged move's id (consent approved). */
    suspend fun retryPendingMove(context: Context, requestId: Long) {
        val staged = pendingMove ?: return
        if (staged.requestId != requestId) return
        pendingMove = null
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.Files.FileColumns.RELATIVE_PATH, staged.path)
            }
            staged.uris.forEach {
                runCatching { context.contentResolver.update(it, values, null, null) }
            }
        }
    }

    /** Consent cancelled/denied: drop the staged move for [requestId]. */
    fun clearPendingMove(requestId: Long) {
        if (pendingMove?.requestId == requestId) pendingMove = null
    }

    fun canManageMedia(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && MediaStore.canManageMedia(context)

    /**
     * L7: 64-bit FNV-1a hash → stable negative synthetic id. A 32-bit
     * hashCode collides often enough to crash LazyGrid duplicate keys.
     */
    private fun stableNegativeId(key: String): Long {
        var h = -3750763034362895579L // FNV-1a 64 offset basis
        for (c in key) {
            h = h xor c.code.toLong()
            h *= 1099511628211L // FNV prime
        }
        val positive = h and Long.MAX_VALUE
        return if (positive == 0L) -1L else -positive
    }

    /** Dedupe signature: catches the same file when DATA path is null. */
    private fun signature(name: String, size: Long, mtimeSec: Long): String =
        "${name.lowercase()}|$size|$mtimeSec"

    private fun signatureOf(item: MediaItem): String =
        signature(item.name, item.sizeBytes, item.dateAddedSec)

    private fun signatureOf(s: ScannedFile): String =
        signature(s.name, s.size, s.mtime / 1000)

    /** Converts a folder-scanned file into a MediaItem (negative synthetic id). */
    fun scannedToItem(s: ScannedFile): MediaItem {
        val path = s.file?.absolutePath ?: s.uri.toString()
        val parentName = s.file?.parentFile?.name ?: "下载文件夹"
        return MediaItem(
            id = stableNegativeId("file:$path"),
            uri = s.uri,
            name = s.name,
            isVideo = s.isVideo,
            dateTakenMs = s.mtime,
            dateAddedSec = s.mtime / 1000,
            bucketId = stableNegativeId("bucket:$parentName"),
            bucketName = parentName,
            relativePath = s.file?.parentFile?.absolutePath ?: "",
            durationMs = s.durationMs,
            sizeBytes = s.size,
            isFavorite = false,
            isTrashed = false,
            filePath = s.file?.absolutePath,
            width = s.width,
            height = s.height,
            badge = s.badge,
            playable = s.playable
        )
    }

    /**
     * Merges MediaStore items with scanned items (L7: dedupe by path AND by
     * name+size+mtime signature, because scoped storage often leaves the
     * DATA column null so path-only dedupe lets the same file in twice).
     */
    fun mergeScanned(
        mediaStoreItems: List<MediaItem>,
        scanned: List<ScannedFile>
    ): List<MediaItem> = mergeScannedBatch(mediaStoreItems, scanned)

    /**
     * M15: incremental merge — dedupes only the incoming batch against the
     * current list and binary-inserts survivors into the already-sorted
     * list, instead of re-sorting the whole library every 50 files.
     */
    fun mergeScannedBatch(
        current: List<MediaItem>,
        batch: List<ScannedFile>
    ): List<MediaItem> {
        if (batch.isEmpty()) return current
        val knownPaths = current.mapNotNull { it.filePath }.toHashSet()
        val knownSigs = current.mapTo(HashSet()) { signatureOf(it) }
        val usedIds = current.mapTo(HashSet()) { it.id }
        val out = current.toMutableList()
        val seenInBatch = HashSet<String>()
        for (s in batch) {
            val path = s.file?.absolutePath
            if (path != null && path in knownPaths) continue
            val sig = signatureOf(s)
            if (sig in knownSigs) continue
            val dedupeKey = path ?: sig
            if (!seenInBatch.add(dedupeKey)) continue
            var item = scannedToItem(s)
            // Collision-safe ids: rehash with the signature until unique so
            // LazyGrid keys can never repeat (L7).
            var salt = 0
            while (item.id in usedIds) {
                salt++
                item = item.copy(id = stableNegativeId("file:${path ?: sig}#$salt"))
            }
            usedIds += item.id
            if (path != null) knownPaths += path
            knownSigs += sig
            // Binary insertion into the date-descending list.
            var lo = 0
            var hi = out.size
            while (lo < hi) {
                val mid = (lo + hi) / 2
                if (out[mid].displayDateMs > item.displayDateMs) lo = mid + 1 else hi = mid
            }
            out.add(lo, item)
        }
        return out
    }
}

/** Local alias so we do not need an extra import cycle in the Bundle query above. */
private object ContentResolverQueryArgs {
    const val QUERY_ARG_SQL_SELECTION = android.content.ContentResolver.QUERY_ARG_SQL_SELECTION
    const val QUERY_ARG_SORT_COLUMNS = android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS
    const val QUERY_ARG_SORT_DIRECTION = android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION
    const val QUERY_SORT_DIRECTION_DESCENDING =
        android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
}
