package com.cjy.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Automatic video chapters: scene-cut detection (per-frame color
 * histogram distance) merged with subtitle-gap segmentation, plus a
 * "best cover frame" picker. Results are cached on disk under
 * cacheDir/chapters/<hash of cacheKey>/ so re-opening a video is free.
 */
object Chapters {

    data class Chapter(
        val startMs: Long,
        val endMs: Long,
        val title: String,
        val thumbPath: String?
    )

    private const val SAMPLE_STEP_MS = 2_000L
    private const val HIST_THRESHOLD = 0.35
    private const val SUBTITLE_GAP_MS = 4_000L
    private const val MIN_CHAPTER_MS = 20_000L
    private const val MAX_CHAPTERS = 40
    private const val THUMB_MAX_PX = 320

    /**
     * Compute (or load cached) chapters for [item]. [cues] may be empty.
     * Returns an empty list on any failure or for non-videos.
     */
    suspend fun compute(
        context: Context,
        item: MediaItem,
        cues: List<com.cjy.gallery.subtitle.SubtitleCue>
    ): List<Chapter> = computeInternal(
        context, item,
        cues.map { SubtitleCueLike(it.startMs, it.endMs, it.translated ?: it.text) }
    )

    /** Minimal cue shape so this file does not hard-depend on the parser. */
    data class SubtitleCueLike(val startMs: Long, val endMs: Long, val text: String)

    private suspend fun computeInternal(
        context: Context,
        item: MediaItem,
        cues: List<SubtitleCueLike>
    ): List<Chapter> = withContext(Dispatchers.IO) {
        if (!item.isVideo) return@withContext emptyList()
        runCatching {
            val dir = chaptersDir(context, item)
            readCache(dir, item)?.let { return@runCatching it }

            val retriever = openRetriever(context, item) ?: return@runCatching emptyList()
            try {
                val durationMs = item.durationMs.takeIf { it > 0 }
                    ?: retriever.extractMetadata(
                        MediaMetadataRetriever.METADATA_KEY_DURATION
                    )?.toLongOrNull()
                    ?: return@runCatching emptyList()
                if (durationMs <= 0) return@runCatching emptyList()

                val boundaries = collectBoundaries(retriever, durationMs, cues)
                val starts = enforceLimits(boundaries, durationMs)
                val chapters = starts.mapIndexed { idx, start ->
                    val end = starts.getOrElse(idx + 1) { durationMs }
                    Chapter(
                        startMs = start,
                        endMs = end,
                        title = titleFor(start, end, cues, idx),
                        thumbPath = extractThumb(retriever, dir, start)
                    )
                }
                writeCache(dir, item, chapters)
                chapters
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrDefault(emptyList())
    }

    // ---- boundary detection -------------------------------------------------

    private fun collectBoundaries(
        retriever: MediaMetadataRetriever,
        durationMs: Long,
        cues: List<SubtitleCueLike>
    ): List<Long> {
        val candidates = sortedSetOf(0L)

        // Scene cuts: histogram distance between consecutive samples.
        var prevHist: FloatArray? = null
        var t = 0L
        while (t < durationMs) {
            val frame = frameAt(retriever, t)
            if (frame != null) {
                val hist = histogram(frame)
                runCatching { frame.recycle() }
                val prev = prevHist
                if (prev != null && histogramDistance(prev, hist) > HIST_THRESHOLD) {
                    candidates += t
                }
                prevHist = hist
            }
            t += SAMPLE_STEP_MS
        }

        // Subtitle gaps: a long silence suggests a new segment.
        val sorted = cues.sortedBy { it.startMs }
        for (i in 1 until sorted.size) {
            val gap = sorted[i].startMs - sorted[i - 1].endMs
            if (gap > SUBTITLE_GAP_MS) candidates += sorted[i].startMs
        }
        return candidates.toList()
    }

    /** Apply min-length and max-count rules; always keeps 0 as first start. */
    private fun enforceLimits(candidates: List<Long>, durationMs: Long): List<Long> {
        var minLen = MIN_CHAPTER_MS
        while (true) {
            val kept = mutableListOf(0L)
            for (c in candidates) {
                if (c <= 0 || c >= durationMs) continue
                if (c - kept.last() >= minLen) kept += c
            }
            // Drop a final boundary that would leave a stub chapter.
            while (kept.size > 1 && durationMs - kept.last() < minLen) {
                kept.removeAt(kept.lastIndex)
            }
            if (kept.size <= MAX_CHAPTERS) return kept
            minLen *= 2
        }
    }

    private fun titleFor(
        startMs: Long,
        endMs: Long,
        cues: List<SubtitleCueLike>,
        index: Int
    ): String {
        val cue = cues.firstOrNull { it.startMs in startMs until endMs }
            ?: cues.firstOrNull { it.endMs > startMs && it.startMs < endMs }
        val text = cue?.text
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            .orEmpty()
        return if (text.isEmpty()) "章节 ${index + 1}" else text.take(12)
    }

    // ---- frames / histograms ------------------------------------------------

    private fun frameAt(retriever: MediaMetadataRetriever, timeMs: Long): Bitmap? =
        runCatching {
            // Scaled decode: the histogram only needs a 32x32
            // downscale, so never materialize a full-res frame.
            retriever.getScaledFrameAtTime(
                timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                128, 128
            ) ?: retriever.getFrameAtTime(
                timeMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC
            )
        }.getOrNull()

    /** 4x4x4 RGB histogram of a 32x32 downscale, L1-normalized. */
    private fun histogram(frame: Bitmap): FloatArray {
        val small = Bitmap.createScaledBitmap(frame, 32, 32, true)
        val hist = FloatArray(64)
        val pixels = IntArray(32 * 32)
        small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
        if (small !== frame) runCatching { small.recycle() }
        for (p in pixels) {
            val r = (Color.red(p) shr 6) and 0x3
            val g = (Color.green(p) shr 6) and 0x3
            val b = (Color.blue(p) shr 6) and 0x3
            hist[(r shl 4) or (g shl 2) or b] += 1f
        }
        val total = pixels.size.toFloat()
        for (i in hist.indices) hist[i] /= total
        return hist
    }

    /** Half L1 distance in [0, 1]. */
    private fun histogramDistance(a: FloatArray, b: FloatArray): Double {
        var sum = 0.0
        for (i in a.indices) sum += abs(a[i] - b[i])
        return sum / 2.0
    }

    private fun extractThumb(
        retriever: MediaMetadataRetriever,
        dir: File,
        startMs: Long
    ): String? = runCatching {
        val file = File(dir, "$startMs.jpg")
        if (file.exists() && file.length() > 0) return@runCatching file.absolutePath
        val frame = frameAt(retriever, startMs) ?: return@runCatching null
        try {
            val scaled = scaleToMax(frame, THUMB_MAX_PX)
            FileOutputStream(file).use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
            }
            if (scaled !== frame) runCatching { scaled.recycle() }
            file.absolutePath
        } finally {
            runCatching { frame.recycle() }
        }
    }.getOrNull()

    private fun scaleToMax(bmp: Bitmap, maxPx: Int): Bitmap {
        val longest = maxOf(bmp.width, bmp.height)
        if (longest <= maxPx) return bmp
        val ratio = maxPx.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * ratio).toInt().coerceAtLeast(1),
            (bmp.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    // ---- cache --------------------------------------------------------------

    private fun chaptersDir(context: Context, item: MediaItem): File {
        val hash = MessageDigest.getInstance("MD5")
            .digest(item.cacheKey.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(File(context.cacheDir, "chapters"), hash).apply { mkdirs() }
    }

    private fun readCache(dir: File, item: MediaItem): List<Chapter>? = runCatching {
        val file = File(dir, "chapters.json")
        if (!file.exists()) return@runCatching null
        val root = JSONObject(file.readText())
        // Fresh only when size + duration still match the source file.
        if (root.optLong("size") != item.sizeBytes ||
            root.optLong("duration") != item.durationMs
        ) return@runCatching null
        val arr = root.optJSONArray("chapters") ?: return@runCatching null
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val thumbName = o.optString("thumb", "")
            Chapter(
                startMs = o.optLong("startMs"),
                endMs = o.optLong("endMs"),
                title = o.optString("title"),
                thumbPath = thumbName.takeIf { it.isNotEmpty() }
                    ?.let { File(dir, it).takeIf { f -> f.exists() }?.absolutePath }
            )
        }
    }.getOrNull()

    private fun writeCache(dir: File, item: MediaItem, chapters: List<Chapter>) {
        runCatching {
            val arr = JSONArray()
            chapters.forEach { ch ->
                arr.put(
                    JSONObject()
                        .put("startMs", ch.startMs)
                        .put("endMs", ch.endMs)
                        .put("title", ch.title)
                        .put("thumb", ch.thumbPath?.let { File(it).name } ?: "")
                )
            }
            val root = JSONObject()
                .put("size", item.sizeBytes)
                .put("duration", item.durationMs)
                .put("chapters", arr)
            File(dir, "chapters.json").writeText(root.toString())
        }
    }

    // ---- retriever plumbing (shared with HighlightCover) --------------------

    internal fun openRetriever(context: Context, item: MediaItem): MediaMetadataRetriever? {
        val r = MediaMetadataRetriever()
        return try {
            when {
                item.uri.scheme == "http" || item.uri.scheme == "https" ->
                    r.setDataSource(item.uri.toString(), emptyMap())
                item.filePath != null -> r.setDataSource(item.filePath)
                else -> try {
                    r.setDataSource(context, item.uri)
                } catch (e: Exception) {
                    val pfd = context.contentResolver.openFileDescriptor(item.uri, "r")
                        ?: throw e
                    try {
                        r.setDataSource(pfd.fileDescriptor)
                    } finally {
                        runCatching { pfd.close() }
                    }
                }
            }
            r
        } catch (e: Exception) {
            runCatching { r.release() }
            null
        }
    }

    internal fun frameAtMs(r: MediaMetadataRetriever, timeMs: Long): Bitmap? = frameAt(r, timeMs)

    internal fun scaleToMaxPx(bmp: Bitmap, maxPx: Int): Bitmap = scaleToMax(bmp, maxPx)
}

/**
 * Picks the sharpest, most colorful frame as a video's highlight cover.
 * Cached in SharedPreferences "highlight_cover" by item cache key.
 */
object HighlightCover {

    private const val PREFS = "highlight_cover"
    private const val SAMPLE_MAX_PX = 160

    suspend fun bestCoverMs(context: Context, item: MediaItem): Long =
        withContext(Dispatchers.IO) {
            if (!item.isVideo) return@withContext 0L
            runCatching {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val key = MessageDigest.getInstance("MD5")
                    .digest(item.cacheKey.toByteArray())
                    .joinToString("") { "%02x".format(it) }
                val cached = prefs.getLong(key, -1L)
                if (cached >= 0 && (item.durationMs <= 0 || cached < item.durationMs)) {
                    return@runCatching cached
                }

                val retriever = Chapters.openRetriever(context, item)
                    ?: return@runCatching 0L
                try {
                    val durationMs = item.durationMs.takeIf { it > 0 }
                        ?: retriever.extractMetadata(
                            MediaMetadataRetriever.METADATA_KEY_DURATION
                        )?.toLongOrNull()
                        ?: return@runCatching 0L
                    if (durationMs <= 0) return@runCatching 0L

                    val step = maxOf(1_000L, durationMs / 60)
                    var bestMs = 0L
                    var bestScore = -1.0
                    var t = 0L
                    while (t < durationMs) {
                        val frame = Chapters.frameAtMs(retriever, t)
                        if (frame != null) {
                            val score = scoreFrame(frame)
                            runCatching { frame.recycle() }
                            if (score > bestScore) {
                                bestScore = score
                                bestMs = t
                            }
                        }
                        t += step
                    }
                    prefs.edit().putLong(key, bestMs).apply()
                    bestMs
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrDefault(0L)
        }

    /**
     * Score = sqrt(Laplacian variance) weighted by mean saturation,
     * with a mild penalty for near-black / blown-out frames.
     */
    private fun scoreFrame(frame: Bitmap): Double {
        val small = Chapters.scaleToMaxPx(frame, SAMPLE_MAX_PX)
        val w = small.width
        val h = small.height
        if (w < 3 || h < 3) {
            if (small !== frame) runCatching { small.recycle() }
            return 0.0
        }
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== frame) runCatching { small.recycle() }

        val gray = DoubleArray(w * h)
        var satSum = 0.0
        var lumSum = 0.0
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = Color.red(p)
            val g = Color.green(p)
            val b = Color.blue(p)
            val lum = 0.299 * r + 0.587 * g + 0.114 * b
            gray[i] = lum
            lumSum += lum
            val mx = maxOf(r, g, b)
            val mn = minOf(r, g, b)
            satSum += if (mx == 0) 0.0 else (mx - mn).toDouble() / mx
        }
        val meanLum = lumSum / pixels.size
        val meanSat = satSum / pixels.size
        if (meanLum < 8.0) return 0.0 // near-black frame

        // Laplacian variance over interior pixels.
        var lapMean = 0.0
        var count = 0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                lapMean += 4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w]
                count++
            }
        }
        if (count == 0) return 0.0
        lapMean /= count
        var variance = 0.0
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val i = y * w + x
                val lap = 4 * gray[i] - gray[i - 1] - gray[i + 1] - gray[i - w] - gray[i + w]
                val d = lap - lapMean
                variance += d * d
            }
        }
        variance /= count

        val exposureFactor = 1.0 - abs(meanLum - 128.0) / 255.0 * 0.5
        return sqrt(variance) * (0.5 + meanSat) * exposureFactor
    }
}
