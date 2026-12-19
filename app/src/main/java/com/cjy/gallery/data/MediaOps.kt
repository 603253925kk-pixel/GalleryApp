package com.cjy.gallery.data

import android.app.PendingIntent
import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** File-level operations: save copies, share, wallpaper, EXIF, motion photos, trim. */
object MediaOps {

    fun mimeOf(item: MediaItem): String {
        val ext = item.name.substringAfterLast('.', "").lowercase()
        return android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (item.isVideo) "video/*" else "image/*"
    }

    /**
     * H10: turn any item uri into one other apps may read. content:// passes
     * through; file:// (folder-scanned downloads) resolves to its MediaStore
     * uri when possible, else a FileProvider uri — never a raw file://,
     * which throws FileUriExposedException on share/open.
     */
    fun shareableUri(context: Context, item: MediaItem): Uri {
        if (item.uri.scheme == "content") return item.uri
        val path = item.filePath
            ?: if (item.uri.scheme == "file") item.uri.path else null
        if (path != null) {
            mediaStoreUriForPath(context, path, item.isVideo)?.let { return it }
            runCatching {
                return androidx.core.content.FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", File(path)
                )
            }
        }
        return item.uri
    }

    private fun mediaStoreUriForPath(context: Context, path: String, isVideo: Boolean): Uri? =
        runCatching {
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.DATA}=?",
                arrayOf(path),
                null
            )?.use { c ->
                if (c.moveToFirst()) {
                    android.content.ContentUris.withAppendedId(collection, c.getLong(0))
                } else null
            }
        }.getOrNull()

    fun shareIntent(context: Context, items: List<MediaItem>): Intent {
        val uris = ArrayList(items.map { shareableUri(context, it) })
        val type = when {
            items.all { it.isVideo } -> "video/*"
            items.none { it.isVideo } -> "image/*"
            else -> "*/*"
        }
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                this.type = mimeOf(items.first())
                putExtra(Intent.EXTRA_STREAM, uris.first())
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                this.type = type
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        return Intent.createChooser(intent.apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // ClipData carries the grant to every uri on multi-share.
            if (uris.isNotEmpty()) {
                val clip = android.content.ClipData.newUri(
                    context.contentResolver, "media", uris.first()
                )
                uris.drop(1).forEach { clip.addItem(android.content.ClipData.Item(it)) }
                clipData = clip
            }
        }, "分享")
    }

    fun openWithIntent(context: Context, item: MediaItem): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(shareableUri(context, item), mimeOf(item))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "用其他应用打开"
        )

    /** Save a bitmap as a new photo in Pictures/拉画相册. Returns new Uri or null. */
    suspend fun saveBitmapCopy(
        context: Context,
        bitmap: Bitmap,
        baseName: String,
        albumPath: String = "Pictures/拉画相册/"
    ): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            val name = baseName.substringBeforeLast('.') +
                "_edit_${System.currentTimeMillis()}.jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, albumPath)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return@runCatching null
            context.contentResolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
            }
            if (Build.VERSION.SDK_INT >= 29) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()
    }

    suspend fun loadBitmap(context: Context, item: MediaItem, maxDim: Int = 4096): Bitmap? =
        withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(item.uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
                var sample = 1
                while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
                    sample *= 2
                }
                val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                val raw = context.contentResolver.openInputStream(item.uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
                raw?.let { applyExifOrientation(context, item.uri, it) }
            }.getOrNull()
        }

    internal fun readExifOrientation(context: Context, uri: Uri): Int =
        runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

    internal fun readExifOrientation(path: String): Int =
        runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    internal fun applyExifOrientation(context: Context, uri: Uri, raw: Bitmap): Bitmap =
        applyExifOrientation(raw, readExifOrientation(context, uri))

    internal fun applyExifOrientation(path: String, raw: Bitmap): Bitmap =
        applyExifOrientation(raw, readExifOrientation(path))

    internal fun applyExifOrientation(raw: Bitmap, orientation: Int): Bitmap {
        if (orientation == ExifInterface.ORIENTATION_NORMAL ||
            orientation == ExifInterface.ORIENTATION_UNDEFINED
        ) {
            return raw
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return raw
        }
        val oriented = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (oriented !== raw) raw.recycle()
        return oriented
    }

    /** L8: staged rename, tagged so only its own consent result retries it. */
    data class PendingRename(val requestId: Long, val uri: Uri, val finalName: String)

    @Volatile
    var pendingRename: PendingRename? = null
        private set

    private val renameSeq = java.util.concurrent.atomic.AtomicLong(0)

    /** Rename via MediaStore (IO); returns a consent PendingIntent if required. */
    suspend fun renameRequest(
        context: Context,
        item: MediaItem,
        newName: String
    ): PendingIntent? = withContext(Dispatchers.IO) {
        val clean = newName.trim().replace(Regex("[/\\\\]"), "_")
        if (clean.isEmpty()) return@withContext null
        val ext = item.name.substringAfterLast('.', "")
        val finalName = if (clean.contains('.') || ext.isEmpty()) clean else "$clean.$ext"
        // Build-39 hardening: createWriteRequest throws
        // IllegalArgumentException on URIs MediaStore cannot validate
        // (file:// scanned items, vanished rows) — never let a rename
        // crash the UI; degrade to "no consent available" instead.
        // Scanned items carry file:// uris: resolve to the canonical
        // MediaStore row when indexed; rename the physical file when
        // not (update() on a file:// uri throws).
        val canonical = MediaRepository.resolveCanonicalUri(context, item.uri)
        if (canonical == null) {
            if (item.uri.scheme == "file") {
                runCatching {
                    val src = java.io.File(item.uri.path ?: return@runCatching)
                    val dest = java.io.File(src.parentFile, finalName)
                    if (src.exists() && !dest.exists() && src.renameTo(dest)) {
                        android.media.MediaScannerConnection.scanFile(
                            context, arrayOf(dest.absolutePath), null, null
                        )
                    }
                }
            }
            return@withContext null
        }
        fun writeConsent(): PendingIntent? {
            if (Build.VERSION.SDK_INT < 30) return null
            pendingRename = PendingRename(renameSeq.incrementAndGet(), canonical, finalName)
            return runCatching {
                MediaStore.createWriteRequest(context.contentResolver, listOf(canonical))
            }.onFailure {
                android.util.Log.w("MediaOps", "createWriteRequest failed", it)
                pendingRename = null
            }.getOrNull()
        }
        try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            }
            val rows = context.contentResolver.update(canonical, values, null, null)
            if (rows > 0) null else writeConsent()
        } catch (e: Exception) {
            writeConsent()
        }
    }

    suspend fun retryPendingRename(context: Context, requestId: Long) {
        val staged = pendingRename ?: return
        if (staged.requestId != requestId) return
        pendingRename = null
        withContext(Dispatchers.IO) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, staged.finalName)
            }
            runCatching { context.contentResolver.update(staged.uri, values, null, null) }
        }
    }

    fun clearPendingRename(requestId: Long) {
        if (pendingRename?.requestId == requestId) pendingRename = null
    }

    /** Copy an item into another album (new MediaStore row with same bytes). */
    suspend fun copyToAlbum(context: Context, item: MediaItem, relativePath: String): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(item))
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }
                val collection = if (item.isVideo) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val newUri = context.contentResolver.insert(collection, values)
                    ?: return@runCatching false
                val input = context.contentResolver.openInputStream(item.uri)
                    ?: return@runCatching false
                input.use { ins ->
                    context.contentResolver.openOutputStream(newUri)?.use { out ->
                        ins.copyTo(out)
                    }
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    context.contentResolver.update(newUri, values, null, null)
                }
                true
            }.getOrDefault(false)
        }

    suspend fun setWallpaper(context: Context, item: MediaItem, which: Int): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val bmp = loadBitmap(context, item, 2560) ?: return@runCatching false
                val wm = WallpaperManager.getInstance(context)
                if (Build.VERSION.SDK_INT >= 24) {
                    wm.setBitmap(bmp, null, true, which)
                } else {
                    wm.setBitmap(bmp)
                }
                true
            }.getOrDefault(false)
        }

    data class ExifInfo(
        val camera: String?,
        val aperture: String?,
        val iso: String?,
        val exposure: String?,
        val focal: String?,
        val dateTime: String?,
        val latLng: Pair<Double, Double>?
    )

    suspend fun readExif(context: Context, item: MediaItem): ExifInfo? =
        withContext(Dispatchers.IO) {
            runCatching {
                // L13: GPS EXIF is redacted unless ACCESS_MEDIA_LOCATION is
                // granted and the original (unredacted) uri is requested.
                val hasLocation = androidx.core.content.ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.ACCESS_MEDIA_LOCATION
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                val readUri = if (hasLocation && Build.VERSION.SDK_INT >= 29 &&
                    item.uri.scheme == "content"
                ) {
                    runCatching { MediaStore.setRequireOriginal(item.uri) }.getOrDefault(item.uri)
                } else item.uri
                val exif = context.contentResolver.openInputStream(readUri)?.use {
                    ExifInterface(it)
                } ?: return@runCatching null
                val make = exif.getAttribute(ExifInterface.TAG_MAKE)
                val model = exif.getAttribute(ExifInterface.TAG_MODEL)
                val camera = listOfNotNull(make, model).joinToString(" ").ifEmpty { null }
                val latLng = exif.latLong?.let { it[0] to it[1] }
                ExifInfo(
                    camera = camera,
                    aperture = exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" },
                    iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY),
                    exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.let { "${it}s" },
                    focal = exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH),
                    dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                    latLng = latLng
                )
            }.getOrNull()
        }

    data class VideoInfo(val codec: String?, val width: Int, val height: Int, val bitrateKbps: Long)

    private fun videoCodec(context: Context, item: MediaItem): String? {
        val ex = android.media.MediaExtractor()
        return try {
            if (item.filePath != null) ex.setDataSource(item.filePath)
            else ex.setDataSource(context, item.uri, null)
            var codec: String? = null
            for (i in 0 until ex.trackCount) {
                val mime = ex.getTrackFormat(i).getString(android.media.MediaFormat.KEY_MIME)
                if (mime != null && mime.startsWith("video/")) { codec = mime; break }
            }
            codec
        } catch (e: Exception) {
            null
        } finally {
            runCatching { ex.release() }
        }
    }

    suspend fun readVideoInfo(context: Context, item: MediaItem): VideoInfo? =
        withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                if (item.filePath != null) r.setDataSource(item.filePath)
                else r.setDataSource(context, item.uri)
                VideoInfo(
                    codec = videoCodec(context, item),
                    width = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                        ?.toIntOrNull() ?: item.width,
                    height = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                        ?.toIntOrNull() ?: item.height,
                    bitrateKbps = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                        ?.toLongOrNull() ?: 0) / 1000
                )
            } catch (e: Exception) {
                null
            } finally {
                runCatching { r.release() }
            }
        }

    /**
     * Motion photo support (best effort): Samsung Motion Photos and Google
     * Motion Photos embed an MP4 after the JPEG data. Detect by scanning for
     * the MP4 ftyp box near the end of the file.
     */
    /** Cached motion video for [item], or null (no extraction performed). */
    fun motionCacheFile(context: Context, item: MediaItem): File? {
        val f = File(context.cacheDir, "motion_${item.id}.mp4")
        return if (f.exists() && f.length() > 0) f else null
    }

    private fun pruneMotionCache(context: Context) {
        runCatching {
            val files = context.cacheDir.listFiles { f ->
                f.name.startsWith("motion_") && f.name.endsWith(".mp4")
            }?.sortedByDescending { it.lastModified() } ?: return
            var keptBytes = 0L
            files.forEachIndexed { idx, f ->
                keptBytes += f.length()
                if (idx >= 20 || keptBytes > 200L * 1024 * 1024) f.delete()
            }
        }
    }

    /**
     * M18: cache-first, tail-only scan. The embedded MP4 lives at the end
     * of the file, so only the last [TAIL_BYTES] are read to locate the
     * ftyp box, then the video bytes are streamed out — the whole photo
     * is never loaded into memory. A `.none` marker negative-caches
     * non-motion photos so they are not rescanned.
     */
    suspend fun extractMotionVideo(context: Context, item: MediaItem): File? =
        withContext(Dispatchers.IO) {
            if (item.isVideo) return@withContext null
            motionCacheFile(context, item)?.let { return@withContext it }
            val noneMarker = File(context.cacheDir, "motion_${item.id}.none")
            if (noneMarker.exists()) return@withContext null
            runCatching {
                val tailBytes = 16 * 1024 * 1024
                // Open a seekable channel over the photo.
                val channel: java.nio.channels.FileChannel
                val closer: () -> Unit
                val direct = item.filePath?.let { File(it) }?.takeIf { it.exists() }
                if (direct != null) {
                    val raf = java.io.RandomAccessFile(direct, "r")
                    channel = raf.channel
                    closer = { runCatching { raf.close() } }
                } else {
                    val pfd = context.contentResolver.openFileDescriptor(item.uri, "r")
                        ?: return@runCatching null
                    val fis = java.io.FileInputStream(pfd.fileDescriptor)
                    channel = fis.channel
                    closer = { runCatching { fis.close() }; runCatching { pfd.close() } }
                }
                try {
                    val total = channel.size()
                    if (total < 1024) {
                        noneMarker.createNewFile()
                        return@runCatching null
                    }
                    val tailLen = minOf(total, tailBytes.toLong()).toInt()
                    val tailStart = total - tailLen
                    val buf = java.nio.ByteBuffer.allocate(tailLen)
                    channel.position(tailStart)
                    while (buf.hasRemaining() && channel.read(buf) >= 0) { /* fill */ }
                    val bytes = buf.array()
                    var found = -1
                    var i = tailLen - 8
                    while (i > 4) {
                        if (bytes[i] == 'f'.code.toByte() && bytes[i + 1] == 't'.code.toByte() &&
                            bytes[i + 2] == 'y'.code.toByte() && bytes[i + 3] == 'p'.code.toByte()
                        ) {
                            found = i - 4
                            break
                        }
                        i--
                    }
                    if (found <= 0) {
                        noneMarker.createNewFile()
                        return@runCatching null
                    }
                    val out = File(context.cacheDir, "motion_${item.id}.mp4")
                    val videoStart = tailStart + found
                    java.io.FileOutputStream(out).channel.use { outCh ->
                        channel.position(videoStart)
                        channel.transferTo(videoStart, total - videoStart, outCh)
                    }
                    // Sanity: must be probe-able as video
                    val r = MediaMetadataRetriever()
                    val ok = try {
                        r.setDataSource(out.absolutePath)
                        (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0) > 0
                    } catch (e: Exception) {
                        false
                    } finally {
                        runCatching { r.release() }
                    }
                    if (ok) {
                        pruneMotionCache(context)
                        out
                    } else {
                        out.delete()
                        noneMarker.createNewFile()
                        null
                    }
                } finally {
                    closer()
                }
            }.getOrNull()
        }

    /** Capture the current frame of a video and save it as a photo. */
    suspend fun captureFrame(context: Context, item: MediaItem, positionMs: Long): Uri? =
        withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                if (item.filePath != null) r.setDataSource(item.filePath)
                else r.setDataSource(context, item.uri)
                val bmp = r.getFrameAtTime(
                    positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: return@withContext null
                saveBitmapCopy(context, bmp, item.name.substringBeforeLast('.') + "_frame")
            } catch (e: Exception) {
                null
            } finally {
                runCatching { r.release() }
            }
        }

    /**
     * Trim a video to [startMs, endMs] and save the result as a new video via
     * Media3 Transformer. Returns the new Uri or null on failure.
     */
    suspend fun trimVideo(
        context: Context,
        item: MediaItem,
        startMs: Long,
        endMs: Long,
        onProgress: (Float) -> Unit = {}
    ): Uri? {
        val outFile = File(
            context.cacheDir, "trim_${System.currentTimeMillis()}.mp4"
        )
        return try {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Unit> { cont ->
                    val mediaItem = androidx.media3.common.MediaItem.Builder()
                        .setUri(item.uri)
                        .setClippingConfiguration(
                            androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(startMs)
                                .setEndPositionMs(endMs)
                                .build()
                        )
                        .build()
                    val edited = androidx.media3.transformer.EditedMediaItem.Builder(mediaItem)
                        .build()
                    val transformer = androidx.media3.transformer.Transformer.Builder(context)
                        .addListener(object : androidx.media3.transformer.Transformer.Listener {
                            override fun onCompleted(
                                composition: androidx.media3.transformer.Composition,
                                result: androidx.media3.transformer.ExportResult
                            ) {
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(
                                composition: androidx.media3.transformer.Composition,
                                result: androidx.media3.transformer.ExportResult,
                                exception: androidx.media3.transformer.ExportException
                            ) {
                                if (cont.isActive) cont.resumeWithException(exception)
                            }
                        })
                        .build()
                    transformer.start(edited, outFile.absolutePath)
                    cont.invokeOnCancellation { runCatching { transformer.cancel() } }
                    // Poll progress on the main thread via a lightweight loop
                    val handler = android.os.Handler(android.os.Looper.getMainLooper())
                    val holder = androidx.media3.transformer.ProgressHolder()
                    fun poll() {
                        if (!cont.isActive) return
                        val state = transformer.getProgress(holder)
                        if (state == androidx.media3.transformer.Transformer.PROGRESS_STATE_AVAILABLE) {
                            onProgress(holder.progress / 100f)
                        }
                        handler.postDelayed({ poll() }, 300)
                    }
                    poll()
                }
            }
            // Publish into MediaStore
            withContext(Dispatchers.IO) {
                val name = item.name.substringBeforeLast('.') +
                    "_trim_${System.currentTimeMillis()}.mp4"
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/拉画相册/")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
                val uri = context.contentResolver.insert(
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
                ) ?: return@withContext null
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    outFile.inputStream().use { it.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                uri
            }
        } catch (e: Exception) {
            null
        } finally {
            runCatching { outFile.delete() }
        }
    }
}

/** Hidden album: bytes moved into app-private storage, metadata in JSON. */
object HiddenStore {
    data class HiddenEntry(
        val id: String,
        val name: String,
        val isVideo: Boolean,
        val hiddenAtMs: Long,
        val sizeBytes: Long,
        val originalPath: String
    ) {
        fun file(context: Context): File = File(dir(context), id)
    }

    private fun dir(context: Context): File =
        File(context.filesDir, "hidden").apply { mkdirs() }

    private fun metaFile(context: Context): File = File(dir(context), "meta.json")

    fun entries(context: Context): List<HiddenEntry> {
        val f = metaFile(context)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(f.readText())
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                HiddenEntry(
                    id = o.getString("id"),
                    name = o.getString("name"),
                    isVideo = o.getBoolean("isVideo"),
                    hiddenAtMs = o.getLong("hiddenAt"),
                    sizeBytes = o.getLong("size"),
                    originalPath = o.optString("path", "")
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun save(context: Context, entries: List<HiddenEntry>) {
        val arr = org.json.JSONArray()
        entries.forEach {
            arr.put(
                org.json.JSONObject()
                    .put("id", it.id).put("name", it.name).put("isVideo", it.isVideo)
                    .put("hiddenAt", it.hiddenAtMs).put("size", it.sizeBytes)
                    .put("path", it.originalPath)
            )
        }
        metaFile(context).writeText(arr.toString())
    }

    /**
     * Copy bytes into private storage; returns the entry so the caller can
     * roll back with [rollbackHide] if deleting the original is cancelled
     * (L9). Caller deletes/trashes the original after.
     */
    suspend fun hide(context: Context, item: MediaItem): HiddenEntry? =
        withContext(Dispatchers.IO) {
            runCatching {
                val id = "h${System.currentTimeMillis()}_${item.id}"
                val target = File(dir(context), id)
                val input = context.contentResolver.openInputStream(item.uri)
                    ?: return@runCatching null
                input.use { ins -> FileOutputStream(target).use { ins.copyTo(it) } }
                val entry = HiddenEntry(
                    id = id,
                    name = item.name,
                    isVideo = item.isVideo,
                    hiddenAtMs = System.currentTimeMillis(),
                    sizeBytes = target.length(),
                    originalPath = item.relativePath
                )
                save(context, entries(context) + entry)
                entry
            }.getOrNull()
        }

    /** Undo a [hide] whose original-deletion consent was cancelled. */
    suspend fun rollbackHide(context: Context, entry: HiddenEntry) {
        withContext(Dispatchers.IO) { deleteForever(context, entry) }
    }

    /** Restore a hidden entry back into MediaStore (Pictures/拉画相册恢复 or Movies). */
    suspend fun restore(context: Context, entry: HiddenEntry): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val src = entry.file(context)
                if (!src.exists()) return@runCatching false
                val ext = entry.name.substringAfterLast('.', "").lowercase()
                val mime = android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(ext)
                    ?: if (entry.isVideo) "video/mp4" else "image/jpeg"
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, entry.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    if (Build.VERSION.SDK_INT >= 29) {
                        put(
                            MediaStore.MediaColumns.RELATIVE_PATH,
                            entry.originalPath.ifEmpty {
                                if (entry.isVideo) "Movies/" else "Pictures/"
                            }
                        )
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }
                val collection = if (entry.isVideo) {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val uri = context.contentResolver.insert(collection, values)
                    ?: return@runCatching false
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    src.inputStream().use { it.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                src.delete()
                save(context, entries(context).filter { it.id != entry.id })
                true
            }.getOrDefault(false)
        }

    fun deleteForever(context: Context, entry: HiddenEntry) {
        runCatching { entry.file(context).delete() }
        save(context, entries(context).filter { it.id != entry.id })
    }
}
