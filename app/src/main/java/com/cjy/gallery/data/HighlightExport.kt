package com.cjy.gallery.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Highlight exports built on Media3 Transformer (same pattern as
 * [MediaOps.trimVideo]): clip export, multi-segment highlight reel,
 * and GIF export via [GifEncoder].
 */
object HighlightExport {

    private const val MAX_GIF_FRAMES = 300

    /** Export [startMs, endMs] of [item] to Movies/拉画相册. */
    suspend fun exportClip(
        context: Context,
        item: MediaItem,
        startMs: Long,
        endMs: Long
    ): Result<Uri> {
        val range = clampRange(item, startMs, endMs)
            ?: return Result.failure(IllegalArgumentException("无效的导出区间"))
        val outFile = File(context.cacheDir, "clip_${System.currentTimeMillis()}.mp4")
        return try {
            runTransform(context, outFile) { transformer ->
                transformer.start(editedClip(item, range.first, range.last + 1), outFile.absolutePath)
            }
            val name = "${baseName(item)}_片段_${range.first / 1000}s.mp4"
            publishVideo(context, outFile, name)
                ?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("保存到相册失败"))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { outFile.delete() }
        }
    }

    /**
     * Concatenate [segments] into one highlight reel via a Transformer
     * Composition. Note: composition export can be fragile when segments
     * disagree on format/track layout; on any composition failure this
     * falls back to exporting the longest single segment instead.
     */
    suspend fun exportHighlightReel(
        context: Context,
        item: MediaItem,
        segments: List<LongRange>
    ): Result<Uri> {
        val valid = segments.mapNotNull { clampRange(item, it.first, it.last + 1) }
        if (valid.isEmpty()) {
            return Result.failure(IllegalArgumentException("没有可导出的精彩片段"))
        }
        if (valid.size == 1) {
            val only = valid.first()
            return exportClip(context, item, only.first, only.last + 1)
        }
        val outFile = File(context.cacheDir, "reel_${System.currentTimeMillis()}.mp4")
        return try {
            runTransform(context, outFile) { transformer ->
                val editedItems = valid.map { editedClip(item, it.first, it.last + 1) }
                val sequence = androidx.media3.transformer.EditedMediaItemSequence
                    .Builder(editedItems).build()
                val composition = androidx.media3.transformer.Composition
                    .Builder(listOf(sequence)).build()
                transformer.start(composition, outFile.absolutePath)
            }
            val name = "${baseName(item)}_精彩集锦_${System.currentTimeMillis() / 1000}.mp4"
            publishVideo(context, outFile, name)
                ?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("保存到相册失败"))
        } catch (e: Exception) {
            // Fallback: composition proved too fragile for this source;
            // export the longest segment so the user still gets a result.
            runCatching { outFile.delete() }
            val longest = valid.maxByOrNull { it.last - it.first } ?: valid.first()
            exportClip(context, item, longest.first, longest.last + 1)
        } finally {
            runCatching { outFile.delete() }
        }
    }

    /** Export [startMs, endMs] as an animated GIF to Pictures/拉画相册. */
    suspend fun exportGif(
        context: Context,
        item: MediaItem,
        startMs: Long,
        endMs: Long,
        fps: Int = 10,
        maxWidth: Int = 480
    ): Result<Uri> = withContext(Dispatchers.IO) {
        val range = clampRange(item, startMs, endMs)
            ?: return@withContext Result.failure(
                IllegalArgumentException("无效的导出区间")
            )
        val safeFps = fps.coerceIn(1, 30)
        val tmp = File(context.cacheDir, "gif_${System.currentTimeMillis()}.gif")
        try {
            val retriever = Chapters.openRetriever(context, item)
                ?: return@withContext Result.failure(
                    IllegalStateException("无法打开视频")
                )
            var frames = 0
            try {
                val durationMs = range.last + 1 - range.first
                val frameCount = minOf(
                    MAX_GIF_FRAMES,
                    ((durationMs * safeFps) / 1000).toInt().coerceAtLeast(1)
                )
                val delayMs = 1000 / safeFps
                FileOutputStream(tmp).use { fos ->
                    val encoder = GifEncoder(fos)
                    for (i in 0 until frameCount) {
                        val t = range.first + i * 1000L / safeFps
                        val raw = Chapters.frameAtMs(retriever, t) ?: continue
                        try {
                            val scaled = scaleToWidth(raw, maxWidth)
                            try {
                                encoder.addFrame(scaled, delayMs)
                                frames++
                            } finally {
                                if (scaled !== raw) runCatching { scaled.recycle() }
                            }
                        } finally {
                            runCatching { raw.recycle() }
                        }
                    }
                    encoder.finish()
                }
            } finally {
                runCatching { retriever.release() }
            }
            if (frames == 0 || !tmp.exists() || tmp.length() == 0L) {
                return@withContext Result.failure(IllegalStateException("未能提取视频帧"))
            }
            val name = "${baseName(item)}_片段_${range.first / 1000}s.gif"
            publishGif(context, tmp, name)
                ?.let { Result.success(it) }
                ?: Result.failure(IllegalStateException("保存到相册失败"))
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            runCatching { tmp.delete() }
        }
    }

    /**
     * Suggest up to 5 highlight segments: 8s from chapter starts,
     * spread across the whole duration. Without chapters, segments are
     * spread evenly over the video.
     */
    fun suggestHighlightSegments(
        chapters: List<Chapters.Chapter>,
        durationMs: Long
    ): List<LongRange> {
        if (durationMs <= 0) return emptyList()
        val segmentLen = 8_000L
        val starts: List<Long> = if (chapters.isNotEmpty()) {
            val sorted = chapters.sortedBy { it.startMs }
            if (sorted.size <= 5) {
                sorted.map { it.startMs }
            } else {
                // Evenly pick 5 chapter starts across the list.
                (0 until 5).map { i ->
                    sorted[(i * (sorted.size - 1)) / 4].startMs
                }.distinct()
            }
        } else {
            val count = minOf(5, (durationMs / segmentLen).toInt().coerceAtLeast(1))
            (0 until count).map { i -> durationMs * i / count }
        }
        return starts.mapNotNull { start ->
            val endExclusive = minOf(start + segmentLen, durationMs)
            val chapterEnd = chapters.firstOrNull { it.startMs == start }?.endMs
            val end = minOf(endExclusive, chapterEnd ?: endExclusive)
            if (end - start >= 1_000) start until end else null
        }
    }

    // ---- helpers --------------------------------------------------------------

    private fun baseName(item: MediaItem): String =
        item.name.substringBeforeLast('.').replace(Regex("[/\\\\]"), "_")
            .ifEmpty { "视频" }

    /** Clamp to [0, duration]; returns an inclusive range or null if empty. */
    private fun clampRange(item: MediaItem, startMs: Long, endMs: Long): LongRange? {
        val duration = item.durationMs
        val start = startMs.coerceAtLeast(0)
        val endExclusive = if (duration > 0) minOf(endMs, duration) else endMs
        if (endExclusive <= start) return null
        return start until endExclusive
    }

    private fun editedClip(
        item: MediaItem,
        startMs: Long,
        endMs: Long
    ): androidx.media3.transformer.EditedMediaItem {
        val mediaItem = androidx.media3.common.MediaItem.Builder()
            .setUri(item.uri)
            .setClippingConfiguration(
                androidx.media3.common.MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(startMs)
                    .setEndPositionMs(endMs)
                    .build()
            )
            .build()
        return androidx.media3.transformer.EditedMediaItem.Builder(mediaItem).build()
    }

    /** Run a Transformer job on the main thread, mirroring MediaOps.trimVideo. */
    private suspend fun runTransform(
        context: Context,
        outFile: File,
        start: (androidx.media3.transformer.Transformer) -> Unit
    ) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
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
                start(transformer)
                cont.invokeOnCancellation { runCatching { transformer.cancel() } }
            }
        }
        if (!outFile.exists() || outFile.length() == 0L) {
            throw IllegalStateException("导出未生成文件")
        }
    }

    private suspend fun publishVideo(context: Context, file: File, name: String): Uri? =
        withContext(Dispatchers.IO) {
            runCatching {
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
                ) ?: return@runCatching null
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    context.contentResolver.update(uri, values, null, null)
                }
                uri
            }.getOrNull()
        }

    private fun publishGif(context: Context, file: File, name: String): Uri? =
        runCatching {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/gif")
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/拉画相册/")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return@runCatching null
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { it.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            uri
        }.getOrNull()

    private fun scaleToWidth(bmp: Bitmap, maxWidth: Int): Bitmap {
        if (bmp.width <= maxWidth) return bmp
        val ratio = maxWidth.toFloat() / bmp.width
        return Bitmap.createScaledBitmap(
            bmp,
            maxWidth,
            (bmp.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
