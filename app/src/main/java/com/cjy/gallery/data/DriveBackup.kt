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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Google Drive backup engine: uploads local media into the
 * "拉画相册备份" Drive folder, skipping anything already there
 * (dedupe by name+size, or MD5 when Drive reports a checksum).
 * Runs manually from the UI or periodically via WorkManager.
 */
object DriveBackup {

    data class State(
        val running: Boolean = false,
        val currentName: String = "",
        val done: Int = 0,
        val total: Int = 0,
        val fileProgress: Float = 0f,
        val error: String? = null
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** Backs up [items] (or the whole library when null). Returns error text or null. */
    suspend fun runBackup(
        context: Context,
        items: List<MediaItem>? = null
    ): String? = withContext(Dispatchers.IO) {
        if (_state.value.running) return@withContext "备份正在进行中"
        if (!CloudStore.driveConnected(context)) return@withContext "Google Drive 未连接"
        _state.value = State(running = true)
        try {
            val folderId = DriveClient.ensureBackupFolder(context).getOrElse {
                _state.value = State(error = it.message)
                return@withContext it.message
            }
            val index = DriveClient.backupIndex(context, folderId).getOrElse {
                _state.value = State(error = it.message)
                return@withContext it.message
            }.toMutableMap()

            val all = items ?: MediaRepository.loadMedia(context)
                .filter { !it.isTrashed }
            _state.value = State(running = true, total = all.size)

            var failures = 0
            all.forEachIndexed { i, item ->
                _state.value = _state.value.copy(
                    currentName = item.name, done = i, fileProgress = 0f
                )
                val existing = index[item.name]
                if (existing != null && existing.sizeBytes == item.sizeBytes) {
                    return@forEachIndexed // name+size match: already backed up
                }
                val temp = copyWithMd5(context, item.uri, item.name)
                if (temp == null) {
                    failures++
                    return@forEachIndexed
                }
                try {
                    if (existing != null && existing.md5.isNotEmpty() &&
                        existing.md5.equals(temp.second, ignoreCase = true)
                    ) {
                        return@forEachIndexed // same content under this name
                    }
                    val mime = android.webkit.MimeTypeMap.getSingleton()
                        .getMimeTypeFromExtension(
                            item.name.substringAfterLast('.', "").lowercase()
                        ) ?: if (item.isVideo) "video/mp4" else "image/jpeg"
                    val r = DriveClient.uploadFile(
                        context, temp.first, folderId, mime
                    ) { p ->
                        _state.value = _state.value.copy(fileProgress = p)
                    }
                    if (r.isFailure) {
                        failures++
                    } else {
                        index[item.name] = DriveClient.BackupEntry(
                            item.sizeBytes, temp.second
                        )
                    }
                } finally {
                    temp.first.delete()
                }
            }
            CloudStore.setDriveLastBackupMs(context, System.currentTimeMillis())
            _state.value = State(
                done = all.size, total = all.size,
                error = if (failures > 0) "有 $failures 个文件备份失败，下次会自动重试" else null
            )
            if (failures > 0) "有 $failures 个文件备份失败" else null
        } catch (e: Exception) {
            _state.value = State(error = e.message)
            e.message
        }
    }

    /** Copies a MediaStore item to a temp file, returning file + MD5 hex. */
    private fun copyWithMd5(context: Context, uri: Uri, name: String): Pair<File, String>? {
        return try {
            val file = File(context.cacheDir, "backup_$name")
            val digest = MessageDigest.getInstance("MD5")
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        digest.update(buf, 0, r)
                    }
                }
            } ?: return null
            file to digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            null
        }
    }

    // ---- WorkManager scheduling ----

    private fun constraints(context: Context): Constraints {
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
            .setConstraints(constraints(context))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(
            PERIODIC_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    /** Manual "backup now" — still respects the WiFi/charging preferences. */
    fun enqueueManualBackup(context: Context) {
        val request = OneTimeWorkRequestBuilder<DriveBackupWorker>()
            .setConstraints(constraints(context))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            MANUAL_NAME, ExistingWorkPolicy.REPLACE, request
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
        val error = DriveBackup.runBackup(applicationContext)
        return if (error == null) Result.success() else Result.retry()
    }
}
