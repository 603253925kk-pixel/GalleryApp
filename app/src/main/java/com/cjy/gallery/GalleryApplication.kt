package com.cjy.gallery

import android.app.Application
import android.content.ComponentCallbacks2
import coil.Coil
import coil.ImageLoader
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.cjy.gallery.data.RawPreviewFetcher
import com.cjy.gallery.data.ThumbLoader
import java.io.File

/**
 * Process-wide setup: one shared Coil [ImageLoader] for every
 * activity (main gallery, external viewer, picker) instead of a
 * per-activity loader each holding its own 20%-of-heap memory
 * cache, and a single onTrimMemory fan-out so bitmap caches
 * shrink under memory pressure instead of getting the process
 * killed.
 *
 * Memory budget (fractions of the Java heap limit):
 *  - Coil memory cache: 12% (was 20% x2 loaders + Coil's 25%
 *    default singleton used by a few screens)
 *  - Coil disk cache: 256MB fixed (was the 2%-of-disk default)
 *  - ThumbLoader LRU: maxMemory/16, trimmed here (was /8,
 *    never trimmed)
 */
class GalleryApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        // Subtitle queue reconcile: after a force-stop/process
        // death, queued items must reappear and resume instead
        // of sitting invisible forever.
        runCatching {
            com.cjy.gallery.subtitle.SubtitleGenQueue.ensureWorker(this)
        }
        Coil.setImageLoader {
            ImageLoader.Builder(this)
                .components {
                    add(coil.decode.VideoFrameDecoder.Factory())
                    // SVG vector images.
                    add(coil.decode.SvgDecoder.Factory())
                    // RAW/TIFF via embedded JPEG preview (registered
                    // before the platform decoders so RAW uris hit
                    // it first).
                    add(RawPreviewFetcher.Factory())
                }
                .memoryCache {
                    MemoryCache.Builder(this)
                        .maxSizePercent(0.12)
                        .build()
                }
                .diskCache {
                    DiskCache.Builder()
                        .directory(File(cacheDir, "coil_cache"))
                        .maxSizeBytes(256L * 1024 * 1024)
                        .build()
                }
                .crossfade(true)
                .build()
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        ThumbLoader.trimMemory(level)
        // Coil's memory cache trims itself on running-pressure
        // callbacks; at background pressure drop it entirely —
        // thumbnails re-decode from disk cache cheaply, while a
        // fat cache is what gets a backgrounded gallery killed.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            Coil.imageLoader(this).memoryCache?.clear()
            com.cjy.gallery.data.MpvThumb.releaseEngine()
        }
    }
}
