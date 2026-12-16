package com.cjy.gallery.subtitle

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.coroutineContext

enum class DlStatus { IDLE, RUNNING, PAUSED, DONE, FAILED }

data class DlState(
    val modelId: String,
    val status: DlStatus = DlStatus.IDLE,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val speedBps: Long = 0,
    val etaSec: Long = -1,
    val sourceLabel: String = "",
    val error: String? = null
) {
    val fraction: Float
        get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/** Transient download failure (network/5xx/429): WorkManager should retry. */
class TransientDlException(message: String) : Exception(message)

/** Permanent download failure (disk full, SHA on all sources, install). */
class PermanentDlException(message: String) : Exception(message)

/**
 * Owns model-download state and WorkManager scheduling. Downloads run in
 * a foreground worker so leaving the settings screen (or the app) does
 * not kill them; partial progress persists on disk (see BlockDownloader)
 * so pause/process-death resume where they left off.
 */
object DownloadController {
    private val _states = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val states: StateFlow<Map<String, DlState>> = _states.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cancelIntents = mutableSetOf<String>()

    fun state(model: AsrModel): DlState =
        _states.value[model.id] ?: DlState(model.id, totalBytes = model.sizeBytes)

    internal fun update(state: DlState) {
        // M23: CAS update so the speed sampler can never overwrite a
        // PAUSED/FAILED transition with a stale read-modify-write.
        _states.update { it + (state.modelId to state) }
    }

    internal fun updateState(model: AsrModel, transform: (DlState) -> DlState) {
        _states.update { map ->
            val cur = map[model.id] ?: DlState(model.id, totalBytes = model.sizeBytes)
            map + (model.id to transform(cur))
        }
    }

    fun wifiOnly(context: Context): Boolean =
        context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
            .getBoolean("dl_wifi_only", false)

    fun setWifiOnly(context: Context, v: Boolean) {
        context.getSharedPreferences("subtitle_settings", Context.MODE_PRIVATE)
            .edit().putBoolean("dl_wifi_only", v).apply()
    }

    fun isMetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        return cm.isActiveNetworkMetered
    }

    fun start(context: Context, model: AsrModel) {
        synchronized(cancelIntents) { cancelIntents.remove(model.id) }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (wifiOnly(context)) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .build()
        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(ModelDownloadWorker.KEY_MODEL_ID to model.id))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag("model-download")
            .build()
        // H13: resuming from PAUSED/FAILED must REPLACE any cancelling
        // work; KEEP silently dropped the new request and left the UI
        // stuck on RUNNING forever. A genuinely running download is
        // left alone.
        val policy = if (state(model).status == DlStatus.RUNNING) {
            ExistingWorkPolicy.KEEP
        } else {
            ExistingWorkPolicy.REPLACE
        }
        WorkManager.getInstance(context).enqueueUniqueWork(workName(model), policy, req)
        updateState(model) { it.copy(status = DlStatus.RUNNING, error = null) }
        observeWork(context, model)
    }

    /** Pause keeps the partial file + block map; resume continues from it. */
    fun pause(context: Context, model: AsrModel) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(model))
        updateState(model) { it.copy(status = DlStatus.PAUSED, speedBps = 0, etaSec = -1) }
    }

    fun cancel(context: Context, model: AsrModel) {
        synchronized(cancelIntents) { cancelIntents.add(model.id) }
        WorkManager.getInstance(context).cancelUniqueWork(workName(model))
        updateState(model) { it.copy(status = DlStatus.PAUSED, speedBps = 0, etaSec = -1) }
        // H13: cancelUniqueWork is async — only delete the partial once
        // the worker has actually reached a terminal state, so we never
        // delete files under a still-writing worker.
        scope.launch {
            awaitWorkTerminal(context, model)
            synchronized(cancelIntents) { cancelIntents.remove(model.id) }
            BlockDownloader.clearPartial(context, model)
            update(DlState(model.id, totalBytes = model.sizeBytes))
        }
    }

    private suspend fun awaitWorkTerminal(context: Context, model: AsrModel) {
        val wm = WorkManager.getInstance(context)
        withTimeoutOrNull(15_000) {
            while (true) {
                val infos = runCatching {
                    wm.getWorkInfosForUniqueWork(workName(model)).get()
                }.getOrNull()
                if (infos.isNullOrEmpty() || infos.all { it.state.isFinished }) break
                delay(200)
            }
        }
    }

    /**
     * H13/M23: drives UI state from real WorkInfo so the UI can never
     * claim RUNNING while no work exists (or vice versa).
     */
    private fun observeWork(context: Context, model: AsrModel) {
        scope.launch {
            val wm = WorkManager.getInstance(context)
            var emptyPolls = 0
            while (true) {
                val infos = runCatching {
                    wm.getWorkInfosForUniqueWork(workName(model)).get()
                }.getOrNull()
                val info = infos?.firstOrNull()
                if (info == null) {
                    // Work may not be visible for a moment after enqueue.
                    if (++emptyPolls > 20) {
                        // No work exists but state may still claim
                        // RUNNING (finished+pruned, or lost): reconcile
                        // with disk reality instead of freezing.
                        if (ModelManager.isDownloaded(context, model)) {
                            update(
                                DlState(
                                    model.id, DlStatus.DONE,
                                    model.sizeBytes, model.sizeBytes
                                )
                            )
                        } else if (state(model).status == DlStatus.RUNNING) {
                            val partial = BlockDownloader.partialProgress(context, model)
                            updateState(model) {
                                it.copy(
                                    status = DlStatus.PAUSED, speedBps = 0,
                                    etaSec = -1,
                                    downloadedBytes = partial?.first
                                        ?: it.downloadedBytes
                                )
                            }
                        }
                        break
                    }
                    delay(500)
                    continue
                }
                when (info.state) {
                    WorkInfo.State.SUCCEEDED -> {
                        update(
                            DlState(model.id, DlStatus.DONE, model.sizeBytes, model.sizeBytes)
                        )
                        break
                    }
                    WorkInfo.State.FAILED -> {
                        val msg = info.outputData.getString("error") ?: "下载失败"
                        updateState(model) {
                            it.copy(status = DlStatus.FAILED, error = msg, speedBps = 0)
                        }
                        break
                    }
                    WorkInfo.State.CANCELLED -> {
                        val cancelling = synchronized(cancelIntents) {
                            model.id in cancelIntents
                        }
                        if (!cancelling && state(model).status == DlStatus.RUNNING) {
                            // Cancelled underneath us (e.g. constraints):
                            // reflect reality instead of a frozen RUNNING.
                            val partial = BlockDownloader.partialProgress(context, model)
                            updateState(model) {
                                it.copy(
                                    status = DlStatus.PAUSED, speedBps = 0, etaSec = -1,
                                    downloadedBytes = partial?.first ?: it.downloadedBytes
                                )
                            }
                        }
                        break
                    }
                    else -> {
                        // ENQUEUED/RUNNING/BLOCKED: keep RUNNING only while
                        // work truly exists.
                        if (state(model).status != DlStatus.RUNNING) {
                            updateState(model) { it.copy(status = DlStatus.RUNNING) }
                        }
                        delay(1000)
                    }
                }
            }
        }
    }

    /** Rebuild PAUSED states from on-disk partials after process restart. */
    fun refreshFromDisk(context: Context) {
        AsrModel.entries.forEach { model ->
            if (ModelManager.isDownloaded(context, model)) return@forEach
            val cur = _states.value[model.id]
            if (cur?.status == DlStatus.RUNNING) {
                // A RUNNING state whose observer died (or whose work
                // finished while nobody watched) froze the UI at
                // 100% forever. Re-attach the observer: it reads
                // real WorkInfo and corrects the state.
                observeWork(context, model)
                return@forEach
            }
            val partial = BlockDownloader.partialProgress(context, model)
            if (partial != null) {
                update(
                    DlState(
                        model.id, DlStatus.PAUSED,
                        downloadedBytes = partial.first, totalBytes = partial.second
                    )
                )
            }
        }
    }

    fun workName(model: AsrModel) = "model-dl-${model.id}"
}

class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val modelId = intent.getStringExtra(EXTRA_MODEL_ID) ?: return
        val model = AsrModel.entries.firstOrNull { it.id == modelId } ?: return
        when (intent.action) {
            ACTION_PAUSE -> DownloadController.pause(context, model)
            ACTION_CANCEL -> DownloadController.cancel(context, model)
        }
    }

    companion object {
        const val ACTION_PAUSE = "com.cjy.gallery.DL_PAUSE"
        const val ACTION_CANCEL = "com.cjy.gallery.DL_CANCEL"
        const val EXTRA_MODEL_ID = "model_id"
    }
}

class ModelDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val modelId = inputData.getString(KEY_MODEL_ID) ?: return Result.failure()
        val model = AsrModel.entries.firstOrNull { it.id == modelId }
            ?: return Result.failure()
        val context = applicationContext
        // M23: setForeground can throw (e.g. FGS start restrictions);
        // surface it in state instead of dying with a stuck RUNNING UI.
        try {
            setForeground(
                foregroundInfo(
                    model, DlState(model.id, DlStatus.RUNNING, totalBytes = model.sizeBytes)
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DownloadController.updateState(model) {
                it.copy(error = "无法启动前台下载服务：${e.message}，继续尝试后台下载")
            }
        }
        DownloadController.updateState(model) {
            it.copy(status = DlStatus.RUNNING, error = null)
        }
        return try {
            val result = BlockDownloader.download(context, model) { st ->
                DownloadController.update(st)
                runCatching {
                    setProgress(
                        workDataOf(
                            "downloaded" to st.downloadedBytes,
                            "total" to st.totalBytes,
                            "speed" to st.speedBps,
                            "eta" to st.etaSec
                        )
                    )
                }
                runCatching { setForeground(foregroundInfo(model, st)) }
            }
            if (result.isSuccess) {
                DownloadController.update(
                    DlState(model.id, DlStatus.DONE, model.sizeBytes, model.sizeBytes)
                )
                Result.success()
            } else {
                val ex = result.exceptionOrNull()
                val msg = ex?.message ?: "下载失败"
                if (isTransient(ex) && runAttemptCount < 3) {
                    // M23: transient IO failure retries with backoff
                    // instead of failing permanently after one drop.
                    DownloadController.updateState(model) {
                        it.copy(
                            status = DlStatus.RUNNING, speedBps = 0,
                            error = "网络中断，稍后自动重试（第 ${runAttemptCount + 1} 次）"
                        )
                    }
                    Result.retry()
                } else {
                    DownloadController.updateState(model) {
                        it.copy(status = DlStatus.FAILED, error = msg, speedBps = 0)
                    }
                    Result.failure(workDataOf("error" to msg))
                }
            }
        } catch (e: CancellationException) {
            // Paused/cancelled: partial + block map stay on disk for resume.
            throw e
        } catch (e: Exception) {
            if (isTransient(e) && runAttemptCount < 3) {
                Result.retry()
            } else {
                DownloadController.updateState(model) {
                    it.copy(
                        status = DlStatus.FAILED,
                        error = e.message ?: "下载失败",
                        speedBps = 0
                    )
                }
                Result.failure(workDataOf("error" to (e.message ?: "下载失败")))
            }
        }
    }

    private fun isTransient(e: Throwable?): Boolean {
        if (e == null) return false
        if (e is TransientDlException || e is IOException) return true
        if (e is PermanentDlException) return false
        val msg = (e.message ?: "").lowercase()
        return msg.contains("timeout") || msg.contains("timed out") ||
            msg.contains("connection") || msg.contains("network") ||
            msg.contains("http 429") || msg.contains("http 5") ||
            msg.contains("下载中断") || msg.contains("无法连接")
    }

    private fun foregroundInfo(model: AsrModel, st: DlState): ForegroundInfo {
        val context = applicationContext
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "字幕模型下载", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val pct = (st.fraction * 100).toInt()
        val speedText = if (st.speedBps > 0) " · ${formatSpeed(st.speedBps)}" else ""
        val etaText = if (st.etaSec >= 0) " · 约${formatEta(st.etaSec)}" else ""
        val pauseIntent = PendingIntent.getBroadcast(
            context, model.id.hashCode() * 2,
            Intent(context, DownloadActionReceiver::class.java).apply {
                action = DownloadActionReceiver.ACTION_PAUSE
                putExtra(DownloadActionReceiver.EXTRA_MODEL_ID, model.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = PendingIntent.getBroadcast(
            context, model.id.hashCode() * 2 + 1,
            Intent(context, DownloadActionReceiver::class.java).apply {
                action = DownloadActionReceiver.ACTION_CANCEL
                putExtra(DownloadActionReceiver.EXTRA_MODEL_ID, model.id)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification: Notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("下载字幕模型：${model.label}")
            .setContentText(
                "${formatMb(st.downloadedBytes)} / ${formatMb(st.totalBytes)} MB$speedText$etaText"
            )
            .setProgress(100, pct, st.totalBytes <= 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, "暂停", pauseIntent)
            .addAction(0, "取消", cancelIntent)
            .build()
        val id = 7000 + (model.id.hashCode() and 0xFF)
        return if (Build.VERSION.SDK_INT >= 34) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    companion object {
        const val KEY_MODEL_ID = "model_id"
        const val CHANNEL_ID = "model_downloads"

        fun formatMb(bytes: Long): String =
            String.format(java.util.Locale.US, "%.0f", bytes / 1_048_576.0)

        fun formatSpeed(bps: Long): String =
            String.format(java.util.Locale.US, "%.1f MB/s", bps / 1_048_576.0)

        fun formatEta(sec: Long): String = when {
            sec < 60 -> "${sec}秒"
            sec < 3600 -> "${sec / 60}分${sec % 60}秒"
            else -> "${sec / 3600}小时${(sec % 3600) / 60}分"
        }
    }
}

/**
 * Resumable parallel block downloader.
 *
 * The file is split into 8MB blocks. A JSON block map next to the .part
 * file records which blocks are complete (plus source URL + ETag), so
 * pausing, process death, or a network drop resumes from the block map
 * instead of byte zero. Four workers fetch blocks concurrently
 * (single-stream with persisted progress when the server does not
 * honour Range). Sources are probed up front; a source whose size
 * disagrees with the known model size is skipped, a SHA-256 mismatch
 * moves to the next source before any data is discarded, and switching
 * sources invalidates the partial (bytes may differ between sources).
 */
object BlockDownloader {
    private const val BLOCK_SIZE = 8L * 1024 * 1024
    private const val PARALLEL = 4
    private const val MAX_ATTEMPTS = 5

    private class RangeIgnoredException : Exception("服务器忽略了 Range 请求")

    private data class Candidate(
        val url: String,
        val total: Long,
        val rangeSupported: Boolean,
        val etag: String
    )

    private fun partFile(context: Context, model: AsrModel) =
        File(ModelManager.modelDir(context), model.fileName + ".part")

    private fun metaFile(context: Context, model: AsrModel) =
        File(ModelManager.modelDir(context), model.fileName + ".part.meta.json")

    fun clearPartial(context: Context, model: AsrModel) {
        partFile(context, model).delete()
        metaFile(context, model).delete()
    }

    /** (downloadedBytes, totalBytes) from the persisted block map, or null. */
    fun partialProgress(context: Context, model: AsrModel): Pair<Long, Long>? {
        val meta = readMeta(context, model) ?: return null
        val total = meta.optLong("total", 0)
        if (total <= 0 || !partFile(context, model).exists()) return null
        if (meta.optLong("blockSize", BLOCK_SIZE) != BLOCK_SIZE) return null
        val blockCount = ((total + BLOCK_SIZE - 1) / BLOCK_SIZE).toInt()
        var doneBytes = 0L
        for (i in 0 until blockCount) {
            if (isDone(meta, i)) doneBytes += blockLength(total, i)
        }
        // M8: single-stream progress persists as wholeBytes.
        val whole = meta.optLong("wholeBytes", 0).coerceIn(0, total)
        if (whole > doneBytes) doneBytes = whole
        return doneBytes to total
    }

    private fun blockLength(total: Long, index: Int): Long {
        val start = index * BLOCK_SIZE
        return minOf(BLOCK_SIZE, total - start).coerceAtLeast(0)
    }

    private fun isDone(meta: JSONObject, index: Int): Boolean {
        val arr = meta.optJSONArray("done") ?: return false
        for (i in 0 until arr.length()) if (arr.optInt(i) == index) return true
        return false
    }

    private fun readMeta(context: Context, model: AsrModel): JSONObject? = try {
        val f = metaFile(context, model)
        if (f.exists()) JSONObject(f.readText()) else null
    } catch (e: Exception) {
        null
    }

    /**
     * L19: fsync + checked rename; meta records source URL, ETag and the
     * expected SHA so a resume can validate it is continuing the same
     * file from the same source.
     */
    private fun writeMeta(
        context: Context,
        model: AsrModel,
        total: Long,
        done: Set<Int>,
        sourceUrl: String,
        etag: String,
        wholeBytes: Long = 0
    ) {
        val blockCount = ((total + BLOCK_SIZE - 1) / BLOCK_SIZE).toInt()
        val obj = JSONObject()
            .put("total", total)
            .put("blockSize", BLOCK_SIZE)
            .put("done", JSONArray(done.filter { it in 0 until blockCount }.sorted()))
            .put("source", sourceUrl)
            .put("etag", etag)
            .put("sha256", model.sha256)
            .put("wholeBytes", wholeBytes.coerceIn(0, total))
        val target = metaFile(context, model)
        val tmp = File(target.absolutePath + ".tmp")
        FileOutputStream(tmp).use { out ->
            out.write(obj.toString().toByteArray())
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun newClient() = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /**
     * Probes one source. Returns a [Candidate] or null when unreachable.
     * M8: chunked responses (no Content-Length) are accepted when the
     * model size is known — single-stream download uses the known total.
     * M6: a probed total that disagrees with the known size is rejected
     * by the caller.
     */
    private fun probe(http: OkHttpClient, url: String, knownSize: Long): Candidate? {
        val req = Request.Builder().url(url).header("Range", "bytes=0-0").build()
        return try {
            http.newCall(req).execute().use { resp ->
                val etag = resp.header("ETag") ?: ""
                when {
                    resp.code == 206 -> {
                        val range = resp.header("Content-Range")
                        val total = range?.substringAfter('/')?.toLongOrNull()
                            ?: knownSize.takeIf { it > 0 }
                            ?: return null
                        Candidate(url, total, true, etag)
                    }
                    resp.isSuccessful -> {
                        val len = resp.body?.contentLength() ?: -1
                        when {
                            len > 0 -> Candidate(url, len, false, etag)
                            knownSize > 0 -> Candidate(url, knownSize, false, etag)
                            else -> null
                        }
                    }
                    else -> null
                }
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun sourceLabel(url: String): String = when {
        url.contains("hf-mirror.com") -> "HF镜像"
        url.contains("huggingface.co") -> "HuggingFace"
        url.contains("ghfast.top") -> "GitHub加速"
        url.contains("gh-proxy.com") -> "GitHub加速2"
        url.contains("github.com") -> "GitHub"
        else -> "直连"
    }

    suspend fun download(
        context: Context,
        model: AsrModel,
        onState: suspend (DlState) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val http = newClient()
        // Probe all sources up front (mirror first). M6: skip any source
        // whose probed size disagrees with the known model size.
        val candidates = mutableListOf<Candidate>()
        for (url in model.urls) {
            val c = probe(http, url, model.sizeBytes) ?: continue
            if (model.sizeBytes > 0 && c.total != model.sizeBytes) continue
            candidates.add(c)
        }
        if (candidates.isEmpty()) {
            return@withContext Result.failure(
                TransientDlException("无法连接下载源，请检查网络后重试")
            )
        }
        val total = candidates.first().total

        // L20: disk-space precheck (~2x model size: partial + install).
        val part = partFile(context, model)
        val existingPartLen = if (part.exists()) part.length() else 0L
        val needed = total + (total - existingPartLen).coerceAtLeast(0)
        val usable = (part.parentFile ?: context.filesDir).usableSpace
        if (usable in 1 until needed) {
            return@withContext Result.failure(
                PermanentDlException(
                    "存储空间不足：下载约需 ${needed / 1_048_576} MB，" +
                        "剩余 ${usable / 1_048_576} MB，请清理后重试"
                )
            )
        }

        var lastError: Exception? = null
        var shaFailures = 0
        for (candidate in candidates) {
            try {
                downloadFromSource(context, model, http, candidate, onState)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e
                if (e.message?.contains("校验失败") == true) {
                    shaFailures++
                    // M6: SHA mismatch on this source — data already
                    // cleared inside; try the next source.
                    continue
                }
                // M7: move forward to the next source. The partial is
                // NOT blindly cleared: the meta source/ETag validation
                // in downloadFromSource invalidates it when the source
                // actually changes, while a transient failure keeps
                // resumable progress for the WorkManager retry.
                continue
            }
            // Success: install (staging + verify happens in ModelManager).
            try {
                ModelManager.installDownloaded(context, model, part)
            } catch (e: Exception) {
                return@withContext Result.failure(
                    PermanentDlException("模型安装失败：${e.message}")
                )
            }
            metaFile(context, model).delete()
            onState(DlState(model.id, DlStatus.DONE, total, total))
            return@withContext Result.success(Unit)
        }
        val msg = when {
            shaFailures > 0 && shaFailures == candidates.size ->
                "文件校验失败：所有下载源都未通过校验，请稍后重试"
            else -> lastError?.message ?: "下载失败，请重试"
        }
        val failure = if (shaFailures > 0) {
            PermanentDlException(msg)
        } else {
            TransientDlException(msg)
        }
        Result.failure(failure)
    }

    /**
     * Downloads the whole file from one [candidate]. On SHA mismatch the
     * partial is cleared and an exception with "校验失败" is thrown so
     * the caller can move to the next source.
     */
    private suspend fun downloadFromSource(
        context: Context,
        model: AsrModel,
        http: OkHttpClient,
        candidate: Candidate,
        onState: suspend (DlState) -> Unit
    ) {
        val total = candidate.total
        val part = partFile(context, model)
        val blockCount = ((total + BLOCK_SIZE - 1) / BLOCK_SIZE).toInt().coerceAtLeast(1)
        val doneBlocks = mutableSetOf<Int>()
        var resumeWholeBytes = 0L
        readMeta(context, model)?.let { meta ->
            val metaOk = meta.optLong("total", -1) == total &&
                meta.optLong("blockSize", BLOCK_SIZE) == BLOCK_SIZE &&
                part.exists() && part.length() == total &&
                (meta.optString("source").isEmpty() ||
                    meta.optString("source") == candidate.url) &&
                (meta.optString("etag").isEmpty() || candidate.etag.isEmpty() ||
                    meta.optString("etag") == candidate.etag) &&
                (meta.optString("sha256").isEmpty() ||
                    meta.optString("sha256").equals(model.sha256, ignoreCase = true))
            if (metaOk) {
                val arr = meta.optJSONArray("done")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val idx = arr.optInt(i)
                        // L19: range-check persisted indices.
                        if (idx in 0 until blockCount) doneBlocks.add(idx)
                    }
                }
                resumeWholeBytes = meta.optLong("wholeBytes", 0).coerceIn(0, total)
            }
        }
        if (!part.exists() || part.length() != total) {
            RandomAccessFile(part, "rw").use { it.setLength(total) }
            doneBlocks.clear()
            resumeWholeBytes = 0
            writeMeta(context, model, total, doneBlocks, candidate.url, candidate.etag)
        }

        val doneBytes = AtomicLong(
            maxOf(doneBlocks.sumOf { blockLength(total, it) }, resumeWholeBytes)
        )
        val cursor = AtomicInteger(0)
        val metaLock = Any()
        val rangeSupported = candidate.rangeSupported

        suspend fun emit(speedBps: Long) {
            val done = doneBytes.get().coerceIn(0, total)
            val speed = speedBps.coerceAtLeast(0) // M23: never negative
            val eta = if (speed > 0) (total - done) / speed else -1
            onState(
                DlState(
                    model.id, DlStatus.RUNNING, done, total, speed, eta,
                    sourceLabel(candidate.url)
                )
            )
        }

        suspend fun fetchBlock(index: Int): Boolean {
            val start = index * BLOCK_SIZE
            val end = start + blockLength(total, index) - 1
            var attempt = 0
            while (attempt < MAX_ATTEMPTS) {
                coroutineContext.ensureActive()
                var written = 0L
                try {
                    val req = Request.Builder().url(candidate.url)
                        .header("Range", "bytes=$start-$end").build()
                    http.newCall(req).execute().use { resp ->
                        // M7: a 200 answer to a Range request means this
                        // source will not honour ranges — signal the
                        // source-level fallback instead of hard-failing.
                        if (resp.code == 200) throw RangeIgnoredException()
                        if (resp.code != 206) throw Exception("HTTP ${resp.code}")
                        val body = resp.body ?: throw Exception("空响应")
                        RandomAccessFile(part, "rw").use { raf ->
                            raf.seek(start)
                            val buf = ByteArray(64 * 1024)
                            val input = body.byteStream()
                            while (true) {
                                coroutineContext.ensureActive()
                                val r = input.read(buf)
                                if (r < 0) break
                                raf.write(buf, 0, r)
                                written += r
                                doneBytes.addAndGet(r.toLong())
                            }
                            if (written != end - start + 1) {
                                throw Exception("块不完整")
                            }
                        }
                    }
                    return true
                } catch (e: RangeIgnoredException) {
                    if (written > 0) doneBytes.addAndGet(-written)
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (written > 0) doneBytes.addAndGet(-written)
                    attempt++
                    if (attempt < MAX_ATTEMPTS) {
                        delay(1000L shl (attempt - 1))
                    }
                }
            }
            return false
        }

        // supervisorScope: one block hitting RangeIgnored must not
        // cancel the scope before the single-stream fallback runs.
        supervisorScope {
            // Speed sampler: 3s sliding window over doneBytes.
            val samples = ArrayDeque<Pair<Long, Long>>()
            val sampler = launch {
                while (true) {
                    val now = System.currentTimeMillis()
                    val bytes = doneBytes.get()
                    synchronized(samples) {
                        samples.addLast(now to bytes)
                        while (samples.size > 1 && now - samples.first().first > 3000) {
                            samples.removeFirst()
                        }
                    }
                    val (t0, b0) = synchronized(samples) { samples.first() }
                    val speed = if (now > t0) (bytes - b0) * 1000 / (now - t0) else 0
                    emit(speed)
                    delay(500)
                }
            }
            try {
                if (rangeSupported) {
                    val jobs = (0 until PARALLEL).map {
                        async {
                            while (true) {
                                coroutineContext.ensureActive()
                                val idx = synchronized(metaLock) {
                                    var next = cursor.get()
                                    while (next < blockCount && next in doneBlocks) next++
                                    cursor.set(next + 1)
                                    if (next >= blockCount) -1 else next
                                }
                                if (idx < 0) break
                                if (!fetchBlock(idx)) {
                                    throw TransientDlException(
                                        "下载中断，请重试（进度已保存）"
                                    )
                                }
                                synchronized(metaLock) {
                                    doneBlocks.add(idx)
                                    writeMeta(
                                        context, model, total, doneBlocks,
                                        candidate.url, candidate.etag
                                    )
                                }
                            }
                        }
                    }
                    try {
                        jobs.awaitAll()
                    } catch (e: RangeIgnoredException) {
                        // M7: stop the block workers, then fall back to
                        // single-stream on this same source (persisted
                        // progress) before giving up on it.
                        jobs.forEach { it.cancel() }
                        jobs.joinAll()
                        doneBlocks.clear()
                        doneBytes.set(0)
                        writeMeta(
                            context, model, total, doneBlocks,
                            candidate.url, candidate.etag
                        )
                        val ok = fetchWhole(
                            context, model, http, candidate, part, total, doneBytes, 0
                        )
                        if (!ok) throw TransientDlException("下载中断，请重试")
                    }
                } else {
                    val ok = fetchWhole(
                        context, model, http, candidate, part, total,
                        doneBytes, resumeWholeBytes
                    )
                    if (!ok) {
                        val saved = doneBytes.get()
                        throw TransientDlException(
                            if (saved > 0) {
                                "下载中断，已保存 ${saved / 1_048_576} MB，下次会尝试续传"
                            } else {
                                "下载中断，请重试"
                            }
                        )
                    }
                }
            } finally {
                sampler.cancel()
            }
        }

        // Verify size + SHA-256 before installing.
        if (part.length() != total) {
            throw TransientDlException("下载不完整，请重试（进度已保存）")
        }
        if (model.sha256.isNotEmpty()) {
            val digest = sha256(part)
            if (!digest.equals(model.sha256, ignoreCase = true)) {
                clearPartial(context, model)
                throw PermanentDlException("文件校验失败（该源数据与预期不符）")
            }
        }
    }

    /**
     * Single-stream fallback for servers without Range support.
     * M8: received bytes are persisted (meta wholeBytes, updated as data
     * arrives) and retries attempt a Range resume from the saved offset;
     * a 200 answer restarts the stream from byte zero.
     */
    private suspend fun fetchWhole(
        context: Context,
        model: AsrModel,
        http: OkHttpClient,
        candidate: Candidate,
        part: File,
        total: Long,
        doneBytes: AtomicLong,
        resumeFrom: Long
    ): Boolean {
        var written = resumeFrom.coerceIn(0, total)
        doneBytes.set(written)
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            coroutineContext.ensureActive()
            try {
                val builder = Request.Builder().url(candidate.url)
                if (written > 0) builder.header("Range", "bytes=$written-")
                http.newCall(builder.build()).execute().use { resp ->
                    val appending = written > 0 && resp.code == 206
                    if (!appending && written > 0 && resp.code == 200) {
                        written = 0
                        doneBytes.set(0)
                    }
                    if (!resp.isSuccessful && resp.code != 206) {
                        throw Exception("HTTP ${resp.code}")
                    }
                    val body = resp.body ?: throw Exception("空响应")
                    RandomAccessFile(part, "rw").use { raf ->
                        raf.seek(written)
                        val buf = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        var sincePersist = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val r = input.read(buf)
                            if (r < 0) break
                            raf.write(buf, 0, r)
                            written += r
                            sincePersist += r
                            doneBytes.set(written)
                            if (sincePersist >= 4L * 1024 * 1024) {
                                sincePersist = 0
                                writeMeta(
                                    context, model, total, emptySet(),
                                    candidate.url, candidate.etag, written
                                )
                            }
                        }
                        raf.fd.sync()
                    }
                    writeMeta(
                        context, model, total, emptySet(),
                        candidate.url, candidate.etag, written
                    )
                    if (written != total) throw Exception("下载不完整")
                }
                return true
            } catch (e: CancellationException) {
                // Persist what we have so resume can continue (M8).
                runCatching {
                    writeMeta(
                        context, model, total, emptySet(),
                        candidate.url, candidate.etag, written
                    )
                }
                throw e
            } catch (e: Exception) {
                runCatching {
                    writeMeta(
                        context, model, total, emptySet(),
                        candidate.url, candidate.etag, written
                    )
                }
                attempt++
                if (attempt < MAX_ATTEMPTS) delay(1000L shl (attempt - 1))
            }
        }
        return false
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(256 * 1024)
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                digest.update(buf, 0, r)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
