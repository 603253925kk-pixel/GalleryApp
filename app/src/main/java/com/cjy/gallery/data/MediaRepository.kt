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

/**
 * @Immutable: every field is a val and Uri is effectively
 * immutable, so Compose can skip recomposing grid tiles whose
 * item did not change. Without it the Uri field makes the class
 * unstable and every parent recomposition redraws every visible
 * tile (scroll jank, 2026-12-21 perf pass).
 */
@androidx.compose.runtime.Immutable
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
    val playable: Boolean = true,
    /** Orphan game-residue folder display name, when tagged. */
    val gameResidueDir: String? = null,
    /** Absolute path of the orphan game-residue root folder. */
    val gameResidueRoot: String? = null,
    /** Inside a protected collection folder （合集保护）. */
    val isProtected: Boolean = false
) {
    val displayDateMs: Long get() = if (dateTakenMs > 0) dateTakenMs else dateAddedSec * 1000
    val size: Long get() = sizeBytes
    val dateAdded: Long get() = dateAddedSec

    // Body vals (not constructor props, so equals/copy semantics
    // are unchanged): computed once per item instead of on every
    // grid key lookup / dedupe pass — the getters allocated a
    // fresh string (incl. name.lowercase()) per call, thousands
    // of times per reload (2026-12-21 perf pass).
    /** Stable key for subtitle cache: id + size + date. */
    val cacheKey: String = "$id-$sizeBytes-$dateAddedSec-${filePath ?: uri}"

    /**
     * Fast content fingerprint for display de-duplication: name +
     * size + duration (videos) / dimensions (images). Deliberately
     * NOT a file hash — hashing thousands of files would jank the
     * grid (the user's top complaint). Items without reliable
     * metadata get a unique key so they are never collapsed.
     */
    val contentKey: String = when {
        sizeBytes <= 0 -> "u|$id"
        isVideo && durationMs > 0 ->
            "v|${name.lowercase()}|$sizeBytes|$durationMs"
        !isVideo && width > 0 && height > 0 ->
            "i|${name.lowercase()}|$sizeBytes|${width}x$height"
        else -> "u|$id"
    }
}

/**
 * Collapse physical copies of the same content (the phone
 * collection keeps 按人 + 按玩法 copies of one file) into a single
 * display entry. Keeps the first occurrence; the kept item is a
 * real file, so trash/move act on that copy only and never touch
 * its siblings.
 */
fun List<MediaItem>.dedupedForDisplay(): List<MediaItem> {
    if (size < 2) return this
    val seen = HashSet<String>(size)
    return filter { seen.add(it.contentKey) }
}

@androidx.compose.runtime.Immutable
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

    /**
     * Rows whose MediaStore type (IMAGE/VIDEO) was rejected by
     * extension/header validation in the most recent load — e.g.
     * game resource files Samsung mistypes as images.
     */
    @Volatile
    var lastTypeRejected: Int = 0
        private set

    /** Media hidden as installed-game data in the most recent load. */
    @Volatile
    var lastGameHidden: Int = 0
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
        var typeRejected = 0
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
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO,
                        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> {
                            // Do not trust the MediaStore type blindly:
                            // Samsung's scanner mistypes game resource
                            // files (.plist/.atlas/.skel...) as IMAGE,
                            // and they flooded organize mode with
                            // unrenderable tiles (2026-12-21 report).
                            // Validate by extension, then by header
                            // sniff when the extension is not a known
                            // media extension for the claimed type.
                            val typedVideo =
                                mediaType == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                            val ext = FormatSupport.extOf(name)
                            if (ext in FormatSupport.knownNonMediaExts) {
                                typeRejected++
                                continue
                            }
                            val extMatches = if (typedVideo) {
                                ext in FormatSupport.videoExts
                            } else {
                                ext in FormatSupport.imageExts
                            }
                            if (extMatches) {
                                isVideo = typedVideo
                            } else {
                                // Extension disagrees with the type:
                                // trust the file header instead. No
                                // readable path or no media header ->
                                // skip (counted), never guess.
                                val sniffed = dataPath?.let {
                                    FormatSupport.sniffExt(java.io.File(it))
                                }
                                when {
                                    sniffed == null -> {
                                        typeRejected++
                                        continue
                                    }
                                    sniffed in FormatSupport.videoExts -> {
                                        isVideo = true
                                        recovered = true
                                    }
                                    sniffed in FormatSupport.imageExts -> {
                                        isVideo = false
                                        recovered = true
                                    }
                                    else -> {
                                        typeRejected++
                                        continue
                                    }
                                }
                            }
                        }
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
                    // Cache-dir rows (Samsung MediaStore indexes
                    // Pictures/.thumbnails): never user media,
                    // and the system rotates those files so rows
                    // outlive their bytes and render gray.
                    if (FormatSupport.isExcludedPath(relPath) ||
                        FormatSupport.isExcludedPath(dataPath)
                    ) continue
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
            lastTypeRejected = typeRejected
        }
        runCatching { indexCache?.close() }
        val sorted = items.sortedByDescending { it.displayDateMs }
        if (trashedOnly) return sorted
        // Game-data recognition: hide installed games' media so it
        // can never be deleted by mistake; tag orphan residue from
        // uninstalled games (2026-12-21 user request). Cached per
        // directory, so this stays cheap on plain reloads. Never
        // let a detector failure break the library load.
        val classified = runCatching {
            GameDataDetector.classify(context, sorted)
        }.getOrNull()
        val visible = classified?.items ?: sorted
        if (classified != null) lastGameHidden = classified.hiddenCount
        // Collection protection tagging （合集保护）: protected
        // files stay in the library but leave the organize queue.
        return runCatching {
            ProtectedFolders.applyTo(context, visible)
        }.getOrDefault(visible)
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

    /** Canonical MediaStore uri for [uri], or null when unindexed. */
    fun resolveCanonicalUri(context: Context, uri: Uri): Uri? =
        resolveRow(context, uri)?.uri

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
            // Bundle-args query first (sees trashed rows); some
            // providers reject query args on item URIs, so fall back
            // to a plain query before giving up (build-44).
            val cursor = runCatching {
                if (Build.VERSION.SDK_INT >= 30) {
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
            }.getOrNull() ?: resolver.query(candidate, projection, null, null, null)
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
        if (row != null) return row
        // Build-45: some providers (Samsung) do not surface trashed
        // rows through typed item-URI queries even with
        // MATCH_INCLUDE, so the row looked unresolvable and
        // permanent delete silently did nothing. A Files-collection
        // query by _ID with MATCH_INCLUDE sees trashed rows
        // reliably; use it as the last resort before giving up.
        val rawId = candidate.lastPathSegment?.toLongOrNull() ?: return null
        val volumes = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 29) {
            volumes += MediaStore.getExternalVolumeNames(context)
        }
        if (volumes.isEmpty()) volumes += "external"
        for (volume in volumes) {
            val found = runCatching {
                val collection = MediaStore.Files.getContentUri(volume)
                val cursor = if (Build.VERSION.SDK_INT >= 30) {
                    val args = Bundle().apply {
                        putInt(
                            MediaStore.QUERY_ARG_MATCH_TRASHED,
                            MediaStore.MATCH_INCLUDE
                        )
                        putString(
                            ContentResolverQueryArgs.QUERY_ARG_SQL_SELECTION,
                            "${MediaStore.Files.FileColumns._ID} = ?"
                        )
                        putStringArray(
                            ContentResolverQueryArgs.QUERY_ARG_SQL_SELECTION_ARGS,
                            arrayOf(rawId.toString())
                        )
                    }
                    resolver.query(collection, projection, args, null)
                } else {
                    resolver.query(
                        collection, projection,
                        "${MediaStore.Files.FileColumns._ID} = ?",
                        arrayOf(rawId.toString()), null
                    )
                }
                cursor?.use { c ->
                    if (!c.moveToFirst()) return@use null
                    val type = c.getInt(1)
                    val trashed = c.getInt(2) == 1
                    val base = when (type) {
                        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ->
                            MediaStore.Images.Media.getContentUri(volume)
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ->
                            MediaStore.Video.Media.getContentUri(volume)
                        else -> MediaStore.Files.getContentUri(volume)
                    }
                    ResolvedRow(ContentUris.withAppendedId(base, rawId), trashed)
                }
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private fun lookupUriByPath(context: Context, path: String): Uri? {
        // Query every volume: SD-card rows live under their own
        // volume uri, and VOLUME_EXTERNAL alone misses them (an
        // indexed SD file then looks unindexed and gets physically
        // moved instead of updated).
        for (uri in volumeUris(context)) {
            val found = runCatching {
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
            if (found != null) return found
        }
        return null
    }

    /** Canonical, live-row URIs only; unresolvable ones are dropped. */
    private fun sanitizeRequestUris(context: Context, uris: List<Uri>): List<ResolvedRow> =
        uris.mapNotNull { resolveRow(context, it) }
            .distinctBy { it.uri }

    // -----------------------------------------------------------------
    // Build-44: unified, verified trash engine.
    //
    // User retest 2026-12-15: organize-mode delete never landed in
    // the trash. Device evidence: MediaStore trashing itself works
    // (IS_TRASHED update renames to .trashed-*), but no .trashed-*
    // file had ever been produced by the app — the old trashRequest
    // chain failed silently (rows dropped by sanitize, or
    // createTrashRequest throwing for Files-collection URIs, or the
    // IS_TRASHED fallback throwing a RecoverableSecurityException
    // whose consent was launched but never retried). Worse, items
    // moved to the app file-trash dir were invisible in the trash
    // tab, which only loaded MediaStore-trashed rows.
    //
    // The engine below is the ONLY trash path now:
    //  1. direct IS_TRASHED update (MATCH_INCLUDE), then VERIFY by
    //     re-querying the row;
    //  2. RecoverableSecurityException -> stage a pending retry and
    //     return the consent intent (approval retries the update);
    //  3. createTrashRequest consent for typed-collection URIs
    //     (approval re-verifies; still failing falls through);
    //  4. app-trash move (file into the app trash dir + manifest),
    //     shown in the trash tab alongside MediaStore trash;
    //  5. anything left is reported as failed — the UI toasts it.
    // No step ever permanently deletes. Every outcome is appended
    // to files/trash-log.txt for silent diagnosis.
    // -----------------------------------------------------------------

    data class TrashOutcome(
        val consent: PendingIntent?,
        val doneIds: List<Long>,
        val failedNames: List<String>
    )

    data class PendingTrash(val requestId: Long, val items: List<MediaItem>, val trash: Boolean)

    @Volatile
    var pendingTrash: PendingTrash? = null
        private set

    private val trashSeq = java.util.concurrent.atomic.AtomicLong(0)

    fun clearPendingTrash(requestId: Long) {
        if (pendingTrash?.requestId == requestId) pendingTrash = null
    }

    private fun trashLog(context: Context, line: String) {
        runCatching {
            val f = java.io.File(context.filesDir, "trash-log.txt")
            if (f.exists() && f.length() > 200_000) f.writeText("")
            f.appendText("${System.currentTimeMillis()} $line\n")
        }
    }

    private fun matchIncludeArgs(): Bundle = Bundle().apply {
        putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
    }

    /** Current IS_TRASHED for [uri], or null when unreadable. */
    private fun queryTrashed(context: Context, uri: Uri): Boolean? {
        val projection = arrayOf(MediaStore.Files.FileColumns.IS_TRASHED)
        val viaArgs = runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                context.contentResolver.query(uri, projection, matchIncludeArgs(), null)
            } else {
                context.contentResolver.query(uri, projection, null, null, null)
            }?.use { c -> if (c.moveToFirst()) c.getInt(0) == 1 else null }
        }.getOrNull()
        if (viaArgs != null) return viaArgs
        // Plain-query fallback: a live row is visible, a trashed one is not.
        return runCatching {
            context.contentResolver.query(uri, projection, null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getInt(0) == 1 else true }
        }.getOrNull()
    }

    /** Direct IS_TRASHED write; returns rows changed, or -1 on exception. */
    private fun writeTrashed(context: Context, uri: Uri, trash: Boolean): Int {
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.IS_TRASHED, if (trash) 1 else 0)
        }
        return try {
            if (Build.VERSION.SDK_INT >= 30) {
                context.contentResolver.update(uri, values, matchIncludeArgs())
            } else {
                context.contentResolver.update(uri, values, null, null)
            }
        } catch (e: Exception) {
            throw e
        }
    }

    /**
     * Trash (or restore) [items] through the verified engine.
     * Returns a consent intent to launch when user approval is
     * required; approval must call [retryPendingTrash].
     */
    suspend fun trashItems(
        context: Context,
        items: List<MediaItem>,
        trash: Boolean
    ): TrashOutcome = withContext(Dispatchers.IO) {
        trashItemsInternal(context, items, trash, allowConsent = true)
    }

    suspend fun retryPendingTrash(context: Context, requestId: Long): TrashOutcome =
        withContext(Dispatchers.IO) {
            val pending = pendingTrash
            if (pending == null || pending.requestId != requestId) {
                return@withContext TrashOutcome(null, emptyList(), emptyList())
            }
            pendingTrash = null
            trashLog(context, "retry pendingTrash id=$requestId items=${pending.items.size}")
            trashItemsInternal(context, pending.items, pending.trash, allowConsent = false)
        }

    private fun trashItemsInternal(
        context: Context,
        items: List<MediaItem>,
        trash: Boolean,
        allowConsent: Boolean
    ): TrashOutcome {
        val done = mutableListOf<Long>()
        val failed = mutableListOf<String>()
        var consent: PendingIntent? = null
        val consentItems = mutableListOf<MediaItem>()
        val platformConsentItems = mutableListOf<MediaItem>()

        for (item in items) {
            // App-trash items restore/delete through the manifest.
            if (!trash && AppTrash.isAppTrashItem(context, item)) {
                if (AppTrash.restore(context, item)) {
                    done += item.id
                    trashLog(context, "restore app-trash ok ${item.name}")
                } else {
                    failed += item.name
                    trashLog(context, "restore app-trash FAILED ${item.name}")
                }
                continue
            }
            val row = resolveRow(context, item.uri)
                ?: item.filePath?.let { lookupUriByPath(context, it) }
                    ?.let { resolveRow(context, it) }
            if (row == null) {
                // Unindexed/scanned file: app-trash move is the only route.
                if (trash && AppTrash.moveIn(context, item)) {
                    done += item.id
                    trashLog(context, "trash app-move (unresolved) ok ${item.name}")
                } else {
                    failed += item.name
                    trashLog(context, "trash unresolved FAILED ${item.name} uri=${item.uri}")
                }
                continue
            }
            val uri = row.uri
            // Already in the desired state? After the user approves
            // the system createTrashRequest dialog, Android has
            // ALREADY trashed/un-trashed the item; the consent
            // retry then re-wrote IS_TRASHED, got 0 rows back,
            // and reported failure for a restore that had in
            // fact succeeded ("回收站恢复全部失败").
            if (queryTrashed(context, uri) == trash) {
                done += item.id
                trashLog(context, "trash already-applied ok ${item.name}")
                continue
            }
            var settled = false
            try {
                val rows = writeTrashed(context, uri, trash)
                val verified = queryTrashed(context, uri) == trash
                if (rows > 0 && verified) {
                    done += item.id
                    settled = true
                    trashLog(context, "trash direct ok ${item.name} rows=$rows")
                } else {
                    trashLog(
                        context,
                        "trash direct unverified ${item.name} rows=$rows verified=$verified"
                    )
                }
            } catch (e: Exception) {
                val intent = recoverableIntent(e)
                if (intent != null && allowConsent) {
                    if (consent == null) consent = intent
                    consentItems += item
                    settled = true // deferred to consent retry
                    trashLog(context, "trash needs consent ${item.name}")
                } else {
                    trashLog(context, "trash direct threw ${item.name}: ${e.message}")
                }
            }
            if (settled) continue
            // Platform trash request (typed collections only).
            if (allowConsent && Build.VERSION.SDK_INT >= 30 && isTypedCollection(uri)) {
                val intent = runCatching {
                    MediaStore.createTrashRequest(context.contentResolver, listOf(uri), trash)
                }.onFailure {
                    trashLog(context, "createTrashRequest threw ${item.name}: ${it.message}")
                }.getOrNull()
                if (intent != null) {
                    if (consent == null) consent = intent
                    platformConsentItems += item
                    trashLog(context, "trash via platform consent ${item.name}")
                    continue
                }
            }
            // Last resort: app-trash move (trash only; restore has no fallback).
            if (trash && AppTrash.moveIn(context, item, uri)) {
                done += item.id
                trashLog(context, "trash app-move ok ${item.name}")
            } else {
                failed += item.name
                trashLog(context, "trash FAILED ${item.name}")
            }
        }

        val deferred = consentItems + platformConsentItems
        if (consent != null && deferred.isNotEmpty()) {
            pendingTrash = PendingTrash(trashSeq.incrementAndGet(), deferred, trash)
        }
        return TrashOutcome(consent, done, failed)
    }

    private fun isTypedCollection(uri: Uri): Boolean {
        val s = uri.toString()
        return s.contains("/images/media") || s.contains("/video/media") ||
            s.contains("/audio/media")
    }

    private fun recoverableIntent(e: Exception): PendingIntent? =
        (e as? android.app.RecoverableSecurityException)?.userAction?.actionIntent

    // trashRequest was replaced by the verified trashItems engine
    // above (build-44). Its API<30 branch permanently deleted —
    // removed so no trash path can ever degrade into a delete.

    // Verified favorite engine (mirrors the trash engine): the old
    // createFavoriteRequest-only path could set a favorite but never
    // clear it — approval granted access and the write was never
    // retried (same failure family as build-44 trash).
    data class PendingFavorite(
        val requestId: Long,
        val uris: List<Uri>,
        val favorite: Boolean
    )

    private val favoriteSeq = java.util.concurrent.atomic.AtomicLong(0)

    @Volatile
    var pendingFavorite: PendingFavorite? = null
        private set

    fun clearPendingFavorite(requestId: Long) {
        if (pendingFavorite?.requestId == requestId) pendingFavorite = null
    }

    private fun queryIsFavorite(context: Context, uri: Uri): Boolean? {
        val cursor = runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Files.FileColumns.IS_FAVORITE),
                null, null, null
            )
        }.getOrNull() ?: return null
        return cursor.use { c ->
            if (!c.moveToFirst()) null else c.getInt(0) == 1
        }
    }

    /** Returns a consent intent when approval is needed, else null. */
    private fun applyFavorite(
        context: Context,
        uris: List<Uri>,
        favorite: Boolean
    ): PendingIntent? {
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.IS_FAVORITE, if (favorite) 1 else 0)
        }
        var consent: PendingIntent? = null
        val deferred = mutableListOf<Uri>()
        uris.forEach { uri ->
            try {
                context.contentResolver.update(uri, values, null, null)
                if (queryIsFavorite(context, uri) != favorite) deferred += uri
            } catch (e: Exception) {
                val intent = recoverableIntent(e)
                if (intent != null) {
                    if (consent == null) consent = intent
                    deferred += uri
                } else {
                    android.util.Log.w("MediaRepository", "favorite update failed", e)
                    deferred += uri
                }
            }
        }
        if (deferred.isEmpty()) return null
        if (consent != null) {
            pendingFavorite = PendingFavorite(
                favoriteSeq.incrementAndGet(), deferred, favorite
            )
            return consent
        }
        // Direct write failed without a consent path: fall back to the
        // system request (applies the change itself on approval).
        // createFavoriteRequest rejects mixed volumes, so group by
        // the volume segment of each canonical uri.
        if (Build.VERSION.SDK_INT >= 30) {
            var firstIntent: PendingIntent? = null
            deferred.groupBy { it.pathSegments.getOrNull(0) ?: "" }
                .values.forEach { group ->
                    runCatching {
                        val intent = MediaStore.createFavoriteRequest(
                            context.contentResolver, group, favorite
                        )
                        if (firstIntent == null) firstIntent = intent
                    }.onFailure {
                        android.util.Log.w("MediaRepository", "createFavoriteRequest failed", it)
                    }
                }
            return firstIntent
        }
        return null
    }

    fun favoriteRequest(context: Context, uris: List<Uri>, favorite: Boolean): PendingIntent? {
        // Resolve each uri once. Unindexed (scanned) files have no
        // MediaStore row to carry IS_FAVORITE: toggle the app-local
        // favorite set instead of silently dropping the tap. Local
        // entries for indexed files are left alone — reload dedupes
        // scanned copies of indexed files, so a stale entry can
        // never surface, and clearing it before the MediaStore
        // write lands would lose the favorite on a cancelled consent.
        val canonical = mutableListOf<Uri>()
        uris.forEach { uri ->
            val row = resolveRow(context, uri)
            if (row != null) {
                canonical += row.uri
            } else if (uri.scheme == "file") {
                uri.path?.let { GalleryPrefs.setLocalFavorite(context, it, favorite) }
            }
        }
        if (canonical.isEmpty()) return null
        return applyFavorite(context, canonical, favorite)
    }

    /** Retry only if [requestId] is the staged favorite's id (consent approved). */
    suspend fun retryPendingFavorite(context: Context, requestId: Long) {
        val pending = pendingFavorite
        if (pending == null || pending.requestId != requestId) return
        pendingFavorite = null
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            applyFavorite(context, pending.uris, pending.favorite)
        }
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

    // -----------------------------------------------------------------
    // Build-45: verified permanent-delete engine (trash screen only).
    //
    // User retest 2026-12-15: the first trash item could not be
    // permanently deleted. Two defects in the old path:
    //  1. directDelete's RecoverableSecurityException consent was
    //     launched but the delete was never retried after approval
    //     (the consent handler only staged retries for move/rename/
    //     trash), so non-owned rows survived every attempt.
    //  2. rows resolveRow could not see (trashed typed URIs on some
    //     providers) were silently dropped by sanitizeRequestUris,
    //     so deleteRequest returned null and nothing happened.
    // The engine below mirrors the build-44 trash engine: direct
    // delete with MATCH_INCLUDE, verify by re-query, stage a
    // pending retry when consent is required (approval retries),
    // platform delete request as the next step, and orphan cleanup
    // (row and file already gone counts as deleted) so one bad
    // entry can never block the rest of a batch.
    // -----------------------------------------------------------------

    data class DeleteOutcome(
        val consent: PendingIntent?,
        val doneIds: List<Long>,
        val failedNames: List<String>
    )

    data class PendingDelete(
        val requestId: Long,
        val items: List<MediaItem>,
        val rounds: Int
    )

    @Volatile
    var pendingDelete: PendingDelete? = null
        private set

    private val deleteSeq = java.util.concurrent.atomic.AtomicLong(0)

    fun clearPendingDelete(requestId: Long) {
        if (pendingDelete?.requestId == requestId) pendingDelete = null
    }

    /** Direct delete returning rows removed, or -1 on exception. */
    private fun directDeleteCount(context: Context, uri: Uri): Int {
        return if (Build.VERSION.SDK_INT >= 30) {
            context.contentResolver.delete(uri, matchIncludeArgs())
        } else {
            context.contentResolver.delete(uri, null, null)
        }
    }

    suspend fun deleteForeverItems(
        context: Context,
        items: List<MediaItem>
    ): DeleteOutcome = withContext(Dispatchers.IO) {
        deleteForeverInternal(context, items, allowConsent = true, rounds = 0)
    }

    suspend fun retryPendingDelete(context: Context, requestId: Long): DeleteOutcome =
        withContext(Dispatchers.IO) {
            val pending = pendingDelete
            if (pending == null || pending.requestId != requestId) {
                return@withContext DeleteOutcome(null, emptyList(), emptyList())
            }
            pendingDelete = null
            trashLog(
                context,
                "retry pendingDelete id=$requestId items=${pending.items.size} rounds=${pending.rounds}"
            )
            // Approval of a RecoverableSecurityException only grants
            // access; the delete itself must run again. A fresh
            // consent may be needed for the next row, so allow more
            // rounds up to a bound.
            deleteForeverInternal(
                context, pending.items,
                allowConsent = pending.rounds < 5,
                rounds = pending.rounds + 1
            )
        }

    private fun deleteForeverInternal(
        context: Context,
        items: List<MediaItem>,
        allowConsent: Boolean,
        rounds: Int
    ): DeleteOutcome {
        val done = mutableListOf<Long>()
        val failed = mutableListOf<String>()
        var consent: PendingIntent? = null
        val deferred = mutableListOf<MediaItem>()

        for (item in items) {
            val row = resolveRow(context, item.uri)
                ?: item.filePath?.let { lookupUriByPath(context, it) }
                    ?.let { resolveRow(context, it) }
            if (row == null) {
                // No live MediaStore row. If the file is also gone
                // this is an orphan entry: count it deleted so the
                // trash list can move on. An unindexed file that
                // still exists is deleted directly (permanent
                // delete from the trash is the user's intent).
                val file = item.filePath?.let { java.io.File(it) }
                when {
                    file == null || !file.exists() -> {
                        done += item.id
                        trashLog(context, "delete orphan-clean ok ${item.name} uri=${item.uri}")
                    }
                    runCatching { file.delete() }.getOrDefault(false) || !file.exists() -> {
                        done += item.id
                        trashLog(context, "delete unindexed file ok ${item.name}")
                    }
                    else -> {
                        failed += item.name
                        trashLog(context, "delete unindexed file FAILED ${item.name}")
                    }
                }
                continue
            }
            val uri = row.uri
            var settled = false
            try {
                val rows = directDeleteCount(context, uri)
                val gone = resolveRow(context, uri) == null
                if (gone) {
                    done += item.id
                    settled = true
                    trashLog(context, "delete direct ok ${item.name} rows=$rows")
                } else {
                    trashLog(context, "delete direct unverified ${item.name} rows=$rows")
                }
            } catch (e: Exception) {
                val intent = recoverableIntent(e)
                if (intent != null && allowConsent) {
                    if (consent == null) consent = intent
                    deferred += item
                    settled = true // deferred to consent retry
                    trashLog(context, "delete needs consent ${item.name}")
                } else {
                    trashLog(context, "delete direct threw ${item.name}: ${e.message}")
                }
            }
            if (settled) continue
            // Platform delete request (typed collections): the system
            // performs the deletion on approval; staging the item
            // lets the retry verify (and direct-delete if needed).
            if (allowConsent && Build.VERSION.SDK_INT >= 30 && isTypedCollection(uri)) {
                val intent = runCatching {
                    MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                }.onFailure {
                    trashLog(context, "createDeleteRequest threw ${item.name}: ${it.message}")
                }.getOrNull()
                if (intent != null) {
                    if (consent == null) consent = intent
                    deferred += item
                    trashLog(context, "delete via platform consent ${item.name}")
                    continue
                }
            }
            failed += item.name
            trashLog(context, "delete FAILED ${item.name} uri=$uri")
        }

        if (deferred.isNotEmpty() && consent != null) {
            pendingDelete = PendingDelete(
                requestId = deleteSeq.incrementAndGet(),
                items = deferred,
                rounds = rounds
            )
        }
        return DeleteOutcome(consent, done, failed)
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
    data class PendingMove(
        val requestId: Long,
        val uris: List<Uri>,
        val path: String,
        val recordRecent: Boolean = true
    )

    @Volatile
    var pendingMove: PendingMove? = null
        private set

    private val moveSeq = java.util.concurrent.atomic.AtomicLong(0)

    /**
     * Result of a move batch. [consent] is non-null when some items
     * still need the user's write approval; [movedCount] counts
     * items already moved (verified), [failedCount] items that
     * definitively did not move. Callers must surface failures —
     * a move that silently does nothing reads as "the app lost my
     * photos" (2026-12-19 recording: 3 photos "moved" with no
     * consent dialog, no toast, and no actual move).
     */
    data class MoveOutcome(
        val consent: PendingIntent?,
        val movedCount: Int,
        val failedCount: Int
    )

    suspend fun moveToAlbum(
        context: Context,
        uris: List<Uri>,
        relativePath: String,
        // Delete-album fallback moves land in Pictures/ without the
        // user picking it; those must not pollute the recent row.
        recordRecent: Boolean = true
    ): MoveOutcome = withContext(Dispatchers.IO) {
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, relativePath)
        }
        var moved = 0
        var failed = 0
        val consentUris = mutableListOf<Uri>()
        uris.forEach { uri ->
            // Scanned items carry file:// uris: ContentResolver.update
            // on one throws IllegalArgumentException (crash, build-65).
            // Resolve to the canonical MediaStore row first; truly
            // unindexed files move physically + get scanned in.
            val row = resolveRow(context, uri)
            if (row == null) {
                if (uri.scheme == "file") {
                    // Physical move result decides success — the old
                    // code marked movedAny=true unconditionally, so a
                    // failed rename/copy still fed the recent row
                    // and reported nothing.
                    if (moveFilePhysically(context, uri, relativePath)) {
                        moved++
                    } else {
                        failed++
                    }
                } else {
                    // Unresolvable content uri: previously skipped
                    // silently; count it as failed so the UI can
                    // tell the user.
                    android.util.Log.w(
                        "MediaRepository", "move: unresolvable uri $uri"
                    )
                    failed++
                }
                return@forEach
            }
            try {
                val rows = context.contentResolver.update(row.uri, values, null, null)
                if (rows == 0) {
                    consentUris += row.uri
                } else {
                    moved++
                }
            } catch (e: SecurityException) {
                consentUris += row.uri
            } catch (e: IllegalArgumentException) {
                android.util.Log.w("MediaRepository", "move update bad uri", e)
                failed++
            }
        }
        // Feed the move picker's "recently moved to" quick row —
        // only for moves that verifiably landed.
        if (moved > 0 && recordRecent) {
            GalleryPrefs.recordMoveTarget(
                context,
                relativePath.trimEnd('/').substringAfterLast('/'),
                relativePath
            )
        }
        if (consentUris.isEmpty()) {
            return@withContext MoveOutcome(null, moved, failed)
        }
        if (Build.VERSION.SDK_INT < 30) {
            return@withContext MoveOutcome(null, moved, failed + consentUris.size)
        }
        pendingMove = PendingMove(moveSeq.incrementAndGet(), consentUris, relativePath, recordRecent)
        val intent = runCatching {
            MediaStore.createWriteRequest(context.contentResolver, consentUris)
        }.onFailure {
            android.util.Log.w("MediaRepository", "createWriteRequest failed", it)
            pendingMove = null
        }.getOrNull()
        if (intent == null) {
            // Consent could not even be requested (provider rejected
            // the uris): those items failed, say so.
            failed += consentUris.size
        }
        MoveOutcome(intent, moved, failed)
    }

    /**
     * Move an unindexed file into [relativePath] and scan it in.
     * Returns true only when the destination exists and the source
     * is gone — callers report the result instead of assuming.
     */
    private fun moveFilePhysically(
        context: Context,
        uri: Uri,
        relativePath: String
    ): Boolean = runCatching {
        val srcPath = uri.path ?: return@runCatching false
        val src = java.io.File(srcPath)
        if (!src.exists()) return@runCatching false
        // Destination root follows the source volume: moving an
        // SD-card file to internal storage forces a cross-volume
        // copy whose source delete then fails under scoped
        // storage, silently duplicating the file.
        val volumeRoot = volumeRootOf(src)
        val destDir = java.io.File(volumeRoot, relativePath)
        destDir.mkdirs()
        var dest = java.io.File(destDir, src.name)
        // /sdcard and /storage/emulated/0 alias the same file:
        // compare canonical paths, not raw strings. Already in the
        // target folder counts as moved (nothing to do).
        if (dest.canonicalPath == src.canonicalPath) return@runCatching true
        var n = 1
        while (dest.exists()) {
            val base = src.nameWithoutExtension
            val ext = src.extension
            dest = java.io.File(
                destDir, if (ext.isEmpty()) "$base ($n)" else "$base ($n).$ext"
            )
            n++
        }
        val moved = src.renameTo(dest) || run {
            src.copyTo(dest, overwrite = false)
            if (src.delete()) {
                true
            } else {
                // Source could not be removed: roll back the copy
                // instead of silently turning the move into a
                // duplicate.
                runCatching { dest.delete() }
                false
            }
        }
        if (moved && dest.exists() && !src.exists()) {
            android.media.MediaScannerConnection.scanFile(
                context, arrayOf(dest.absolutePath), null, null
            )
            true
        } else {
            android.util.Log.w("MediaRepository", "physical move failed for $srcPath")
            false
        }
    }.onFailure {
        android.util.Log.w("MediaRepository", "physical move failed", it)
    }.getOrDefault(false)

    /** Storage volume root containing [file] (internal or SD card). */
    private fun volumeRootOf(file: java.io.File): java.io.File {
        val path = file.absolutePath
        if (path.startsWith("/storage/")) {
            val parts = path.split("/")
            // ["", "storage", "<volume>", ...]
            if (parts.size > 2 && parts[2].isNotEmpty()) {
                return java.io.File("/storage/${parts[2]}")
            }
        }
        return android.os.Environment.getExternalStorageDirectory()
    }

    /** Retry only if [requestId] is the staged move's id (consent approved). */
    suspend fun retryPendingMove(context: Context, requestId: Long): MoveOutcome {
        val staged = pendingMove ?: return MoveOutcome(null, 0, 0)
        if (staged.requestId != requestId) return MoveOutcome(null, 0, 0)
        pendingMove = null
        return withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.Files.FileColumns.RELATIVE_PATH, staged.path)
            }
            var moved = 0
            var failed = 0
            staged.uris.forEach {
                val rows = runCatching {
                    context.contentResolver.update(it, values, null, null)
                }.getOrDefault(0)
                if (rows > 0) moved++ else failed++
            }
            if (moved > 0 && staged.recordRecent) {
                GalleryPrefs.recordMoveTarget(
                    context,
                    staged.path.trimEnd('/').substringAfterLast('/'),
                    staged.path
                )
            }
            MoveOutcome(null, moved, failed)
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
        // Clamp future mtimes (archive-preserved timestamps, cache
        // stubs dated 2027) to now for display/sort: a future date
        // pins the item to the timeline top forever. dateAddedSec
        // stays raw — cacheKey and thumbnail keys derive from it,
        // and clamping it would orphan subtitle caches and thumb
        // entries for future-dated files.
        val displayMs = minOf(s.mtime, System.currentTimeMillis())
        return MediaItem(
            id = stableNegativeId("file:$path"),
            uri = s.uri,
            name = s.name,
            isVideo = s.isVideo,
            dateTakenMs = displayMs,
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
        var added = 0
        val seenInBatch = HashSet<String>()
        for (s in batch) {
            // Cache-dir files must never enter the library, even
            // from a stale scan batch (see excludedDirNames).
            if (FormatSupport.isExcludedPath(s.file?.absolutePath)) continue
            // Stale-batch guard: the walk may have listed a file
            // that has since been moved or deleted (move during
            // scan). Re-adding it resurrects a ghost tile in the
            // source album, making a successful move look failed
            // (2026-12-19 recording).
            if (s.file != null && !s.file.exists()) continue
            // Undecodable image stubs (bounds decode failed at scan
            // time, incl. rows indexed before that validation
            // existed) must never enter the library as gray tiles.
            // File-backed items only: SAF items carry width=0 by
            // construction (no local probe) and must not be dropped.
            if (s.file != null && !s.isVideo && s.width <= 0 &&
                FormatSupport.extOf(s.name) in FormatSupport.bitmapFactoryExts
            ) continue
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
            added++
        }
        // Nothing new: return the SAME list reference so callers
        // skip reassigning state — a fresh-but-equal list forced
        // albums/filter/group recomputation + grid recomposition
        // on every 300ms scan flush even when the walk only
        // re-found known files (2026-12-23 perf round).
        return if (added == 0) current else out
    }
}

/** Local alias so we do not need an extra import cycle in the Bundle query above. */
private object ContentResolverQueryArgs {
    const val QUERY_ARG_SQL_SELECTION = android.content.ContentResolver.QUERY_ARG_SQL_SELECTION
    const val QUERY_ARG_SQL_SELECTION_ARGS =
        android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS
    const val QUERY_ARG_SORT_COLUMNS = android.content.ContentResolver.QUERY_ARG_SORT_COLUMNS
    const val QUERY_ARG_SORT_DIRECTION = android.content.ContentResolver.QUERY_ARG_SORT_DIRECTION
    const val QUERY_SORT_DIRECTION_DESCENDING =
        android.content.ContentResolver.QUERY_SORT_DIRECTION_DESCENDING
}
