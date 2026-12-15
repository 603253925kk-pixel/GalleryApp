package com.cjy.gallery.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import androidx.exifinterface.media.ExifInterface
import coil.decode.DataSource
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.request.Options
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

/**
 * Camera-RAW / TIFF preview extraction: BitmapFactory cannot decode
 * CR2/NEF/ARW/ORF/RW2/DNG, but every such file embeds a JPEG preview.
 * ExifInterface reads it when present; otherwise we scan for the
 * largest embedded JPEG stream (SOI..EOI) in the file.
 */
object RawPreview {

    fun dimensions(file: File): Pair<Int, Int>? {
        val bmp = extractBitmap(file, maxDim = 64) ?: return null
        val d = bmp.width to bmp.height
        bmp.recycle()
        return if (d.first > 0 && d.second > 0) d else null
    }

    fun extractBitmap(file: File, maxDim: Int = 2048): Bitmap? {
        // 1) EXIF embedded thumbnail (fast path for DNG/NEF/ARW).
        runCatching {
            FileInputStream(file).use { input ->
                val exif = ExifInterface(input)
                exif.thumbnailBitmap?.let { return downscale(it, maxDim) }
                exif.thumbnailBytes?.let { bytes ->
                    decodeBounded(bytes, maxDim)?.let { return it }
                }
            }
        }
        // 2) Scan for embedded JPEG streams; take the largest decodable.
        return runCatching {
            val bytes = findLargestEmbeddedJpeg(file) ?: return null
            decodeBounded(bytes, maxDim)
        }.getOrNull()
    }

    fun extractBitmap(input: InputStream, maxDim: Int = 2048): Bitmap? {
        val bytes = runCatching { input.readBytes() }.getOrNull() ?: return null
        runCatching {
            val exif = ExifInterface(bytes.inputStream())
            exif.thumbnailBitmap?.let { return downscale(it, maxDim) }
            exif.thumbnailBytes?.let { b -> decodeBounded(b, maxDim)?.let { return it } }
        }
        val jpeg = findLargestEmbeddedJpeg(bytes) ?: return null
        return decodeBounded(jpeg, maxDim)
    }

    private fun downscale(bmp: Bitmap, maxDim: Int): Bitmap {
        val maxSide = maxOf(bmp.width, bmp.height)
        if (maxSide <= maxDim) return bmp
        val scale = maxDim.toFloat() / maxSide
        val out = Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * scale).toInt().coerceAtLeast(1),
            (bmp.height * scale).toInt().coerceAtLeast(1),
            true
        )
        if (out !== bmp) bmp.recycle()
        return out
    }

    private fun decodeBounded(bytes: ByteArray, maxDim: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
    }

    private fun findLargestEmbeddedJpeg(file: File): ByteArray? {
        // Cap the scan at 64MB; previews live near the start for most RAWs.
        val cap = minOf(file.length(), 64L * 1024 * 1024).toInt()
        if (cap <= 0) return null
        val data = ByteArray(cap)
        FileInputStream(file).use { input ->
            var read = 0
            while (read < cap) {
                val n = input.read(data, read, cap - read)
                if (n < 0) break
                read += n
            }
        }
        return findLargestEmbeddedJpeg(data)
    }

    private fun findLargestEmbeddedJpeg(data: ByteArray): ByteArray? {
        var bestStart = -1
        var bestEnd = -1
        var i = 0
        while (i < data.size - 1) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte()) {
                // Find matching EOI (FF D9), skipping FF 00 escapes loosely:
                // previews are baseline JPEGs; a simple scan is adequate.
                var j = i + 2
                var end = -1
                while (j < data.size - 1) {
                    if (data[j] == 0xFF.toByte() && data[j + 1] == 0xD9.toByte()) {
                        end = j + 2
                        break
                    }
                    j++
                }
                if (end > i) {
                    if (end - i > bestEnd - bestStart) {
                        bestStart = i
                        bestEnd = end
                    }
                    i = end
                    continue
                }
            }
            i++
        }
        if (bestStart < 0 || bestEnd - bestStart < 1024) return null
        return data.copyOfRange(bestStart, bestEnd)
    }
}

/** Coil fetcher: RAW/TIFF uris decode via their embedded JPEG preview. */
class RawPreviewFetcher(
    private val data: android.net.Uri,
    private val options: Options
) : Fetcher {

    override suspend fun fetch(): FetchResult? {
        val context = options.context
        val maxDim = maxOf(options.size.width.pxOrElse { 1024 }, options.size.height.pxOrElse { 1024 })
            .coerceIn(64, 4096)
        val bmp = if (data.scheme == "file") {
            val path = data.path ?: return null
            RawPreview.extractBitmap(File(path), maxDim)
        } else {
            context.contentResolver.openInputStream(data)?.use { input ->
                RawPreview.extractBitmap(input, maxDim)
            }
        } ?: return null
        return DrawableResult(
            drawable = BitmapDrawable(context.resources, bmp),
            isSampled = false,
            dataSource = DataSource.DISK
        )
    }

    class Factory : Fetcher.Factory<android.net.Uri> {
        override fun create(data: android.net.Uri, options: Options, imageLoader: coil.ImageLoader): Fetcher? {
            val ext = FormatSupport.extOf(data.toString().substringBefore('?'))
            val type = runCatching {
                options.context.contentResolver.getType(data)
            }.getOrNull()
            val isRaw = ext in FormatSupport.rawImageExts ||
                ext in setOf("tiff", "tif") ||
                type?.startsWith("image/x-") == true ||
                type == "image/tiff"
            return if (isRaw) RawPreviewFetcher(data, options) else null
        }
    }

    private fun coil.size.Dimension.pxOrElse(fallback: () -> Int): Int =
        (this as? coil.size.Dimension.Pixels)?.px ?: fallback()
}
