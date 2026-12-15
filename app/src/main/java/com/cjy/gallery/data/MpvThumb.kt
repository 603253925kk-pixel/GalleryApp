package com.cjy.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.cjy.gallery.player.MpvEngine
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * libmpv-backed probing/thumbnail extraction for formats
 * MediaMetadataRetriever cannot decode (WMV/ASF, VOB/MPEG-PS,
 * AVI/DivX, RMVB, FLV, MKV+DTS, ...). One shared headless engine
 * (vo=image, no audio, software decode) is reused under a lock:
 * load → wait for FILE_LOADED → read metadata / capture one frame.
 *
 * All calls block; invoke from IO threads only. A 6s timeout bounds
 * every operation so a pathological file can never wedge scanning.
 */
object MpvThumb {

    data class Probe(val durationMs: Long, val width: Int, val height: Int)

    private val lock = Any()
    private var engine: MpvEngine? = null

    private fun obtainEngine(context: Context): MpvEngine? {
        engine?.let { if (it.isAvailable) return it }
        if (!MpvEngine.libraryLoaded) return null
        val e = MpvEngine()
        if (!e.create()) return null
        val outDir = File(context.cacheDir, "mpvframes").apply { mkdirs() }
        e.setProperty("vo", "image")
        e.setProperty("vo-image-outdir", outDir.absolutePath)
        e.setProperty("vo-image-format", "jpg")
        e.setProperty("vo-image-jpeg-quality", "80")
        e.setProperty("ao", "null")
        e.setProperty("hwdec", "no")
        e.setProperty("pause", "yes")
        engine = e
        return e
    }

    private fun resetEngine() {
        runCatching { engine?.destroy() }
        engine = null
    }

    /** Load [path] and wait for FILE_LOADED; false on error/timeout. */
    private fun loadAndWait(e: MpvEngine, path: String): Boolean {
        val latch = CountDownLatch(1)
        val ok = java.util.concurrent.atomic.AtomicBoolean(false)
        e.onEvent = { event ->
            when (event) {
                is MpvEngine.Event.FileLoaded -> {
                    ok.set(true)
                    latch.countDown()
                }
                is MpvEngine.Event.EndFile -> latch.countDown()
                else -> {}
            }
        }
        e.command("loadfile", path, "replace")
        val finished = latch.await(6, TimeUnit.SECONDS)
        e.onEvent = null
        return finished && ok.get()
    }

    /** Duration + dimensions via libmpv; null when unprobeable. */
    fun probe(context: Context, path: String): Probe? = synchronized(lock) {
        val e = obtainEngine(context) ?: return null
        try {
            if (!loadAndWait(e, path)) {
                e.command("stop")
                return null
            }
            val duration = e.durationMs
            val w = e.videoWidth
            val h = e.videoHeight
            e.command("stop")
            if (duration <= 0 && w <= 0) null else Probe(duration, w, h)
        } catch (ex: Exception) {
            resetEngine()
            null
        }
    }

    /**
     * One decoded frame at [seconds] (clamped inside the stream).
     * Uses vo=image output files; returns null on failure.
     */
    fun frameAt(context: Context, path: String, seconds: Double): Bitmap? =
        synchronized(lock) {
            val e = obtainEngine(context) ?: return null
            val outDir = File(context.cacheDir, "mpvframes").apply { mkdirs() }
            try {
                outDir.listFiles()?.forEach { it.delete() }
                if (!loadAndWait(e, path)) {
                    e.command("stop")
                    return null
                }
                val durationSec = e.durationMs / 1000.0
                val target = when {
                    durationSec <= 0 -> 0.0
                    seconds >= durationSec -> (durationSec * 0.5)
                    else -> seconds
                }
                val latch = CountDownLatch(1)
                e.onEvent = { event ->
                    if (event is MpvEngine.Event.PlaybackRestart ||
                        event is MpvEngine.Event.EndFile
                    ) latch.countDown()
                }
                // Unpause briefly so vo=image emits the seeked frame.
                e.command("seek", target.toString(), "absolute+exact")
                e.setProperty("pause", "no")
                latch.await(4, TimeUnit.SECONDS)
                // Give the image VO a beat to flush the frame file.
                Thread.sleep(150)
                e.setProperty("pause", "yes")
                e.onEvent = null
                e.command("stop")
                val frame = outDir.listFiles()
                    ?.filter { it.length() > 0 }
                    ?.maxByOrNull { it.lastModified() }
                    ?: return null
                val bmp = BitmapFactory.decodeFile(frame.absolutePath)
                outDir.listFiles()?.forEach { it.delete() }
                bmp
            } catch (ex: Exception) {
                resetEngine()
                null
            }
        }
}
