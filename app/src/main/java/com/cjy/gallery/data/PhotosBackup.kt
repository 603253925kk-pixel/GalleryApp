package com.cjy.gallery.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Google Photos full incremental backup (build-40).
 *
 * Replaces the old "most recent 50" one-shot upload: every local
 * media item not yet backed up is queued, uploaded in the
 * background via WorkManager, and tracked per file (PhotosClient
 * uploaded-keys + IndexDb photos_ms) so process death, cancellation
 * and re-runs all resume exactly where they left off — finished
 * items are never re-uploaded. Progress is exposed as
 * 已备份 N / 共 M for the cloud tab.
 */
object PhotosBackup {

    data class State(
        val running: Boolean = false,
        val queued: Boolean = false,
        val currentName: String = "",
        /** Items confirmed backed up (previous runs + this run). */
        val backed: Int = 0,
        /** All local media in scope. */
        val total: Int = 0,
        val fileProgress: Float = 0f,
        val error: String? = null,
        val message: String? = null
    )

    data class BackupOutcome(
        val error: String?,
        val permanent: Boolean = false
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val backupMutex = Mutex()

    suspend fun runBackupOutcome(context: Context): BackupOutcome =
        withContext(Dispatchers.IO) {
            if (!backupMutex.tryLock()) {
                return@withContext BackupOutcome("备份正在进行中")
            }
            try {
                runBackupLocked(context)
            } finally {
                backupMutex.unlock()
            }
        }

    private suspend fun runBackupLocked(context: Context): BackupOutcome {
        if (PhotosClient.accessToken(context) == null) {
            val msg = "谷歌相册未连接或登录已过期，请重新连接"
            _state.value = State(error = msg)
            return BackupOutcome(msg, permanent = true)
        }
        _state.value = State(running = true)
        return try {
            // Fail fast on account-level problems (e.g. no Google
            // Photos account yet) with the friendly guidance.
            PhotosClient.ensureAlbum(context).getOrElse {
                val msg = GoogleApiErrors.friendly(it)
                _state.value = State(error = msg)
                return BackupOutcome(msg, permanent = GoogleApiErrors.isPermanent(it))
            }
            val all = MediaRepository.loadMedia(context).filter { !it.isTrashed }
            val indexDb = IndexDb(context)
            val uploaded = PhotosClient.uploadedKeys(context)
            fun isBacked(item: MediaItem): Boolean {
                if (item.cacheKey in uploaded) return true
                val path = item.filePath ?: return false
                val entry = indexDb.get(path) ?: return false
                return entry.photosMs != null && entry.size == item.sizeBytes
            }
            var backed = all.count { isBacked(it) }
            val todo = all.filter { !isBacked(it) }
            _state.value = State(running = true, backed = backed, total = all.size)
            if (todo.isEmpty()) {
                _state.value = State(
                    backed = backed, total = all.size,
                    message = "已备份 $backed / 共 ${all.size}，全部备份完成"
                )
                return BackupOutcome(null)
            }
            var failures = 0
            var permanentFailure: String? = null
            // Drain the whole queue in batches; per-item state is
            // persisted immediately, so an interrupted run resumes
            // with only the unfinished items.
            for (batch in todo.chunked(BATCH_SIZE)) {
                if (permanentFailure != null) break
                for (item in batch) {
                    _state.update {
                        it.copy(
                            currentName = item.name, backed = backed,
                            fileProgress = 0f
                        )
                    }
                    val r = PhotosClient.uploadMedia(context, item) { p ->
                        _state.update { it.copy(fileProgress = p) }
                    }
                    if (r.isSuccess) {
                        PhotosClient.markUploaded(context, item.cacheKey)
                        item.filePath?.let { path ->
                            indexDb.markPhotosBacked(path, item.sizeBytes)
                        }
                        backed++
                    } else {
                        failures++
                        val err = r.exceptionOrNull()
                        if (err != null && GoogleApiErrors.isPermanent(err)) {
                            permanentFailure = GoogleApiErrors.friendly(err)
                            break
                        }
                    }
                }
            }
            val errorText = when {
                permanentFailure != null -> permanentFailure
                failures > 0 -> "有 $failures 个文件备份失败，下次会自动重试"
                else -> null
            }
            _state.value = State(
                backed = backed, total = all.size, error = errorText,
                message = "已备份 $backed / 共 ${all.size}"
            )
            BackupOutcome(
                error = if (failures > 0 || permanentFailure != null) {
                    permanentFailure ?: "有 $failures 个文件备份失败"
                } else null,
                permanent = permanentFailure != null
            )
        } catch (e: CancellationException) {
            _state.value = State(error = "备份已取消，已传完的不会重复传")
            throw e
        } catch (e: Exception) {
            val msg = GoogleApiErrors.friendly(e)
            _state.value = State(error = msg)
            BackupOutcome(msg, permanent = GoogleApiErrors.isPermanent(e))
        }
    }

    /**
     * Manual "立即备份全部": user-initiated, so only a network
     * connection is required (no Wi-Fi-only gate exists for Photos;
     * the Drive Wi-Fi preference does not apply here). Runs as
     * unique background work that survives leaving the page and
     * process death.
     */
    fun enqueueManualBackup(context: Context) {
        _state.update {
            if (it.running) it else it.copy(
                queued = true, error = null,
                message = "备份已排队，马上开始（后台进行，关掉页面也会继续）"
            )
        }
        val request = OneTimeWorkRequestBuilder<PhotosBackupWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_NAME, ExistingWorkPolicy.KEEP, request
        )
    }

    fun cancelBackup(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(MANUAL_NAME)
        _state.update { it.copy(queued = false) }
    }

    private const val BATCH_SIZE = 20
    private const val MANUAL_NAME = "photos-manual-backup"
}

class PhotosBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!PhotosClient.connected(applicationContext)) return Result.success()
        val outcome = PhotosBackup.runBackupOutcome(applicationContext)
        val error = outcome.error ?: return Result.success()
        return if (outcome.permanent || runAttemptCount >= 3) {
            Result.failure(workDataOf("error" to error))
        } else {
            Result.retry()
        }
    }
}
