package com.cjy.gallery.data

import android.content.Context
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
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
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Google Drive backup engine: uploads local media into the
 * "拉画相册备份" Drive folder, skipping anything already there
 * (dedupe by name+size+MD5, Drive id retained).
 * Runs manually from the UI or periodically via WorkManager.
 */
object DriveBackup {

    data class State(
        val running: Boolean = false,
        val currentName: String = "",
        val done: Int = 0,
        val total: Int = 0,
        val fileProgress: Float = 0f,
        val error: String? = null,
        val message: String? = null
    )

    /** Outcome of a backup run, with the error classified for retry (H14). */
    data class BackupOutcome(
        val error: String?,
        val permanent: Boolean = false
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    // M12: a real mutex (not check-then-set) so manual + periodic runs
    // can never overlap, whichever unique-work name scheduled them.
    private val backupMutex = Mutex()

    /** Backs up [items] (or the whole library when null). Returns error text or null. */
    suspend fun runBackup(
        context: Context,
        items: List<MediaItem>? = null
    ): String? = runBackupOutcome(context, items).error

    suspend fun runBackupOutcome(
        context: Context,
        items: List<MediaItem>? = null
    ): BackupOutcome = withContext(Dispatchers.IO) {
        if (!backupMutex.tryLock()) {
            return@withContext BackupOutcome("备份正在进行中")
        }
        try {
            runBackupLocked(context, items)
        } finally {
            backupMutex.unlock()
        }
    }

    private suspend fun runBackupLocked(
        context: Context,
        items: List<MediaItem>?
    ): BackupOutcome {
        if (!CloudStore.driveConnected(context)) {
            return BackupOutcome("Google Drive 未连接", permanent = true)
        }
        _state.value = State(running = true)
        return try {
            val folderId = DriveClient.ensureBackupFolder(context).getOrElse {
                _state.value = State(error = it.message)
                return BackupOutcome(it.message, permanent = isPermanent(it))
            }
            val index = DriveClient.backupIndex(context, folderId).getOrElse {
                _state.value = State(error = it.message)
                return BackupOutcome(it.message, permanent = isPermanent(it))
            }.mapValues { it.value.toMutableList() }.toMutableMap()

            val all = items ?: MediaRepository.loadMedia(context)
                .filter { !it.isTrashed }
            _state.value = State(running = true, total = all.size)

            var failures = 0
            var permanentFailure: String? = null
            all.forEachIndexed { i, item ->
                _state.update {
                    it.copy(currentName = item.name, done = i, fileProgress = 0f)
                }
                // Candidates under this name, plus legacy "backup_$name"
                // entries left by the old naming bug (H12).
                val candidates = (index[item.name].orEmpty() +
                    index["backup_${item.name}"].orEmpty())
                val sizeMatches = candidates.filter { it.sizeBytes == item.sizeBytes }
                if (sizeMatches.isNotEmpty() && sizeMatches.all { it.md5.isEmpty() }) {
                    return@forEachIndexed // name+size match, no MD5 to dispute it
                }
                val temp = copyWithMd5(context, item)
                if (temp == null) {
                    failures++
                    return@forEachIndexed
                }
                try {
                    val actualSize = temp.first.length()
                    val alreadyThere = candidates.any { entry ->
                        entry.sizeBytes == actualSize &&
                            (entry.md5.isEmpty() ||
                                entry.md5.equals(temp.second, ignoreCase = true))
                    }
                    if (alreadyThere) {
                        return@forEachIndexed // name+size+MD5 match (M12)
                    }
                    val mime = android.webkit.MimeTypeMap.getSingleton()
                        .getMimeTypeFromExtension(
                            item.name.substringAfterLast('.', "").lowercase()
                        ) ?: if (item.isVideo) "video/mp4" else "image/jpeg"
                    val r = DriveClient.uploadFile(
                        context, temp.first, folderId, mime,
                        displayName = item.name
                    ) { p ->
                        _state.update { it.copy(fileProgress = p) }
                    }
                    val driveId = r.getOrNull()
                    if (driveId == null) {
                        failures++
                        val err = r.exceptionOrNull()
                        if (err != null && isPermanent(err)) {
                            permanentFailure = err.message
                        }
                    } else {
                        index.getOrPut(item.name) { mutableListOf() }.add(
                            DriveClient.BackupEntry(actualSize, temp.second, driveId)
                        )
                    }
                } finally {
                    temp.first.parentFile?.deleteRecursively()
                }
            }
            CloudStore.setDriveLastBackupMs(context, System.currentTimeMillis())
            val errorText = when {
                permanentFailure != null -> permanentFailure
                failures > 0 -> "有 $failures 个文件备份失败，下次会自动重试"
                else -> null
            }
            _state.value = State(done = all.size, total = all.size, error = errorText)
            BackupOutcome(
                error = if (failures > 0) (permanentFailure ?: "有 $failures 个文件备份失败") else null,
                permanent = permanentFailure != null
            )
        } catch (e: CancellationException) {
            _state.value = State(error = "备份已取消")
            throw e
        } catch (e: Exception) {
            _state.value = State(error = e.message)
            BackupOutcome(e.message, permanent = isPermanent(e))
        }
    }

    /** H14: auth/permission errors never fix themselves by retrying. */
    internal fun isPermanent(e: Throwable): Boolean {
        val msg = (e.message ?: "").lowercase()
        return msg.contains("登录已过期") || msg.contains("未连接") ||
            msg.contains("401") || msg.contains("403") ||
            msg.contains("permission") || msg.contains("insufficient") ||
            msg.contains("授权") || msg.contains("storagequota") ||
            msg.contains("quotaexceeded") || msg.contains("空间不足")
    }

    /**
     * Copies a MediaStore item to a temp file, returning file + MD5 hex.
     * H12/M12: the temp file lives in a unique per-item subdirectory and
     * keeps the ORIGINAL name, so concurrent runs never collide and the
     * Drive name always matches the dedupe key.
     */
    private fun copyWithMd5(context: Context, item: MediaItem): Pair<File, String>? {
        val safeName = item.name.replace('/', '_').replace('\\', '_')
            .ifEmpty { "media_${item.id}" }
        val dir = File(
            context.cacheDir,
            "drive_backup_tmp/${item.id}_${System.nanoTime()}"
        )
        return try {
            dir.mkdirs()
            val file = File(dir, safeName)
            val digest = MessageDigest.getInstance("MD5")
            context.contentResolver.openInputStream(item.uri)?.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        digest.update(buf, 0, r)
                    }
                }
            } ?: run {
                dir.deleteRecursively()
                return null
            }
            file to digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: CancellationException) {
            dir.deleteRecursively()
            throw e
        } catch (e: Exception) {
            dir.deleteRecursively()
            null
        }
    }

    // ---- WorkManager scheduling ----

    private fun autoConstraints(context: Context): Constraints {
        val builder = Constraints.Builder()
            .setRequiredNetworkType(
                if (CloudStore.driveBackupWifiOnly(context)) NetworkType.UNMETERED
                else NetworkType.CONNECTED
            )
        if (CloudStore.driveBackupChargingOnly(context)) {
            builder.setRequiresCharging(true)
        }
        return builder.build()
    }

    /** (Re)schedules the periodic auto-backup according to preferences. */
    fun scheduleAutoBackup(context: Context) {
        val wm = WorkManager.getInstance(context)
        if (!CloudStore.driveAutoBackup(context) || !CloudStore.driveConnected(context)) {
            wm.cancelUniqueWork(PERIODIC_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<DriveBackupWorker>(6, TimeUnit.HOURS)
            .setConstraints(autoConstraints(context))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(
            PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    /**
     * Manual "backup now" (H14): the user explicitly asked, so WiFi /
     * charging preferences do NOT apply — only a network connection is
     * required. The queued state is surfaced immediately so the tap
     * never looks like a no-op.
     */
    fun enqueueManualBackup(context: Context) {
        _state.update {
            if (it.running) it else it.copy(
                error = null,
                message = "备份已排队，马上开始（手动备份不受 WiFi 限制）"
            )
        }
        val request = OneTimeWorkRequestBuilder<DriveBackupWorker>()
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

    private const val PERIODIC_NAME = "drive-auto-backup"
    private const val MANUAL_NAME = "drive-manual-backup"
}

class DriveBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!CloudStore.driveConnected(applicationContext)) return Result.success()
        val outcome = DriveBackup.runBackupOutcome(applicationContext)
        val error = outcome.error ?: return Result.success()
        // H14: permanent errors fail visibly; transient ones retry a
        // bounded number of times with WorkManager backoff.
        return if (outcome.permanent || runAttemptCount >= 3) {
            Result.failure(workDataOf("error" to error))
        } else {
            Result.retry()
        }
    }
}
