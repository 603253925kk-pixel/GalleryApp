package com.cjy.gallery.data

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.math.min

/**
 * Minimal GIF89a encoder: median-cut quantization to 256 colors,
 * LZW compression, NETSCAPE2.0 infinite loop, per-frame delays.
 * No external dependencies.
 *
 * Usage: create with an [OutputStream], [addFrame] for each frame,
 * then [finish]. [finish] flushes but does not close the stream.
 * All frames are forced to the first frame's size (scaled if needed).
 */
class GifEncoder(private val out: OutputStream) {

    private var width = 0
    private var height = 0
    private var started = false
    private var finished = false
    private var frameCount = 0

    fun addFrame(bitmap: Bitmap, delayMs: Int) {
        check(!finished) { "GifEncoder already finished" }
        val frame = if (!started) {
            width = bitmap.width
            height = bitmap.height
            writeHeader()
            started = true
            bitmap
        } else if (bitmap.width == width && bitmap.height == height) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, width, height, true)
        }
        try {
            writeFrame(frame, delayMs)
            frameCount++
        } finally {
            if (frame !== bitmap) runCatching { frame.recycle() }
        }
    }

    fun finish() {
        if (finished) return
        finished = true
        if (started) out.write(0x3B) // GIF trailer
        out.flush()
    }

    val framesWritten: Int get() = frameCount

    // ---- header -------------------------------------------------------------

    private fun writeHeader() {
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width)
        writeShort(height)
        out.write(0x70) // no global color table, 8-bit color resolution
        out.write(0) // background color index
        out.write(0) // pixel aspect ratio
        // NETSCAPE2.0 looping extension (loop forever)
        out.write(0x21)
        out.write(0xFF)
        out.write(11)
        out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
        out.write(3)
        out.write(1)
        writeShort(0) // 0 = loop forever
        out.write(0)
    }

    private fun writeShort(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    // ---- frame --------------------------------------------------------------

    private fun writeFrame(bitmap: Bitmap, delayMs: Int) {
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val palette = medianCut(pixels, 256)
        val indices = mapToPalette(pixels, palette)

        // Graphic Control Extension
        val delayCs = (delayMs / 10).coerceIn(2, 65535)
        out.write(0x21)
        out.write(0xF9)
        out.write(4)
        out.write(0) // no transparency, no disposal
        writeShort(delayCs)
        out.write(0) // transparent color index (unused)
        out.write(0) // block terminator

        // Image descriptor with local color table (256 entries)
        out.write(0x2C)
        writeShort(0)
        writeShort(0)
        writeShort(width)
        writeShort(height)
        out.write(0x87) // local color table, 256 entries
        for (i in 0 until 256) {
            val c = if (i < palette.size) palette[i] else 0
            out.write((c shr 16) and 0xFF)
            out.write((c shr 8) and 0xFF)
            out.write(c and 0xFF)
        }

        // LZW-compressed image data
        out.write(8) // minimum code size
        val compressed = lzwCompress(indices)
        var offset = 0
        while (offset < compressed.size) {
            val chunk = min(255, compressed.size - offset)
            out.write(chunk)
            out.write(compressed, offset, chunk)
            offset += chunk
        }
        out.write(0) // block terminator
    }

    // ---- median-cut quantization ---------------------------------------------

    private class ColorBox(val colors: IntArray) {
        fun channelRange(): IntArray {
            var rMin = 255; var rMax = 0
            var gMin = 255; var gMax = 0
            var bMin = 255; var bMax = 0
            for (c in colors) {
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r < rMin) rMin = r; if (r > rMax) rMax = r
                if (g < gMin) gMin = g; if (g > gMax) gMax = g
                if (b < bMin) bMin = b; if (b > bMax) bMax = b
            }
            return intArrayOf(rMax - rMin, gMax - gMin, bMax - bMin)
        }

        fun average(): Int {
            var r = 0L; var g = 0L; var b = 0L
            for (c in colors) {
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
            }
            val n = colors.size.coerceAtLeast(1)
            return ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
        }
    }

    private fun medianCut(pixels: IntArray, maxColors: Int): IntArray {
        // Sample for speed on large frames; composite alpha onto white.
        val stride = if (pixels.size > 65_536) pixels.size / 65_536 + 1 else 1
        val samples = ArrayList<Int>(min(pixels.size, 65_536))
        var i = 0
        while (i < pixels.size) {
            samples.add(rgbOf(pixels[i]))
            i += stride
        }
        if (samples.isEmpty()) return intArrayOf(0)

        val boxes = mutableListOf(ColorBox(samples.toIntArray()))
        while (boxes.size < maxColors) {
            // Split the box with the widest channel range (and >1 color).
            var splitIdx = -1
            var bestRange = 0
            var bestChannel = 0
            for ((idx, box) in boxes.withIndex()) {
                if (box.colors.size < 2) continue
                val ranges = box.channelRange()
                val ch = ranges.indices.maxByOrNull { ranges[it] } ?: 0
                if (ranges[ch] > bestRange) {
                    bestRange = ranges[ch]
                    bestChannel = ch
                    splitIdx = idx
                }
            }
            if (splitIdx < 0 || bestRange == 0) break
            val box = boxes.removeAt(splitIdx)
            val shift = when (bestChannel) { 0 -> 16; 1 -> 8; else -> 0 }
            val sorted = box.colors.sortedBy { (it shr shift) and 0xFF }.toIntArray()
            val mid = sorted.size / 2
            boxes.add(ColorBox(sorted.copyOfRange(0, mid)))
            boxes.add(ColorBox(sorted.copyOfRange(mid, sorted.size)))
        }
        return IntArray(boxes.size) { boxes[it].average() }
    }

    /** Map pixels to palette indices via a 15-bit nearest-color cache. */
    private fun mapToPalette(pixels: IntArray, palette: IntArray): ByteArray {
        val cache = IntArray(32 * 32 * 32) { -1 }
        val outIdx = ByteArray(pixels.size)
        for (i in pixels.indices) {
            val rgb = rgbOf(pixels[i])
            val key = (((rgb shr 16) and 0xF8) shl 7) or
                (((rgb shr 8) and 0xF8) shl 2) or
                ((rgb and 0xF8) shr 3)
            var idx = cache[key]
            if (idx < 0) {
                idx = nearestIndex(rgb, palette)
                cache[key] = idx
            }
            outIdx[i] = idx.toByte()
        }
        return outIdx
    }

    private fun nearestIndex(rgb: Int, palette: IntArray): Int {
        val r = (rgb shr 16) and 0xFF
        val g = (rgb shr 8) and 0xFF
        val b = rgb and 0xFF
        var best = 0
        var bestDist = Int.MAX_VALUE
        for (i in palette.indices) {
            val p = palette[i]
            val dr = r - ((p shr 16) and 0xFF)
            val dg = g - ((p shr 8) and 0xFF)
            val db = b - (p and 0xFF)
            val dist = dr * dr + dg * dg + db * db
            if (dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return best
    }

    private fun rgbOf(argb: Int): Int {
        val a = Color.alpha(argb)
        val r = Color.red(argb)
        val g = Color.green(argb)
        val b = Color.blue(argb)
        if (a >= 255) return (r shl 16) or (g shl 8) or b
        // Composite translucent pixels onto white.
        val inv = 255 - a
        val rr = (r * a + 255 * inv) / 255
        val gg = (g * a + 255 * inv) / 255
        val bb = (b * a + 255 * inv) / 255
        return (rr shl 16) or (gg shl 8) or bb
    }

    // ---- GIF LZW --------------------------------------------------------------

    private fun lzwCompress(indices: ByteArray): ByteArray {
        val clearCode = 256
        val eoiCode = 257
        val out = ByteArrayOutputStream()
        var bitBuffer = 0
        var bitCount = 0

        fun emit(code: Int, codeSize: Int) {
            bitBuffer = bitBuffer or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                out.write(bitBuffer and 0xFF)
                bitBuffer = bitBuffer shr 8
                bitCount -= 8
            }
        }

        var codeSize = 9
        var nextCode = eoiCode + 1
        val dict = HashMap<Int, Int>(8192)
        emit(clearCode, codeSize)
        if (indices.isEmpty()) {
            emit(eoiCode, codeSize)
            if (bitCount > 0) out.write(bitBuffer and 0xFF)
            return out.toByteArray()
        }
        var prefix = indices[0].toInt() and 0xFF
        for (i in 1 until indices.size) {
            val k = indices[i].toInt() and 0xFF
            val key = (prefix shl 8) or k
            val existing = dict[key]
            if (existing != null) {
                prefix = existing
            } else {
                emit(prefix, codeSize)
                if (nextCode < 4096) {
                    dict[key] = nextCode++
                    if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                } else {
                    emit(clearCode, codeSize)
                    dict.clear()
                    codeSize = 9
                    nextCode = eoiCode + 1
                }
                prefix = k
            }
        }
        emit(prefix, codeSize)
        emit(eoiCode, codeSize)
        if (bitCount > 0) out.write(bitBuffer and 0xFF)
        return out.toByteArray()
    }
}
