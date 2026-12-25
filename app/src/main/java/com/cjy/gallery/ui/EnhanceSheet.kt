package com.cjy.gallery.ui

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.StatFs
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cjy.gallery.data.EnhanceJobs
import com.cjy.gallery.data.EnhanceModels
import com.cjy.gallery.data.EnhancePlan
import com.cjy.gallery.data.MediaProbe
import com.cjy.gallery.data.EnhanceMode
import com.cjy.gallery.data.SmartDetect
import com.cjy.gallery.data.SrModel
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AI 增强（超分 / 补帧）底部面板。
 *
 * 集成方式：调用方在详情/查看器菜单里置一个开关，为 true 时组合本组件；
 * [onDone] 收到成品 Uri 后由调用方关闭面板并打开成品（本组件不自行 dismiss）。
 *
 * @param uri 媒体 Uri（图片增强直接用它；视频探测也用它）
 * @param path 原文件真实路径，视频增强必须有；为 null 时视频不可开始（会提示）
 * @param isVideo 是否视频
 * @param name 文件名，仅作副标题展示
 * @param onDismiss 关闭面板（运行/下载中不可关闭，只能先取消）
 * @param onDone 增强完成且用户点「查看成品」时回调成品 Uri
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EnhanceSheet(
    uri: Uri,
    path: String?,
    isVideo: Boolean,
    name: String,
    onDismiss: () -> Unit,
    onDone: (Uri) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var phase by remember { mutableStateOf(EnhancePhase.PROBING) }
    var probe by remember { mutableStateOf<MediaProbe?>(null) }
    var plan by remember { mutableStateOf<EnhancePlan?>(null) }
    var modelsReady by remember { mutableStateOf<Boolean?>(null) }
    var failedStage by remember { mutableStateOf(FailedStage.NONE) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var noteText by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    // 选项（打开时按智能推荐初始化，用户可改）
    var scale by remember { mutableIntStateOf(2) }
    var quality4 by remember { mutableStateOf(false) } // 4x：false=anime 快速，true=x4plus 高质量
    var videoMode by remember { mutableStateOf(EnhanceMode.VIDEO_RIFE) }

    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadStage by remember { mutableStateOf("") }
    var runProgress by remember { mutableFloatStateOf(0f) }
    var runStage by remember { mutableStateOf("") }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var resultUri by remember { mutableStateOf<Uri?>(null) }

    val cancelFlag = remember { AtomicBoolean(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    val (batteryPct, charging) = remember { readBattery(context) }
    val freeBytes = remember {
        runCatching { StatFs(context.filesDir.absolutePath).availableBytes }
            .getOrDefault(Long.MAX_VALUE)
    }

    fun applyPlan(p: EnhancePlan?) {
        p ?: return
        if (isVideo) {
            when (p.mode) {
                EnhanceMode.VIDEO_RIFE -> videoMode = EnhanceMode.VIDEO_RIFE
                EnhanceMode.VIDEO_SR -> {
                    videoMode = EnhanceMode.VIDEO_SR
                    scale = p.scale.toInt().coerceIn(2, 4)
                }
                EnhanceMode.IMAGE_SR -> Unit // 与媒体类型不符，忽略
            }
        } else if (p.mode == EnhanceMode.IMAGE_SR) {
            scale = p.scale.toInt().coerceIn(2, 4)
        }
    }

    // 打开即探测 + 查模型，两路并行
    LaunchedEffect(uri, isVideo, reloadKey) {
        phase = EnhancePhase.PROBING
        errorText = null
        coroutineScope {
            val readyDeferred = async(Dispatchers.IO) {
                runCatching { EnhanceModels.isReady(context) }.getOrDefault(false)
            }
            val probeResult = runCatching {
                withContext(Dispatchers.IO) {
                    SmartDetect.probe(context, uri, isVideo)
                }
            }
            modelsReady = readyDeferred.await()
            probeResult
                .onSuccess { p ->
                    probe = p
                    val recommended = runCatching {
                        withContext(Dispatchers.Default) {
                            SmartDetect.recommend(p, batteryPct, charging, freeBytes)
                        }
                    }.getOrNull()
                    plan = recommended
                    applyPlan(recommended)
                    phase = if (modelsReady == true) {
                        EnhancePhase.READY
                    } else {
                        EnhancePhase.NEED_DOWNLOAD
                    }
                }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    failedStage = FailedStage.PROBE
                    errorText = friendlyError(e, "分析失败")
                    phase = EnhancePhase.FAILED
                }
        }
    }

    // 运行计时
    LaunchedEffect(phase) {
        if (phase == EnhancePhase.RUNNING) {
            val startMs = System.currentTimeMillis()
            while (true) {
                elapsedSec = (System.currentTimeMillis() - startMs) / 1000
                delay(500)
            }
        }
    }

    fun startDownload() {
        cancelFlag.set(false)
        downloadProgress = 0f
        downloadStage = "准备下载…"
        errorText = null
        noteText = null
        phase = EnhancePhase.DOWNLOADING
        job = scope.launch {
            try {
                EnhanceModels.ensureAllModels(context) { stage, downloaded, total ->
                    downloadProgress = if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                    if (stage.isNotBlank()) downloadStage = stage
                }
                modelsReady = true
                phase = EnhancePhase.READY
            } catch (e: CancellationException) {
                if (cancelFlag.get()) {
                    phase = EnhancePhase.NEED_DOWNLOAD
                    noteText = "下载已取消"
                } else throw e
            } catch (e: Exception) {
                if (cancelFlag.get()) {
                    phase = EnhancePhase.NEED_DOWNLOAD
                    noteText = "下载已取消"
                } else {
                    failedStage = FailedStage.DOWNLOAD
                    errorText = friendlyError(e, "模型下载失败")
                    phase = EnhancePhase.FAILED
                }
            }
        }
    }

    fun startRun() {
        if (isVideo && path.isNullOrBlank()) return
        cancelFlag.set(false)
        runProgress = 0f
        runStage = "准备中…"
        elapsedSec = 0L
        errorText = null
        noteText = null
        phase = EnhancePhase.RUNNING
        job = scope.launch {
            try {
                val out = withContext(Dispatchers.IO) {
                    if (isVideo) {
                        EnhanceJobs.enhanceVideo(
                            context,
                            path!!,
                            videoMode,
                            if (videoMode == EnhanceMode.VIDEO_SR) scale else 2,
                            { p: Float, stage: String ->
                                runProgress = p.coerceIn(0f, 1f)
                                if (stage.isNotBlank()) runStage = stage
                            },
                            { cancelFlag.get() }
                        )
                    } else {
                        EnhanceJobs.enhanceImage(
                            context,
                            uri,
                            scale,
                            srModelFor(scale, quality4)
                        ) { p: Float, stage: String ->
                            runProgress = p.coerceIn(0f, 1f)
                            if (stage.isNotBlank()) runStage = stage
                        }
                    }
                }
                resultUri = out
                phase = EnhancePhase.DONE
            } catch (e: CancellationException) {
                if (cancelFlag.get()) {
                    phase = EnhancePhase.READY
                    noteText = "已取消，成品未生成"
                } else throw e
            } catch (e: Exception) {
                if (cancelFlag.get()) {
                    phase = EnhancePhase.READY
                    noteText = "已取消，成品未生成"
                } else {
                    failedStage = FailedStage.RUN
                    errorText = friendlyError(e, "增强失败")
                    phase = EnhancePhase.FAILED
                }
            }
        }
    }

    fun cancelCurrent() {
        cancelFlag.set(true)
        job?.cancel()
    }

    val busy = phase == EnhancePhase.RUNNING || phase == EnhancePhase.DOWNLOADING

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            // 头部
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(8.dp).size(22.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "AI 增强",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        name,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { if (!busy) onDismiss() }, enabled = !busy) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭")
                }
            }

            Spacer(Modifier.height(16.dp))

            // 探测结果（探测完成后常驻展示）
            when {
                phase == EnhancePhase.PROBING -> {
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                if (isVideo) "正在分析视频…" else "正在分析图片…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                "分辨率、帧率与运动幅度检测中",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                probe != null -> ProbeCard(probe!!, isVideo)
            }

            // 智能推荐（有结果且不在运行/完成态时展示）
            if (plan != null && phase != EnhancePhase.PROBING &&
                phase != EnhancePhase.RUNNING && phase != EnhancePhase.DONE
            ) {
                Spacer(Modifier.height(12.dp))
                RecommendCard(
                    plan = plan!!,
                    isVideo = isVideo,
                    batteryPct = batteryPct,
                    charging = charging,
                    freeBytes = freeBytes,
                    differsFromCurrent = planDiffers(plan!!, isVideo, videoMode, scale),
                    onApply = { applyPlan(plan) }
                )
            }

            noteText?.let { note ->
                Spacer(Modifier.height(12.dp))
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(16.dp))

            when (phase) {
                EnhancePhase.PROBING -> Unit

                EnhancePhase.NEED_DOWNLOAD -> {
                    Text(
                        "首次使用需下载 AI 模型",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "模型下载到本机后，超分与补帧都在本地离线运行，不上传你的照片和视频。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { startDownload() },
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("下载模型")
                    }
                }

                EnhancePhase.DOWNLOADING -> {
                    ProgressBlock(
                        title = "正在下载模型",
                        stage = downloadStage,
                        progress = downloadProgress,
                        elapsedSec = null,
                        onCancel = { cancelCurrent() }
                    )
                }

                EnhancePhase.READY -> {
                    if (isVideo) {
                        VideoOptions(
                            probe = probe,
                            videoMode = videoMode,
                            onModeChange = { videoMode = it },
                            scale = scale,
                            onScaleChange = { scale = it }
                        )
                    } else {
                        ImageOptions(
                            probe = probe,
                            scale = scale,
                            onScaleChange = { scale = it },
                            quality4 = quality4,
                            onQuality4Change = { quality4 = it }
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                    if (isVideo && path.isNullOrBlank()) {
                        WarningRow("找不到原文件路径，这个视频暂时无法处理（云端/已删除文件不支持）。")
                        Spacer(Modifier.height(12.dp))
                    }
                    Button(
                        onClick = { startRun() },
                        enabled = !isVideo || !path.isNullOrBlank(),
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("开始增强 · ${summaryText(isVideo, videoMode, scale)}")
                    }
                }

                EnhancePhase.RUNNING -> {
                    ProgressBlock(
                        title = "正在增强 · ${summaryText(isVideo, videoMode, scale)}",
                        stage = runStage,
                        progress = runProgress,
                        elapsedSec = elapsedSec,
                        onCancel = { cancelCurrent() }
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "处理在本机进行，耗时取决于画面大小与时长；取消后不会生成成品。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                EnhancePhase.DONE -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                "增强完成",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                summaryText(isVideo, videoMode, scale) + "，成品已生成",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { resultUri?.let(onDone) },
                        enabled = resultUri != null,
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) {
                        Text("查看成品")
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.fillMaxWidth().height(48.dp)
                    ) {
                        Text("关闭")
                    }
                }

                EnhancePhase.FAILED -> {
                    Row(verticalAlignment = Alignment.Top) {
                        Icon(
                            Icons.Filled.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                when (failedStage) {
                                    FailedStage.PROBE -> "分析失败"
                                    FailedStage.DOWNLOAD -> "模型下载失败"
                                    else -> "增强失败"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                errorText ?: "出了点问题，请重试。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = {
                            when (failedStage) {
                                FailedStage.PROBE -> reloadKey++
                                FailedStage.DOWNLOAD -> startDownload()
                                else -> startRun()
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("重试")
                    }
                    if (failedStage == FailedStage.RUN) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { phase = EnhancePhase.READY; errorText = null },
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("返回调整选项")
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                        Text("关闭")
                    }
                }
            }
        }
    }
}

private enum class EnhancePhase { PROBING, NEED_DOWNLOAD, DOWNLOADING, READY, RUNNING, DONE, FAILED }

private enum class FailedStage { NONE, PROBE, DOWNLOAD, RUN }

/** 警告黄：深浅主题下都可读的琥珀色（状态色，不进 Material You 动态配色）。 */
private val WarningAmber = Color(0xFFEF6C00)

internal fun srModelFor(scale: Int, quality4: Boolean): SrModel = when (scale) {
    2 -> SrModel.ANIME_X2
    3 -> SrModel.ANIME_X3
    else -> if (quality4) SrModel.X4PLUS else SrModel.ANIME_X4
}

internal fun summaryText(isVideo: Boolean, videoMode: EnhanceMode, scale: Int): String = when {
    !isVideo -> "图片超分 ${scale}x"
    videoMode == EnhanceMode.VIDEO_RIFE -> "补帧 2x"
    else -> "视频超分 ${scale}x"
}

internal fun planDiffers(plan: EnhancePlan, isVideo: Boolean, videoMode: EnhanceMode, scale: Int): Boolean {
    return if (isVideo) {
        when (plan.mode) {
            EnhanceMode.VIDEO_RIFE -> videoMode != EnhanceMode.VIDEO_RIFE
            EnhanceMode.VIDEO_SR -> videoMode != EnhanceMode.VIDEO_SR || scale != plan.scale.toInt().coerceIn(2, 4)
            EnhanceMode.IMAGE_SR -> false
        }
    } else {
        plan.mode == EnhanceMode.IMAGE_SR && scale != plan.scale.toInt().coerceIn(2, 4)
    }
}

@Composable
internal fun ProbeCard(probe: MediaProbe, isVideo: Boolean) {
    val items = mutableListOf<Pair<String, String>>()
    items += "分辨率" to "${probe.width.toInt()} × ${probe.height.toInt()}"
    if (isVideo) {
        items += "帧率" to formatFps(probe.fps.toDouble())
        items += "时长" to formatClock(probe.durationMs.toLong())
        if (probe.bitrateBps.toLong() > 0) items += "码率" to formatBitrate(probe.bitrateBps.toLong())
        items += "运动幅度" to motionLabel(probe.motionScore.toFloat())
    }
    if (probe.sizeBytes.toLong() > 0) items += "文件大小" to formatBytes(probe.sizeBytes.toLong())
    if (isVideo && (probe.keyframeIntervalSec ?: 0f) > 0f) {
        items += "关键帧间隔" to "%.1f 秒".format(Locale.US, (probe.keyframeIntervalSec ?: 0f).toDouble())
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            items.chunked(2).forEachIndexed { rowIndex, rowItems ->
                if (rowIndex > 0) Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth()) {
                    rowItems.forEach { (label, value) ->
                        Column(Modifier.weight(1f)) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                value,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
internal fun RecommendCard(
    plan: EnhancePlan,
    isVideo: Boolean,
    batteryPct: Int,
    charging: Boolean,
    freeBytes: Long,
    differsFromCurrent: Boolean,
    onApply: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "智能推荐 · ${summaryText(isVideo, plan.mode, plan.scale.toInt().coerceIn(2, 4))}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f)
                )
                if (differsFromCurrent) {
                    TextButton(onClick = onApply) { Text("按推荐设置") }
                }
            }
            if (plan.reason.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    plan.reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            Spacer(Modifier.height(10.dp))
            val estimates = mutableListOf<String>()
            if (plan.estSeconds.toLong() > 0) estimates += "预计耗时 ${formatEta(plan.estSeconds.toLong())}"
            if (plan.estOutBytes.toLong() > 0) estimates += "成品约 ${formatBytes(plan.estOutBytes.toLong())}"
            val targetFps = plan.targetFps?.toDouble() ?: 0.0
            if (isVideo && targetFps > 0) estimates += "目标帧率 ${formatFps(targetFps)}"
            if (estimates.isNotEmpty()) {
                Text(
                    estimates.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
            plan.warnings.forEach { warning ->
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.Top) {
                    Icon(
                        Icons.Filled.Info,
                        contentDescription = null,
                        tint = WarningAmber,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        warning,
                        style = MaterialTheme.typography.bodySmall,
                        color = WarningAmber
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "电量 $batteryPct%${if (charging) "（充电中）" else ""} · 剩余空间 ${formatBytes(freeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
            )
        }
    }
}

@Composable
internal fun ImageOptions(
    probe: MediaProbe?,
    scale: Int,
    onScaleChange: (Int) -> Unit,
    quality4: Boolean,
    onQuality4Change: (Boolean) -> Unit
) {
    SectionLabel("超分倍率")
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(2, 3, 4).forEach { s ->
            FilterChip(
                selected = scale == s,
                onClick = { onScaleChange(s) },
                label = { Text("${s}x") }
            )
        }
    }
    if (scale == 4) {
        Spacer(Modifier.height(16.dp))
        SectionLabel("4x 模型")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = !quality4,
                onClick = { onQuality4Change(false) },
                label = { Text("快速 · anime") }
            )
            FilterChip(
                selected = quality4,
                onClick = { onQuality4Change(true) },
                label = { Text("高质量 · x4plus") }
            )
        }
        Spacer(Modifier.height(6.dp))
        Caption(
            if (quality4) "通用高质量模型，细节更好，但耗时明显更长。"
            else "动漫模型，速度快，适合动画、插画与线条画面。"
        )
    } else {
        Spacer(Modifier.height(6.dp))
        Caption("animevideov3 模型，速度快。")
    }
    if (probe != null && probe.width.toInt() > 0) {
        Spacer(Modifier.height(6.dp))
        Caption(
            "输出分辨率约 ${probe.width.toInt() * scale} × ${probe.height.toInt() * scale}"
        )
    }
}

@Composable
internal fun VideoOptions(
    probe: MediaProbe?,
    videoMode: EnhanceMode,
    onModeChange: (EnhanceMode) -> Unit,
    scale: Int,
    onScaleChange: (Int) -> Unit
) {
    SectionLabel("处理模式")
    Spacer(Modifier.height(8.dp))
    // 引擎 Mode 只有 VIDEO_RIFE / VIDEO_SR 两档，没有「超分+补帧」组合模式，
    // 故此处只给两项；引擎若新增组合模式，再加第三个 chip。
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = videoMode == EnhanceMode.VIDEO_RIFE,
            onClick = { onModeChange(EnhanceMode.VIDEO_RIFE) },
            label = { Text("补帧 2x") }
        )
        FilterChip(
            selected = videoMode == EnhanceMode.VIDEO_SR,
            onClick = { onModeChange(EnhanceMode.VIDEO_SR) },
            label = { Text("超分") }
        )
    }
    Spacer(Modifier.height(6.dp))
    if (videoMode == EnhanceMode.VIDEO_RIFE) {
        val fps = probe?.fps?.toDouble() ?: 0.0
        Caption(
            if (fps > 0) "帧率 ${formatFps(fps)} → 约 ${formatFps(fps * 2)}，动作更顺滑，分辨率不变。"
            else "帧率翻倍，动作更顺滑，分辨率不变。"
        )
    } else {
        Caption("逐帧超分后重新编码，帧率不变。")
        Spacer(Modifier.height(16.dp))
        SectionLabel("超分倍率")
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(2, 3, 4).forEach { s ->
                FilterChip(
                    selected = scale == s,
                    onClick = { onScaleChange(s) },
                    label = { Text("${s}x") }
                )
            }
        }
        if (probe != null && probe.width.toInt() > 0) {
            Spacer(Modifier.height(6.dp))
            Caption(
                "输出分辨率约 ${probe.width.toInt() * scale} × ${probe.height.toInt() * scale}" +
                    if (scale >= 3) "，视频超分耗时较长，建议充电时处理。" else "。"
            )
        }
    }
}

@Composable
internal fun ProgressBlock(
    title: String,
    stage: String,
    progress: Float,
    elapsedSec: Long?,
    onCancel: () -> Unit
) {
    val animated by animateFloatAsState(progress, label = "enhanceProgress")
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface
    )
    Spacer(Modifier.height(12.dp))
    LinearProgressIndicator(
        progress = { animated },
        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp))
    )
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            stage.ifBlank { "处理中…" },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(
            "${(progress * 100).toInt()}%",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
    if (elapsedSec != null) {
        Spacer(Modifier.height(4.dp))
        val remain = if (progress > 0.03f && progress < 1f) {
            val total = elapsedSec / progress
            " · 预计还需 ${formatEta((total - elapsedSec).toLong().coerceAtLeast(1))}"
        } else ""
        Caption("已用时 ${formatClock(elapsedSec * 1000)}$remain")
    }
    Spacer(Modifier.height(16.dp))
    OutlinedButton(
        onClick = onCancel,
        modifier = Modifier.fillMaxWidth().height(48.dp)
    ) {
        Text("取消", color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
internal fun WarningRow(text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(
            Icons.Filled.Info,
            contentDescription = null,
            tint = WarningAmber,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = WarningAmber)
    }
}

internal fun readBattery(context: Context): Pair<Int, Boolean> {
    val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        ?: return 100 to false
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scaleMax = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    val pct = if (level >= 0 && scaleMax > 0) level * 100 / scaleMax else 100
    val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
        status == BatteryManager.BATTERY_STATUS_FULL
    return pct.coerceIn(0, 100) to charging
}

internal fun friendlyError(e: Throwable, fallback: String): String {
    val msg = e.message?.trim().orEmpty()
    return when {
        e is IOException && msg.isNotEmpty() -> "存储或网络异常：$msg"
        e is IOException -> "存储或网络异常，请检查剩余空间后重试。"
        msg.isNotEmpty() -> msg
        else -> "$fallback，请重试。"
    }
}

/** motionScore 约定 0..1（若引擎给 0..100 在此归一）。 */
private fun motionLabel(score: Float): String {
    val m = if (score > 1f) score / 100f else score
    return when {
        m < 0.33f -> "慢"
        m < 0.66f -> "中"
        else -> "快"
    }
}

private fun formatFps(fps: Double): String =
    if (fps % 1.0 == 0.0) "${fps.toInt()} fps"
    else "%.1f fps".format(Locale.US, fps)

private fun formatBitrate(bps: Long): String =
    if (bps >= 1_000_000) "%.1f Mbps".format(Locale.US, bps / 1e6)
    else "${bps / 1000} kbps"

private fun formatClock(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.US, h, m, s)
    else "%d:%02d".format(Locale.US, m, s)
}

private fun formatEta(seconds: Long): String = when {
    seconds < 60 -> "约 $seconds 秒"
    seconds < 600 -> {
        val m = seconds / 60
        val s = seconds % 60
        if (s == 0L) "约 $m 分钟" else "约 $m 分 $s 秒"
    }
    seconds < 3600 -> "约 ${seconds / 60} 分钟"
    else -> {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        if (m == 0L) "约 $h 小时" else "约 $h 小时 $m 分钟"
    }
}
