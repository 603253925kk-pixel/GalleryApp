package com.cjy.gallery.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.cjy.gallery.subtitle.AsrModel
import com.cjy.gallery.subtitle.ModelManager
import com.cjy.gallery.subtitle.SubtitleParser
import com.cjy.gallery.subtitle.Transcriber
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Builds the smart-search index in the background:
 *  - photos: ML Kit OCR full text + image-label scene tags
 *  - videos: subtitle cues from the generated cache and sidecar files
 * Incremental (skips unchanged items). Hidden-album media is excluded
 * unless the user opts in (Settings → 智能搜索）. Everything stays
 * on-device.
 */
object SmartIndexer {

    data class State(
        val running: Boolean = false,
        val done: Int = 0,
        val total: Int = 0,
        val currentName: String = "",
        val indexedTotal: Int = 0
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private fun includeHidden(context: Context): Boolean =
        context.getSharedPreferences("smart_search", Context.MODE_PRIVATE)
            .getBoolean("index_hidden", false)

    fun setIncludeHidden(context: Context, v: Boolean) {
        context.getSharedPreferences("smart_search", Context.MODE_PRIVATE)
            .edit().putBoolean("index_hidden", v).apply()
    }

    fun includeHiddenPref(context: Context): Boolean = includeHidden(context)

    /**
     * Awaits an ML Kit [Task] without kotlinx-coroutines-play-services
     * (not on the classpath); same pattern as ViewerExtras' OCR dialog.
     */
    private suspend fun <T> Task<T>.awaitMl(): T = suspendCancellableCoroutine { cont ->
        addOnSuccessListener { result -> if (cont.isActive) cont.resume(result) }
        addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
        addOnCanceledListener { cont.cancel() }
    }

    suspend fun runIndex(context: Context): Unit = withContext(Dispatchers.IO) {
        if (_state.value.running) return@withContext
        val db = SearchDb(context)
        try {
            _state.value = State(running = true, indexedTotal = db.indexedCount())
            dirListings.clear()
            val items = MediaRepository.loadMedia(context).filter { !it.isTrashed }
            _state.value = _state.value.copy(total = items.size)
            val ocr = TextRecognition.getClient(
                ChineseTextRecognizerOptions.Builder().build()
            )
            val labeler = ImageLabeling.getClient(
                ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build()
            )
            try {
                items.forEachIndexed { i, item ->
                    currentCoroutineContext().ensureActive()
                    _state.value = _state.value.copy(done = i, currentName = item.name)
                    val key = item.cacheKey
                    val hash = "${item.id}|${item.sizeBytes}|${item.dateAddedSec}"
                    if (item.isVideo) {
                        // Always refresh cues: subtitles may have been
                        // generated after this video was first indexed,
                        // and its file hash would not have changed.
                        indexVideoCues(context, db, item)
                        if (db.sourceHash(key) != hash) {
                            db.putMediaIndex(key, item.name, true, "", "", hash)
                        }
                    } else {
                        if (db.sourceHash(key) == hash) return@forEachIndexed
                        val bmp = loadBitmap(context, item)
                        var ocrText = ""
                        var labels = ""
                        if (bmp != null) {
                            ocrText = runCatching {
                                ocr.process(InputImage.fromBitmap(bmp, 0)).awaitMl().text
                            }.getOrDefault("")
                            labels = runCatching {
                                labeler.process(InputImage.fromBitmap(bmp, 0)).awaitMl()
                                    .joinToString(" ") { it.text }
                            }.getOrDefault("")
                            bmp.recycle()
                        }
                        db.putMediaIndex(key, item.name, false, ocrText, labels, hash)
                    }
                }
                _state.value = _state.value.copy(done = items.size, currentName = "")
                if (includeHidden(context)) {
                    HiddenStore.entries(context).forEach { entry ->
                        val key = "hidden_${entry.id}"
                        val hash = "${entry.id}|${entry.sizeBytes}"
                        if (db.sourceHash(key) == hash) return@forEach
                        if (!entry.isVideo) {
                            // Sampled decode (<=1024px): a full-res
                            // decodeFile of a 100MP photo is a ~400MB
                            // transient for an OCR pass that only
                            // needs 1024px.
                            val bmp = loadBitmapFile(entry.file(context).path)
                            var ocrText = ""
                            var labels = ""
                            if (bmp != null) {
                                ocrText = runCatching {
                                    ocr.process(InputImage.fromBitmap(bmp, 0)).awaitMl().text
                                }.getOrDefault("")
                                labels = runCatching {
                                    labeler.process(InputImage.fromBitmap(bmp, 0)).awaitMl()
                                        .joinToString(" ") { it.text }
                                }.getOrDefault("")
                                bmp.recycle()
                            }
                            db.putMediaIndex(key, entry.name, false, ocrText, labels, hash)
                        } else {
                            db.putMediaIndex(key, entry.name, true, "", "", hash)
                        }
                    }
                }
                val existingKeys = items.map { it.cacheKey }.toMutableSet()
                if (includeHidden(context)) {
                    existingKeys += HiddenStore.entries(context).map { "hidden_${it.id}" }
                }
                db.pruneMissing(existingKeys)
            } finally {
                ocr.close()
                labeler.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Indexing is best-effort; partial progress persists.
        } finally {
            _state.value = State(
                indexedTotal = try {
                    db.indexedCount()
                } catch (e: Exception) {
                    _state.value.indexedTotal
                }
            )
            db.close()
        }
    }

    // Per-run directory listings: checking 3 model caches + 4
    // sidecar extensions with File.exists() per video meant tens
    // of thousands of stat calls per index run. One listing per
    // directory answers all of them.
    private val dirListings = HashMap<String, Set<String>>()

    private fun dirContains(dir: File, name: String): Boolean {
        val names = dirListings.getOrPut(dir.absolutePath) {
            dir.list()?.toHashSet() ?: emptySet()
        }
        return name in names
    }

    private fun indexVideoCues(context: Context, db: SearchDb, item: MediaItem) {
        // Generated subtitles cache. Caches are per-model, so check the
        // selected model first, then any other model's cache for this
        // video (subtitles generated before a model switch still count).
        val selected = ModelManager.selectedModel(context)
        val models = listOf(selected) + AsrModel.entries.filter { it != selected }
        for (model in models) {
            val cache = Transcriber.cacheFile(context, item.cacheKey, model)
            val cacheDir = cache.parentFile
            val cacheHit = if (cacheDir != null) {
                dirContains(cacheDir, cache.name)
            } else cache.exists()
            if (!cacheHit) continue
            val cues = runCatching {
                SubtitleParser.cuesFromJson(cache.readText())
            }.getOrDefault(emptyList())
            if (cues.isNotEmpty()) {
                db.replaceCues(
                    item.cacheKey,
                    cues.map { Triple(it.startMs, it.endMs, it.text) },
                    cues.map { it.translated ?: "" },
                    "自动生成"
                )
                return
            }
        }
        // Sidecar subtitle files next to the video
        val file = item.filePath?.let { File(it) } ?: return
        val base = file.nameWithoutExtension
        val dir = file.parentFile ?: return
        val sidecar = listOf("srt", "ass", "ssa", "vtt")
            .map { File(dir, "$base.$it") }
            .firstOrNull { dirContains(dir, it.name) } ?: return
        val cues = runCatching {
            SubtitleParser.parse(sidecar.readText(), sidecar.name)
        }.getOrDefault(emptyList())
        if (cues.isNotEmpty()) {
            db.replaceCues(
                item.cacheKey,
                cues.map { Triple(it.startMs, it.endMs, it.text) },
                cues.map { it.translated ?: "" },
                "外挂"
            )
        }
    }

    private fun loadBitmap(context: Context, item: MediaItem): Bitmap? {
        return runCatching {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
            val maxDim = maxOf(options.outWidth, options.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1024) sample *= 2
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sample }
            val raw = context.contentResolver.openInputStream(item.uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOptions)
            }
            raw?.let { MediaOps.applyExifOrientation(context, item.uri, it) }
        }.getOrNull()
    }

    /** Same <=1024px sampled decode for plain files (hidden album). */
    private fun loadBitmapFile(path: String): Bitmap? {
        return runCatching {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, options)
            val maxDim = maxOf(options.outWidth, options.outHeight).coerceAtLeast(1)
            var sample = 1
            while (maxDim / sample > 1024) sample *= 2
            val raw = BitmapFactory.decodeFile(
                path,
                BitmapFactory.Options().apply { inSampleSize = sample }
            )
            raw?.let { MediaOps.applyExifOrientation(path, it) }
        }.getOrNull()
    }

    // ---- Scheduling ----

    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SmartIndexWorker>(1, TimeUnit.DAYS)
            .setConstraints(
                Constraints.Builder()
                    .setRequiresCharging(true)
                    .setRequiresDeviceIdle(true)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<SmartIndexWorker>().build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_NAME, ExistingWorkPolicy.REPLACE, request
        )
    }

    private const val PERIODIC_NAME = "smart-search-index"
    private const val MANUAL_NAME = "smart-search-index-now"
}

class SmartIndexWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        SmartIndexer.runIndex(applicationContext)
        return Result.success()
    }
}
