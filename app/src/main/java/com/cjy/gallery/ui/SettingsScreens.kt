package com.cjy.gallery.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.cjy.gallery.data.DuplicateDetector
import com.cjy.gallery.data.DuplicateGroup
import com.cjy.gallery.data.IndexDb
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.subtitle.AsrModel
import com.cjy.gallery.subtitle.ModelManager
import com.cjy.gallery.subtitle.SubtitleMode
import com.cjy.gallery.subtitle.SubtitleTranslator
import com.google.mlkit.nl.translate.TranslateLanguage
import kotlinx.coroutines.launch
import java.io.File

object GallerySettings {
    fun prefs(context: android.content.Context) =
        context.getSharedPreferences("gallery_settings", android.content.Context.MODE_PRIVATE)

    fun autoScan(context: android.content.Context): Boolean =
        prefs(context).getBoolean("auto_scan", true)

    fun setAutoScan(context: android.content.Context, v: Boolean) =
        prefs(context).edit().putBoolean("auto_scan", v).apply()

    fun scanDownloads(context: android.content.Context): Boolean =
        prefs(context).getBoolean("scan_downloads", true)

    fun setScanDownloads(context: android.content.Context, v: Boolean) =
        prefs(context).edit().putBoolean("scan_downloads", v).apply()

    /** Include dot-folders and .nomedia folders in the file walk. */
    fun includeHidden(context: android.content.Context): Boolean =
        prefs(context).getBoolean("include_hidden", true)

    fun setIncludeHidden(context: android.content.Context, v: Boolean) =
        prefs(context).edit().putBoolean("include_hidden", v).apply()

    fun safTrees(context: android.content.Context): Set<String> =
        prefs(context).getStringSet("saf_trees", emptySet()) ?: emptySet()

    fun addSafTree(context: android.content.Context, uri: String) {
        val set = safTrees(context).toMutableSet()
        set.add(uri)
        prefs(context).edit().putStringSet("saf_trees", set).apply()
    }

    fun removeSafTree(context: android.content.Context, uri: String) {
        val set = safTrees(context).toMutableSet()
        set.remove(uri)
        prefs(context).edit().putStringSet("saf_trees", set).apply()
    }

    fun networkVideos(context: android.content.Context): List<String> =
        (prefs(context).getStringSet("network_videos", emptySet()) ?: emptySet()).toList()

    fun addNetworkVideo(context: android.content.Context, url: String) {
        val set = networkVideos(context).toMutableSet()
        set.add(url)
        prefs(context).edit().putStringSet("network_videos", set).apply()
    }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
    bytes >= 1_000 -> "%.1f KB".format(bytes / 1e3)
    else -> "$bytes B"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onClose: () -> Unit,
    onRescan: () -> Unit,
    onOpenDuplicates: () -> Unit,
    onOpenNetworkVideo: (String) -> Unit,
    onThemeChanged: () -> Unit = {},
    onOpenDefaultPage: () -> Unit = {},
    onBatchSubtitles: () -> Unit = {},
    // Orphan game-residue folders were trashed from the residue
    // list: the library must reload so their media leaves.
    onGameResidueChanged: () -> Unit = {},
    // Albums (name to relativePath) offered as protection targets.
    albumPaths: List<Pair<String, String>> = emptyList(),
    // Protected-folder set changed: retag + rebuild organize queue.
    onProtectionChanged: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var autoScan by remember { mutableStateOf(GallerySettings.autoScan(context)) }
    var scanDownloads by remember { mutableStateOf(GallerySettings.scanDownloads(context)) }
    var safTrees by remember { mutableStateOf(GallerySettings.safTrees(context)) }
    var hasAllFiles by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        )
    }
    // M16: refresh after returning from the system all-files-access page.
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                hasAllFiles = Build.VERSION.SDK_INT < 30 ||
                    Environment.isExternalStorageManager()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var networkUrl by remember { mutableStateOf("") }
    var showDiagnostics by remember { mutableStateOf(false) }
    var showCrashLog by remember { mutableStateOf(false) }
    var showGameResidue by remember { mutableStateOf(false) }
    // Collection protection （合集保护） management state.
    var protectedFolders by remember {
        mutableStateOf(com.cjy.gallery.data.ProtectedFolders.paths(context))
    }
    var showProtectionPicker by remember { mutableStateOf(false) }

    val subPrefs = remember {
        context.getSharedPreferences("subtitle_settings", android.content.Context.MODE_PRIVATE)
    }
    var fontSize by remember { mutableFloatStateOf(subPrefs.getFloat("font_size", 18f)) }
    var bgAlpha by remember { mutableFloatStateOf(subPrefs.getFloat("bg_alpha", 0.55f)) }
    var bottomDp by remember { mutableFloatStateOf(subPrefs.getFloat("bottom_dp", 110f)) }
    var mode by remember { mutableStateOf(SubtitleTranslator.subtitleMode(context)) }
    var targetLang by remember { mutableStateOf(SubtitleTranslator.targetLanguage(context)) }

    var selectedModel by remember { mutableStateOf(ModelManager.selectedModel(context)) }
    var modelTick by remember { mutableStateOf(0) }
    val dlStates by com.cjy.gallery.subtitle.DownloadController.states
        .collectAsState()
    var wifiOnly by remember {
        mutableStateOf(com.cjy.gallery.subtitle.DownloadController.wifiOnly(context))
    }
    var meteredConfirmModel by remember { mutableStateOf<AsrModel?>(null) }
    var translateDownloaded by remember { mutableStateOf<Boolean?>(null) }
    var translateDownloading by remember { mutableStateOf(false) }
    var translateStage by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        com.cjy.gallery.subtitle.DownloadController.refreshFromDisk(context)
        translateDownloaded = SubtitleTranslator.isTranslateModelDownloaded(context)
    }
    val notifPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* download proceeds either way; notification just may be hidden */ }
    fun requestNotifPerm() {
        if (Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    fun startDownload(model: AsrModel) {
        requestNotifPerm()
        if (!wifiOnly &&
            com.cjy.gallery.subtitle.DownloadController.isMetered(context) &&
            model.sizeBytes > 200_000_000L
        ) {
            meteredConfirmModel = model
        } else {
            com.cjy.gallery.subtitle.DownloadController.start(context, model)
        }
    }

    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (e: Exception) {
            }
            GallerySettings.addSafTree(context, uri.toString())
            safTrees = GallerySettings.safTrees(context)
            onRescan()
        }
    }

    // Metered-network warning for large model downloads (>200MB).
    meteredConfirmModel?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { meteredConfirmModel = null },
            title = { Text("使用流量下载？") },
            text = {
                Text(
                    "当前是计费网络（流量），「${m.label}」约 " +
                        "${com.cjy.gallery.subtitle.ModelDownloadWorker.formatMb(m.sizeBytes)} MB。" +
                        "继续下载会消耗流量，下载可暂停、断点续传。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    meteredConfirmModel = null
                    com.cjy.gallery.subtitle.DownloadController.start(context, m)
                }) { Text("继续下载") }
            },
            dismissButton = {
                TextButton(onClick = { meteredConfirmModel = null }) { Text("取消") }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        }
    ) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)
        ) {
            item { SectionTitle("外观") }
            item {
                var themeMode by remember {
                    mutableStateOf(com.cjy.gallery.data.GalleryPrefs.themeMode(context))
                }
                var dynColor by remember {
                    mutableStateOf(com.cjy.gallery.data.GalleryPrefs.dynamicColor(context))
                }
                var gridCols by remember {
                    mutableStateOf(com.cjy.gallery.data.GalleryPrefs.gridColumns(context).toFloat())
                }
                Column {
                    Text("主题", color = MaterialTheme.colorScheme.onSurface)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            com.cjy.gallery.data.ThemeMode.SYSTEM to "跟随系统",
                            com.cjy.gallery.data.ThemeMode.LIGHT to "浅色",
                            com.cjy.gallery.data.ThemeMode.DARK to "深色"
                        ).forEach { (m, label) ->
                            androidx.compose.material3.FilterChip(
                                selected = themeMode == m,
                                onClick = {
                                    themeMode = m
                                    com.cjy.gallery.data.GalleryPrefs.setThemeMode(context, m)
                                    onThemeChanged()
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    SettingSwitch("动态取色（Material You）", "按壁纸生成配色", dynColor) {
                        dynColor = it
                        com.cjy.gallery.data.GalleryPrefs.setDynamicColor(context, it)
                        onThemeChanged()
                    }
                    Text("网格列数 ${gridCols.toInt()}", color = MaterialTheme.colorScheme.onSurface)
                    Slider(
                        value = gridCols,
                        onValueChange = {
                            gridCols = it
                            com.cjy.gallery.data.GalleryPrefs.setGridColumns(context, it.toInt())
                            onThemeChanged()
                        },
                        valueRange = 2f..6f,
                        steps = 3
                    )
                }
            }

            item { SectionTitle("回收站与隐私") }
            item {
                var retention by remember {
                    mutableStateOf(
                        com.cjy.gallery.data.GalleryPrefs.trashRetentionDays(context).toFloat()
                    )
                }
                var pinText by remember { mutableStateOf("") }
                Column {
                    Text("回收站保留 ${retention.toInt()} 天", color = MaterialTheme.colorScheme.onSurface)
                    Slider(
                        value = retention,
                        onValueChange = {
                            retention = it
                            com.cjy.gallery.data.GalleryPrefs
                                .setTrashRetentionDays(context, it.toInt())
                        },
                        valueRange = 7f..90f,
                        steps = 10
                    )
                    Text(
                        "隐藏相册 PIN（指纹/面容不可用时使用，留空清除）",
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(
                            value = pinText,
                            onValueChange = { pinText = it.filter { c -> c.isDigit() }.take(8) },
                            label = { Text("新 PIN（4-8 位数字）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            com.cjy.gallery.data.GalleryPrefs.setHiddenPin(
                                context, pinText.ifEmpty { null }
                            )
                            pinText = ""
                            android.widget.Toast.makeText(
                                context, "已保存", android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }) { Text("保存") }
                    }
                }
            }

            item { SectionTitle("播放 AI 增强") }
            item {
                var enhanceDefault by remember {
                    mutableStateOf(com.cjy.gallery.data.GalleryPrefs.enhanceMode(context))
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("默认增强模式", color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "播放视频时自动把画面放大到最高 1440p 并做去块、降噪、锐化和色彩增强。" +
                            "动画模式适合动漫（描线加深、色块更干净）。掉帧或发热时会自动降档。" +
                            "也可以在播放器的「AI增强」里随时切换、长按看原画对比。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.cjy.gallery.player.EnhanceMode.entries.forEach { mode ->
                            val selected = enhanceDefault == mode
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHigh
                                    )
                                    .clickable {
                                        enhanceDefault = mode
                                        com.cjy.gallery.data.GalleryPrefs
                                            .setEnhanceMode(context, mode)
                                    }
                                    .padding(horizontal = 14.dp, vertical = 7.dp)
                            ) {
                                Text(
                                    mode.label,
                                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }

            item { SectionTitle("智能搜索") }
            item {
                val indexState by com.cjy.gallery.data.SmartIndexer.state
                    .collectAsState()
                var includeHiddenIdx by remember {
                    mutableStateOf(
                        com.cjy.gallery.data.SmartIndexer.includeHiddenPref(context)
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "智能搜索会把照片里的文字、画面标签和视频台词建好索引，" +
                            "之后搜一句话就能找到对应照片，或者直接跳到视频里说这句话的那一秒。" +
                            "索引全在手机本地做，每天充电闲置时自动更新。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        when {
                            indexState.running ->
                                "正在索引：${indexState.done}/${indexState.total}"
                            indexState.total > 0 ->
                                "已索引 ${indexState.done} 个文件"
                            else -> "还没建索引，点下面按钮开始"
                        },
                        color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall
                    )
                    if (indexState.running) {
                        LinearProgressIndicator(
                            progress = {
                                if (indexState.total > 0) {
                                    indexState.done.toFloat() / indexState.total
                                } else 0f
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Button(
                        onClick = {
                            com.cjy.gallery.data.SmartIndexer.runNow(context)
                        },
                        enabled = !indexState.running,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (indexState.running) "索引中…" else "立即索引") }
                    SettingSwitch(
                        "索引包含隐藏相册",
                        "默认不索引隐藏相册里的内容，开启后才纳入智能搜索",
                        includeHiddenIdx
                    ) {
                        includeHiddenIdx = it
                        com.cjy.gallery.data.SmartIndexer.setIncludeHidden(context, it)
                    }
                }
            }

            item { SectionTitle("人物与地点") }
            item {
                val ppState by com.cjy.gallery.data.PeoplePlaces.state
                    .collectAsState()
                var peopleOn by remember {
                    mutableStateOf(
                        com.cjy.gallery.data.PeoplePlaces.peopleEnabled(context)
                    )
                }
                var confirmClearPeople by remember { mutableStateOf(false) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "相册会在后台把照片按人物、地点和场景自动分组，" +
                            "打开「相册」页就能看到。全部在手机本地计算，" +
                            "照片和人脸数据不会上传到任何地方。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        when {
                            ppState.running ->
                                "正在整理：${ppState.done}/${ppState.total}"
                            ppState.stage.isNotEmpty() -> ppState.stage
                            else -> "已整理完成，新照片会自动加入"
                        },
                        color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall
                    )
                    if (ppState.running) {
                        LinearProgressIndicator(
                            progress = {
                                if (ppState.total > 0) {
                                    ppState.done.toFloat() / ppState.total
                                } else 0f
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    SettingSwitch(
                        "人物识别",
                        "关闭后不再识别人脸，地点和场景分组不受影响",
                        peopleOn
                    ) {
                        peopleOn = it
                        com.cjy.gallery.data.PeoplePlaces.setPeopleEnabled(context, it)
                    }
                    Button(
                        onClick = {
                            com.cjy.gallery.data.PeoplePlacesWorker.runNow(context)
                        },
                        enabled = !ppState.running,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(if (ppState.running) "整理中…" else "立即整理") }
                    TextButton(
                        onClick = { confirmClearPeople = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "清除人物数据",
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
                if (confirmClearPeople) {
                    AlertDialog(
                        onDismissRequest = { confirmClearPeople = false },
                        title = { Text("清除人物数据？") },
                        text = {
                            Text(
                                "所有人脸特征和人物分组都会被删除，照片本身不受影响。" +
                                    "人物识别开启时，之后会重新整理。"
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                confirmClearPeople = false
                                scope.launch {
                                    com.cjy.gallery.data.PeoplePlaces
                                        .clearPeopleData(context)
                                }
                                android.widget.Toast.makeText(
                                    context, "人物数据已清除",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                            }) { Text("清除") }
                        },
                        dismissButton = {
                            TextButton(onClick = { confirmClearPeople = false }) {
                                Text("取消")
                            }
                        }
                    )
                }
            }

            item { SectionTitle("默认相册") }
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("替换三星相册", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "把拉画相册设为默认打开图片视频的应用，还可以停用三星相册。" +
                                "里面有「一键还原」，随时能恢复原样。",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(
                            onClick = onOpenDefaultPage,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("设为默认相册") }
                    }
                }
            }

            item { SectionTitle("关于") }
            item {
                val version = remember {
                    runCatching {
                        context.packageManager.getPackageInfo(context.packageName, 0).versionName
                    }.getOrNull() ?: "1.0"
                }
                Column {
                    Text("拉画相册 ScrubGallery", color = MaterialTheme.colorScheme.onSurface)
                    Text("版本 $version", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Google Drive 权限说明：连接云盘时只申请两个权限——" +
                            "drive.readonly（只读你云盘里的照片视频，用于浏览和播放）和 " +
                            "drive.file（把备份传进本应用创建的「拉画相册备份」文件夹）。" +
                            "本应用不能修改或删除你云盘里的其他文件。登录在谷歌的页面完成，" +
                            "本应用不接触你的密码；登录过期会自动续期，续不上会提示重新连接。" +
                            "所有 AI 处理（字幕、增强、识别）都在手机本地完成，不上传云端。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("格式支持", color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "视频（主引擎直接播）：MP4、MKV、MOV、WebM、TS/M2TS、3GP、M4V、F4V、" +
                            "FLV、HLS(m3u8)、DASH(mpd)、RTSP 直播流。\n" +
                            "视频（兼容引擎自动接管）：WMV/ASF、RM/RMVB、VOB/MPG/MPEG、" +
                            "AVI（含 DivX/Xvid）、OGV、MTS、MXF、WTV、TOD/MOD、EVO 等老格式，" +
                            "以及 MKV 里的 DTS/TrueHD 音轨。兼容引擎下 AI 增强不可用，其余功能照常。\n" +
                            "编码：H.264/H.265/VP9/AV1（看手机解码器）、MPEG-2、MPEG-4、" +
                            "VC-1、RealVideo、ProRes 等由兼容引擎兜底。\n" +
                            "照片：JPG、PNG、WebP、GIF、HEIC/HEIF（含序列）、AVIF、JXL、" +
                            "BMP、TIFF、SVG、ICO、HDR，以及相机 RAW（DNG/CR2/NEF/ARW/ORF/RW2，" +
                            "用内嵌预览图显示）。\n" +
                            "字幕：外挂 SRT/ASS/SSA/VTT 自动加载（同名文件），MKV 内嵌字幕轨可切换。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                    )
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse(
                                        "https://github.com/603253925kk-pixel/GalleryApp/blob/main/THIRD-PARTY-NOTICES.md"
                                    )
                                )
                            )
                        }
                    }) { Text("开源许可证") }
                }
            }

            item { SectionTitle("扫描") }
            item {
                SettingSwitch("每次打开自动扫描", "冷启动时自动发现新照片和视频", autoScan) {
                    autoScan = it
                    GallerySettings.setAutoScan(context, it)
                }
            }
            item {
                SettingSwitch(
                    "扫描全部存储",
                    "走遍整个手机存储找媒体文件（不只是下载目录），" +
                        "MediaStore 没收录的新下载、冷门格式也能找到",
                    scanDownloads
                ) {
                    scanDownloads = it
                    GallerySettings.setScanDownloads(context, it)
                }
            }
            item {
                var includeHidden by remember {
                    mutableStateOf(GallerySettings.includeHidden(context))
                }
                SettingSwitch(
                    "包含隐藏与 .nomedia 文件夹",
                    "开启后连 .nomedia 文件夹和点开头的文件夹里的照片视频也扫出来",
                    includeHidden
                ) {
                    includeHidden = it
                    GallerySettings.setIncludeHidden(context, it)
                }
            }
            item {
                val scanProgress by com.cjy.gallery.data.ScanReport.progress
                    .collectAsState()
                val scanReport by com.cjy.gallery.data.ScanReport.report
                    .collectAsState()
                LaunchedEffect(Unit) { com.cjy.gallery.data.ScanReport.load(context) }
                if (scanProgress.running) {
                    Column {
                        Text(
                            "扫描中：已扫 ${scanProgress.dirsScanned} 个文件夹，" +
                                "找到 ${scanProgress.filesFound} 个媒体文件",
                            color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall
                        )
                        if (scanProgress.currentDir.isNotEmpty()) {
                            Text(
                                scanProgress.currentDir,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text("扫描报告", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        if (scanReport.lastScanMs == 0L) {
                            Text(
                                "还没有扫描记录，点下面的「重新扫描全部」扫一遍。",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                            )
                        } else {
                            val timeText = java.text.SimpleDateFormat(
                                "yyyy-MM-dd HH:mm", java.util.Locale.CHINA
                            ).format(java.util.Date(scanReport.lastScanMs))
                            Text(
                                "上次扫描：$timeText\n" +
                                    "MediaStore 找到 ${scanReport.mediaStoreCount} 个" +
                                    "（其中冷门格式找回 ${scanReport.noneRecovered} 个，" +
                                    "误标文件剔除 ${scanReport.typeRejected} 个）\n" +
                                    "文件扫描找到 ${scanReport.walkCount} 个" +
                                    "（走了 ${scanReport.dirsScanned} 个文件夹）\n" +
                                    "手动添加的文件夹 ${scanReport.safCount} 个\n" +
                                    "去重后总共 ${scanReport.total} 个照片和视频",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                            )
                            // Game-data recognition: installed games'
                            // media is hidden (防误删); uninstalled
                            // games' leftovers are listed for cleanup.
                            if (scanReport.gameHidden > 0) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "已隐藏游戏文件 ${scanReport.gameHidden} 个" +
                                        "（已安装游戏的资源不显示，防止误删）",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                )
                            }
                            if (scanReport.gameResidueDirs > 0) {
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "游戏残留：${scanReport.gameResidueDirs} 个文件夹，" +
                                            "共 ${formatBytes(scanReport.gameResidueBytes)}",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(onClick = { showGameResidue = true }) {
                                        Text("查看残留清单")
                                    }
                                }
                            }
                            // Collection protection: files in
                            // protected folders skip the organize
                            // queue (real moves would tear the
                            // collection apart).
                            if (scanReport.protectionSkipped > 0) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "合集保护：跳过 ${scanReport.protectionSkipped} 个文件" +
                                        "（${scanReport.protectionDirs} 个文件夹，不进整理队列）",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                )
                            }
                            if (scanReport.skippedByExt.isNotEmpty()) {
                                Spacer(Modifier.height(6.dp))
                                Text("跳过的文件（不是照片/视频）：", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.labelMedium)
                                Text(
                                    scanReport.skippedByExt.entries
                                        .sortedByDescending { it.value }
                                        .take(15)
                                        .joinToString("、") { ".${it.key} ×${it.value}" },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
            }
            item {
                // Collection protection （合集保护）: protected
                // folders' files never enter the organize queue —
                // organize moves are real file moves and once
                // emptied a collection by mistake.
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Text("合集保护", color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        "受保护文件夹里的文件不进整理队列，防止整理时误移误" +
                            "删；网格里正常显示（带小锁），移动/删除前会先确认。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium
                    )
                    Spacer(Modifier.height(6.dp))
                    if (protectedFolders.isEmpty()) {
                        Text(
                            "暂无受保护文件夹。",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                    protectedFolders.forEach { path ->
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    path.substringAfterLast('/'),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.labelMedium
                                )
                                Text(
                                    path,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1
                                )
                            }
                            TextButton(onClick = {
                                com.cjy.gallery.data.ProtectedFolders
                                    .remove(context, path)
                                protectedFolders = com.cjy.gallery.data
                                    .ProtectedFolders.paths(context)
                                onProtectionChanged()
                            }) { Text("取消保护") }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = { showProtectionPicker = true },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("添加保护文件夹") }
                }
            }
            item {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("所有文件访问权限", color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            if (hasAllFiles) "已开启，可扫描下载目录"
                            else "未开启，下载目录扫描受限",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                        )
                    }
                    if (!hasAllFiles) {
                        OutlinedButton(onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        }) { Text("去开启") }
                    }
                }
            }
            item {
                OutlinedButton(
                    onClick = { safLauncher.launch(null) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("添加文件夹（手动选目录）") }
            }
            items(safTrees.toList()) { tree ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        Uri.decode(tree).substringAfterLast("/"),
                        color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall
                    )
                    TextButton(onClick = {
                        GallerySettings.removeSafTree(context, tree)
                        safTrees = GallerySettings.safTrees(context)
                    }) { Text("移除") }
                }
            }
            item {
                Button(onClick = onRescan, modifier = Modifier.fillMaxWidth()) {
                    Text("重新扫描全部")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = onOpenDuplicates, modifier = Modifier.fillMaxWidth()) {
                    Text("重复项检测")
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showDiagnostics = true },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("播放诊断") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { showCrashLog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (com.cjy.gallery.data.CrashLog.hasLog(context)) {
                            "导出崩溃日志（有记录）"
                        } else "导出崩溃日志"
                    )
                }
            }

            item { SectionTitle("网络视频") }
            item {
                androidx.compose.material3.OutlinedTextField(
                    value = networkUrl,
                    onValueChange = { networkUrl = it },
                    label = { Text("粘贴 m3u8 / mp4 链接") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val url = networkUrl.trim()
                        if (url.startsWith("http") || url.startsWith("rtsp://", true)) {
                            GallerySettings.addNetworkVideo(context, url)
                            onOpenNetworkVideo(url)
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("播放网络视频") }
                Spacer(Modifier.height(8.dp))
            }
            items(GallerySettings.networkVideos(context)) { url ->
                Text(
                    url,
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenNetworkVideo(url) }
                        .padding(vertical = 4.dp)
                )
            }

            item { SectionTitle("字幕模型") }
            item {
                val anyDownloaded = AsrModel.entries.any {
                    ModelManager.isDownloaded(context, it)
                }
                if (!anyDownloaded) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Text(
                            "首次使用推荐先下载「中文优先」（约 155MB）或「省空间」（约 141MB），" +
                                "下得快、中文识别够用；「高质量」效果最好但约 547MB，可稍后再下。" +
                                "下载走国内镜像 + 4 线程并行，可暂停、断点续传，后台下载不中断。",
                            color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("仅 WiFi 下载", color = MaterialTheme.colorScheme.onSurface)
                        Text(
                            "开启后模型只在非计费网络下载",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                        )
                    }
                    Switch(
                        checked = wifiOnly,
                        onCheckedChange = {
                            wifiOnly = it
                            com.cjy.gallery.subtitle.DownloadController
                                .setWifiOnly(context, it)
                        }
                    )
                }
            }
            items(AsrModel.entries) { model ->
                val downloaded = ModelManager.isDownloaded(context, model)
                val isSelected = selectedModel == model
                val dl = dlStates[model.id]
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(model.label, color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    if (model.isCloud) {
                                        "${model.sizeLabel} · 联网 · 需 Tailscale 连通上海服务器"
                                    } else {
                                        "${model.sizeLabel} · ${if (downloaded) "已下载" else "未下载"}"
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                )
                            }
                            if (isSelected) {
                                Text("使用中", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        when {
                            dl?.status == com.cjy.gallery.subtitle.DlStatus.RUNNING -> {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { dl.fraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "${com.cjy.gallery.subtitle.ModelDownloadWorker.formatMb(dl.downloadedBytes)}" +
                                        " / ${com.cjy.gallery.subtitle.ModelDownloadWorker.formatMb(dl.totalBytes)} MB" +
                                        if (dl.speedBps > 0)
                                            " · ${com.cjy.gallery.subtitle.ModelDownloadWorker.formatSpeed(dl.speedBps)}"
                                        else "" +
                                        if (dl.etaSec >= 0)
                                            " · 约${com.cjy.gallery.subtitle.ModelDownloadWorker.formatEta(dl.etaSec)}"
                                        else "" +
                                        if (dl.sourceLabel.isNotEmpty()) " · ${dl.sourceLabel}" else "",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                )
                                Row {
                                    TextButton(onClick = {
                                        com.cjy.gallery.subtitle.DownloadController
                                            .pause(context, model)
                                    }) { Text("暂停") }
                                    TextButton(onClick = {
                                        com.cjy.gallery.subtitle.DownloadController
                                            .cancel(context, model)
                                    }) { Text("取消") }
                                }
                            }
                            dl?.status == com.cjy.gallery.subtitle.DlStatus.PAUSED && !downloaded -> {
                                Spacer(Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { dl.fraction },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "已暂停 ${com.cjy.gallery.subtitle.ModelDownloadWorker.formatMb(dl.downloadedBytes)}" +
                                        " / ${com.cjy.gallery.subtitle.ModelDownloadWorker.formatMb(dl.totalBytes)} MB（进度已保存）",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                )
                                Row {
                                    TextButton(onClick = { startDownload(model) }) {
                                        Text("继续下载")
                                    }
                                    TextButton(onClick = {
                                        com.cjy.gallery.subtitle.DownloadController
                                            .cancel(context, model)
                                    }) { Text("取消") }
                                }
                            }
                            dl?.status == com.cjy.gallery.subtitle.DlStatus.FAILED && !downloaded -> {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    dl.error ?: "下载失败",
                                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium
                                )
                                Row {
                                    TextButton(onClick = { startDownload(model) }) {
                                        Text("重试")
                                    }
                                }
                            }
                            !downloaded -> {
                                Row {
                                    TextButton(onClick = { startDownload(model) }) {
                                        Text("下载")
                                    }
                                }
                            }
                            else -> {
                                Row {
                                    if (!isSelected) {
                                        TextButton(onClick = {
                                            ModelManager.selectModel(context, model)
                                            selectedModel = model
                                        }) { Text("设为默认") }
                                    }
                                    if (!model.isCloud) {
                                        TextButton(onClick = {
                                            ModelManager.delete(context, model)
                                            modelTick++
                                        }) { Text("删除") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                // ML Kit translation model: same visibility as ASR models
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("翻译模型（ML Kit）", color = MaterialTheme.colorScheme.onSurface)
                                Text(
                                    when {
                                        translateDownloading -> translateStage
                                        translateDownloaded == true -> "已下载 · 字幕翻译离线可用"
                                        translateDownloaded == false -> "未下载 · 首次翻译时自动下载（约 30MB）"
                                        else -> "检查中…"
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                        if (translateDownloading) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else if (translateDownloaded == false) {
                            Row {
                                TextButton(onClick = {
                                    translateDownloading = true
                                    scope.launch {
                                        val ok = SubtitleTranslator.downloadTranslateModel(
                                            context
                                        ) { s -> translateStage = s }
                                        translateDownloading = false
                                        translateDownloaded = ok
                                    }
                                }) { Text("下载") }
                            }
                        }
                    }
                }
            }

            item { SectionTitle("字幕生成队列") }
            item {
                Button(
                    onClick = onBatchSubtitles,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("按相册批量生成字幕") }
                Text(
                    "选一个相册，把里面还没有字幕的视频一次性加入生成队列。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            item {
                val batchState by com.cjy.gallery.subtitle.SubtitleGenQueue.batchState
                    .collectAsState()
                batchState.forEach { batch ->
                    key(batch.batchId) {
                        var showFailed by remember { mutableStateOf(false) }
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Column(
                                Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    "相册「${batch.batchName}」批量字幕",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    style = MaterialTheme.typography.titleMedium
                                )
                                LinearProgressIndicator(
                                    progress = {
                                        if (batch.planned > 0) {
                                            (batch.succeeded + batch.failed + batch.cancelled)
                                                .toFloat() / batch.planned
                                        } else 0f
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    buildString {
                                        append("共 ${batch.planned + batch.skipped} 个")
                                        append(" · 成功 ${batch.succeeded}")
                                        append(" · 跳过已有 ${batch.skipped}")
                                        append(" · 失败 ${batch.failed}")
                                        if (batch.cancelled > 0) {
                                            append(" · 已取消 ${batch.cancelled}")
                                        }
                                        if (!batch.finished) {
                                            append(" · 进行中 ${batch.active + batch.queued}")
                                        }
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                if (batch.finished && batch.failed > 0) {
                                    TextButton(onClick = { showFailed = !showFailed }) {
                                        Text(
                                            if (showFailed) "收起失败项"
                                            else "查看失败项（${batch.failedItems.size}）"
                                        )
                                    }
                                    if (showFailed) {
                                        batch.failedItems.forEach { failedItem ->
                                            Text(
                                                "${failedItem.name}：${failedItem.error}",
                                                color = MaterialTheme.colorScheme.error,
                                                style = MaterialTheme.typography.bodySmall
                                            )
                                        }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!batch.finished) {
                                        TextButton(onClick = {
                                            com.cjy.gallery.subtitle.SubtitleGenQueue
                                                .cancelBatch(context, batch.batchId)
                                        }) { Text("取消整批") }
                                    }
                                    if (batch.finished && batch.failed > 0) {
                                        TextButton(onClick = {
                                            com.cjy.gallery.subtitle.SubtitleGenQueue
                                                .retryBatchFailed(context, batch.batchId)
                                        }) { Text("重试失败项") }
                                    }
                                    if (batch.finished) {
                                        TextButton(onClick = {
                                            com.cjy.gallery.subtitle.SubtitleGenQueue
                                                .dismissBatch(context, batch.batchId)
                                        }) { Text("清除") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            item {
                val genQueue by com.cjy.gallery.subtitle.SubtitleGenQueue.state
                    .collectAsState()
                val activeItems = genQueue.filter { !it.done }
                if (activeItems.isEmpty()) {
                    EmptyState(
                        icon = Icons.Filled.Subtitles,
                        title = "没有正在生成的字幕",
                        description = "在播放器里点「生成字幕」后，生成会在后台进行，可以继续看视频。",
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    val anyPaused = activeItems.any { it.paused }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "共 ${activeItems.size} 个任务（逐个生成）",
                            color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            com.cjy.gallery.subtitle.SubtitleGenQueue
                                .setPaused(context, !anyPaused)
                        }) { Text(if (anyPaused) "全部继续" else "全部暂停") }
                    }
                    activeItems.forEach { st ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(st.item.name, color = MaterialTheme.colorScheme.onSurface)
                                        Text(
                                            when {
                                                st.error != null -> "失败：${st.error}"
                                                st.active || st.retrying ->
                                                    "${st.stage} · ${(st.fraction * 100).toInt()}%"
                                                else -> "排队中"
                                            },
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                    TextButton(onClick = {
                                        com.cjy.gallery.subtitle.SubtitleGenQueue
                                            .cancel(context, st.item.cacheKey)
                                    }) { Text("取消") }
                                }
                                if (st.active || st.retrying) {
                                    Spacer(Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        progress = { st.fraction.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item { SectionTitle("字幕显示") }
            item {
                Text("显示模式", color = MaterialTheme.colorScheme.onSurface)
                Row {
                    listOf(
                        SubtitleMode.ORIGINAL to "原文",
                        SubtitleMode.CHINESE to "中文",
                        SubtitleMode.BILINGUAL to "双语"
                    ).forEach { (m, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = mode == m,
                            onClick = {
                                mode = m
                                SubtitleTranslator.setSubtitleMode(context, m)
                            },
                            label = { Text(label) },
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("翻译目标语言", color = MaterialTheme.colorScheme.onSurface)
                Row {
                    listOf(
                        TranslateLanguage.CHINESE to "简体中文",
                        TranslateLanguage.ENGLISH to "English",
                        TranslateLanguage.JAPANESE to "日本語",
                        TranslateLanguage.KOREAN to "한국어"
                    ).forEach { (lang, label) ->
                        androidx.compose.material3.FilterChip(
                            selected = targetLang == lang,
                            onClick = {
                                targetLang = lang
                                SubtitleTranslator.setTargetLanguage(context, lang)
                            },
                            label = { Text(label) },
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("字号 ${fontSize.toInt()}sp", color = MaterialTheme.colorScheme.onSurface)
                Slider(
                    value = fontSize,
                    onValueChange = {
                        fontSize = it
                        subPrefs.edit().putFloat("font_size", it).apply()
                    },
                    valueRange = 12f..32f
                )
                Text("背景不透明度", color = MaterialTheme.colorScheme.onSurface)
                Slider(
                    value = bgAlpha,
                    onValueChange = {
                        bgAlpha = it
                        subPrefs.edit().putFloat("bg_alpha", it).apply()
                    },
                    valueRange = 0f..1f
                )
                Text("字幕位置（距底部）", color = MaterialTheme.colorScheme.onSurface)
                Slider(
                    value = bottomDp,
                    onValueChange = {
                        bottomDp = it
                        subPrefs.edit().putFloat("bottom_dp", it).apply()
                    },
                    valueRange = 40f..300f
                )
                Spacer(Modifier.height(32.dp))
            }
        }
    }

    if (showGameResidue) {
        GameResidueDialog(
            onDismiss = { showGameResidue = false },
            onTrashed = onGameResidueChanged
        )
    }
    if (showProtectionPicker) {
        ProtectionPickerDialog(
            albumPaths = albumPaths,
            alreadyProtected = protectedFolders,
            onDismiss = { showProtectionPicker = false },
            onPick = { path ->
                com.cjy.gallery.data.ProtectedFolders.add(context, path)
                protectedFolders =
                    com.cjy.gallery.data.ProtectedFolders.paths(context)
                showProtectionPicker = false
                onProtectionChanged()
            }
        )
    }
    if (showDiagnostics) {
        PlaybackDiagnosticsScreen(onClose = { showDiagnostics = false })
    }
    if (showCrashLog) {
        CrashLogDialog(onDismiss = { showCrashLog = false })
    }
}

/**
 * 设置 → 播放诊断： per-file engine decisions and the most recent
 * ExoPlayer/libmpv errors, straight from [com.cjy.gallery.data.PlaybackLog].
 */
@Composable
fun PlaybackDiagnosticsScreen(onClose: () -> Unit) {
    // Build-40: sub-page of Settings — back must return to the
    // settings list, not close Settings entirely (the host's
    // settings BackHandler would otherwise win).
    androidx.activity.compose.BackHandler { onClose() }
    val context = LocalContext.current
    var entries by remember {
        mutableStateOf(com.cjy.gallery.data.PlaybackLog.entries(context))
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("播放诊断") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = {
                        com.cjy.gallery.data.PlaybackLog.clear(context)
                        entries = emptyList()
                    }) { Text("清空") }
                },
            )
        }
    ) { padding ->
        if (entries.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.BugReport,
                title = "暂无播放记录",
                description = "播放任意视频后，这里会显示引擎决策与错误",
                modifier = Modifier.padding(padding).fillMaxSize()
            )
        } else {
            LazyColumn(Modifier.padding(padding).fillMaxSize()) {
                items(entries) { e ->
                    Column(
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                when (e.kind) {
                                    "error" -> "错误"
                                    "fallback" -> "切换引擎"
                                    else -> "引擎决策"
                                },
                                color = when (e.kind) {
                                    "error" -> MaterialTheme.colorScheme.error
                                    "fallback" -> MaterialTheme.colorScheme.tertiary
                                    else -> MaterialTheme.colorScheme.primary
                                },
                                style = MaterialTheme.typography.labelMedium
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(e.timeLabel, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                        }
                        Text(
                            e.file, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(e.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun CrashLogDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val log = remember { com.cjy.gallery.data.CrashLog.read(context) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("崩溃日志") },
        text = {
            if (log.isEmpty()) {
                Text("暂无崩溃记录。应用若再次崩溃，堆栈会自动记录到这里。")
            } else {
                Column {
                    Text(
                        log.takeLast(2000),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        },
        confirmButton = {
            if (log.isNotEmpty()) {
                TextButton(onClick = {
                    com.cjy.gallery.data.CrashLog.share(context)
                }) { Text("分享导出") }
            }
        },
        dismissButton = {
            Row {
                if (log.isNotEmpty()) {
                    TextButton(onClick = {
                        val clipboard = context.getSystemService(
                            android.content.ClipboardManager::class.java
                        )
                        clipboard?.setPrimaryClip(
                            android.content.ClipData.newPlainText("崩溃日志", log)
                        )
                        android.widget.Toast.makeText(
                            context, "已复制", android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }) { Text("复制") }
                    TextButton(onClick = {
                        com.cjy.gallery.data.CrashLog.clear(context)
                        onDismiss()
                    }) { Text("清空") }
                }
                TextButton(onClick = onDismiss) { Text("关闭") }
            }
        }
    )
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp)
    )
}

@Composable
private fun SettingSwitch(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DuplicatesScreen(
    items: List<MediaItem>,
    onClose: () -> Unit,
    onTrashItems: (List<MediaItem>) -> Unit
) {
    val context = LocalContext.current
    // Instant open: last background run's groups render immediately;
    // AnalysisWorker refreshes them in place (never a blocking
    // "分析相似图片" wait on every open again).
    var snapshot by remember {
        mutableStateOf(com.cjy.gallery.data.AnalysisCache.load(context, items))
    }
    var groups by remember {
        mutableStateOf(snapshot?.dupGroups ?: emptyList())
    }
    var keepOverrides by remember { mutableStateOf<Map<Int, Long>>(emptyMap()) }
    var mergedGroups by remember { mutableStateOf<Set<Int>>(emptySet()) }

    val workInfos by androidx.work.WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkFlow(com.cjy.gallery.data.AnalysisWorker.UNIQUE_NAME)
        .collectAsState(initial = emptyList())
    val workInfo = workInfos.firstOrNull()
    val running = workInfo?.state == androidx.work.WorkInfo.State.RUNNING ||
        workInfo?.state == androidx.work.WorkInfo.State.ENQUEUED
    val stage = workInfo?.progress?.getString(
        com.cjy.gallery.data.AnalysisWorker.KEY_STAGE
    ) ?: ""
    val fraction = workInfo?.progress?.getFloat(
        com.cjy.gallery.data.AnalysisWorker.KEY_FRACTION, 0f
    ) ?: 0f
    val doneCount = workInfo?.progress?.getInt(
        com.cjy.gallery.data.AnalysisWorker.KEY_DONE, 0
    ) ?: 0
    val totalCount = workInfo?.progress?.getInt(
        com.cjy.gallery.data.AnalysisWorker.KEY_TOTAL, 0
    ) ?: 0

    LaunchedEffect(Unit) {
        // No cache yet (first ever open): kick a background pass.
        if (snapshot == null) {
            com.cjy.gallery.data.AnalysisWorker.enqueueIncremental(context)
        }
    }
    // Items may finish loading after first composition; re-resolve
    // the cached snapshot against the live list (build-47).
    LaunchedEffect(items.size) {
        if (groups.isEmpty()) {
            snapshot = com.cjy.gallery.data.AnalysisCache.load(context, items)
            groups = snapshot?.dupGroups ?: groups
        }
    }
    LaunchedEffect(workInfo?.state) {
        if (workInfo?.state == androidx.work.WorkInfo.State.SUCCEEDED) {
            snapshot = com.cjy.gallery.data.AnalysisCache.load(context, items)
            groups = snapshot?.dupGroups ?: groups
            mergedGroups = emptySet()
            keepOverrides = emptyMap()
        }
    }

    val totalReclaimable = groups.withIndex()
        .filter { it.index !in mergedGroups }
        .sumOf { (idx, g) ->
            val keepId = keepOverrides[idx] ?: g.recommendedKeepId
            g.items.filter { it.id != keepId }.sumOf { it.size }
        }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("重复项") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    if (running) {
                        TextButton(onClick = {
                            com.cjy.gallery.data.AnalysisWorker.cancel(context)
                        }) { Text("取消检测") }
                    } else {
                        TextButton(onClick = {
                            com.cjy.gallery.data.AnalysisWorker.enqueueFull(context)
                        }) { Text("重新检测") }
                    }
                },
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            // Status line: cached results stay visible while the
            // background pass runs; progress is a thin bar, and
            // leaving the page never cancels the worker.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    snapshot?.lastRunLabel ?: "尚未检测",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                )
                if (running) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "后台更新中${if (stage.isNotEmpty()) " · $stage" else ""}" +
                            if (totalCount > 0) " · 已分析 $doneCount/共 $totalCount" else "",
                        color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium
                    )
                }
            }
            if (running) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (groups.isEmpty()) {
                if (running) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                "正在后台分析重复项",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (totalCount > 0) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "已分析 $doneCount/共 $totalCount" +
                                        if (stage.isNotEmpty()) " · $stage" else "",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                } else {
                    EmptyState(
                        icon = Icons.Filled.ContentCopy,
                        title = "没有发现重复项",
                        description = "点右上角「重新检测」可以再扫一遍",
                        modifier = Modifier.fillMaxSize()
                    )
                }
            } else {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    modifier = Modifier.fillMaxWidth().padding(16.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            "共 ${groups.size} 组重复，可释放 ${formatBytes(totalReclaimable)}",
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            "合并会保留推荐的一份，其余移入回收站（可恢复）",
                            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val toTrash = mutableListOf<MediaItem>()
                                groups.withIndex()
                                    .filter { it.index !in mergedGroups }
                                    .forEach { (idx, g) ->
                                        val keepId = keepOverrides[idx] ?: g.recommendedKeepId
                                        toTrash += g.items.filter { it.id != keepId }
                                    }
                                onTrashItems(toTrash)
                                mergedGroups = groups.indices.toSet()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("全部合并") }
                    }
                }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(groups.withIndex().toList()) { (idx, group) ->
                        if (idx in mergedGroups) return@items
                        val keepId = keepOverrides[idx] ?: group.recommendedKeepId
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                            ),
                            modifier = Modifier.fillMaxWidth().padding(
                                horizontal = 16.dp, vertical = 4.dp
                            )
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    "${group.items.size} 个 · 可释放 ${formatBytes(group.items.filter { it.id != keepId }.sumOf { it.size })}",
                                    color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    when (group.kind) {
                                        "exact" -> "完全相同"
                                        "similar-image" -> "相似图片"
                                        else -> "近似重复视频"
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall
                                )
                                Spacer(Modifier.height(8.dp))
                                Row {
                                    group.items.take(4).forEach { item ->
                                        Column(
                                            Modifier
                                                .weight(1f)
                                                .padding(end = 6.dp)
                                                .clickable {
                                                    keepOverrides =
                                                        keepOverrides + (idx to item.id)
                                                }
                                        ) {
                                            Box {
                                                AsyncImage(
                                                    model = item.uri,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .height(90.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                                )
                                                if (item.id == keepId) {
                                                    Text(
                                                        "保留",
                                                        color = Color.White, // media badge: white on green, kept
                                                        style = MaterialTheme.typography.labelSmall,
                                                        modifier = Modifier
                                                            .align(Alignment.TopStart)
                                                            .background(Color(0xFF2E7D32))
                                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                "${item.width}×${item.height}",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall
                                            )
                                            Text(
                                                formatBytes(item.size),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    "点缩略图可改保留哪张",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall
                                )
                                Button(
                                    onClick = {
                                        onTrashItems(
                                            group.items.filter { it.id != keepId }
                                        )
                                        mergedGroups = mergedGroups + idx
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text("合并这一组") }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 合集保护 picker: choose an album folder to protect. Each row
 * can protect the album folder itself or its parent (collections
 * keep files in subfolders, so protecting the parent covers the
 * whole collection).
 */
@Composable
private fun ProtectionPickerDialog(
    albumPaths: List<Pair<String, String>>,
    alreadyProtected: List<String>,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    val root = Environment.getExternalStorageDirectory().absolutePath
    fun absoluteOf(rel: String): String {
        val r = rel.trim().trim('/')
        return if (rel.startsWith("/")) rel.trimEnd('/')
        else if (r.isEmpty()) root else "$root/$r"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加保护文件夹", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text(
                    "选一个相册文件夹保护起来：里面的文件不进整理队列。" +
                        "合集类文件夹请选「保护上级」，把整个合集一起保护。",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                if (albumPaths.isEmpty()) {
                    Text("还没有相册可添加。")
                }
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    items(albumPaths) { (name, rel) ->
                        val abs = absoluteOf(rel)
                        val parent = abs.substringBeforeLast('/', "")
                        val covered = alreadyProtected.any { dir ->
                            abs == dir || abs.startsWith("$dir/")
                        }
                        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                            Text(
                                name,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1
                            )
                            Text(
                                abs,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                            if (covered) {
                                Text(
                                    "已受保护",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Row {
                                    TextButton(onClick = { onPick(abs) }) {
                                        Text("保护此文件夹")
                                    }
                                    if (parent.length > root.length) {
                                        TextButton(onClick = { onPick(parent) }) {
                                            Text("保护上级：${parent.substringAfterLast('/')}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

/**
 * Orphan game-residue list (from the scan report): folders left
 * behind by games that are no longer installed, largest first.
 * Selected folders trash as whole units (restorable from the
 * trash tab); permanent deletion stays behind the trash tab's
 * confirm dialog, per the app-wide trash rules.
 */
@Composable
private fun GameResidueDialog(
    onDismiss: () -> Unit,
    onTrashed: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val orphanDirs by com.cjy.gallery.data.GameDataDetector.orphanDirs
        .collectAsState()
    var selected by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Set<String>>(emptySet())
    }
    var initialized by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    var confirmTrash by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    var trashing by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(false)
    }
    // Fresh sizes on open; default-select everything once.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val fresh = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.cjy.gallery.data.GameDataDetector.refreshOrphanStats(context)
        }
        if (!initialized) {
            selected = fresh.map { it.path }.toSet()
            initialized = true
        }
    }
    val totalSelectedBytes = orphanDirs
        .filter { it.path in selected }.sumOf { it.totalBytes }
    AlertDialog(
        onDismissRequest = { if (!trashing) onDismiss() },
        title = { Text("游戏残留清单", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                Text(
                    "这些文件夹属于已经卸载的游戏，删掉可以腾出空间。" +
                        "删除会先移入回收站，可以恢复；彻底删除在回收站里确认。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall
                )
                Spacer(Modifier.height(8.dp))
                if (orphanDirs.isEmpty()) {
                    Text(
                        "没有游戏残留了。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "共 ${orphanDirs.size} 个文件夹 · " +
                                formatBytes(orphanDirs.sumOf { it.totalBytes }),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            selected = if (selected.size == orphanDirs.size) {
                                emptySet()
                            } else {
                                orphanDirs.map { it.path }.toSet()
                            }
                        }) {
                            Text(
                                if (selected.size == orphanDirs.size) "全不选"
                                else "全选"
                            )
                        }
                    }
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        items(orphanDirs, key = { it.path }) { dir ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        selected = if (dir.path in selected) {
                                            selected - dir.path
                                        } else selected + dir.path
                                    }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = dir.path in selected,
                                    onCheckedChange = { checked ->
                                        selected = if (checked) {
                                            selected + dir.path
                                        } else selected - dir.path
                                    }
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        dir.displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1
                                    )
                                    Text(
                                        dir.path,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1
                                    )
                                    Text(
                                        "${formatBytes(dir.totalBytes)} · " +
                                            "${dir.fileCount} 个文件（图片/视频 ${dir.mediaCount}）· " +
                                            dir.reason,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { confirmTrash = true },
                enabled = selected.isNotEmpty() && !trashing
            ) {
                Text(
                    "删除所选（${formatBytes(totalSelectedBytes)}）",
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !trashing) {
                Text("关闭")
            }
        }
    )
    if (confirmTrash) {
        AlertDialog(
            onDismissRequest = { confirmTrash = false },
            title = { Text("移入回收站？", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "所选 ${selected.size} 个游戏残留文件夹（共 " +
                        "${formatBytes(totalSelectedBytes)}）将移入回收站，" +
                        "在回收站里可以恢复。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmTrash = false
                    trashing = true
                    scope.launch {
                        var failed = 0
                        val targets = orphanDirs.filter { it.path in selected }
                        for (dir in targets) {
                            val ok = kotlinx.coroutines.withContext(
                                kotlinx.coroutines.Dispatchers.IO
                            ) {
                                com.cjy.gallery.data.AppTrash
                                    .trashFolder(context, dir.path)
                            }
                            if (ok) {
                                kotlinx.coroutines.withContext(
                                    kotlinx.coroutines.Dispatchers.IO
                                ) {
                                    com.cjy.gallery.data.GameDataDetector
                                        .forgetOrphan(context, dir.path)
                                }
                            } else failed++
                        }
                        trashing = false
                        selected = emptySet()
                        android.widget.Toast.makeText(
                            context,
                            if (failed == 0) "已移入回收站"
                            else "有 $failed 个文件夹没能移入回收站",
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                        onTrashed()
                        if (com.cjy.gallery.data.GameDataDetector
                                .orphanDirs.value.isEmpty()
                        ) onDismiss()
                    }
                }) { Text("移入回收站", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmTrash = false }) { Text("取消") }
            }
        )
    }
}
