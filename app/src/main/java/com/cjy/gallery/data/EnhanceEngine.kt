package com.cjy.gallery.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.os.BatteryManager
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipInputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 拉画相册「增强引擎」：Real-ESRGAN 图片/视频超分 + RIFE 视频补帧。
 *
 * 本文件包含四部分：
 * 1. [EnhanceNative] —— JNI 桥（libgalleryenhance.so），加载失败不崩、功能降级为不可用；
 * 2. [EnhanceModels] —— 模型首用下载到 filesDir/enhance-models/；
 * 3. [SmartDetect] —— 媒体探测（分辨率/帧率/运动量）与增强方案推荐；
 * 4. [EnhanceJobs] —— 图片超分、视频补帧/逐帧超分的实际执行管线。
 *
 * 约定：所有耗时 API 都是 suspend 函数，内部切到 IO/Default 调度器；
 * onProgress 回调在后台线程触发，UI 层需自行切回主线程或写入 StateFlow。
 */

/** 增强模式：图片超分 / 视频补帧 / 视频逐帧超分。 */
enum class EnhanceMode { IMAGE_SR, VIDEO_RIFE, VIDEO_SR }

/**
 * Real-ESRGAN 超分模型。
 * @property baseName 模型文件基名（param/bin 同名不同后缀）
 * @property scale 该模型固定的放大倍率（模型决定倍率，调用方传的 scale 仅作参考）
 */
enum class SrModel(val baseName: String, val scale: Int) {
    /** 动漫/视频向 2 倍，速度快，视频逐帧超分默认用它。 */
    ANIME_X2("realesr-animevideov3-x2", 2),
    /** 动漫/视频向 3 倍。 */
    ANIME_X3("realesr-animevideov3-x3", 3),
    /** 动漫/视频向 4 倍。 */
    ANIME_X4("realesr-animevideov3-x4", 4),
    /** 通用照片 4 倍，质量最好但最慢、模型也最大。 */
    X4PLUS("realesrgan-x4plus", 4)
}

/** 增强失败（模型缺失、native 不可用、编解码失败等），message 为可直接展示的中文说明。 */
class EnhanceException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 增强被安全闸门暂停（温度过高 / 电量过低）。
 * 与普通失败区分：UI 应提示用户降温/充电后重试，而不是报「处理失败」。
 */
class EnhancePausedException(message: String) : Exception(message)

/**
 * JNI 桥：libgalleryenhance.so（ncnn + Vulkan，Real-ESRGAN / RIFE）。
 *
 * loadLibrary 失败（so 缺失、架构不匹配等）只置 [available]=false，绝不抛异常崩 App；
 * 调用方在真正调用 external 函数前必须先查 [available]，否则会抛 UnsatisfiedLinkError。
 * [EnhanceJobs] 已统一做此检查并转成中文 [EnhanceException]。
 *
 * 注意：本 object 定义在本文件内；native 侧只需实现对应 JNI 符号，不要再重复定义同名 object。
 */
object EnhanceNative {
    /** native 库是否加载成功。false 时所有增强功能不可用（但 App 正常运行）。 */
    val available: Boolean

    /** 加载失败原因（成功时为 null），仅用于诊断展示。 */
    val loadError: String?

    init {
        var ok = false
        var err: String? = null
        try {
            System.loadLibrary("galleryenhance")
            ok = true
        } catch (t: Throwable) {
            err = t.message ?: t.javaClass.simpleName
        }
        available = ok
        loadError = err
    }

    /** 初始化超分模型，返回 native 句柄；失败返回 0。[useVulkan] 为 false 时走 CPU（慢数倍）。 */
    external fun srInit(paramPath: String, binPath: String, useVulkan: Boolean): Long

    /**
     * 超分一张图。[pixels] 为 ARGB_8888 像素数组（长度 w*h），[scale] 须与模型倍率一致；
     * 返回 (w*scale)*(h*scale) 的 ARGB 数组，失败返回 null。
     */
    external fun srUpscale(handle: Long, pixels: IntArray, w: Int, h: Int, scale: Int): IntArray?

    /** 初始化 RIFE 补帧模型，返回 native 句柄；失败返回 0。 */
    external fun rifeInit(paramPath: String, binPath: String, useVulkan: Boolean): Long

    /**
     * 在相邻两帧之间插一帧。[p0]/[p1] 为 ARGB 数组（长度 w*h），
     * [timestep] 为插帧位置（0..1，0.5 为正中间）；返回 w*h 的 ARGB 数组，失败返回 null。
     */
    external fun rifeInterpolate(
        handle: Long, p0: IntArray, p1: IntArray, w: Int, h: Int, timestep: Float
    ): IntArray?

    /** 释放 srInit/rifeInit 返回的句柄。句柄用完必须释放，否则显存/内存泄漏。 */
    external fun release(handle: Long)

    /** 设备是否有可用的 Vulkan 计算设备。native 缺失时调用会抛错，请用 [vulkanAvailableSafe]。 */
    external fun vulkanAvailable(): Boolean

    /** [vulkanAvailable] 的安全版：native 缺失或调用异常时返回 false，永不抛错。 */
    fun vulkanAvailableSafe(): Boolean {
        if (!available) return false
        return try {
            vulkanAvailable()
        } catch (t: Throwable) {
            false
        }
    }

    /** 增强功能不可用时抛中文异常；可用时无操作。供 [EnhanceJobs] 入口统一调用。 */
    fun requireAvailable() {
        if (!available) {
            throw EnhanceException(
                "增强引擎不可用：native 库 galleryenhance 加载失败" +
                    (loadError?.let { "（$it）" } ?: "") + "，请更新 App 后重试"
            )
        }
    }
}

/**
 * 模型管理：首用时下载到 context.filesDir/enhance-models/，之后离线可用。
 *
 * - SR：Real-ESRGAN 官方 zip（约 46.9MB），流式解压、只取 models/ 下
 *   realesr-animevideov3-x2/x3/x4 与 realesrgan-x4plus 的 param/bin 共 8 个文件，
 *   其余内容（可执行文件等）直接丢弃，不落盘；
 * - RIFE：rife-v4.6 的 flownet.param + flownet.bin（约 10.6MB），存 enhance-models/rife-v4.6/。
 *
 * 下载用 OkHttp，进度回调 (已下载字节, 总字节)；总字节未知时为 -1。
 * 不做断点续传：失败抛带中文信息的 [EnhanceException]，半成品临时文件会被清理，重试即从头下。
 * 落盘采用「写 .tmp 再 rename」，避免进程被杀留下半个模型文件被误判为就绪。
 */
object EnhanceModels {

    private const val SR_ZIP_URL =
        "https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/" +
            "realesrgan-ncnn-vulkan-20220424-ubuntu.zip"
    private const val RIFE_BASE_URL =
        "https://raw.githubusercontent.com/nihui/rife-ncnn-vulkan/master/models/rife-v4.6/"

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    /** 模型根目录：filesDir/enhance-models/（不存在时创建）。 */
    fun modelDir(context: Context): File =
        File(context.filesDir, "enhance-models").apply { mkdirs() }

    /** 某 SR 模型的 (param, bin) 文件路径（不保证已下载，用 [isReady] 判断）。 */
    fun srModelFiles(context: Context, model: SrModel): Pair<File, File> {
        val dir = modelDir(context)
        return File(dir, "${model.baseName}.param") to File(dir, "${model.baseName}.bin")
    }

    /** RIFE 模型的 (param, bin) 文件路径（不保证已下载）。 */
    fun rifeModelFiles(context: Context): Pair<File, File> {
        val dir = File(modelDir(context), "rife-v4.6").apply { mkdirs() }
        return File(dir, "flownet.param") to File(dir, "flownet.bin")
    }

    private fun fileReady(f: File): Boolean = f.isFile && f.length() > 0

    /** 某个 SR 模型的 param/bin 是否都已下载完整（存在且大小 > 0）。 */
    fun isReady(context: Context, model: SrModel): Boolean {
        val (param, bin) = srModelFiles(context, model)
        return fileReady(param) && fileReady(bin)
    }

    /** RIFE 模型是否已下载完整。 */
    fun isRifeReady(context: Context): Boolean {
        val (param, bin) = rifeModelFiles(context)
        return fileReady(param) && fileReady(bin)
    }

    /** 全部模型（4 个 SR + RIFE）是否都就绪。 */
    fun isReady(context: Context): Boolean =
        SrModel.entries.all { isReady(context, it) } && isRifeReady(context)

    /**
     * 确保 SR 模型就绪：已就绪直接返回；否则下载官方 zip 并流式解压所需 8 个文件。
     * 进度为 zip 本身的下载字节（解压与下载同步进行，不单独报进度）。
     * @throws EnhanceException 下载失败、HTTP 错误、zip 里缺文件或文件为空时，message 为中文说明
     */
    suspend fun ensureSrModels(
        context: Context,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        if (SrModel.entries.all { isReady(context, it) }) {
            onProgress(1L, 1L)
            return
        }
        withContext(Dispatchers.IO) {
            val dir = modelDir(context)
            val wanted = SrModel.entries.flatMap {
                listOf("${it.baseName}.param", "${it.baseName}.bin")
            }.toSet()
            val extracted = mutableSetOf<String>()
            val tmpFiles = mutableListOf<File>()
            try {
                val request = Request.Builder().url(SR_ZIP_URL).build()
                http.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw EnhanceException("超分模型下载失败：服务器返回 HTTP ${response.code}")
                    }
                    val body = response.body
                        ?: throw EnhanceException("超分模型下载失败：服务器未返回内容")
                    val total = body.contentLength()
                    val counting = CountingInputStream(body.byteStream()) { n ->
                        onProgress(n, total)
                    }
                    ZipInputStream(counting).use { zip ->
                        val buffer = ByteArray(64 * 1024)
                        var entry = zip.nextEntry
                        while (entry != null) {
                            // 只按文件名匹配，天然防 zip 路径穿越；非模型条目直接跳过不落盘。
                            val baseName = entry.name.substringAfterLast('/')
                            if (!entry.isDirectory && baseName in wanted) {
                                val tmp = File(dir, "$baseName.tmp")
                                tmpFiles += tmp
                                FileOutputStream(tmp).use { out ->
                                    while (true) {
                                        ensureActive()
                                        val read = zip.read(buffer)
                                        if (read < 0) break
                                        out.write(buffer, 0, read)
                                    }
                                }
                                if (tmp.length() <= 0) {
                                    throw EnhanceException("超分模型解压失败：$baseName 为空文件")
                                }
                                val dest = File(dir, baseName)
                                if (dest.exists()) dest.delete()
                                if (!tmp.renameTo(dest)) {
                                    throw EnhanceException("超分模型保存失败：无法写入 $baseName")
                                }
                                tmpFiles -= tmp
                                extracted += baseName
                            }
                            zip.closeEntry()
                            entry = zip.nextEntry
                        }
                    }
                }
                val missing = wanted - extracted
                if (missing.isNotEmpty()) {
                    throw EnhanceException(
                        "超分模型不完整：压缩包中缺少 ${missing.joinToString("、")}，请重试下载"
                    )
                }
                onProgress(1L, 1L)
            } catch (e: EnhanceException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw EnhanceException("超分模型下载失败：网络异常（${e.message ?: "未知错误"}），请检查网络后重试", e)
            } finally {
                tmpFiles.forEach { runCatching { it.delete() } }
            }
        }
    }

    /**
     * 确保 RIFE 模型就绪：已就绪直接返回；否则依次下载 flownet.param 与 flownet.bin。
     * 进度为两文件累计字节（先 HEAD 探总大小，探不到时 total=-1）。
     * @throws EnhanceException 下载失败时，message 为中文说明
     */
    suspend fun ensureRifeModels(
        context: Context,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> }
    ) {
        if (isRifeReady(context)) {
            onProgress(1L, 1L)
            return
        }
        withContext(Dispatchers.IO) {
            val (paramFile, binFile) = rifeModelFiles(context)
            val targets = listOf("flownet.param" to paramFile, "flownet.bin" to binFile)
                .filter { !fileReady(it.second) }
            // 先 HEAD 探每个文件的大小，凑出总进度；探不到就报 total=-1（UI 显示不定进度）。
            val sizes = targets.map { (name, _) -> headContentLength(RIFE_BASE_URL + name) }
            val grandTotal = if (sizes.all { it >= 0 }) sizes.sum() else -1L
            var downloadedBase = 0L
            for ((index, pair) in targets.withIndex()) {
                val (name, dest) = pair
                downloadToFile(RIFE_BASE_URL + name, dest, "补帧模型 $name") { n, _ ->
                    onProgress(downloadedBase + n, grandTotal)
                }
                downloadedBase += if (sizes[index] >= 0) sizes[index] else dest.length()
            }
            if (!isRifeReady(context)) {
                throw EnhanceException("补帧模型下载后校验失败（文件为空），请重试")
            }
            onProgress(1L, 1L)
        }
    }

    /** 确保全部模型就绪（先 SR 后 RIFE），进度为两阶段各自的字节进度，UI 需配合阶段文案展示。 */
    suspend fun ensureAllModels(
        context: Context,
        onProgress: (stage: String, downloaded: Long, total: Long) -> Unit = { _, _, _ -> }
    ) {
        ensureSrModels(context) { d, t -> onProgress("下载超分模型", d, t) }
        ensureRifeModels(context) { d, t -> onProgress("下载补帧模型", d, t) }
    }

    /** HEAD 探文件大小，失败返回 -1（不抛错，进度降级为不定）。 */
    private fun headContentLength(url: String): Long = try {
        val request = Request.Builder().url(url).head().build()
        http.newCall(request).execute().use { response ->
            if (response.isSuccessful) response.body?.contentLength() ?: -1L else -1L
        }
    } catch (e: IOException) {
        -1L
    }

    /** 下载单个文件到 dest（.tmp 中转 + rename），[label] 用于中文错误信息。 */
    private suspend fun downloadToFile(
        url: String,
        dest: File,
        label: String,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) {
        val tmp = File(dest.parentFile, dest.name + ".tmp")
        try {
            val request = Request.Builder().url(url).build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw EnhanceException("$label 下载失败：服务器返回 HTTP ${response.code}")
                }
                val body = response.body
                    ?: throw EnhanceException("$label 下载失败：服务器未返回内容")
                val total = body.contentLength()
                body.byteStream().use { input ->
                    FileOutputStream(tmp).use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var downloaded = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, total)
                        }
                    }
                }
            }
            if (tmp.length() <= 0) {
                throw EnhanceException("$label 下载失败：文件为空，请重试")
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                throw EnhanceException("$label 保存失败：无法写入模型目录")
            }
        } catch (e: EnhanceException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            throw EnhanceException("$label 下载失败：网络异常（${e.message ?: "未知错误"}），请检查网络后重试", e)
        } finally {
            runCatching { if (tmp.exists()) tmp.delete() }
        }
    }

    /** 统计已读字节数的输入流包装，用于下载进度回调。 */
    private class CountingInputStream(
        input: InputStream,
        private val onCount: (Long) -> Unit
    ) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int {
            val r = super.read()
            if (r >= 0) {
                count++
                onCount(count)
            }
            return r
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val r = super.read(b, off, len)
            if (r > 0) {
                count += r
                onCount(count)
            }
            return r
        }
    }
}

/**
 * 媒体探测结果。
 * @property width 显示宽度（已按旋转信息修正，竖拍视频为竖屏尺寸）
 * @property height 显示高度
 * @property fps 帧率，未知为 0
 * @property durationMs 时长（毫秒），图片为 0
 * @property bitrateBps 码率（bps），图片或未知为 0；视频取不到时按文件大小/时长估算
 * @property sizeBytes 文件大小，未知为 0
 * @property isVideo 是否视频
 * @property motionScore 运动量 0..1（见 [SmartDetect.probe] 说明），图片为 0
 * @property keyframeIntervalSec 平均关键帧间隔（秒），探测不到为 null
 */
data class MediaProbe(
    val width: Int,
    val height: Int,
    val fps: Float,
    val durationMs: Long,
    val bitrateBps: Long,
    val sizeBytes: Long,
    val isVideo: Boolean,
    val motionScore: Float,
    val keyframeIntervalSec: Float?
)

/**
 * 增强方案（[SmartDetect.recommend] 的输出，可直接展示给用户确认后再执行）。
 * @property mode 推荐模式
 * @property scale 倍率：超分模式为边长倍数（2/3/4），补帧模式为帧率倍数（固定 2）
 * @property targetFps 目标帧率（补帧为翻倍后帧率，超分/图片为原帧率，图片为 0）
 * @property estSeconds 预估耗时（秒，粗估，见 [SmartDetect] 说明）
 * @property estOutBytes 预估成品大小（字节）
 * @property warnings 风险提示（中文，可逐条展示；为空表示无明显风险）
 * @property reason 一句话推荐理由（中文）
 */
data class EnhancePlan(
    val mode: EnhanceMode,
    val scale: Int,
    val targetFps: Int,
    val estSeconds: Long,
    val estOutBytes: Long,
    val warnings: List<String>,
    val reason: String
)

/**
 * 智能探测与方案推荐：先看清媒体参数，再决定补帧还是超分、几倍、要多久、占多大。
 *
 * 耗时为粗估（按 Vulkan GPU、480p 每帧约 0.35 秒补帧 / 0.55 秒超分、随像素数线性缩放），
 * 实际受芯片、温度、模型影响可能差数倍，只用于给用户预期和空间/电量预警，不作承诺。
 */
object SmartDetect {

    /**
     * 探测媒体参数（Uri 版，适用于 MediaStore 条目）。
     * 图片只读 bounds + EXIF 方向，不解码全图；视频读元数据并抽样算运动量。
     * 运动量：全片均匀抽 6 组相邻帧（缩到宽 160px），算灰度帧差均值并归一化到 0..1
     * （平均灰度变化约 30/255 时 motionScore≈0.35，即 [recommend] 的鬼影警告线）。
     */
    suspend fun probe(context: Context, uri: Uri, isVideo: Boolean): MediaProbe =
        withContext(Dispatchers.IO) {
            val size = querySize(context, uri)
            if (!isVideo) {
                probeImage(context, uri, null, size)
            } else {
                probeVideo(context, uri, null, size)
            }
        }

    /** 探测媒体参数（文件路径版），其余同 Uri 版。 */
    suspend fun probe(context: Context, path: String, isVideo: Boolean): MediaProbe =
        withContext(Dispatchers.IO) {
            val size = File(path).let { if (it.isFile) it.length() else 0L }
            if (!isVideo) {
                probeImage(context, null, path, size)
            } else {
                probeVideo(context, null, path, size)
            }
        }

    private fun querySize(context: Context, uri: Uri): Long = try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else 0L
                } else 0L
            } ?: 0L
    } catch (e: Exception) {
        0L
    }

    private fun probeImage(context: Context, uri: Uri?, path: String?, size: Long): MediaProbe {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (path != null) {
            BitmapFactory.decodeFile(path, options)
        } else if (uri != null) {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }
        var w = options.outWidth.coerceAtLeast(0)
        var h = options.outHeight.coerceAtLeast(0)
        // EXIF 方向为 90/270 度时宽高互换，得到显示尺寸。
        val orientation = try {
            val exif = if (path != null) {
                ExifInterface(path)
            } else if (uri != null) {
                context.contentResolver.openInputStream(uri)?.use { ExifInterface(it) }
            } else null
            exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        ) {
            val t = w; w = h; h = t
        }
        return MediaProbe(w, h, 0f, 0L, 0L, size, false, 0f, null)
    }

    private fun probeVideo(context: Context, uri: Uri?, path: String?, size: Long): MediaProbe {
        val retriever = MediaMetadataRetriever()
        try {
            if (path != null) retriever.setDataSource(path)
            else if (uri != null) retriever.setDataSource(context, uri)
            var w = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH
            )?.toIntOrNull() ?: 0
            var h = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT
            )?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val t = w; w = h; h = t
            }
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
            var bitrate = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_BITRATE
            )?.toLongOrNull() ?: 0L
            if (bitrate <= 0 && size > 0 && durationMs > 0) {
                bitrate = size * 8 * 1000 / durationMs
            }
            var fps = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE
            )?.toFloatOrNull() ?: 0f

            // 帧率/关键帧间隔从轨道格式与样本表补：CAPTURE_FRAMERATE 经常为空。
            var keyframeInterval: Float? = null
            val extractor = MediaExtractor()
            try {
                if (path != null) extractor.setDataSource(path)
                else if (uri != null) extractor.setDataSource(context, uri, emptyMap())
                val track = findVideoTrack(extractor)
                if (track >= 0) {
                    val format = extractor.getTrackFormat(track)
                    if (fps <= 0f) fps = readFrameRate(format)
                    if (w <= 0) w = formatInt(format, MediaFormat.KEY_WIDTH)
                    if (h <= 0) h = formatInt(format, MediaFormat.KEY_HEIGHT)
                    extractor.selectTrack(track)
                    keyframeInterval = scanKeyframeInterval(extractor)
                }
            } catch (e: Exception) {
                // 轨道信息读不到不致命，元数据部分照常返回。
            } finally {
                extractor.release()
            }

            val motion = motionScore(retriever, w, h, durationMs, fps)
            return MediaProbe(w, h, fps, durationMs, bitrate, size, true, motion, keyframeInterval)
        } finally {
            retriever.release()
        }
    }

    /** 在 extractor 中找第一个视频轨下标，没有返回 -1。 */
    internal fun findVideoTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("video/")) return i
        }
        return -1
    }

    /** 在 extractor 中找第一个音频轨下标，没有返回 -1。 */
    internal fun findAudioTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }

    internal fun formatInt(format: MediaFormat, key: String): Int =
        if (format.containsKey(key)) {
            try {
                format.getInteger(key)
            } catch (e: Exception) {
                0
            }
        } else 0

    /** 读轨道帧率：KEY_FRAME_RATE 可能是 Int 也可能是 Float，两种都试。 */
    private fun readFrameRate(format: MediaFormat): Float {
        if (!format.containsKey(MediaFormat.KEY_FRAME_RATE)) return 0f
        return try {
            format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
        } catch (e: Exception) {
            try {
                format.getFloat(MediaFormat.KEY_FRAME_RATE)
            } catch (e2: Exception) {
                0f
            }
        }
    }

    /**
     * 扫样本表估算平均关键帧间隔：最多扫前 60 秒 / 8000 个样本，避免长视频探测卡顿。
     * 同步样本少于 2 个时返回 null。
     */
    private fun scanKeyframeInterval(extractor: MediaExtractor): Float? {
        val syncTimesUs = mutableListOf<Long>()
        var scanned = 0
        while (scanned < 8000) {
            val pts = extractor.sampleTime
            if (pts < 0 || pts > 60_000_000L) break
            if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                syncTimesUs += pts
            }
            scanned++
            if (!extractor.advance()) break
        }
        if (syncTimesUs.size < 2) return null
        var gapSum = 0L
        for (i in 1 until syncTimesUs.size) gapSum += syncTimesUs[i] - syncTimesUs[i - 1]
        return (gapSum.toDouble() / (syncTimesUs.size - 1) / 1_000_000.0).toFloat()
    }

    /** 抽 6 组相邻帧算运动量（归一化方式见 [probe] 说明）。取不到帧时返回 0。 */
    private fun motionScore(
        retriever: MediaMetadataRetriever,
        width: Int,
        height: Int,
        durationMs: Long,
        fps: Float
    ): Float {
        if (durationMs <= 0 || width <= 0 || height <= 0) return 0f
        val thumbW = 160
        val thumbH = (160f * height / width).roundToInt().coerceIn(16, 320)
        val frameDurUs = if (fps > 0f) (1_000_000f / fps).toLong() else 33_333L
        var sum = 0.0
        var pairs = 0
        for (i in 0 until 6) {
            // 均匀分布在全片，避开片头片尾（黑场/字幕会污染运动量）。
            val fraction = (i + 0.5) / 6.0
            val tUs = (durationMs * 1000 * fraction).toLong()
            val a = grayPixels(retriever, tUs, thumbW, thumbH) ?: continue
            val b = grayPixels(retriever, tUs + frameDurUs, thumbW, thumbH) ?: continue
            val n = min(a.size, b.size)
            if (n == 0) continue
            var diff = 0L
            for (j in 0 until n) diff += abs(a[j] - b[j])
            // 平均灰度差（0..255）/85 归一化：变化约 30 时得分约 0.35。
            sum += (diff.toDouble() / n / 85.0).coerceIn(0.0, 1.0)
            pairs++
        }
        return if (pairs == 0) 0f else (sum / pairs).toFloat().coerceIn(0f, 1f)
    }

    private fun grayPixels(
        retriever: MediaMetadataRetriever,
        timeUs: Long,
        w: Int,
        h: Int
    ): IntArray? {
        val bitmap = try {
            retriever.getScaledFrameAtTime(
                timeUs, MediaMetadataRetriever.OPTION_CLOSEST, w, h
            )
        } catch (e: Exception) {
            null
        } ?: return null
        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            for (i in pixels.indices) {
                val p = pixels[i]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                pixels[i] = (r * 30 + g * 59 + b * 11) / 100
            }
            pixels
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * 合理输出码率（bps）：以源码率 ×1.8 为基线，按输出分辨率设下限
     * （480p 约 2.5Mbps、720p 约 5Mbps、1080p 约 8Mbps），
     * 超分时按像素比放大、补帧时适度放大（×1.3），但封顶源码率 ×2.2，避免成品虚胖。
     * 源码率未知（0）时直接用分辨率下限的 1.2 倍。下限与封顶冲突时下限优先（保证画质）。
     */
    fun reasonableBitrateBps(
        sourceBitrateBps: Long,
        outWidth: Int,
        outHeight: Int,
        pixelRatio: Float = 1f,
        fpsDoubled: Boolean = false
    ): Long {
        val floor = when {
            outHeight <= 480 -> 2_500_000L
            outHeight <= 720 -> 5_000_000L
            outHeight <= 1080 -> 8_000_000L
            outHeight <= 1440 -> 14_000_000L
            else -> 20_000_000L
        }
        if (sourceBitrateBps <= 0) return (floor * 1.2).roundToLong()
        var candidate = sourceBitrateBps * 1.8
        if (pixelRatio > 1f) candidate *= pixelRatio
        if (fpsDoubled) candidate *= 1.3
        val cap = max(sourceBitrateBps * 2.2, floor.toDouble())
        return candidate.coerceIn(floor.toDouble(), cap).roundToLong()
    }

    /** 补帧每帧粗估耗时（秒）：480p 约 0.35 秒，随像素数线性缩放。 */
    internal fun rifeSecondsPerFrame(width: Int, height: Int): Double =
        0.35 * (width.toDouble() * height / (854.0 * 480.0))

    /** 超分每帧粗估耗时（秒）：480p、2 倍约 0.55 秒，随像素数与倍率缩放。 */
    internal fun srSecondsPerFrame(width: Int, height: Int, scale: Int): Double =
        0.55 * (width.toDouble() * height / (854.0 * 480.0)) * (scale / 2.0)

    /**
     * 根据探测结果推荐增强方案。
     * @param probe [probe] 的结果
     * @param batteryPct 当前电量百分比 0..100
     * @param charging 是否充电中
     * @param freeBytes 可用存储空间（字节），未知传 0（则不做空间警告）
     *
     * 规则要点：帧率 ≥55 警告补帧没必要；分辨率 ≥1080p 警告超分收益小；
     * 运动量 >0.35 补帧只推荐 2 倍并警告鬼影；电量 <20 且未充电警告；
     * 预估成品超过剩余空间 80% 警告。
     */
    fun recommend(
        probe: MediaProbe,
        batteryPct: Int,
        charging: Boolean,
        freeBytes: Long
    ): EnhancePlan {
        val warnings = mutableListOf<String>()
        if (!EnhanceNative.available) {
            warnings += "增强引擎未就绪（native 库缺失），暂时无法执行增强"
        } else if (!EnhanceNative.vulkanAvailableSafe()) {
            warnings += "未检测到 Vulkan，将使用 CPU 计算，耗时可能是预估的数倍"
        }
        if (batteryPct in 0 until 20 && !charging) {
            warnings += "电量仅剩 $batteryPct% 且未充电，增强耗电较大，建议插电后再开始"
        }

        val plan = if (!probe.isVideo) {
            recommendImage(probe, warnings)
        } else {
            recommendVideo(probe, warnings)
        }

        if (freeBytes > 0 && plan.estOutBytes > freeBytes * 0.8) {
            warnings += "预估成品约 ${formatBytes(plan.estOutBytes)}，" +
                "已超过剩余空间（${formatBytes(freeBytes)}）的 80%，可能存不下，建议先清理空间"
        }
        return plan.copy(warnings = warnings)
    }

    private fun recommendImage(probe: MediaProbe, warnings: MutableList<String>): EnhancePlan {
        val longEdge = max(probe.width, probe.height)
        val scale = when {
            longEdge <= 900 -> 4
            longEdge <= 1600 -> 3
            else -> 2
        }
        if (longEdge >= 3000) {
            warnings += "原图分辨率已经很高（${probe.width}×${probe.height}），超分收益有限且耗时较长"
        }
        val outW = probe.width * scale
        val outH = probe.height * scale
        val estSeconds = ceil(srSecondsPerFrame(probe.width, probe.height, scale))
            .toLong().coerceAtLeast(1)
        // JPEG 92 质量粗估：约 0.4 字节/像素。
        val estOutBytes = (outW.toLong() * outH * 0.4).roundToLong()
        return EnhancePlan(
            mode = EnhanceMode.IMAGE_SR,
            scale = scale,
            targetFps = 0,
            estSeconds = estSeconds,
            estOutBytes = estOutBytes,
            warnings = emptyList(),
            reason = "图片 ${probe.width}×${probe.height}，推荐 ${scale} 倍超分到 ${outW}×${outH}"
        )
    }

    private fun recommendVideo(probe: MediaProbe, warnings: MutableList<String>): EnhancePlan {
        val fps = if (probe.fps > 0f) probe.fps else 30f
        val durationSec = probe.durationMs / 1000.0
        val frames = max(1L, (fps * durationSec).roundToLong())

        if (fps >= 55f) {
            warnings += "原视频已约 ${fps.roundToInt()} 帧/秒，补帧收益很小，不建议补帧"
        }
        if (probe.height >= 1080) {
            warnings += "原视频已是 ${probe.height}p，超分收益小且逐帧处理非常耗时"
        }
        if (probe.motionScore > 0.35f) {
            warnings += "画面运动剧烈，补帧只推荐 2 倍，且快速运动处可能出现鬼影/拖影"
        }

        // 模式选择：低清优先超分补细节；高清低帧优先补帧补流畅；高帧高清两者收益都小，
        // 仍给出超分方案但靠 warnings 劝退，由用户决定。
        val mode: EnhanceMode
        val scale: Int
        val reason: String
        when {
            probe.height in 1..719 && fps >= 24f -> {
                mode = EnhanceMode.VIDEO_SR
                scale = if (probe.height <= 480) 3 else 2
                reason = "视频 ${probe.width}×${probe.height} 偏低清，推荐逐帧 ${scale} 倍超分补细节"
            }
            fps < 55f -> {
                mode = EnhanceMode.VIDEO_RIFE
                scale = 2
                reason = "视频约 ${fps.roundToInt()} 帧/秒，推荐 2 倍补帧到 " +
                    "${min((fps * 2).roundToInt(), 120)} 帧/秒提升流畅度"
            }
            else -> {
                mode = EnhanceMode.VIDEO_SR
                scale = 2
                reason = "帧率与分辨率都已较高，增强收益有限；如仍要处理，推荐 2 倍超分"
            }
        }

        val targetFps: Int
        val estSeconds: Long
        val outBitrate: Long
        when (mode) {
            EnhanceMode.VIDEO_RIFE -> {
                targetFps = min((fps * 2).roundToInt(), 120)
                // 每对相邻帧插 1 帧，插帧数约等于总帧数；再乘 1.3 计入编解码开销。
                estSeconds = ceil(
                    frames * rifeSecondsPerFrame(probe.width, probe.height) * 1.3
                ).toLong().coerceAtLeast(1)
                outBitrate = reasonableBitrateBps(
                    probe.bitrateBps, probe.width, probe.height, fpsDoubled = true
                )
            }
            else -> {
                targetFps = fps.roundToInt()
                estSeconds = ceil(
                    frames * srSecondsPerFrame(probe.width, probe.height, scale) * 1.3
                ).toLong().coerceAtLeast(1)
                outBitrate = reasonableBitrateBps(
                    probe.bitrateBps,
                    probe.width * scale,
                    probe.height * scale,
                    pixelRatio = (scale * scale).toFloat()
                )
            }
        }
        val estOutBytes = (outBitrate * durationSec / 8).roundToLong()
        return EnhancePlan(
            mode = mode,
            scale = scale,
            targetFps = targetFps,
            estSeconds = estSeconds,
            estOutBytes = estOutBytes,
            warnings = emptyList(),
            reason = reason
        )
    }

    /** 字节数格式化为人类可读（B/KB/MB/GB），用于警告文案。 */
    internal fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000L -> "%.1fGB".format(bytes / 1e9)
        bytes >= 1_000_000L -> "%.1fMB".format(bytes / 1e6)
        bytes >= 1_000L -> "%.1fKB".format(bytes / 1e3)
        else -> "${bytes}B"
    }
}

/**
 * 增强任务执行：图片超分、视频补帧 / 逐帧超分。
 *
 * 视频管线选型（可靠优先，注释说明取舍）：
 * - 解码：MediaExtractor + MediaCodec 硬解，ByteBuffer 模式取输出 Image（YUV_420_888），
 *   手工转 ARGB IntArray 直接喂 native。没用 ImageReader/Surface：不同芯片的 stride/crop/
 *   色彩转换行为差异大，且帧与时间戳的对应要靠异步回调，容易错帧；
 *   ByteBuffer 路线单线程同步泵送，帧序与 PTS 完全可控，代价是多一次 YUV→RGB 转换。
 * - 编码：MediaCodec AVC，ByteBuffer 输入（COLOR_FormatYUV420Flexible，失败回退 SemiPlanar），
 *   手工把 ARGB 转 YUV 填入输入 Image。没用 COLOR_FormatSurface + Canvas：
 *   Canvas 路线无法设置每帧 presentationTime（只能靠墙钟节拍），离线转码的时间戳会全错；
 *   要用 Surface 必须上 OpenGL + eglPresentationTimeANDROID，复杂度与出错面都大得多。
 * - 音频：不重编码，从源文件直接 copy sample 进 Muxer，时间戳与视频同基线对齐。
 * - 色彩：按源轨道的 color standard（BT.601/BT.709）做双向转换并写回编码格式，
 *   避免默认 601 转换把 709 源洗偏色；limited/full range 以 limited 为主（绝大多数源如此）。
 *
 * 安全闸门：视频处理每 30 帧查一次电池温度/电量，温度 >45℃ 或电量 <10% 且未充电
 * 抛 [EnhancePausedException] 并删除半成品；[EnhanceJobs.enhanceVideo] 的 isCancelled
 * 为真（或协程被取消）抛 [CancellationException] 并删除半成品。
 */
object EnhanceJobs {

    /** 图片解码长边上限：超过先降采样，防大图 + 超分把内存爆掉。 */
    private const val MAX_INPUT_LONG_EDGE = 2048

    /** 超分输出长边上限：再大 JPEG 编码与相册解码都容易 OOM。 */
    private const val MAX_OUTPUT_LONG_EDGE = 7680

    /**
     * 图片超分：解码 → Real-ESRGAN → 存 MediaStore Pictures/拉画增强/。
     *
     * @param srcUri 源图 Uri
     * @param scale 期望倍率（仅参考；实际倍率由 [model] 决定，不一致时以模型为准并在进度文案注明）
     * @param model 超分模型，照片推荐 [SrModel.X4PLUS]，动漫/截图推荐 ANIME 系列
     * @param onProgress (0..1 进度, 阶段文案)，后台线程回调；模型未下载时先自动下载（占前 25% 进度）
     * @return 成品 Uri（命名：原名_SR{倍率}x.jpg，JPEG 质量 92）
     *
     * 大图保护：源图长边超过 2048 先降采样到 2048 以内再超分（进度文案会注明），
     * 且保证输出长边不超过 7680。EXIF 方向会被烘焙进像素，成品不再依赖方向标记。
     * @throws EnhanceException native 不可用、模型下载/初始化失败、解码或保存失败时（中文说明）
     */
    suspend fun enhanceImage(
        context: Context,
        srcUri: Uri,
        scale: Int,
        model: SrModel,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Uri = withContext(Dispatchers.Default) {
        EnhanceNative.requireAvailable()
        val effectiveScale = model.scale
        if (scale != effectiveScale) {
            onProgress(0.01f, "倍率以模型为准：使用 ${model.baseName} 的 ${effectiveScale} 倍")
        }
        if (!EnhanceModels.isReady(context, model)) {
            onProgress(0.02f, "首次使用，正在下载超分模型…")
            EnhanceModels.ensureSrModels(context) { downloaded, total ->
                val fraction = if (total > 0) downloaded.toFloat() / total else 0f
                onProgress(0.02f + fraction * 0.23f, "下载超分模型 ${percentText(downloaded, total)}")
            }
        }

        onProgress(0.28f, "正在读取图片…")
        val bitmap = decodeBitmapCapped(context, srcUri, effectiveScale) { note ->
            onProgress(0.3f, note)
        }
        try {
            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            val (param, bin) = EnhanceModels.srModelFiles(context, model)
            val handle = EnhanceNative.srInit(
                param.absolutePath, bin.absolutePath, EnhanceNative.vulkanAvailableSafe()
            )
            if (handle == 0L) {
                throw EnhanceException("超分模型初始化失败（${model.baseName}），模型文件可能损坏，请删除后重新下载")
            }
            val outPixels: IntArray
            try {
                onProgress(0.4f, "正在超分 ${w}×${h} → ${w * effectiveScale}×${h * effectiveScale}，请稍候…")
                outPixels = EnhanceNative.srUpscale(handle, pixels, w, h, effectiveScale)
                    ?: throw EnhanceException("超分计算失败，可能是图片过大或显存不足，请换小一点的图重试")
            } finally {
                EnhanceNative.release(handle)
            }
            val outW = w * effectiveScale
            val outH = h * effectiveScale
            if (outPixels.size < outW * outH) {
                throw EnhanceException("超分结果异常（像素数不足），请重试")
            }
            val outBitmap = Bitmap.createBitmap(outPixels, outW, outH, Bitmap.Config.ARGB_8888)
            try {
                onProgress(0.92f, "正在保存到相册…")
                val baseName = displayNameOf(context, srcUri)
                    ?.substringBeforeLast('.')
                    ?.takeIf { it.isNotBlank() } ?: "image"
                val uri = saveBitmapToMediaStore(
                    context, outBitmap, "${baseName}_SR${effectiveScale}x.jpg"
                )
                onProgress(1f, "完成")
                uri
            } finally {
                outBitmap.recycle()
            }
        } finally {
            bitmap.recycle()
        }
    }

    /**
     * 解码图片并把长边压到上限内（先 inSampleSize 粗降采样，再精确缩放），应用 EXIF 方向。
     * 上限取 min(2048, 7680/scale)，保证超分输出不超长边上限；发生降采样时通过 [onNote] 注明。
     */
    private fun decodeBitmapCapped(
        context: Context,
        uri: Uri,
        scale: Int,
        onNote: (String) -> Unit
    ): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        } ?: throw EnhanceException("无法打开源图片")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw EnhanceException("源图片无法识别，可能已损坏或格式不支持")
        }
        val cap = min(MAX_INPUT_LONG_EDGE, MAX_OUTPUT_LONG_EDGE / scale)
        var sampleSize = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sampleSize * 2) >= cap) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        var bitmap = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, options)
        } ?: throw EnhanceException("源图片解码失败，可能已损坏")

        // 精确压到 cap 以内（inSampleSize 只能 2 的幂，压完可能仍略超）。
        val longEdge = max(bitmap.width, bitmap.height)
        if (longEdge > cap) {
            val ratio = cap.toFloat() / longEdge
            val scaled = Bitmap.createScaledBitmap(
                bitmap,
                max(1, (bitmap.width * ratio).roundToInt()),
                max(1, (bitmap.height * ratio).roundToInt()),
                true
            )
            if (scaled !== bitmap) bitmap.recycle()
            bitmap = scaled
        }
        if (max(bounds.outWidth, bounds.outHeight) > cap) {
            onNote(
                "原图 ${bounds.outWidth}×${bounds.outHeight} 较大，已先降采样到 " +
                    "${bitmap.width}×${bitmap.height} 再超分（防爆内存）"
            )
        }

        // 烘焙 EXIF 方向，否则竖拍照片超分后会躺倒。
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f); matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f); matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }

    /** 取 Uri 的显示文件名，取不到返回 null。 */
    private fun displayNameOf(context: Context, uri: Uri): String? = try {
        context.contentResolver.query(
            uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getString(idx) else null
            } else null
        }
    } catch (e: Exception) {
        null
    }

    /** Bitmap 存入 MediaStore Pictures/拉画增强/（JPEG 92），返回成品 Uri。 */
    private fun saveBitmapToMediaStore(context: Context, bitmap: Bitmap, displayName: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/拉画增强")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
        ) ?: throw EnhanceException("保存失败：无法在相册中创建文件")
        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)) {
                    throw EnhanceException("保存失败：JPEG 编码失败")
                }
            } ?: throw EnhanceException("保存失败：无法打开相册文件写入")
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            return uri
        } catch (e: Exception) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            if (e is EnhanceException) throw e
            throw EnhanceException("保存失败：${e.message ?: "未知错误"}", e)
        }
    }

    private fun percentText(downloaded: Long, total: Long): String =
        if (total > 0) {
            "${(downloaded * 100 / total).coerceIn(0, 100)}%" +
                "（${SmartDetect.formatBytes(downloaded)}/${SmartDetect.formatBytes(total)}）"
        } else {
            SmartDetect.formatBytes(downloaded)
        }

    /**
     * 电池安全闸门：温度 >45℃ 或电量 <10% 且未充电时抛 [EnhancePausedException]。
     * 读不到电池信息时放行（不因探测失败误杀任务）。
     */
    internal fun checkBatteryGate(context: Context) {
        val intent = try {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (e: Exception) {
            null
        } ?: return
        val tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)
        if (tempTenths > 450) {
            throw EnhancePausedException(
                "设备温度过高（约 ${tempTenths / 10}℃），已暂停增强以保护电池，降温后可重新开始"
            )
        }
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scaleValue = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        if (level >= 0 && scaleValue > 0) {
            val pct = level * 100 / scaleValue
            if (pct < 10 && !charging) {
                throw EnhancePausedException(
                    "电量仅剩 $pct% 且未充电，已暂停增强，插电后可重新开始"
                )
            }
        }
    }

    /**
     * 视频增强：补帧（[EnhanceMode.VIDEO_RIFE]，2 倍帧率）或逐帧超分（[EnhanceMode.VIDEO_SR]）。
     * 成品存 MediaStore Movies/拉画增强/，命名 原名_RIFE2x.mp4 / 原名_SR{倍率}x.mp4；
     * 音频轨原样复制不重编码，旋转信息经 Muxer orientation hint 保留。
     *
     * @param srcPath 源视频文件路径（需可被 MediaExtractor 直接打开的本地文件）
     * @param mode VIDEO_RIFE 或 VIDEO_SR（传 IMAGE_SR 会抛 [EnhanceException]）
     * @param scale 超分倍率 2/3/4（补帧模式忽略，固定 2 倍帧率）；超分用 ANIME 系列模型（速度优先）
     * @param onProgress (0..1 进度, 阶段文案)，后台线程回调；模型未下载时先自动下载（占前 10% 进度）
     * @param isCancelled 取消查询，返回 true 时抛 [CancellationException] 并删除半成品
     * @return 成品 Uri
     * @throws EnhancePausedException 温度 >45℃ 或电量 <10% 且未充电时（半成品已删除）
     * @throws EnhanceException native 不可用、模型/编解码失败时（中文说明，半成品已删除）
     */
    suspend fun enhanceVideo(
        context: Context,
        srcPath: String,
        mode: EnhanceMode,
        scale: Int,
        onProgress: (Float, String) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false }
    ): Uri = withContext(Dispatchers.Default) {
        EnhanceNative.requireAvailable()
        if (mode == EnhanceMode.IMAGE_SR) {
            throw EnhanceException("图片超分请使用 enhanceImage，enhanceVideo 只支持补帧与视频超分")
        }
        val srcFile = File(srcPath)
        if (!srcFile.isFile) throw EnhanceException("源视频不存在：$srcPath")

        // 模型准备（首用自动下载）。
        val srModel = when {
            scale <= 2 -> SrModel.ANIME_X2
            scale == 3 -> SrModel.ANIME_X3
            else -> SrModel.ANIME_X4
        }
        val effectiveScale = if (mode == EnhanceMode.VIDEO_SR) srModel.scale else 2
        if (mode == EnhanceMode.VIDEO_RIFE && !EnhanceModels.isRifeReady(context)) {
            onProgress(0.01f, "首次使用，正在下载补帧模型…")
            EnhanceModels.ensureRifeModels(context) { downloaded, total ->
                val fraction = if (total > 0) downloaded.toFloat() / total else 0f
                onProgress(0.01f + fraction * 0.09f, "下载补帧模型 ${percentText(downloaded, total)}")
            }
        }
        if (mode == EnhanceMode.VIDEO_SR && !EnhanceModels.isReady(context, srModel)) {
            onProgress(0.01f, "首次使用，正在下载超分模型…")
            EnhanceModels.ensureSrModels(context) { downloaded, total ->
                val fraction = if (total > 0) downloaded.toFloat() / total else 0f
                onProgress(0.01f + fraction * 0.09f, "下载超分模型 ${percentText(downloaded, total)}")
            }
        }
        checkBatteryGate(context)

        val meta = lightVideoMeta(srcPath)
        val jobContext = currentCoroutineContext()

        val extractor = MediaExtractor()
        var audioExtractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var nativeHandle = 0L
        var tempFile: File? = null
        try {
            extractor.setDataSource(srcPath)
            val videoTrack = SmartDetect.findVideoTrack(extractor)
            if (videoTrack < 0) throw EnhanceException("源文件没有视频轨，无法增强")
            val srcFormat = extractor.getTrackFormat(videoTrack)
            val mime = srcFormat.getString(MediaFormat.KEY_MIME)
                ?: throw EnhanceException("无法识别源视频编码格式")
            extractor.selectTrack(videoTrack)

            // 显示尺寸（考虑 crop），并向下取偶：AVC 编码器基本都要求偶数宽高，
            // 奇数时裁掉最右/最下一列像素，肉眼无感。
            val cropLeft = SmartDetect.formatInt(srcFormat, "crop-left")
            val cropTop = SmartDetect.formatInt(srcFormat, "crop-top")
            val cropRight = SmartDetect.formatInt(srcFormat, "crop-right")
            val cropBottom = SmartDetect.formatInt(srcFormat, "crop-bottom")
            val displayW = if (cropRight > cropLeft) cropRight - cropLeft + 1
                else SmartDetect.formatInt(srcFormat, MediaFormat.KEY_WIDTH)
            val displayH = if (cropBottom > cropTop) cropBottom - cropTop + 1
                else SmartDetect.formatInt(srcFormat, MediaFormat.KEY_HEIGHT)
            val inW = displayW and 1.inv()
            val inH = displayH and 1.inv()
            if (inW < 16 || inH < 16) {
                throw EnhanceException("源视频分辨率异常（${displayW}×${displayH}），无法增强")
            }
            val outW = if (mode == EnhanceMode.VIDEO_SR) inW * effectiveScale else inW
            val outH = if (mode == EnhanceMode.VIDEO_SR) inH * effectiveScale else inH
            val srcFps = if (meta.fps > 0f) meta.fps else 30f
            val targetFps = if (mode == EnhanceMode.VIDEO_RIFE) {
                min((srcFps * 2).roundToInt(), 120)
            } else {
                srcFps.roundToInt().coerceAtLeast(1)
            }
            val outBitrate = SmartDetect.reasonableBitrateBps(
                meta.bitrateBps, outW, outH,
                pixelRatio = if (mode == EnhanceMode.VIDEO_SR) {
                    (effectiveScale * effectiveScale).toFloat()
                } else 1f,
                fpsDoubled = mode == EnhanceMode.VIDEO_RIFE
            )
            val colorStandard = SmartDetect.formatInt(srcFormat, MediaFormat.KEY_COLOR_STANDARD)

            // native 模型初始化。
            val useVulkan = EnhanceNative.vulkanAvailableSafe()
            nativeHandle = if (mode == EnhanceMode.VIDEO_RIFE) {
                val (param, bin) = EnhanceModels.rifeModelFiles(context)
                EnhanceNative.rifeInit(param.absolutePath, bin.absolutePath, useVulkan)
            } else {
                val (param, bin) = EnhanceModels.srModelFiles(context, srModel)
                EnhanceNative.srInit(param.absolutePath, bin.absolutePath, useVulkan)
            }
            if (nativeHandle == 0L) {
                throw EnhanceException("增强模型初始化失败，模型文件可能损坏，请删除后重新下载")
            }

            // 临时成品文件：优先外部专属目录（空间大、同卷），MediaStore 拷贝在最后一步。
            val suffix = if (mode == EnhanceMode.VIDEO_RIFE) {
                "_RIFE2x"
            } else {
                "_SR${effectiveScale}x"
            }
            val baseName = srcFile.nameWithoutExtension.ifBlank { "video" }
            val tempDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
                ?: context.cacheDir
            tempDir.mkdirs()
            val tmp = File(tempDir, "enhance_${System.currentTimeMillis()}$suffix.mp4")
            tempFile = tmp

            val mux = MediaMuxer(tmp.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            if (meta.rotation in intArrayOf(0, 90, 180, 270)) {
                mux.setOrientationHint(meta.rotation)
            }

            // 音频轨：独立 extractor 读样本直拷；轨道先加入 Muxer（start 前必须加完所有轨，
            // 视频轨要等编码器输出格式确定后才能加，Muxer.start 也因此推迟到那时）。
            var audioTrackInMuxer = -1
            val audioEx = MediaExtractor()
            audioExtractor = audioEx
            audioEx.setDataSource(srcPath)
            val audioTrack = SmartDetect.findAudioTrack(audioEx)
            if (audioTrack >= 0) {
                val audioFormat = audioEx.getTrackFormat(audioTrack)
                audioEx.selectTrack(audioTrack)
                audioTrackInMuxer = mux.addTrack(audioFormat)
            }

            val enc = createAvcEncoder(outW, outH, outBitrate, targetFps, srcFormat)
            encoder = enc
            val dec = MediaCodec.createDecoderByType(mime).apply {
                configure(srcFormat, null, null, 0)
                start()
            }
            decoder = dec
            val sink = EncoderSink(enc, mux, audioEx, audioTrackInMuxer, isCancelled)

            val estTotalFrames = max(
                1L, (srcFps * meta.durationMs / 1000.0).roundToLong()
            )
            var processedFrames = 0L
            var lastPercent = -1
            var ptsOffsetUs = -1L
            var prevPixels: IntArray? = null
            var prevPtsUs = 0L

            // 处理一帧解码输出：补帧走「上一帧 → 插帧 → 暂存当前帧」状态机，
            // 超分逐帧直接编码。帧序与 PTS 严格递增。
            fun processFrame(pixels: IntArray, rawPtsUs: Long) {
                if (ptsOffsetUs < 0) {
                    ptsOffsetUs = rawPtsUs
                    sink.ptsOffsetUs = rawPtsUs
                }
                val ptsUs = max(0L, rawPtsUs - ptsOffsetUs)
                when (mode) {
                    EnhanceMode.VIDEO_RIFE -> {
                        val prev = prevPixels
                        if (prev == null) {
                            prevPixels = pixels
                            prevPtsUs = ptsUs
                        } else {
                            sink.encodeFrame(prev, inW, inH, prevPtsUs, colorStandard)
                            val mid = EnhanceNative.rifeInterpolate(
                                nativeHandle, prev, pixels, inW, inH, 0.5f
                            ) ?: throw EnhanceException(
                                "补帧计算失败，可能是分辨率过大或显存不足"
                            )
                            sink.encodeFrame(mid, inW, inH, (prevPtsUs + ptsUs) / 2, colorStandard)
                            prevPixels = pixels
                            prevPtsUs = ptsUs
                        }
                    }
                    EnhanceMode.VIDEO_SR -> {
                        val out = EnhanceNative.srUpscale(
                            nativeHandle, pixels, inW, inH, effectiveScale
                        ) ?: throw EnhanceException(
                            "视频超分计算失败，可能是分辨率过大或显存不足"
                        )
                        if (out.size < outW * outH) {
                            throw EnhanceException("视频超分结果异常（像素数不足）")
                        }
                        sink.encodeFrame(out, outW, outH, ptsUs, colorStandard)
                    }
                    EnhanceMode.IMAGE_SR -> Unit // 入口已拦截，不会走到这里
                }
            }

            onProgress(
                0.1f,
                if (mode == EnhanceMode.VIDEO_RIFE) {
                    "正在补帧 ${inW}×${inH} ${srcFps.roundToInt()}→${targetFps} 帧/秒…"
                } else {
                    "正在逐帧超分 ${inW}×${inH} → ${outW}×${outH}…"
                }
            )

            // 单线程同步泵：喂一包解码输入 → 收一帧解码输出，交替推进，
            // 避免输入/输出队列互相堵死，也保证取消与闸门检查及时。
            var inputDone = false
            var outputDone = false
            var curCropLeft = cropLeft
            var curCropTop = cropTop
            val bufferInfo = MediaCodec.BufferInfo()
            while (!outputDone) {
                if (isCancelled()) throw CancellationException("用户取消了视频增强")
                jobContext.ensureActive()

                if (!inputDone) {
                    val inputIndex = dec.dequeueInputBuffer(10_000)
                    if (inputIndex >= 0) {
                        val inputBuffer = dec.getInputBuffer(inputIndex)
                        val sampleSize = if (inputBuffer != null) {
                            extractor.readSampleData(inputBuffer, 0)
                        } else -1
                        if (sampleSize < 0) {
                            dec.queueInputBuffer(
                                inputIndex, 0, 0, 0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            var flags = 0
                            if (extractor.sampleFlags and
                                MediaExtractor.SAMPLE_FLAG_SYNC != 0
                            ) {
                                flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                            }
                            dec.queueInputBuffer(
                                inputIndex, 0, sampleSize, extractor.sampleTime, flags
                            )
                            extractor.advance()
                        }
                    }
                }

                val outputIndex = dec.dequeueOutputBuffer(bufferInfo, 10_000)
                when {
                    outputIndex >= 0 -> {
                        val isEos = bufferInfo.flags and
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        val image = if (bufferInfo.size > 0 || !isEos) {
                            try {
                                dec.getOutputImage(outputIndex)
                            } catch (e: Exception) {
                                null
                            }
                        } else null
                        if (image != null) {
                            val pixels = yuvImageToArgb(
                                image, curCropLeft, curCropTop, inW, inH, colorStandard
                            )
                            processFrame(pixels, bufferInfo.presentationTimeUs)
                            processedFrames++
                            if (processedFrames % 30L == 0L) checkBatteryGate(context)
                            val fraction = (processedFrames.toFloat() / estTotalFrames)
                                .coerceIn(0f, 0.99f)
                            val percent = (fraction * 100).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(
                                    0.1f + fraction * 0.85f,
                                    if (mode == EnhanceMode.VIDEO_RIFE) {
                                        "正在补帧 $processedFrames/$estTotalFrames 帧"
                                    } else {
                                        "正在逐帧超分 $processedFrames/$estTotalFrames 帧"
                                    }
                                )
                            }
                        } else if (bufferInfo.size > 0 && !isEos) {
                            throw EnhanceException("视频解码输出不可用（该编码可能不支持逐帧读取）")
                        }
                        dec.releaseOutputBuffer(outputIndex, false)
                        if (isEos) outputDone = true
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFormat = dec.outputFormat
                        curCropLeft = SmartDetect.formatInt(outFormat, "crop-left")
                        curCropTop = SmartDetect.formatInt(outFormat, "crop-top")
                    }
                    else -> Unit // INFO_TRY_AGAIN_LATER 等：下一轮继续泵
                }
            }

            // 补帧模式刷出最后一帧（状态机里暂存的尾帧）。
            if (mode == EnhanceMode.VIDEO_RIFE) {
                prevPixels?.let { sink.encodeFrame(it, inW, inH, prevPtsUs, colorStandard) }
                prevPixels = null
            }
            if (processedFrames == 0L) {
                throw EnhanceException("源视频没有解码出任何帧，可能已损坏或编码不受支持")
            }

            onProgress(0.96f, "正在封装成品…")
            sink.finish()

            val displayName = "$baseName$suffix.mp4"
            val uri = copyFileToMediaStore(context, tmp, displayName)
            onProgress(1f, "完成")
            uri
        } catch (e: CancellationException) {
            throw e
        } catch (e: EnhancePausedException) {
            throw e
        } catch (e: EnhanceException) {
            throw e
        } catch (e: Exception) {
            throw EnhanceException("视频增强失败：${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            if (nativeHandle != 0L) runCatching { EnhanceNative.release(nativeHandle) }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            // 失败/取消时 Muxer 可能未 start 或无样本，stop 会抛错，直接 release 即可。
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
            runCatching { audioExtractor?.release() }
            // 无论成功（已拷贝进 MediaStore）还是失败/取消（半成品），临时文件都删除。
            tempFile?.let { runCatching { if (it.exists()) it.delete() } }
        }
    }

    /**
     * 按 [EnhancePlan] 执行视频增强的便捷重载（模式与倍率取自方案）。
     * 其余参数与主重载一致。
     */
    suspend fun enhanceVideo(
        context: Context,
        srcPath: String,
        plan: EnhancePlan,
        onProgress: (Float, String) -> Unit = { _, _ -> },
        isCancelled: () -> Boolean = { false }
    ): Uri = enhanceVideo(context, srcPath, plan.mode, plan.scale, onProgress, isCancelled)

    /** 轻量视频元数据（不抽帧算运动量，执行管线专用）。 */
    private class VideoMeta(
        val durationMs: Long,
        val fps: Float,
        val bitrateBps: Long,
        val rotation: Int
    )

    private fun lightVideoMeta(path: String): VideoMeta {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(path)
            val durationMs = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION
            )?.toLongOrNull() ?: 0L
            var bitrate = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_BITRATE
            )?.toLongOrNull() ?: 0L
            val size = File(path).length()
            if (bitrate <= 0 && size > 0 && durationMs > 0) {
                bitrate = size * 8 * 1000 / durationMs
            }
            var fps = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE
            )?.toFloatOrNull() ?: 0f
            if (fps <= 0f) {
                val extractor = MediaExtractor()
                try {
                    extractor.setDataSource(path)
                    val track = SmartDetect.findVideoTrack(extractor)
                    if (track >= 0) {
                        val format = extractor.getTrackFormat(track)
                        if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                            fps = try {
                                format.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat()
                            } catch (e: Exception) {
                                try {
                                    format.getFloat(MediaFormat.KEY_FRAME_RATE)
                                } catch (e2: Exception) {
                                    0f
                                }
                            }
                        }
                    }
                } catch (e: Exception) {
                    // 帧率读不到时上层按 30 帧估算，不致命。
                } finally {
                    extractor.release()
                }
            }
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
            )?.toIntOrNull() ?: 0
            return VideoMeta(durationMs, fps, bitrate, rotation)
        } finally {
            retriever.release()
        }
    }

    /**
     * 创建 AVC 编码器：优先 COLOR_FormatYUV420Flexible（getInputImage 通用），
     * 个别芯片不支持时回退 SemiPlanar（NV12，同一套平面填充代码靠 stride/pixelStride 适配）。
     * 色彩标准/范围/传递函数从源格式透传，避免播放端按默认 601 解 709 内容。
     */
    private fun createAvcEncoder(
        outW: Int,
        outH: Int,
        bitrateBps: Long,
        frameRate: Int,
        srcFormat: MediaFormat
    ): MediaCodec {
        val colorFormats = intArrayOf(
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar
        )
        var lastError: Exception? = null
        for (colorFormat in colorFormats) {
            var codec: MediaCodec? = null
            try {
                val format = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC, outW, outH
                ).apply {
                    setInteger(MediaFormat.KEY_COLOR_FORMAT, colorFormat)
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps.toInt())
                    setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                    setInteger(
                        MediaFormat.KEY_BITRATE_MODE,
                        MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
                    )
                    for (key in listOf(
                        MediaFormat.KEY_COLOR_STANDARD,
                        MediaFormat.KEY_COLOR_RANGE,
                        MediaFormat.KEY_COLOR_TRANSFER
                    )) {
                        if (srcFormat.containsKey(key)) {
                            setInteger(key, SmartDetect.formatInt(srcFormat, key))
                        }
                    }
                }
                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()
                return codec
            } catch (e: Exception) {
                lastError = e
                runCatching { codec?.release() }
            }
        }
        throw EnhanceException(
            "无法创建 H.264 编码器（${outW}×${outH}），该分辨率可能超出设备编码能力",
            lastError
        )
    }

    /** 成品文件拷贝进 MediaStore Movies/拉画增强/，返回 Uri。 */
    private fun copyFileToMediaStore(context: Context, file: File, displayName: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/拉画增强")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values
        ) ?: throw EnhanceException("保存失败：无法在相册中创建视频文件")
        try {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out, 256 * 1024) }
            } ?: throw EnhanceException("保存失败：无法打开相册文件写入")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
            return uri
        } catch (e: Exception) {
            runCatching { context.contentResolver.delete(uri, null, null) }
            if (e is EnhanceException) throw e
            throw EnhanceException("保存失败：${e.message ?: "未知错误"}", e)
        }
    }

    /**
     * 编码端汇：把 ARGB 帧喂给编码器、把编码输出写进 Muxer，
     * 并按时间戳交错写入直拷的音频样本（保证音视频样本大致按时间顺序落盘）。
     */
    private class EncoderSink(
        private val encoder: MediaCodec,
        private val muxer: MediaMuxer,
        private val audioExtractor: MediaExtractor,
        private val audioTrackInMuxer: Int,
        private val isCancelled: () -> Boolean
    ) {
        /** 音视频共同的时间戳基线偏移（首帧 PTS），首帧到达时由管线设置。 */
        var ptsOffsetUs: Long = 0L

        private var muxerStarted = false
        private var videoTrackInMuxer = -1
        private var encoderEos = false
        private var lastQueuedPtsUs = -1L
        private var lastAudioPtsUs = -1L
        private val audioBuffer: ByteBuffer = ByteBuffer.allocate(1024 * 1024)
        private val audioInfo = MediaCodec.BufferInfo()
        private val outInfo = MediaCodec.BufferInfo()

        /** 编码一帧 ARGB 像素（w×h）到指定 PTS，并顺带排空编码器输出。 */
        fun encodeFrame(pixels: IntArray, w: Int, h: Int, ptsUs: Long, colorStandard: Int) {
            var inputIndex = encoder.dequeueInputBuffer(10_000)
            while (inputIndex < 0) {
                if (isCancelled()) throw CancellationException("用户取消了视频增强")
                drainOutput(10_000)
                inputIndex = encoder.dequeueInputBuffer(10_000)
            }
            val image = encoder.getInputImage(inputIndex)
                ?: throw EnhanceException("编码器输入不可用，无法继续增强")
            EnhanceJobs.argbToYuvImage(pixels, w, h, image, colorStandard)
            // PTS 严格递增兜底：源文件时间戳偶有重复/回退，Muxer 对非递增 PTS 会抛错。
            val safePts = max(ptsUs, lastQueuedPtsUs + 1)
            lastQueuedPtsUs = safePts
            // getInputImage 路线按官方约定以 offset=0、size=0 入队，数据在 Image 平面里。
            encoder.queueInputBuffer(inputIndex, 0, 0, safePts, 0)
            drainOutput(0)
        }

        /** 通知编码器结束、排空全部输出、补齐剩余音频、停止 Muxer。 */
        fun finish() {
            encoder.signalEndOfInputStream()
            val deadlineMs = System.currentTimeMillis() + 30_000
            while (!encoderEos) {
                if (System.currentTimeMillis() > deadlineMs) {
                    throw EnhanceException("视频封装超时，编码器未正常结束")
                }
                drainOutput(10_000)
            }
            if (!muxerStarted) {
                throw EnhanceException("视频封装失败：编码器未产出任何数据")
            }
            writeAudioUpTo(Long.MAX_VALUE)
            muxer.stop()
        }

        /** 排空编码器输出：格式就绪时启动 Muxer，样本按 PTS 与音频交错写入。 */
        private fun drainOutput(timeoutUs: Long) {
            while (true) {
                val index = encoder.dequeueOutputBuffer(outInfo, timeoutUs)
                when {
                    index >= 0 -> {
                        val isConfig = outInfo.flags and
                            MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (!isConfig && outInfo.size > 0 && muxerStarted) {
                            val buffer = encoder.getOutputBuffer(index)
                            if (buffer != null) {
                                buffer.position(outInfo.offset)
                                buffer.limit(outInfo.offset + outInfo.size)
                                writeAudioUpTo(outInfo.presentationTimeUs)
                                muxer.writeSampleData(videoTrackInMuxer, buffer, outInfo)
                            }
                        }
                        if (outInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            encoderEos = true
                        }
                        encoder.releaseOutputBuffer(index, false)
                        if (encoderEos) return
                    }
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        if (!muxerStarted) {
                            videoTrackInMuxer = muxer.addTrack(encoder.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    }
                    else -> return // TRY_AGAIN_LATER：本轮排空完毕
                }
            }
        }

        /**
         * 把音频样本直拷进 Muxer，直到音频 PTS 超过 [upToPtsUs]（与视频交错）。
         * 音频 PTS 减去同一基线偏移与视频对齐；单调性兜底同视频。
         */
        private fun writeAudioUpTo(upToPtsUs: Long) {
            if (audioTrackInMuxer < 0 || !muxerStarted) return
            while (true) {
                val sampleTime = audioExtractor.sampleTime
                if (sampleTime < 0) return
                val relPts = sampleTime - ptsOffsetUs
                if (relPts > upToPtsUs) return
                audioBuffer.clear()
                val size = audioExtractor.readSampleData(audioBuffer, 0)
                if (size < 0) return
                var flags = 0
                if (audioExtractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) {
                    flags = flags or MediaCodec.BUFFER_FLAG_KEY_FRAME
                }
                val safePts = max(max(relPts, 0L), lastAudioPtsUs + 1)
                lastAudioPtsUs = safePts
                audioInfo.set(0, size, safePts, flags)
                audioBuffer.position(0)
                audioBuffer.limit(size)
                muxer.writeSampleData(audioTrackInMuxer, audioBuffer, audioInfo)
                if (!audioExtractor.advance()) return
            }
        }
    }

    /**
     * 解码输出 Image（YUV_420_888）转 ARGB IntArray，只读 crop 区域内的 w×h。
     * 按 color standard 选 BT.601/BT.709 系数（limited range），整数定点运算。
     */
    private fun yuvImageToArgb(
        image: android.media.Image,
        cropLeft: Int,
        cropTop: Int,
        w: Int,
        h: Int,
        colorStandard: Int
    ): IntArray {
        val planes = image.planes
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yBase = yBuf.position()
        val uBase = uBuf.position()
        val vBase = vBuf.position()
        val is709 = colorStandard == MediaFormat.COLOR_STANDARD_BT709
        val pixels = IntArray(w * h)
        var out = 0
        for (y in 0 until h) {
            val absY = cropTop + y
            val yRow = yBase + absY * yPlane.rowStride
            val uvRowU = uBase + (absY / 2) * uPlane.rowStride
            val uvRowV = vBase + (absY / 2) * vPlane.rowStride
            for (x in 0 until w) {
                val absX = cropLeft + x
                val yv = yBuf.get(yRow + absX * yPlane.pixelStride).toInt() and 0xFF
                val uvIndex = (absX / 2)
                val u = uBuf.get(uvRowU + uvIndex * uPlane.pixelStride).toInt() and 0xFF
                val v = vBuf.get(uvRowV + uvIndex * vPlane.pixelStride).toInt() and 0xFF
                val c = 298 * (yv - 16)
                val du = u - 128
                val dv = v - 128
                val r: Int
                val g: Int
                val b: Int
                if (is709) {
                    r = (c + 459 * dv + 128) shr 8
                    g = (c - 55 * du - 136 * dv + 128) shr 8
                    b = (c + 541 * du + 128) shr 8
                } else {
                    r = (c + 409 * dv + 128) shr 8
                    g = (c - 100 * du - 208 * dv + 128) shr 8
                    b = (c + 516 * du + 128) shr 8
                }
                pixels[out++] = (0xFF shl 24) or
                    (r.coerceIn(0, 255) shl 16) or
                    (g.coerceIn(0, 255) shl 8) or
                    b.coerceIn(0, 255)
            }
        }
        return pixels
    }

    /**
     * ARGB IntArray 填入编码器输入 Image（YUV_420_888 平面，靠 rowStride/pixelStride
     * 适配 Planar/SemiPlanar 布局）。色度按 2×2 左上角采样；系数与解码端同标准（601/709）。
     */
    private fun argbToYuvImage(
        pixels: IntArray,
        w: Int,
        h: Int,
        image: android.media.Image,
        colorStandard: Int
    ) {
        val planes = image.planes
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yBase = yBuf.position()
        val uBase = uBuf.position()
        val vBase = vBuf.position()
        val is709 = colorStandard == MediaFormat.COLOR_STANDARD_BT709
        var index = 0
        for (y in 0 until h) {
            val yRow = yBase + y * yPlane.rowStride
            val uvRowU = uBase + (y / 2) * uPlane.rowStride
            val uvRowV = vBase + (y / 2) * vPlane.rowStride
            for (x in 0 until w) {
                val p = pixels[index++]
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                val yv: Int
                if (is709) {
                    yv = ((47 * r + 157 * g + 16 * b + 128) shr 8) + 16
                } else {
                    yv = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                }
                yBuf.put(yRow + x * yPlane.pixelStride, yv.coerceIn(16, 235).toByte())
                if (x % 2 == 0 && y % 2 == 0) {
                    val u: Int
                    val v: Int
                    if (is709) {
                        u = ((-26 * r - 87 * g + 112 * b + 128) shr 8) + 128
                        v = ((112 * r - 102 * g - 10 * b + 128) shr 8) + 128
                    } else {
                        u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                        v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    }
                    uBuf.put(
                        uvRowU + (x / 2) * uPlane.pixelStride,
                        u.coerceIn(16, 240).toByte()
                    )
                    vBuf.put(
                        uvRowV + (x / 2) * vPlane.pixelStride,
                        v.coerceIn(16, 240).toByte()
                    )
                }
            }
        }
    }
}
