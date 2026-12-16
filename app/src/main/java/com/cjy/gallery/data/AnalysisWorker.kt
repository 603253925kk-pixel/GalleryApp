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
/**
 * Periodic thermal back-off for long analysis loops: checking the
 * temperature once at pass start let a pass that began cool run
 * full-tilt into SEVERE throttling. Loops call [yieldIfHot] every
 * few dozen items; SEVERE inserts a short breather, CRITICAL waits
 * until the SoC cools below SEVERE.
 */
object ThermalGate {
    suspend fun yieldIfHot(context: Context) {
        val pm = context.getSystemService(Context.POWER_SERVICE)
            as? android.os.PowerManager ?: return
        when {
            pm.currentThermalStatus >=
                android.os.PowerManager.THERMAL_STATUS_CRITICAL -> {
                while (pm.currentThermalStatus >=
                    android.os.PowerManager.THERMAL_STATUS_SEVERE
                ) {
                    kotlinx.coroutines.delay(5_000)
                }
            }
            pm.currentThermalStatus >=
                android.os.PowerManager.THERMAL_STATUS_SEVERE ->
                kotlinx.coroutines.delay(1_500)
        }
    }
}

class AnalysisWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (isThermallyThrottled(context)) return Result.retry()
        // Subtitle generation is user-initiated and CPU/memory
        // hungry; running analysis alongside it starves the ASR
        // decode and keeps the SoC hot enough to trip thermal
        // gates. Defer until the subtitle queue drains.
        val subtitleActive = runCatching {
            androidx.work.WorkManager.getInstance(context)
                .getWorkInfosForUniqueWork(
                    com.cjy.gallery.subtitle.SubtitleGenQueue.WORK_NAME
                ).get().any {
                    it.state == androidx.work.WorkInfo.State.RUNNING ||
                        it.state == androidx.work.WorkInfo.State.ENQUEUED
                }
        }.getOrDefault(false)
        if (subtitleActive) return Result.retry()
        val full = inputData.getBoolean(KEY_FULL, false)
        // Run long passes as a dataSync foreground service
        // (build-52): Samsung MARs force-stops empty-state
        // processes and the cached-app freezer pauses background
        // workers mid-pass, so plain background work never
        // finishes a long first pass on this device. Short
        // incremental passes (e.g. one new screenshot) stay plain
        // background work — no FGS promotion, no notification
        // churn on every MediaStore insert.
        // The first real pass (no cache yet) is long too: without
        // FGS it died at the expedited-job timeout over and over
        // and 智能清理 stayed on 尚未检测 forever.
        val firstPass = !File(context.filesDir, "analysis-cache.json").exists()
        if (full || firstPass) runCatching { setForeground(foregroundInfo(context)) }
        val index = IndexDb(context)
        return try {
            if (full) index.clearAnalysis()
            setProgress(workDataOf(KEY_STAGE to "加载媒体库", KEY_FRACTION to 0f))
            val items = loadItems(context, index)
            // Stage fault isolation: a failure in duplicate
            // detection must not starve 智能清理 of results (and
            // vice versa) — each stage saves what it computed.
            val dupGroups = runCatching {
                DuplicateDetector.detect(context, items, index) { stage, f, done, total ->
                    setProgressAsync(
                        workDataOf(
                            KEY_STAGE to stage, KEY_FRACTION to f * 0.6f,
                            KEY_DONE to done, KEY_TOTAL to total
                        )
                    )
                }
            }.getOrElse {
                android.util.Log.w("AnalysisWorker", "duplicate stage failed", it)
                emptyList()
            }
            // Persist duplicate results immediately: if the
            // cleanup stage is interrupted, the 查重 screen
            // still opens with fresh groups (build-47). Keep
            // the previous cleanup categories until stage 2
            // replaces them.
            val priorCleanup = AnalysisCache.load(context, items)?.cleanup ?: emptyList()
            AnalysisCache.save(context, dupGroups, priorCleanup)
            setProgress(workDataOf(KEY_STAGE to "智能清理分析", KEY_FRACTION to 0.6f))
            val cleanup = runCatching {
                Cleanup.scan(context, items, index) { done, total ->
                    setProgressAsync(
                        workDataOf(
                            KEY_STAGE to "智能清理分析",
                            KEY_FRACTION to 0.6f + 0.4f * done / total.coerceAtLeast(1),
                            KEY_DONE to done, KEY_TOTAL to total
                        )
                    )
                }
            }.getOrElse {
                android.util.Log.w("AnalysisWorker", "cleanup stage failed", it)
                priorCleanup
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
        // SEVERE is routine while gaming/charging on this device
        // and deferred every pass indefinitely; only CRITICAL
        // (real shutdown risk) defers now.
        return runCatching {
            pm.currentThermalStatus >= PowerManager.THERMAL_STATUS_CRITICAL
        }.getOrDefault(false)
    }

    private fun foregroundInfo(context: Context): androidx.work.ForegroundInfo {
        val channelId = "analysis"
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        if (nm?.getNotificationChannel(channelId) == null) {
            nm?.createNotificationChannel(
                android.app.NotificationChannel(
                    channelId, "相册整理",
                    android.app.NotificationManager.IMPORTANCE_LOW
                )
            )
        }
        val notification = androidx.core.app.NotificationCompat.Builder(context, channelId)
            .setContentTitle("拉画相册正在整理")
            .setContentText("后台分析重复项与智能清理，完成后打开即看结果")
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setOngoing(true)
            .setSilent(true)
            .build()
        return if (android.os.Build.VERSION.SDK_INT >= 29) {
            androidx.work.ForegroundInfo(
                4711, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            androidx.work.ForegroundInfo(4711, notification)
        }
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
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"

        private val constraints: Constraints
            get() = Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build()

        /**
         * Incremental pass (only new/changed files are analyzed).
         *
         * Expedited (build-51): regular one-time work on
         * Android 16 is deferred by JobScheduler flexibility
         * for hours (observed on device: jobs sat Ready=false
         * with FLEXIBILITY unsatisfied while results stayed
         * stale). Expedited work bypasses flexibility, so new
         * media is analyzed promptly; quota exhaustion falls
         * back to a regular request. KEEP so a running pass is
         * never cancelled by a later enqueue (see below).
         */
        fun enqueueIncremental(context: Context) {
            val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
                .setExpedited(
                    androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            // KEEP, not REPLACE: enqueueIncremental fires on every
            // launch and MediaStore change, and REPLACE kept
            // cancelling the running pass before it could finish
            // (device jobscheduler showed AnalysisWorker jobs
            // starting and being canceled in a loop, so results
            // never landed). Per-file fingerprints persist, so
            // letting the current pass run to completion is both
            // safe and sufficient; the next launch queues a fresh
            // pass for anything newer.
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME, ExistingWorkPolicy.KEEP, request
            )
        }

        /** User-forced full pass （重新检测）: clears per-file caches. */
        fun enqueueFull(context: Context) {
            val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
                .setExpedited(
                    androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST
                )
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

        /**
         * Expedited first pass after install/update (build-47):
         * results must be warm before the user first opens
         * 查重/智能清理， not computed on demand. Runs as
         * expedited when quota allows, else non-expedited.
         */
        fun enqueueExpeditedFirstRun(context: Context) {
            // Expedited jobs only support network/storage
            // constraints — batteryNotLow throws
            // IllegalArgumentException at build() (build-47
            // crash). No constraints here; the thermal guard in
            // doWork still defers under severe throttling.
            val request = OneTimeWorkRequestBuilder<AnalysisWorker>()
                .setExpedited(
                    androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_NAME, ExistingWorkPolicy.KEEP, request
            )
        }

        /**
         * Daily refresh so results stay warm. Build-47: charging
         * is no longer required — incremental passes are cheap
         * (fingerprints persist), and a charging-only gate left
         * results stale for days on this device.
         */
        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<AnalysisWorker>(
                24, TimeUnit.HOURS
            )
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
            )
        }
    }
}
