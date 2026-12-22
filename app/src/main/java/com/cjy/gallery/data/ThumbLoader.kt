package com.cjy.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Thumbnail pipeline: memory LRU + persistent disk cache (keyed by
 * id+size+date so edits invalidate), MediaStore thumbnails first for
 * content:// items, grid-size decode only, bounded IO pool so scrolling
 * never janks. In-flight requests are de-duplicated.
 */
object ThumbLoader {
    private const val THUMB_PX = 360
    private const val COVER_PX = 720
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(6))
    // Prefetch runs on its own narrow pool: sharing the visible
    // pool meant 48 speculative decodes queued ahead of the tiles
    // actually on screen during a fling, so visible tiles waited
    // behind off-screen work (2026-12-23 perf round).
    private val prefetchScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
    // maxMemory/8 (~64MB on a 512MB heap): at /16 only ~60 grid
    // thumbnails stayed resident, so flinging through thousands
    // of items constantly evicted and re-decoded from disk
    // mid-scroll. Thumbnails are 360px (~0.5MB), so /8 holds
    // ~120 — a full fling window (2026-12-21 perf pass).
    private val memCache = object : LruCache<String, Bitmap>(
        ((Runtime.getRuntime().maxMemory() / 1024) / 8).toInt().coerceAtLeast(16 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
    }

    /**
     * Called from GalleryApplication.onTrimMemory: shed half the
     * cache under running pressure, all of it once backgrounded.
     * Evicted thumbnails re-decode from the disk cache.
     */
    fun trimMemory(level: Int) {
        when {
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ->
                memCache.evictAll()
            level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ->
                memCache.trimToSize(memCache.maxSize() / 2)
        }
    }
    private val inFlight = mutableMapOf<String, Deferred<Bitmap?>>()

    // Files that produced no thumbnail recently: don't retry them on
    // every scroll pass (mpv probes are expensive), but DO retry after
    // a cooldown — a file copied in by curl may simply not have a
    // MediaStore thumbnail yet, and latching the failure for the whole
    // session left permanent gray tiles (2026-12-21 cover bug).
    private val failedAt = java.util.Collections.synchronizedMap(HashMap<String, Long>())
    private const val FAIL_RETRY_MS = 60_000L

    private fun key(item: MediaItem, px: Int = THUMB_PX): String =
        "v2_${item.id}_${item.sizeBytes}_${item.dateAddedSec}_${item.filePath?.hashCode() ?: 0}_$px"

    @Volatile private var thumbsDir: File? = null

    private fun diskFile(context: Context, key: String): File {
        // Cache the dir: mkdirs() stats the filesystem on every
        // thumbnail load (2026-12-21 perf pass).
        val dir = thumbsDir ?: File(context.cacheDir, "thumbs").apply { mkdirs() }
            .also { thumbsDir = it }
        val hash = MessageDigest.getInstance("MD5")
            .digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.jpg")
    }

    fun peek(item: MediaItem): Bitmap? = memCache.get(key(item))

    suspend fun load(context: Context, item: MediaItem): Bitmap? =
        loadPx(context, item, THUMB_PX, retryFailedNow = false)

    /**
     * Large cover for organize cards / detail surfaces. Same pipeline
     * as [load] but at cover resolution, and a recent failure does not
     * block the retry: re-entering the card re-attempts extraction
     * instead of latching the broken state.
     */
    suspend fun loadCover(context: Context, item: MediaItem): Bitmap? =
        loadPx(context, item, COVER_PX, retryFailedNow = true)

    private suspend fun loadPx(
        context: Context,
        item: MediaItem,
        px: Int,
        retryFailedNow: Boolean,
        pool: CoroutineScope = scope
    ): Bitmap? {
        val k = key(item, px)
        memCache.get(k)?.let { return it }
        val failedTs = failedAt[k]
        if (failedTs != null && !retryFailedNow &&
            System.currentTimeMillis() - failedTs < FAIL_RETRY_MS
        ) return null
        val deferred = synchronized(inFlight) {
            inFlight.getOrPut(k) {
                pool.async { loadInternal(context, item, k, px) }
            }
        }
        return try {
            deferred.await()
        } finally {
            synchronized(inFlight) { inFlight.remove(k) }
        }
    }

    private suspend fun loadInternal(
        context: Context,
        item: MediaItem,
        k: String,
        px: Int
    ): Bitmap? {
        // 1) Disk cache
        val disk = diskFile(context, k)
        if (disk.exists() && disk.length() > 0) {
            BitmapFactory.decodeFile(disk.absolutePath)?.let {
                memCache.put(k, it)
                return it
            }
        }
        // 2) MediaStore thumbnail (fast, pre-generated) for content:// items
        var bmp: Bitmap? = null
        if (item.uri.scheme == "content") {
            bmp = runCatching {
                context.contentResolver.loadThumbnail(item.uri, Size(px, px), null)
            }.getOrNull()
        }
        // 3) Fallback decode: videos extract a mid-point frame via
        // MediaMetadataRetriever (first frames are often black or
        // missing entirely on freshly copied files).
        if (bmp == null) {
            bmp = if (item.isVideo) videoFrame(context, item, px)
            else decodeImage(context, item)
        }
        if (bmp != null) {
            val scaled = scaleTo(bmp, px)
            memCache.put(k, scaled)
            failedAt.remove(k)
            runCatching {
                FileOutputStream(disk).use {
                    scaled.compress(Bitmap.CompressFormat.JPEG, 80, it)
                }
                pruneDiskCache(context)
            }
            return scaled
        }
        failedAt[k] = System.currentTimeMillis()
        return null
    }

    private fun scaleTo(bmp: Bitmap, maxPx: Int): Bitmap {
        if (bmp.width <= maxPx && bmp.height <= maxPx) return bmp
        val ratio = maxPx.toFloat() / maxOf(bmp.width, bmp.height)
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * ratio).toInt().coerceAtLeast(1),
            (bmp.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun decodeImage(context: Context, item: MediaItem): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (item.filePath != null) {
            BitmapFactory.decodeFile(item.filePath, bounds)
        } else {
            context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        }
        var sample = 1
        while (bounds.outWidth / sample > THUMB_PX * 2 ||
            bounds.outHeight / sample > THUMB_PX * 2
        ) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = if (item.filePath != null) {
            BitmapFactory.decodeFile(item.filePath, opts)
        } else {
            context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            }
        }
        raw?.let {
            val path = item.filePath
            if (path != null) {
                MediaOps.applyExifOrientation(path, it)
            } else {
                MediaOps.applyExifOrientation(context, item.uri, it)
            }
        }
    }.getOrNull()

    private fun videoFrame(context: Context, item: MediaItem, px: Int): Bitmap? {
        val r = MediaMetadataRetriever()
        // Mid-point frame first: frame 0 is black on many clips and
        // some containers refuse t=0 extraction outright.
        val midUs = if (item.durationMs > 0) item.durationMs * 500 else 0L
        return try {
            when {
                item.uri.scheme == "http" || item.uri.scheme == "https" ->
                    r.setDataSource(item.uri.toString(), emptyMap())
                item.filePath != null -> r.setDataSource(item.filePath)
                else -> r.setDataSource(context, item.uri)
            }
            r.getScaledFrameAtTime(
                midUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px
            ) ?: r.getFrameAtTime(midUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            ?: r.getScaledFrameAtTime(
                0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, px, px
            ) ?: r.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { r.release() }
        } ?: mpvFrame(context, item)
    }

    /**
     * libmpv frame for containers MediaMetadataRetriever cannot
     * decode （兼容引擎 formats): wmv/vob/avi-divx/flv/rmvb/mkv-dts...
     */
    private fun mpvFrame(context: Context, item: MediaItem): Bitmap? {
        val path = item.filePath ?: return null
        if (!FormatSupport.needsMpvFallback(item.name) &&
            FormatSupport.extOf(item.name) !in setOf("flv", "mkv")
        ) return null
        return MpvThumb.frameAt(context, path, 1.0)
    }

    /** Keep the disk cache bounded (~200MB, oldest evicted first). */
    @Volatile private var savesSincePrune = 0
    @Volatile private var lastPruneMs = 0L

    private fun pruneDiskCache(context: Context) {
        // Pruning lists + stats the whole cache dir; doing it on
        // every saved thumbnail turned scrolling into a stat storm.
        // Amortize: prune at most every 100 saves / 60s.
        val now = System.currentTimeMillis()
        if (++savesSincePrune < 100 && now - lastPruneMs < 60_000) return
        savesSincePrune = 0
        lastPruneMs = now
        val dir = File(context.cacheDir, "thumbs")
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= 200L * 1024 * 1024) return
        for (f in files.sortedBy { it.lastModified() }) {
            if (total <= 200L * 1024 * 1024) break
            total -= f.length()
            f.delete()
        }
    }

    /** Warm the cache for a batch (e.g. first screen after load), in parallel. */
    fun prefetch(context: Context, items: List<MediaItem>) {
        // Skip anything already resident; only warm what's missing.
        val missing = items.filter { peek(it) == null }.take(48)
        if (missing.isEmpty()) return
        prefetchScope.async {
            missing.map {
                async {
                    loadPx(context, it, THUMB_PX, false, prefetchScope)
                }
            }
                .forEach { it.await() }
        }
    }
}
