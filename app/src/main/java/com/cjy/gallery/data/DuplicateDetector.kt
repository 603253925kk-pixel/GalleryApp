package com.cjy.gallery.data

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

data class DuplicateGroup(
    val items: List<MediaItem>,
    val kind: String, // exact / similar-image / similar-video
    val recommendedKeepId: Long
) {
    val reclaimableBytes: Long
        get() = items.filter { it.id != recommendedKeepId }.sumOf { it.size }
}

object DuplicateDetector {

    fun recommendedKeep(items: List<MediaItem>): MediaItem =
        items.sortedWith(
            compareByDescending<MediaItem> { it.width.toLong() * it.height }
                .thenByDescending { it.size }
                .thenBy { it.dateAdded }
        ).first()

    /**
     * Incremental detection over the index cache. Hashes computed lazily and
     * cached in IndexDb, so repeat runs are fast.
     */
    suspend fun detect(
        context: Context,
        items: List<MediaItem>,
        index: IndexDb,
        onProgress: (String, Float, Int, Int) -> Unit = { _, _, _, _ -> }
    ): List<DuplicateGroup> = withContext(Dispatchers.IO) {
        val groups = mutableListOf<DuplicateGroup>()
        val grouped = mutableSetOf<Long>()

        // 1) Exact duplicates: same size -> SHA-256
        onProgress("计算文件指纹", 0.1f, 0, items.size)
        val bySize = items.groupBy { it.size }.filter { it.value.size > 1 && it.key > 0 }
        val totalToHash = bySize.values.sumOf { it.size }.coerceAtLeast(1)
        var hashed = 0
        val byHash = mutableMapOf<String, MutableList<MediaItem>>()
        for ((_, sameSize) in bySize) {
            for (item in sameSize) {
                coroutineContext.ensureActive()
                val path = item.filePath ?: continue
                index.ensureRow(item)
                val entry = index.get(path)
                // Fingerprints key on size+mtime: a changed file
                // must never reuse a stale hash (build-47).
                var sha = entry?.takeIf { it.freshFor(item.size, index.mtimeOf(item)) }?.sha256
                if (sha == null) {
                    sha = Hashing.sha256(File(path))
                    if (sha != null) index.updateHash(path, sha, null, null)
                }
                hashed++
                onProgress(
                    "计算文件指纹", 0.1f + 0.3f * hashed / totalToHash,
                    hashed, totalToHash
                )
                if (sha != null) byHash.getOrPut(sha) { mutableListOf() }.add(item)
            }
        }
        byHash.values.filter { it.size > 1 }.forEach { dupes ->
            groups.add(DuplicateGroup(dupes, "exact", recommendedKeep(dupes).id))
            dupes.forEach { grouped.add(it.id) }
        }

        // 2) Similar images: pHash Hamming distance <= 6
        onProgress("分析相似图片", 0.5f, 0, items.size)
        val images = items.filter { !it.isVideo && it.id !in grouped }
        val imageHashes = mutableListOf<Pair<MediaItem, Long>>()
        images.forEachIndexed { idx, item ->
            coroutineContext.ensureActive()
            val path = item.filePath
            if (path != null) index.ensureRow(item)
            var ph = path?.let {
                index.get(it)?.takeIf { e -> e.freshFor(item.size, index.mtimeOf(item)) }?.phash
            }
            // Long.MIN_VALUE is the persisted "undecodable" sentinel:
            // never retry those (they used to re-decode every run).
            if (ph == null) {
                val bmp = decodeSampled(context, item)
                if (bmp != null) {
                    ph = Hashing.phash(bmp)
                    bmp.recycle()
                    if (path != null) index.updateHash(path, null, ph, null)
                } else if (path != null) {
                    index.updateHash(path, null, Long.MIN_VALUE, null)
                }
            }
            if (idx % 25 == 24) ThermalGate.yieldIfHot(context)
            if (ph != null && ph != Long.MIN_VALUE) imageHashes.add(item to ph)
            onProgress(
                "分析相似图片", 0.5f + 0.25f * (idx + 1) / images.size.coerceAtLeast(1),
                idx + 1, images.size
            )
        }
        // Multi-index hashing: split the 64-bit pHash into four
        // 16-bit segments. Hamming distance <= 6 over 4 segments
        // guarantees at least one segment differs by <= 1 bit, so
        // probing each segment's exact + 1-bit-flip buckets finds
        // every candidate without the O(N^2) all-pairs scan
        // (50M+ comparisons at 10k photos).
        val segBuckets = HashMap<Int, MutableList<Int>>()
        fun segKey(seg: Int, v: Int) = (seg shl 16) or v
        imageHashes.forEachIndexed { idx, (_, h) ->
            for (seg in 0 until 4) {
                val v = ((h ushr (seg * 16)) and 0xFFFF).toInt()
                segBuckets.getOrPut(segKey(seg, v)) { mutableListOf() }.add(idx)
            }
        }
        val usedImg = mutableSetOf<Long>()
        for (i in imageHashes.indices) {
            val (a, ha) = imageHashes[i]
            if (a.id in usedImg) continue
            val group = mutableListOf(a)
            val candidateIdx = HashSet<Int>()
            for (seg in 0 until 4) {
                val v = ((ha ushr (seg * 16)) and 0xFFFF).toInt()
                segBuckets[segKey(seg, v)]?.let { candidateIdx.addAll(it) }
                for (bit in 0 until 16) {
                    segBuckets[segKey(seg, v xor (1 shl bit))]
                        ?.let { candidateIdx.addAll(it) }
                }
            }
            for (j in candidateIdx) {
                if (j <= i) continue
                val (b, hb) = imageHashes[j]
                if (b.id in usedImg) continue
                if (Hashing.hamming(ha, hb) <= 6) group.add(b)
            }
            if (group.size > 1) {
                groups.add(DuplicateGroup(group, "similar-image", recommendedKeep(group).id))
                group.forEach { usedImg.add(it.id); grouped.add(it.id) }
            }
        }

        // 3) Near-duplicate videos (build-47): re-encoded/remuxed
        // copies have different bytes, so group by duration
        // (max(1.5s, 2%)) + frame pHashes at 10/50/90%. No size
        // gate — a re-encode at lower bitrate is exactly the case
        // to catch; the duration + 2-of-3 frame match is the
        // false-positive guard.
        onProgress("分析相似视频", 0.8f, 0, items.size)
        val videos = items.filter { it.isVideo && it.id !in grouped && it.durationMs > 0 }
        val videoPrints = mutableListOf<Pair<MediaItem, List<Long>>>()
        videos.forEachIndexed { idx, item ->
            coroutineContext.ensureActive()
            val path = item.filePath
            if (path != null) index.ensureRow(item)
            var vp = path?.let {
                index.get(it)?.takeIf { e -> e.freshFor(item.size, index.mtimeOf(item)) }?.vphash
            }
            // "v2:" prefix = exact-frame fingerprints. Older
            // keyframe-snapped prints (and the "" failure
            // sentinel from v1) are recomputed once under v2.
            if (vp != null && !vp.startsWith("v2:")) vp = null
            if (vp == null) {
                val prints = videoFingerprint(context, item)
                vp = "v2:" + prints.joinToString(",")
                if (path != null) index.updateHash(path, null, null, vp)
            }
            if (idx % 10 == 9) ThermalGate.yieldIfHot(context)
            val prints = vp.removePrefix("v2:")
                .split(",").mapNotNull { it.toLongOrNull() }
            if (prints.size >= 2) videoPrints.add(item to prints)
            onProgress(
                "分析相似视频", 0.8f + 0.2f * (idx + 1) / videos.size.coerceAtLeast(1),
                idx + 1, videos.size
            )
        }
        // Sort by duration so the inner loop can break once the
        // gap exceeds the widest tolerance in the window.
        val sortedPrints = videoPrints.sortedBy { it.first.durationMs }
        val usedVid = mutableSetOf<Long>()
        for (i in sortedPrints.indices) {
            val (a, pa) = sortedPrints[i]
            if (a.id in usedVid) continue
            val group = mutableListOf(a)
            for (j in i + 1 until sortedPrints.size) {
                val (b, pb) = sortedPrints[j]
                val tolerance = maxOf(
                    1500L,
                    (b.durationMs * 0.02).toLong()
                )
                if (b.durationMs - a.durationMs > tolerance) break
                if (b.id in usedVid) continue
                val comparable = minOf(pa.size, pb.size)
                if (comparable < 2) continue
                val matches = pa.zip(pb).count { (x, y) -> Hashing.hamming(x, y) <= 8 }
                if (matches >= 2) group.add(b)
            }
            if (group.size > 1) {
                groups.add(DuplicateGroup(group, "similar-video", recommendedKeep(group).id))
                group.forEach { usedVid.add(it.id) }
            }
        }

        onProgress("完成", 1f, items.size, items.size)
        groups.sortedByDescending { it.reclaimableBytes }
    }

    private fun videoFingerprint(context: Context, item: MediaItem): List<Long> {
        val r = MediaMetadataRetriever()
        val viaMmr = try {
            if (item.filePath != null) r.setDataSource(item.filePath)
            else r.setDataSource(context, item.uri)
            val durUs = item.durationMs * 1000
            listOf(0.1, 0.5, 0.9).mapNotNull { frac ->
                // Exact frame first: keyframe snapping
                // (CLOSEST_SYNC) lands on different frames for
                // re-encodes with different GOPs and breaks the
                // match. Fall back to the sync frame when the
                // decoder cannot produce the exact one.
                val tUs = (durUs * frac).toLong()
                // Scaled decode (256px): pHash downscales to 32x32
                // anyway, so a full-res frame (~33MB at 4K) is pure
                // transient waste. Frame selection (CLOSEST first)
                // is unchanged.
                val bmp = r.getScaledFrameAtTime(
                    tUs, MediaMetadataRetriever.OPTION_CLOSEST, 256, 256
                ) ?: r.getScaledFrameAtTime(
                    tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 256, 256
                ) ?: r.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: r.getFrameAtTime(tUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                bmp?.let {
                    val h = Hashing.phash(it)
                    it.recycle()
                    h
                }
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            try {
                r.release()
            } catch (e: Exception) {
            }
        }
        if (viaMmr.isNotEmpty()) return viaMmr
        // 兼容引擎 containers: fingerprint through libmpv frames.
        val path = item.filePath ?: return emptyList()
        if (!FormatSupport.needsMpvFallback(item.name)) return emptyList()
        val durSec = item.durationMs / 1000.0
        return listOf(0.1, 0.5, 0.9).mapNotNull { frac ->
            val bmp = MpvThumb.frameAt(context, path, durSec * frac) ?: return@mapNotNull null
            val h = Hashing.phash(bmp)
            bmp.recycle()
            h
        }
    }

    /**
     * Decode at ≤256px for pHash. The old full-size decodeFile of
     * every photo was the main cost (and an OOM risk) of each run.
     */
    private fun decodeSampled(context: Context, item: MediaItem): android.graphics.Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (item.filePath != null) {
                BitmapFactory.decodeFile(item.filePath, bounds)
            } else {
                context.contentResolver.openInputStream(item.uri)?.use {
                    BitmapFactory.decodeStream(it, null, bounds)
                }
            }
            if (bounds.outWidth <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            if (item.filePath != null) {
                BitmapFactory.decodeFile(item.filePath, opts)
            } else {
                context.contentResolver.openInputStream(item.uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
            }
        } catch (e: Exception) {
            null
        }
    }
}
