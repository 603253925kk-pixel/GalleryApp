package com.cjy.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

/**
 * Smart-cleanup scan: finds large files, duplicate videos, blurry photos,
 * screenshots, screen recordings and download leftovers. Pure detection —
 * nothing is ever deleted here; the UI asks the user and routes confirmed
 * items to the trash.
 */
object Cleanup {

    data class Category(
        val id: String,
        val title: String,
        val items: List<MediaItem>,
        /** Items the UI should pre-check (e.g. duplicate-video extras). */
        val preselectedIds: Set<Long> = emptySet()
    ) {
        val totalBytes: Long get() = items.sumOf { it.sizeBytes }
    }

    private const val LARGE_THRESHOLD = 500L * 1024 * 1024
    private const val BLUR_THRESHOLD = 60.0
    private const val DUP_DURATION_TOLERANCE_MS = 1500L
    private const val AHASH_HAMMING_TOLERANCE = 6

    /**
     * Scan [items] (trashed items are excluded) and return non-empty
     * categories in display order. [onProgress] receives (done, total) for
     * the expensive passes (video fingerprints + blur analysis); it is
     * invoked on a background thread.
     */
    suspend fun scan(
        context: Context,
        items: List<MediaItem>,
        index: IndexDb? = null,
        onProgress: ((done: Int, total: Int) -> Unit)? = null
    ): List<Category> = withContext(Dispatchers.IO) {
        val active = items.filter { !it.isTrashed }

        // Cheap categories first (no decoding).
        val large = active.filter { it.sizeBytes > LARGE_THRESHOLD }
            .sortedByDescending { it.sizeBytes }
        val screenshots = active.filter { isScreenshot(it) }
            .sortedByDescending { it.displayDateMs }
        val recordings = active.filter { it.isVideo && isRecording(it) }
            .sortedByDescending { it.displayDateMs }
        val leftovers = active.filter { isLeftover(it) }
            .sortedByDescending { it.displayDateMs }

        // Expensive passes share one progress counter.
        val dupCandidates = active.filter { it.isVideo && it.durationMs > 0 && it.sizeBytes > 0 }
        val blurCandidates = active.filter {
            !it.isVideo && !isScreenshot(it) && !it.name.endsWith(".gif", ignoreCase = true)
        }
        val total = (dupCandidates.size + blurCandidates.size).coerceAtLeast(1)
        var done = 0
        fun tick() {
            done++
            onProgress?.invoke(done, total)
        }
        onProgress?.invoke(0, total)

        val dupCategory = findDuplicateVideos(context, dupCandidates, index) { tick() }
        val blurry = findBlurryPhotos(context, blurCandidates, index) { tick() }
        onProgress?.invoke(total, total)

        listOfNotNull(
            large.takeIf { it.isNotEmpty() }?.let { Category("large", "大文件", it) },
            dupCategory,
            blurry.takeIf { it.isNotEmpty() }?.let { Category("blurry", "模糊照片", it) },
            screenshots.takeIf { it.isNotEmpty() }?.let { Category("screenshots", "截图", it) },
            recordings.takeIf { it.isNotEmpty() }?.let { Category("recordings", "录屏", it) },
            leftovers.takeIf { it.isNotEmpty() }?.let { Category("leftovers", "下载残留", it) }
        )
    }

    // ------------------------------------------------------------ duplicate videos

    private suspend fun findDuplicateVideos(
        context: Context,
        videos: List<MediaItem>,
        index: IndexDb?,
        tick: () -> Unit
    ): Category? {
        if (videos.size < 2) {
            videos.forEach { tick() }
            return null
        }
        // Fingerprint: 8x8 average-hash of frames at 25% / 50% / 75%.
        // Cached per file in IndexDb (ahash); "" marks a failed file
        // so it is never re-fingerprinted on later runs.
        val prints = ArrayList<Pair<MediaItem, List<Long?>>>(videos.size)
        var thermalTick = 0
        for (item in videos) {
            coroutineContext.ensureActive()
            if (++thermalTick % 10 == 0) ThermalGate.yieldIfHot(context)
            val path = item.filePath
            if (path != null) index?.ensureRow(item)
            // DuplicateDetector already extracted frame prints
            // (vphash) for every video earlier in this same pass;
            // reuse them instead of decoding 3 more frames per
            // video for a second, equivalent fingerprint.
            val vph = path?.let {
                index?.get(it)?.takeIf { e ->
                    index != null && e.freshFor(item.size, index.mtimeOf(item))
                }?.vphash
            }
            if (vph != null && vph.startsWith("v2:")) {
                val fp = vph.removePrefix("v2:")
                    .split(",").map { it.toLongOrNull() }
                if (fp.count { it != null } >= 2) prints.add(item to fp)
                tick()
                continue
            }
            var cached = path?.let {
                index?.get(it)?.takeIf { e ->
                    index != null && e.freshFor(item.size, index.mtimeOf(item))
                }?.ahash
            }
            if (cached == null) {
                val fp = videoFingerprint(context, item)
                cached = fp.joinToString(",") { it?.toString() ?: "" }
                if (path != null) index?.updateAnalysis(path, null, cached)
                if (fp.count { it != null } >= 2) prints.add(item to fp)
            } else if (cached.isNotEmpty()) {
                val fp = cached.split(",").map { it.toLongOrNull() }
                if (fp.count { it != null } >= 2) prints.add(item to fp)
            }
            tick()
        }
        if (prints.size < 2) return null

        // Cluster by duration (max(1500ms, 2%)) + frame-hash match.
        // No size gate (build-47): re-encoded copies differ in
        // size by design; duration + 2-of-3 frames guards FPs.
        // Sorting by duration lets the inner loop stop early;
        // the break uses the widest tolerance in the window.
        val sorted = prints.sortedBy { it.first.durationMs }
        val used = HashSet<Long>()
        val groups = mutableListOf<List<MediaItem>>()
        for (i in sorted.indices) {
            val (a, pa) = sorted[i]
            if (a.id in used) continue
            val group = mutableListOf(a)
            for (j in i + 1 until sorted.size) {
                val (b, pb) = sorted[j]
                val tolerance = maxOf(
                    DUP_DURATION_TOLERANCE_MS,
                    (b.durationMs * 0.02).toLong()
                )
                if (b.durationMs - a.durationMs > tolerance) break
                if (b.id in used) continue
                var comparable = 0
                var matches = 0
                for (k in pa.indices) {
                    val x = pa[k]; val y = pb.getOrNull(k)
                    if (x == null || y == null) continue
                    comparable++
                    if (java.lang.Long.bitCount(x xor y) <= AHASH_HAMMING_TOLERANCE) matches++
                }
                if (comparable >= 2 && matches >= 2) group.add(b)
            }
            if (group.size > 1) {
                group.forEach { used.add(it.id) }
                groups.add(group)
            }
        }
        if (groups.isEmpty()) return null

        // Keeper = largest file (then highest resolution, then earliest).
        // All members are listed; extras are pre-selected for the UI.
        val preselected = HashSet<Long>()
        val orderedGroups = groups.map { group ->
            val keeper = group.sortedWith(
                compareByDescending<MediaItem> { it.sizeBytes }
                    .thenByDescending { it.width.toLong() * it.height }
                    .thenBy { it.dateAddedSec }
            ).first()
            group.filter { it.id != keeper.id }.forEach { preselected.add(it.id) }
            group.sortedByDescending { it.sizeBytes } to
                group.filter { it.id != keeper.id }.sumOf { it.sizeBytes }
        }.sortedByDescending { it.second }

        return Category(
            id = "dup_video",
            title = "重复视频",
            items = orderedGroups.flatMap { it.first },
            preselectedIds = preselected
        )
    }

    private fun videoFingerprint(context: Context, item: MediaItem): List<Long?> {
        val r = MediaMetadataRetriever()
        val viaMmr = try {
            if (item.filePath != null) r.setDataSource(item.filePath)
            else r.setDataSource(context, item.uri)
            val durUs = item.durationMs * 1000
            listOf(0.25, 0.5, 0.75).map { frac ->
                // Scaled decode (256px): the average hash only
                // needs a thumbnail; full-res frames are ~33MB
                // transients at 4K.
                val frame = r.getScaledFrameAtTime(
                    (durUs * frac).toLong(),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    256, 256
                ) ?: r.getFrameAtTime(
                    (durUs * frac).toLong(),
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                )
                frame?.let {
                    val h = averageHash(it)
                    it.recycle()
                    h
                }
            }
        } catch (e: Exception) {
            listOf(null, null, null)
        } finally {
            runCatching { r.release() }
        }
        if (viaMmr.count { it != null } >= 2) return viaMmr
        // 兼容引擎 containers: fingerprint through libmpv frames.
        val path = item.filePath ?: return viaMmr
        if (!FormatSupport.needsMpvFallback(item.name)) return viaMmr
        val durSec = item.durationMs / 1000.0
        return listOf(0.25, 0.5, 0.75).map { frac ->
            val bmp = MpvThumb.frameAt(context, path, durSec * frac)
            bmp?.let {
                val h = averageHash(it)
                it.recycle()
                h
            }
        }
    }

    /** 64-bit average hash of an 8x8 grayscale downscale. */
    private fun averageHash(bitmap: Bitmap): Long {
        val small = Bitmap.createScaledBitmap(bitmap, 8, 8, true)
        val pixels = IntArray(64)
        small.getPixels(pixels, 0, 8, 0, 0, 8, 8)
        if (small !== bitmap) small.recycle()
        val grays = IntArray(64) { i ->
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            (0.299 * r + 0.587 * g + 0.114 * b).toInt()
        }
        val avg = grays.average()
        var hash = 0L
        for (i in grays.indices) {
            if (grays[i] > avg) hash = hash or (1L shl i)
        }
        return hash
    }

    // ------------------------------------------------------------ blurry photos

    private suspend fun findBlurryPhotos(
        context: Context,
        photos: List<MediaItem>,
        index: IndexDb?,
        tick: () -> Unit
    ): List<MediaItem> {
        val scored = ArrayList<Pair<MediaItem, Double>>()
        for (item in photos) {
            coroutineContext.ensureActive()
            // Blur scores are cached per file (blur column); -1.0
            // marks undecodable so it is never retried. Only new or
            // changed files pay the decode cost on later runs.
            val path = item.filePath
            if (path != null) index?.ensureRow(item)
            var variance = path?.let {
                index?.get(it)?.takeIf { e ->
                    index != null && e.freshFor(item.size, index.mtimeOf(item))
                }?.blur
            }
            if (variance == null) {
                variance = laplacianVariance(context, item) ?: -1.0
                if (path != null) index?.updateAnalysis(path, variance, null)
            }
            if (variance >= 0 && variance < BLUR_THRESHOLD) {
                scored.add(item to variance)
            }
            tick()
        }
        // Blurryest first.
        return scored.sortedBy { it.second }.map { it.first }
    }

    /**
     * Variance of the Laplacian response on a 256px-downscaled grayscale
     * copy. Low variance = few edges = blurry. Null when undecodable.
     */
    private fun laplacianVariance(context: Context, item: MediaItem): Double? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val boundsStream = context.contentResolver.openInputStream(item.uri) ?: return null
        boundsStream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth < 32 || bounds.outHeight < 32) return null

        var sample = 1
        while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) {
            sample *= 2
        }
        val decoded = context.contentResolver.openInputStream(item.uri)?.use {
            BitmapFactory.decodeStream(
                it, null,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
        } ?: return null

        val scale = 256f / maxOf(decoded.width, decoded.height)
        val w = (decoded.width * scale).toInt().coerceAtLeast(3)
        val h = (decoded.height * scale).toInt().coerceAtLeast(3)
        val small = Bitmap.createScaledBitmap(decoded, w, h, true)
        if (small !== decoded) decoded.recycle()

        return try {
            val pixels = IntArray(w * h)
            small.getPixels(pixels, 0, w, 0, 0, w, h)
            val gray = DoubleArray(w * h) { i ->
                val p = pixels[i]
                0.299 * ((p shr 16) and 0xFF) +
                    0.587 * ((p shr 8) and 0xFF) +
                    0.114 * (p and 0xFF)
            }
            var sum = 0.0
            var sumSq = 0.0
            var count = 0
            for (y in 1 until h - 1) {
                val row = y * w
                for (x in 1 until w - 1) {
                    val idx = row + x
                    val lap = gray[idx - w] + gray[idx + w] +
                        gray[idx - 1] + gray[idx + 1] - 4 * gray[idx]
                    sum += lap
                    sumSq += lap * lap
                    count++
                }
            }
            if (count == 0) null else {
                val mean = sum / count
                sumSq / count - mean * mean
            }
        } catch (e: Exception) {
            null
        } finally {
            small.recycle()
        }
    }

    // ------------------------------------------------------------ cheap heuristics
    // (Screenshot / download detection mirrors GalleryApp's private helpers.)

    private fun isScreenshot(item: MediaItem): Boolean =
        item.bucketName.contains("Screenshot", ignoreCase = true) ||
            item.bucketName.contains("截图") ||
            item.relativePath.contains("Screenshots", ignoreCase = true) ||
            item.name.startsWith("Screenshot", ignoreCase = true)

    private fun isDownload(item: MediaItem): Boolean =
        item.relativePath.contains("Download", ignoreCase = true) ||
            item.bucketName.contains("Download", ignoreCase = true) ||
            (item.filePath?.contains("Download", ignoreCase = true) == true)

    private fun isRecording(item: MediaItem): Boolean {
        val haystacks = listOf(item.bucketName, item.relativePath, item.name, item.filePath ?: "")
        return haystacks.any { s ->
            s.contains("ScreenRecord", ignoreCase = true) ||
                s.contains("录屏") ||
                s.contains("Recordings", ignoreCase = true)
        }
    }

    private fun isLeftover(item: MediaItem): Boolean {
        if (item.sizeBytes == 0L) return true
        val name = item.name.lowercase()
        if (name.endsWith(".part") || name.endsWith(".tmp") ||
            name.endsWith(".crdownload") || name.endsWith(".download")
        ) {
            return true
        }
        return isDownload(item) && item.sizeBytes < 10 * 1024 &&
            (item.isVideo || FormatSupport.isVideoName(item.name))
    }
}
