package com.cjy.gallery.data

import android.content.Context
import android.net.Uri
import android.os.PowerManager
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Background precompute for 重复项 + 智能清理： hashes, blur scores
 * and video fingerprints are computed once, cached per file in
 * [IndexDb], and the grouped results persisted via [AnalysisCache]
 * so both screens open instantly. Incremental passes only touch
 * new/changed files (every expensive per-file result is cached,
 * including failures). A "full" pass clears those caches first.
 *
 * Thermal-aware: a pass that starts while the device is thermally
 * throttled (SEVERE+) defers itself via Result.retry().
 */
class AnalysisWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (isThermallyThrottled(context)) return Result.retry()
        val full = inputData.getBoolean(KEY_FULL, false)
        val index = IndexDb(context)
        return try {
            if (full) index.clearAnalysis()
            setProgress(workDataOf(KEY_STAGE to "加载媒体库", KEY_FRACTION to 0f))
            val items = loadItems(context, index)
            val dupGroups = DuplicateDetector.detect(context, items, index) { stage, f ->
                setProgressAsync(
                    workDataOf(KEY_STAGE to stage, KEY_FRACTION to f * 0.6f)
                )
            }
            setProgress(workDataOf(KEY_STAGE to "智能清理分析", KEY_FRACTION to 0.6f))
            val cleanup = Cleanup.scan(context, items, index) { done, total ->
                setProgressAsync(
                    workDataOf(
                        KEY_STAGE to "智能清理分析",
                        KEY_FRACTION to 0.6f + 0.4f * done / total.coerceAtLeast(1)
                    )
                )
            }
            AnalysisCache.save(context, dupGroups, cleanup)
            setProgress(workDataOf(KEY_STAGE to "完成", KEY_FRACTION to 1f))
            Result.success()
        } catch (e: Exception) {
            if (isStopped) Result.failure() else Result.retry()
        } finally {
            runCatching { index.close() }
        }
    }

    private fun isThermallyThrottled(context: Context): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 29) return false
        val pm = context.getSystemService(PowerManager::class.java) ?: return false
        return runCatching {
            pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        }.getOrDefault(false)
    }

    /** MediaStore items + file-walk items from the index cache. */
    private suspend fun loadItems(context: Context, index: IndexDb): List<MediaItem> {
        val mediaStore = MediaRepository.loadMedia(context)
        val knownPaths = mediaStore.mapNotNull { it.filePath }.toHashSet()
        val fileItems = index.all().mapNotNull { e ->
            if (e.path in knownPaths) return@mapNotNull null
            val f = File(e.path)
            if (!f.exists()) return@mapNotNull null
            val parent = f.parentFile
            MediaItem(
                id = stableId(e.path),
                uri = Uri.fromFile(f),
                name = f.name,
                isVideo = e.isVideo,
                dateTakenMs = e.mtime,
                dateAddedSec = e.mtime / 1000,
                bucketId = parent?.absolutePath?.hashCode()?.toLong() ?: 0L,
                bucketName = parent?.name ?: "未知相册",
                relativePath = parent?.absolutePath ?: "",
                durationMs = e.durationMs,
                sizeBytes = e.size,
                isFavorite = false,
                isTrashed = false,
                filePath = e.path,
                width = e.width,
                height = e.height,
                playable = e.playable
            )
        }
        return mediaStore + fileItems
    }

    private fun stableId(path: String): Long {
        var h = 1125899906842597L
        for (c in path) h = h * 31 + c.code
        return if (h == Long.MIN_VALUE) -1 else -kotlin.math.abs(h)
    }

    companion object {
        const val UNIQUE_NAME = "gallery-analysis"
        private const val PERIODIC_NAME = "gallery-analysis-periodic"
        const val KEY_FULL = "full"
        const val KEY_STAGE = "stage"
        const val KEY_FRACTION = "fraction"

        private val constraints: Constraints
            get() = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()

        /** Incremental pass (only new/changed files are analyzed). */
        fun enqueueIncremental(context: Context) {
            val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME, ExistingWorkPolicy.KEEP, request
            )
        }

        /** User-forced full pass （重新检测）: clears per-file caches. */
        fun enqueueFull(context: Context) {
            val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_FULL to true))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME, ExistingWorkPolicy.REPLACE, request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
        }

        /** Daily idle/charging refresh so results are warm on open. */
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<AnalysisWorker>(
                24, TimeUnit.HOURS
            )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresCharging(true)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}
