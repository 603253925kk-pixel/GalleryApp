package com.cjy.gallery.ui

import android.net.Uri
import android.os.StatFs
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayCircleFilled
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.cjy.gallery.data.EnhanceJobs
import com.cjy.gallery.data.EnhanceMode
import com.cjy.gallery.data.EnhanceModels
import com.cjy.gallery.data.EnhancePlan
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaProbe
import com.cjy.gallery.data.SmartDetect
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「AI 增强」独立栏（与整理同级）：模型状态/下载、选图选视频、
 * 智能检测推荐、处理进度/取消、成品列表。原查看器 ⋮ 菜单入口保留。
 */
@Composable
fun EnhanceTab(
    items: List<MediaItem>,
    onOpenItem: (MediaItem) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var modelsReady by remember { mutableStateOf<Boolean?>(null) }
    var modelBytes by remember { mutableLongStateOf(0L) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadStage by remember { mutableStateOf("") }
    var downloadError by remember { mutableStateOf<String?>(null) }

    var selected by remember { mutableStateOf<MediaItem?>(null) }
    var probing by remember { mutableStateOf(false) }
    var probe by remember { mutableStateOf<MediaProbe?>(null) }
    var plan by remember { mutableStateOf<EnhancePlan?>(null) }
    var scale by remember { mutableIntStateOf(2) }
    var quality4 by remember { mutableStateOf(false) }
    var videoMode by remember { mutableStateOf(EnhanceMode.VIDEO_RIFE) }
    var running by remember { mutableStateOf(false) }
    var runProgress by remember { mutableFloatStateOf(0f) }
    var runStage by remember { mutableStateOf("") }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var runError by remember { mutableStateOf<String?>(null) }
    var lastDoneName by remember { mutableStateOf<String?>(null) }
    var outputsKey by remember { mutableIntStateOf(0) }

    val cancelFlag = remember { AtomicBoolean(false) }
    var job by remember { mutableStateOf<Job?>(null) }

    val (batteryPct, charging) = remember { readBattery(context) }
    val freeBytes = remember {
        runCatching { StatFs(context.filesDir.absolutePath).availableBytes }
            .getOrDefault(Long.MAX_VALUE)
    }

    fun refreshModels() {
        scope.launch(Dispatchers.IO) {
            val ready = runCatching { EnhanceModels.isReady(context) }.getOrDefault(false)
            val bytes = runCatching {
                EnhanceModels.modelDir(context).walkTopDown()
                    .filter { it.isFile }.sumOf { it.length() }
            }.getOrDefault(0L)
            withContext(Dispatchers.Main) {
                modelsReady = ready
                modelBytes = bytes
            }
        }
    }
    LaunchedEffect(Unit) { refreshModels() }

    LaunchedEffect(running) {
        if (running) {
            val startMs = System.currentTimeMillis()
            while (true) {
                elapsedSec = (System.currentTimeMillis() - startMs) / 1000
                delay(500)
            }
        }
    }

    fun applyPlan(p: EnhancePlan?, isVideo: Boolean) {
        p ?: return
        if (isVideo) {
            when (p.mode) {
                EnhanceMode.VIDEO_RIFE -> videoMode = EnhanceMode.VIDEO_RIFE
                EnhanceMode.VIDEO_SR -> {
                    videoMode = EnhanceMode.VIDEO_SR
                    scale = p.scale.toInt().coerceIn(2, 4)
                }
                EnhanceMode.IMAGE_SR -> Unit
            }
        } else if (p.mode == EnhanceMode.IMAGE_SR) {
            scale = p.scale.toInt().coerceIn(2, 4)
        }
    }

    fun select(item: MediaItem) {
        if (running || downloading) return
        selected = item
        probe = null
        plan = null
        runError = null
        lastDoneName = null
        probing = true
        scope.launch {
            try {
                val p = withContext(Dispatchers.IO) {
                    SmartDetect.probe(context, item.uri, item.isVideo)
                }
                probe = p
                val recommended = runCatching {
                    withContext(Dispatchers.Default) {
                        SmartDetect.recommend(p, batteryPct, charging, freeBytes)
                    }
                }.getOrNull()
                plan = recommended
                applyPlan(recommended, item.isVideo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runError = friendlyError(e, "分析失败")
            } finally {
                probing = false
            }
        }
    }

    fun startDownload() {
        cancelFlag.set(false)
        downloading = true
        downloadProgress = 0f
        downloadStage = "准备下载…"
        downloadError = null
        job = scope.launch {
            try {
                EnhanceModels.ensureAllModels(context) { stage, downloaded, total ->
                    downloadProgress =
                        if (total > 0) (downloaded.toFloat() / total).coerceIn(0f, 1f) else 0f
                    if (stage.isNotBlank()) downloadStage = stage
                }
                Toast.makeText(context, "AI 模型已就绪", Toast.LENGTH_SHORT).show()
            } catch (e: CancellationException) {
                if (!cancelFlag.get()) throw e
                downloadError = "下载已取消"
            } catch (e: Exception) {
                downloadError =
                    if (cancelFlag.get()) "下载已取消" else friendlyError(e, "模型下载失败")
            } finally {
                downloading = false
                refreshModels()
            }
        }
    }

    fun startRun() {
        val item = selected ?: return
        if (item.isVideo && item.filePath.isNullOrBlank()) return
        cancelFlag.set(false)
        running = true
        runProgress = 0f
        runStage = "准备中…"
        elapsedSec = 0L
        runError = null
        lastDoneName = null
        job = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (item.isVideo) {
                        EnhanceJobs.enhanceVideo(
                            context,
                            item.filePath!!,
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
                            item.uri,
                            scale,
                            srModelFor(scale, quality4)
                        ) { p: Float, stage: String ->
                            runProgress = p.coerceIn(0f, 1f)
                            if (stage.isNotBlank()) runStage = stage
                        }
                    }
                }
                lastDoneName = item.name
                outputsKey++
                Toast.makeText(context, "增强完成，成品已保存到拉画增强", Toast.LENGTH_LONG).show()
            } catch (e: CancellationException) {
                if (!cancelFlag.get()) throw e
                runError = "已取消，成品未生成"
            } catch (e: Exception) {
                runError =
                    if (cancelFlag.get()) "已取消，成品未生成"
                    else friendlyError(e, "增强失败")
            } finally {
                running = false
            }
        }
    }

    fun cancelCurrent() {
        cancelFlag.set(true)
        job?.cancel()
    }

    val recent = remember(items) {
        items.filter { !it.isTrashed && !it.relativePath.contains("拉画增强") }
            .sortedByDescending { it.dateAddedSec }
            .take(48)
    }
    val outputs = remember(items, outputsKey) {
        items.filter { !it.isTrashed && it.relativePath.contains("拉画增强") }
            .sortedByDescending { it.dateAddedSec }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // ① 模型状态
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(16.dp)) {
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
                                "AI 模型",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                when {
                                    modelsReady == null -> "检查中…"
                                    downloading -> downloadStage
                                    modelsReady == true ->
                                        "已就绪 · 占用 ${SmartDetect.formatBytes(modelBytes)} · 本地离线运行"
                                    else -> "未下载 · 约 57MB，下载后离线运行不上传"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (modelsReady == true && !downloading) {
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = "已就绪",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                    downloadError?.let {
                        Spacer(Modifier.height(8.dp))
                        WarningRow(it)
                    }
                    if (downloading) {
                        Spacer(Modifier.height(12.dp))
                        ProgressBlock(
                            title = "正在下载模型",
                            stage = downloadStage,
                            progress = downloadProgress,
                            elapsedSec = null,
                            onCancel = { cancelCurrent() }
                        )
                    } else if (modelsReady == false) {
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = { startDownload() },
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Icon(
                                Icons.Filled.Download,
                                contentDescription = null,
                                Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("下载模型（约 57MB）")
                        }
                    }
                }
            }
        }

        // ② 选图片/视频
        item {
            Text(
                "选一张图片或视频",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "最近文件，点选后自动智能检测",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items(recent.chunked(4)) { rowItems ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rowItems.forEach { item ->
                    Box(
                        Modifier.weight(1f).aspectRatio(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { select(item) }
                    ) {
                        AsyncImage(
                            model = item.uri,
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (item.isVideo) {
                            Icon(
                                Icons.Filled.PlayCircleFilled,
                                contentDescription = "视频",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.align(Alignment.BottomEnd)
                                    .padding(4.dp).size(18.dp)
                            )
                        }
                        if (selected?.id == item.id) {
                            Box(
                                Modifier.fillMaxSize()
                                    .background(
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                                    )
                            )
                            Icon(
                                Icons.Filled.CheckCircle,
                                contentDescription = "已选",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.align(Alignment.TopEnd)
                                    .padding(4.dp).size(20.dp)
                            )
                        }
                    }
                }
                repeat(4 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (recent.isEmpty()) {
            item {
                Text(
                    "相册里还没有图片或视频",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ③ 智能检测 + 选项 + 开始/进度
        selected?.let { item ->
            item {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            item.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(12.dp))
                        when {
                            probing -> Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    Modifier.size(22.dp), strokeWidth = 2.5.dp
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    if (item.isVideo) "正在分析视频…" else "正在分析图片…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            probe != null -> ProbeCard(probe!!, item.isVideo)
                        }
                        if (plan != null && !running) {
                            Spacer(Modifier.height(12.dp))
                            RecommendCard(
                                plan = plan!!,
                                isVideo = item.isVideo,
                                batteryPct = batteryPct,
                                charging = charging,
                                freeBytes = freeBytes,
                                differsFromCurrent = planDiffers(
                                    plan!!, item.isVideo, videoMode, scale
                                ),
                                onApply = { applyPlan(plan, item.isVideo) }
                            )
                        }
                        runError?.let {
                            Spacer(Modifier.height(12.dp))
                            WarningRow(it)
                        }
                        lastDoneName?.let {
                            Spacer(Modifier.height(12.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "增强完成，成品在下方列表",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        if (running) {
                            ProgressBlock(
                                title = "正在增强 · " +
                                    summaryText(item.isVideo, videoMode, scale),
                                stage = runStage,
                                progress = runProgress,
                                elapsedSec = elapsedSec,
                                onCancel = { cancelCurrent() }
                            )
                        } else {
                            if (probe != null) {
                                if (item.isVideo) {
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
                                Spacer(Modifier.height(16.dp))
                            }
                            if (item.isVideo && item.filePath.isNullOrBlank()) {
                                WarningRow("找不到原文件路径，这个视频暂时无法处理（云端/已删除文件不支持）。")
                                Spacer(Modifier.height(12.dp))
                            }
                            Button(
                                onClick = { startRun() },
                                enabled = modelsReady == true && probe != null &&
                                    (!item.isVideo || !item.filePath.isNullOrBlank()),
                                modifier = Modifier.fillMaxWidth().height(52.dp)
                            ) {
                                Icon(
                                    Icons.Filled.AutoAwesome,
                                    contentDescription = null,
                                    Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    if (modelsReady == true) {
                                        "开始增强 · " +
                                            summaryText(item.isVideo, videoMode, scale)
                                    } else {
                                        "先下载模型"
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // ④ 成品列表
        item {
            Text(
                "成品",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                "图片存 Pictures/拉画增强，视频存 Movies/拉画增强；点开可看成品，与原文件对比",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (outputs.isEmpty()) {
            item {
                Text(
                    "还没有成品，选一个文件增强试试",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        items(outputs) { out ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth().clickable { onOpenItem(out) }
            ) {
                Row(
                    Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(56.dp).clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    ) {
                        AsyncImage(
                            model = out.uri,
                            contentDescription = out.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        if (out.isVideo) {
                            Icon(
                                Icons.Filled.PlayCircleFilled,
                                contentDescription = "视频",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.align(Alignment.BottomEnd)
                                    .padding(3.dp).size(16.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            out.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            "${if (out.isVideo) "视频" else "图片"} · " +
                                SmartDetect.formatBytes(out.sizeBytes) +
                                " · ${out.relativePath}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}
