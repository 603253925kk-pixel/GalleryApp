package com.cjy.gallery.data

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Privacy-safe sharing: prepares a shareable copy of a media item in
 * cacheDir/share with EXIF/location stripped (by re-encoding), optional
 * downscaling, face mosaicking (ML Kit) and a text watermark.
 *
 * Notes:
 * - Re-encoding a photo to JPEG inherently drops all EXIF (including GPS),
 *   so [Options.stripExif] only matters for the fast path: when stripExif is
 *   false and no other processing is requested, the original bytes are copied
 *   verbatim (EXIF preserved, no quality loss). If any processing is needed
 *   (resize/mosaic/watermark/strip), the photo is re-encoded and EXIF is gone.
 * - Videos are copied as-is; stripping metadata from video containers is out
 *   of scope (the UI tells the user).
 */
object SharePrivacy {

    data class Options(
        val stripExif: Boolean = true,
        /** Long-edge cap in px; null = original size (still capped at [MAX_DIM]). */
        val maxDim: Int? = null,
        val quality: Int = 92,
        val mosaicFaces: Boolean = false,
        val watermark: String? = null
    )

    private const val MAX_DIM = 8192

    /**
     * Prepare a shareable copy of [item] and return its FileProvider Uri.
     * Heavy work runs on IO. The returned file lives in cacheDir/share and
     * may be reclaimed by the system at any time — share it promptly.
     */
    suspend fun prepare(context: Context, item: MediaItem, options: Options): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "share").apply { mkdirs() }
                val outFile = if (item.isVideo) {
                    copyOriginal(context, item, dir, keepExtension = true)
                } else {
                    preparePhoto(context, item, options, dir)
                }
                FileProvider.getUriForFile(
                    context, "${context.packageName}.fileprovider", outFile
                )
            }
        }

    /** ACTION_SEND intent for [uri]; wrap with Intent.createChooser for UI. */
    fun shareIntent(context: Context, uri: Uri, mime: String): Intent =
        Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            // ClipData carries the read grant to the receiving app (mirrors MediaOps).
            clipData = android.content.ClipData.newUri(context.contentResolver, "media", uri)
        }

    // ------------------------------------------------------------------ photos

    private suspend fun preparePhoto(
        context: Context,
        item: MediaItem,
        options: Options,
        dir: File
    ): File {
        val watermark = options.watermark?.trim()?.takeIf { it.isNotEmpty() }
        val needsProcessing = options.stripExif || options.maxDim != null ||
            options.mosaicFaces || watermark != null
        if (!needsProcessing) {
            // Fast path: keep original bytes (and EXIF) untouched.
            return copyOriginal(context, item, dir, keepExtension = true)
        }

        val targetDim = options.maxDim?.coerceIn(64, MAX_DIM) ?: MAX_DIM
        var bitmap = decodeOriented(context, item, targetDim)
            ?: error("无法读取图片")
        try {
            // Exact downscale when a preset smaller than the decoded size is set.
            val maxDim = options.maxDim
            if (maxDim != null && max(bitmap.width, bitmap.height) > maxDim) {
                val scale = maxDim.toFloat() / max(bitmap.width, bitmap.height)
                val scaled = Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).roundToInt().coerceAtLeast(1),
                    (bitmap.height * scale).roundToInt().coerceAtLeast(1),
                    true
                )
                if (scaled !== bitmap) bitmap.recycle()
                bitmap = scaled
            }

            if (options.mosaicFaces) {
                bitmap = mosaicFaces(bitmap)
            }
            if (watermark != null) {
                bitmap = drawWatermark(bitmap, watermark)
            }

            val out = File(dir, "${safeBaseName(item.name)}_share.jpg")
            FileOutputStream(out).use { fos ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, options.quality.coerceIn(1, 100), fos)) {
                    error("图片编码失败")
                }
            }
            return out
        } finally {
            bitmap.recycle()
        }
    }

    /** Sampled decode (long edge <= [maxDim]) with EXIF orientation applied. */
    private fun decodeOriented(context: Context, item: MediaItem, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = context.contentResolver.openInputStream(item.uri) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val raw = context.contentResolver.openInputStream(item.uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null

        // Apply EXIF orientation so shared copies are never sideways.
        val orientation = runCatching {
            context.contentResolver.openInputStream(item.uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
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
        val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        if (rotated !== raw) raw.recycle()
        return rotated
    }

    /** Pixelate every detected face. Returns [src] unchanged when no face is found. */
    private suspend fun mosaicFaces(src: Bitmap): Bitmap {
        val faces = detectFaces(src)
        if (faces.isEmpty()) return src
        val out = src.copy(Bitmap.Config.ARGB_8888, true) ?: return src
        val canvas = Canvas(out)
        val paint = Paint().apply { isFilterBitmap = false }
        for (box in faces) {
            // Expand slightly so hairline/chin edges are covered too.
            val padX = (box.width() * 0.12f).roundToInt()
            val padY = (box.height() * 0.12f).roundToInt()
            val left = (box.left - padX).coerceIn(0, out.width - 1)
            val top = (box.top - padY).coerceIn(0, out.height - 1)
            val right = (box.right + padX).coerceIn(left + 1, out.width)
            val bottom = (box.bottom + padY).coerceIn(top + 1, out.height)
            val w = right - left
            val h = bottom - top
            // Downscale to a handful of blocks, then draw back up unfiltered.
            val blocksX = (w / 14).coerceIn(4, 24)
            val blocksY = (h / 14).coerceIn(4, 24)
            val crop = Bitmap.createBitmap(out, left, top, w, h)
            val tiny = Bitmap.createScaledBitmap(crop, blocksX, blocksY, true)
            if (tiny !== crop) crop.recycle()
            canvas.drawBitmap(tiny, null, Rect(left, top, right, bottom), paint)
            tiny.recycle()
        }
        if (out !== src) src.recycle()
        return out
    }

    private suspend fun detectFaces(bitmap: Bitmap): List<Rect> {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .build()
        val detector = FaceDetection.getClient(options)
        return try {
            suspendCancellableCoroutine { cont ->
                detector.process(InputImage.fromBitmap(bitmap, 0))
                    .addOnSuccessListener { faces ->
                        if (cont.isActive) cont.resume(faces.map { it.boundingBox })
                    }
                    .addOnFailureListener { e ->
                        if (cont.isActive) cont.resumeWithException(e)
                    }
            }
        } finally {
            runCatching { detector.close() }
        }
    }

    /** Draw [text] at the bottom-right corner, white bold with a soft shadow. */
    private fun drawWatermark(src: Bitmap, text: String): Bitmap {
        val out = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true) ?: return src
        val canvas = Canvas(out)
        val minDim = minOf(out.width, out.height).toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textSize = (minDim / 26f).coerceIn(14f, 120f)
            setShadowLayer(textSize * 0.18f, 0f, textSize * 0.06f, 0x99000000.toInt())
        }
        // Shrink to fit if the text is wider than 80% of the image.
        val maxTextWidth = out.width * 0.8f
        val measured = paint.measureText(text)
        if (measured > maxTextWidth && measured > 0f) {
            paint.textSize *= maxTextWidth / measured
        }
        val padding = paint.textSize * 0.7f
        val x = out.width - padding - paint.measureText(text)
        val y = out.height - padding
        canvas.drawText(text, x, y, paint)
        if (out !== src) src.recycle()
        return out
    }

    // ------------------------------------------------------------------ common

    private fun copyOriginal(
        context: Context,
        item: MediaItem,
        dir: File,
        keepExtension: Boolean
    ): File {
        val ext = if (keepExtension) {
            item.name.substringAfterLast('.', "").lowercase()
                .takeIf { it.isNotEmpty() && it.length <= 5 }
                ?.let { ".$it" } ?: ""
        } else ""
        val out = File(dir, "${safeBaseName(item.name)}_share$ext")
        val input = context.contentResolver.openInputStream(item.uri)
            ?: error("无法读取文件")
        input.use { ins -> FileOutputStream(out).use { ins.copyTo(it) } }
        if (out.length() == 0L) error("文件为空")
        return out
    }

    private fun safeBaseName(name: String): String =
        name.substringBeforeLast('.')
            .replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_")
            .ifEmpty { "media" }
}
