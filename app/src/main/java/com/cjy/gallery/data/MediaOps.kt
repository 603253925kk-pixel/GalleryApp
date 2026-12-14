package com.cjy.gallery.data

import android.app.PendingIntent
import android.app.WallpaperManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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

    fun shareIntent(context: Context, items: List<MediaItem>): Intent {
        val uris = ArrayList(items.map { it.uri })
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
        }, "分享")
    }

    fun openWithIntent(item: MediaItem): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(item.uri, mimeOf(item))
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
                context.contentResolver.openInputStream(item.uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            }.getOrNull()
        }

    /** Rename via MediaStore; returns a consent PendingIntent if system requires it. */
    fun renameRequest(context: Context, item: MediaItem, newName: String): PendingIntent? {
        val clean = newName.trim().replace(Regex("[/\\\\]"), "_")
        if (clean.isEmpty()) return null
        val ext = item.name.substringAfterLast('.', "")
        val finalName = if (clean.contains('.') || ext.isEmpty()) clean else "$clean.$ext"
        return try {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, finalName)
            }
            val rows = context.contentResolver.update(item.uri, values, null, null)
            if (rows > 0) null
            else if (Build.VERSION.SDK_INT >= 30) {
                MediaStore.createWriteRequest(context.contentResolver, listOf(item.uri))
            } else null
        } catch (e: SecurityException) {
            if (Build.VERSION.SDK_INT >= 30) {
                MediaStore.createWriteRequest(context.contentResolver, listOf(item.uri))
            } else null
        }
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
                val exif = context.contentResolver.openInputStream(item.uri)?.use {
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
    suspend fun extractMotionVideo(context: Context, item: MediaItem): File? =
        withContext(Dispatchers.IO) {
            if (item.isVideo) return@withContext null
            runCatching {
                val bytes = context.contentResolver.openInputStream(item.uri)?.use {
                    it.readBytes()
                } ?: return@runCatching null
                if (bytes.size < 1024) return@runCatching null
                // Find last 'ftyp' box header: box size (4 bytes) + 'ftyp'
                var found = -1
                var i = bytes.size - 8
                while (i > 4) {
                    if (bytes[i] == 'f'.code.toByte() && bytes[i + 1] == 't'.code.toByte() &&
                        bytes[i + 2] == 'y'.code.toByte() && bytes[i + 3] == 'p'.code.toByte()
                    ) {
                        found = i - 4
                        break
                    }
                    i--
                }
                if (found <= 0) return@runCatching null
                val out = File(context.cacheDir, "motion_${item.id}.mp4")
                FileOutputStream(out).use { it.write(bytes, found, bytes.size - found) }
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
                if (ok) out else null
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

    /** Copy bytes into private storage. Caller deletes/trashes the original after. */
    suspend fun hide(context: Context, item: MediaItem): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                val id = "h${System.currentTimeMillis()}_${item.id}"
                val target = File(dir(context), id)
                val input = context.contentResolver.openInputStream(item.uri)
                    ?: return@runCatching false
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
                true
            }.getOrDefault(false)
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
