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
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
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

/**
 * Owns model-download state and WorkManager scheduling. Downloads run in
 * a foreground worker so leaving the settings screen (or the app) does
 * not kill them; partial progress persists on disk (see BlockDownloader)
 * so pause/process-death resume where they left off.
 */
object DownloadController {
    private val _states = MutableStateFlow<Map<String, DlState>>(emptyMap())
    val states: StateFlow<Map<String, DlState>> = _states.asStateFlow()

    fun state(model: AsrModel): DlState =
        _states.value[model.id] ?: DlState(model.id, totalBytes = model.sizeBytes)

    internal fun update(state: DlState) {
        _states.value = _states.value + (state.modelId to state)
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
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (wifiOnly(context)) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .build()
        val req = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(workDataOf(ModelDownloadWorker.KEY_MODEL_ID to model.id))
            .setConstraints(constraints)
            .addTag("model-download")
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            workName(model), ExistingWorkPolicy.KEEP, req
        )
        update(state(model).copy(status = DlStatus.RUNNING, error = null))
    }

    /** Pause keeps the partial file + block map; resume continues from it. */
    fun pause(context: Context, model: AsrModel) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(model))
        val s = state(model)
        update(s.copy(status = DlStatus.PAUSED, speedBps = 0, etaSec = -1))
    }

    fun cancel(context: Context, model: AsrModel) {
        WorkManager.getInstance(context).cancelUniqueWork(workName(model))
        BlockDownloader.clearPartial(context, model)
        update(DlState(model.id, totalBytes = model.sizeBytes))
    }

    /** Rebuild PAUSED states from on-disk partials after process restart. */
    fun refreshFromDisk(context: Context) {
        AsrModel.entries.forEach { model ->
            if (ModelManager.isDownloaded(context, model)) return@forEach
            val cur = _states.value[model.id]
            if (cur?.status == DlStatus.RUNNING) return@forEach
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
        setForeground(foregroundInfo(model, DlState(model.id, DlStatus.RUNNING, totalBytes = model.sizeBytes)))
        DownloadController.update(
            DownloadController.state(model).copy(status = DlStatus.RUNNING, error = null)
        )
        return try {
            val result = BlockDownloader.download(context, model) { st ->
                DownloadController.update(st)
                setProgress(
                    workDataOf(
                        "downloaded" to st.downloadedBytes,
                        "total" to st.totalBytes,
                        "speed" to st.speedBps,
                        "eta" to st.etaSec
                    )
                )
                setForeground(foregroundInfo(model, st))
            }
            if (result.isSuccess) {
                DownloadController.update(
                    DlState(model.id, DlStatus.DONE, model.sizeBytes, model.sizeBytes)
                )
                Result.success()
            } else {
                val msg = result.exceptionOrNull()?.message ?: "下载失败"
                DownloadController.update(
                    DownloadController.state(model).copy(
                        status = DlStatus.FAILED, error = msg, speedBps = 0
                    )
                )
                Result.failure()
            }
        } catch (e: CancellationException) {
            // Paused/cancelled: partial + block map stay on disk for resume.
            throw e
        } catch (e: Exception) {
            DownloadController.update(
                DownloadController.state(model).copy(
                    status = DlStatus.FAILED,
                    error = e.message ?: "下载失败",
                    speedBps = 0
                )
            )
            Result.failure()
        }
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
 * file records which blocks are complete, so pausing, process death, or
 * a network drop resumes from the block map instead of byte zero. Four
 * workers fetch blocks concurrently (single-stream when the server does
 * not honour Range). Each block retries with exponential backoff and
 * fails over to the next source (mirror) after repeated failures. The
 * finished file is verified by size + SHA-256 before it is installed.
 */
object BlockDownloader {
    private const val BLOCK_SIZE = 8L * 1024 * 1024
    private const val PARALLEL = 4
    private const val MAX_ATTEMPTS = 5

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
        val done = meta.optJSONArray("done")?.length() ?: 0
        val blockCount = ((total + BLOCK_SIZE - 1) / BLOCK_SIZE).toInt()
        val doneBytes = (0 until blockCount).sumOf { i ->
            if (isDone(meta, i)) blockLength(total, i) else 0L
        }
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

    private fun writeMeta(context: Context, model: AsrModel, total: Long, done: Set<Int>) {
        val obj = JSONObject()
            .put("total", total)
            .put("blockSize", BLOCK_SIZE)
            .put("done", JSONArray(done.sorted()))
        val tmp = File(metaFile(context, model).absolutePath + ".tmp")
        tmp.writeText(obj.toString())
        tmp.renameTo(metaFile(context, model))
    }

    private fun newClient() = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Returns (totalBytes, rangeSupported) or null when unreachable. */
    private fun probe(http: OkHttpClient, url: String): Pair<Long, Boolean>? {
        val req = Request.Builder().url(url).header("Range", "bytes=0-0").build()
        return try {
            http.newCall(req).execute().use { resp ->
                when {
                    resp.code == 206 -> {
                        val range = resp.header("Content-Range") ?: return null
                        val total = range.substringAfter('/').toLongOrNull() ?: return null
                        total to true
                    }
                    resp.isSuccessful -> {
                        val total = resp.body?.contentLength() ?: -1
                        if (total > 0) total to false else null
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
        // Probe sources in order (mirror first); first reachable wins.
        var sourceIndex = -1
        var total = -1L
        var rangeSupported = false
        for ((i, url) in model.urls.withIndex()) {
            val p = probe(http, url) ?: continue
            sourceIndex = i
            total = p.first
            rangeSupported = p.second
            break
        }
        if (sourceIndex < 0 || total <= 0) {
            return@withContext Result.failure(Exception("无法连接下载源，请检查网络后重试"))
        }
        if (model.sizeBytes > 0 && total != model.sizeBytes) {
            // Source disagrees with the known size: trust the probe for
            // transfer, SHA-256 at the end is the arbiter.
            total = model.sizeBytes.takeIf { rangeSupported } ?: total
        }

        val part = partFile(context, model)
        val blockCount = ((total + BLOCK_SIZE - 1) / BLOCK_SIZE).toInt().coerceAtLeast(1)
        val doneBlocks = mutableSetOf<Int>()
        readMeta(context, model)?.let { meta ->
            if (meta.optLong("total", -1) == total && part.exists() && part.length() == total) {
                val arr = meta.optJSONArray("done")
                if (arr != null) for (i in 0 until arr.length()) doneBlocks.add(arr.optInt(i))
            }
        }
        if (!part.exists() || part.length() != total) {
            RandomAccessFile(part, "rw").use { it.setLength(total) }
            doneBlocks.clear()
            writeMeta(context, model, total, doneBlocks)
        }

        val doneBytes = AtomicLong(doneBlocks.sumOf { blockLength(total, it) })
        val cursor = AtomicInteger(0)
        val metaLock = Any()
        val currentSource = AtomicInteger(sourceIndex)

        suspend fun emit(speedBps: Long) {
            val done = doneBytes.get()
            val eta = if (speedBps > 0) (total - done) / speedBps else -1
            onState(
                DlState(
                    model.id, DlStatus.RUNNING, done, total, speedBps, eta,
                    sourceLabel(model.urls[currentSource.get()])
                )
            )
        }

        suspend fun fetchBlock(index: Int): Boolean {
            val start = index * BLOCK_SIZE
            val end = start + blockLength(total, index) - 1
            var attempt = 0
            var src = currentSource.get()
            while (attempt < MAX_ATTEMPTS) {
                coroutineContext.ensureActive()
                var written = 0L
                try {
                    val req = Request.Builder().url(model.urls[src])
                        .header("Range", "bytes=$start-$end").build()
                    http.newCall(req).execute().use { resp ->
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
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Roll back this attempt's byte count; the block will
                    // be rewritten from its start on retry.
                    if (written > 0) doneBytes.addAndGet(-written)
                    attempt++
                    if (attempt == 2 && model.urls.size > 1) {
                        // Fail over to the next source for remaining blocks.
                        src = (src + 1) % model.urls.size
                        currentSource.set(src)
                    }
                    if (attempt < MAX_ATTEMPTS) {
                        delay(1000L shl (attempt - 1))
                    }
                }
            }
            return false
        }

        try {
            coroutineScope {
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
                val workers = if (rangeSupported) PARALLEL else 1
                val jobs = (0 until workers).map {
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
                            if (!rangeSupported && idx > 0) {
                                // No Range support: single-stream handled by
                                // block 0 covering the whole file below.
                                break
                            }
                            val ok = if (rangeSupported) fetchBlock(idx)
                            else fetchWhole(http, model.urls[currentSource.get()], part, total, doneBytes)
                            if (!ok) throw Exception("下载中断，请重试（进度已保存）")
                            synchronized(metaLock) {
                                if (rangeSupported) {
                                    doneBlocks.add(idx)
                                    writeMeta(context, model, total, doneBlocks)
                                }
                            }
                            if (!rangeSupported) break
                        }
                    }
                }
                try {
                    jobs.awaitAll()
                } finally {
                    sampler.cancel()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext Result.failure(e)
        }

        // Verify size + SHA-256 before installing.
        if (part.length() != total) {
            return@withContext Result.failure(Exception("下载不完整，请重试（进度已保存）"))
        }
        if (model.sha256.isNotEmpty()) {
            val digest = sha256(part)
            if (!digest.equals(model.sha256, ignoreCase = true)) {
                clearPartial(context, model)
                return@withContext Result.failure(
                    Exception("文件校验失败，已清除损坏数据，请重新下载")
                )
            }
        }

        // Install.
        try {
            ModelManager.installDownloaded(context, model, part)
        } catch (e: Exception) {
            return@withContext Result.failure(Exception("模型安装失败：${e.message}"))
        }
        metaFile(context, model).delete()
        onState(DlState(model.id, DlStatus.DONE, total, total))
        Result.success(Unit)
    }

    /** Single-stream fallback for servers without Range support. */
    private suspend fun fetchWhole(
        http: OkHttpClient,
        url: String,
        part: File,
        total: Long,
        doneBytes: AtomicLong
    ): Boolean {
        var attempt = 0
        while (attempt < MAX_ATTEMPTS) {
            coroutineContext.ensureActive()
            try {
                val req = Request.Builder().url(url).build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw Exception("HTTP ${resp.code}")
                    val body = resp.body ?: throw Exception("空响应")
                    RandomAccessFile(part, "rw").use { raf ->
                        raf.seek(0)
                        val buf = ByteArray(64 * 1024)
                        val input = body.byteStream()
                        var written = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val r = input.read(buf)
                            if (r < 0) break
                            raf.write(buf, 0, r)
                            written += r
                            doneBytes.set(written)
                        }
                        if (written != total) throw Exception("下载不完整")
                    }
                }
                return true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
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
