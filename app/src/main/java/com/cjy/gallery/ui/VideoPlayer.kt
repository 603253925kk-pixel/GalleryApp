package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

fun formatTime(ms: Long): String {
    if (ms < 0) return "0:00"
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

@Composable
fun VideoPlayer(
    uri: Uri,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = true,
    headers: Map<String, String> = emptyMap(),
    onFullscreen: () -> Unit = {},
    cacheKey: String = uri.toString(),
    filePath: String? = null,
    displayName: String = "",
    chromeVisible: Boolean = true,
    onToggleChrome: () -> Unit = {},
    mediaItem: com.cjy.gallery.data.MediaItem? = null,
    onMediaSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val player = remember(uri) {
        val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(headers)
            .setAllowCrossProtocolRedirects(true)
        // DefaultDataSource routes content://, file://, asset:// etc. to the
        // right source and only sends http(s) to the HTTP factory. Using the
        // HTTP factory alone makes every local video fail to open.
        val dataSourceFactory =
            androidx.media3.datasource.DefaultDataSource.Factory(context, httpFactory)
        val mediaSourceFactory =
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(context)
                .setDataSourceFactory(dataSourceFactory)
        val renderersFactory =
            androidx.media3.exoplayer.DefaultRenderersFactory(context)
                .setEnableDecoderFallback(true)
        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .build().apply {
                val itemBuilder = ExoMediaItem.Builder().setUri(uri)
                if (uri.toString().contains(".m3u8", ignoreCase = true)) {
                    itemBuilder.setMimeType(
                        androidx.media3.common.MimeTypes.APPLICATION_M3U8
                    )
                }
                setMediaItem(itemBuilder.build())
                prepare()
                playWhenReady = autoPlay
            }
    }

    var isPlaying by remember { mutableStateOf(autoPlay) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var muted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var looping by remember { mutableStateOf(false) }
    var showTrim by remember { mutableStateOf(false) }
    var trimRange by remember { mutableStateOf(0f..1f) }
    var trimming by remember { mutableStateOf(false) }
    var trimProgress by remember { mutableFloatStateOf(0f) }

    // Scrub state
    var scrubbing by remember { mutableStateOf(false) }
    var wasPlayingBeforeScrub by remember { mutableStateOf(false) }

    // ---- Subtitle state ----
    var subtitleTracks by remember {
        mutableStateOf<List<Pair<String, List<com.cjy.gallery.subtitle.SubtitleCue>>>>(emptyList())
    }
    var activeTrack by remember { mutableIntStateOf(-1) } // -1 = off
    var subtitleMode by remember {
        mutableStateOf(com.cjy.gallery.subtitle.SubtitleTranslator.subtitleMode(context))
    }
    var generating by remember { mutableStateOf(false) }
    var genStage by remember { mutableStateOf("") }
    var genFraction by remember { mutableFloatStateOf(0f) }
    var genJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var showTrackMenu by remember { mutableStateOf(false) }
    var subtitleError by remember { mutableStateOf<String?>(null) }
    val subPrefs = remember {
        context.getSharedPreferences("subtitle_settings", android.content.Context.MODE_PRIVATE)
    }
    val subFontSize = subPrefs.getFloat("font_size", 18f)
    val subBgAlpha = subPrefs.getFloat("bg_alpha", 0.55f)
    val subBottomDp = subPrefs.getFloat("bottom_dp", 110f)

    val subtitlePicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { picked ->
        if (picked != null) {
            scope.launch {
                val cues = withContext(Dispatchers.IO) {
                    try {
                        val name = picked.lastPathSegment ?: "subtitle.srt"
                        val text = context.contentResolver.openInputStream(picked)
                            ?.bufferedReader()?.readText() ?: ""
                        com.cjy.gallery.subtitle.SubtitleParser.parse(text, name)
                    } catch (e: Exception) {
                        emptyList()
                    }
                }
                if (cues.isNotEmpty()) {
                    subtitleTracks = subtitleTracks + ("外挂字幕" to cues)
                    activeTrack = subtitleTracks.size - 1
                    if (subtitleMode != com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL) {
                        com.cjy.gallery.subtitle.SubtitleTranslator
                            .translateCues(context, cues)
                    }
                } else {
                    subtitleError = "字幕文件解析失败"
                }
            }
        }
    }

    // Auto-load same-name external subtitles + cached generated subtitles
    LaunchedEffect(uri) {
        val tracks = mutableListOf<Pair<String, List<com.cjy.gallery.subtitle.SubtitleCue>>>()
        withContext(Dispatchers.IO) {
            if (filePath != null) {
                val videoFile = java.io.File(filePath)
                val base = videoFile.nameWithoutExtension
                val dir = videoFile.parentFile
                listOf("srt", "ass", "ssa", "vtt").forEach { ext ->
                    val sub = java.io.File(dir, "$base.$ext")
                    if (sub.exists() && sub.canRead()) {
                        val cues = com.cjy.gallery.subtitle.SubtitleParser
                            .parse(sub.readText(), sub.name)
                        if (cues.isNotEmpty()) tracks.add("外挂字幕(${ext.uppercase()})" to cues)
                    }
                }
            }
            val model = com.cjy.gallery.subtitle.ModelManager.selectedModel(context)
            val cache = com.cjy.gallery.subtitle.Transcriber.cacheFile(context, cacheKey, model)
            if (cache.exists()) {
                val cues = com.cjy.gallery.subtitle.SubtitleParser
                    .cuesFromJson(cache.readText())
                if (cues.isNotEmpty()) tracks.add("自动字幕" to cues)
            }
        }
        subtitleTracks = tracks
        if (tracks.isNotEmpty()) activeTrack = 0
    }

    fun generateSubtitles() {
        val model = com.cjy.gallery.subtitle.ModelManager.selectedModel(context)
        if (!com.cjy.gallery.subtitle.ModelManager.isDownloaded(context, model)) {
            subtitleError = "字幕模型未下载，请到 设置 → 字幕模型 下载（${model.label} ${model.sizeLabel}）"
            return
        }
        generating = true
        genJob = scope.launch {
            val result = com.cjy.gallery.subtitle.Transcriber.transcribeVideo(
                context, uri, cacheKey, headers
            ) { stage, f ->
                genStage = stage
                genFraction = f
            }
            result.onSuccess { cues ->
                var finalCues = cues
                if (subtitleMode != com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL) {
                    genStage = "翻译字幕"
                    com.cjy.gallery.subtitle.SubtitleTranslator.translateCues(
                        context, cues
                    ) { f -> genFraction = f }
                    // persist translations into cache
                    withContext(Dispatchers.IO) {
                        val cache = com.cjy.gallery.subtitle.Transcriber
                            .cacheFile(context, cacheKey, model)
                        cache.writeText(
                            com.cjy.gallery.subtitle.SubtitleParser.cuesToJson(cues)
                        )
                    }
                    finalCues = cues
                }
                subtitleTracks = subtitleTracks.filter { it.first != "自动字幕" } +
                    ("自动字幕" to finalCues)
                activeTrack = subtitleTracks.size - 1
            }.onFailure {
                subtitleError = it.message ?: "字幕生成失败"
            }
            generating = false
        }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) {
                    playerError = null
                    durationMs = player.duration.coerceAtLeast(0)
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                // Never fail silently: show the error in the player.
                playerError = "播放失败（${error.errorCodeName}）\n" +
                    (error.message ?: "未知错误") +
                    "\n${uri.scheme} · $displayName"
                isPlaying = false
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    // Pager pages become "current" after first composition; sync play state.
    LaunchedEffect(player, autoPlay) {
        player.playWhenReady = autoPlay
    }

    // Position ticker
    LaunchedEffect(player, scrubbing) {
        while (true) {
            if (!scrubbing) {
                positionMs = player.currentPosition.coerceAtLeast(0)
                if (durationMs <= 0) durationMs = player.duration.coerceAtLeast(0)
            }
            delay(200)
        }
    }

    // Samsung-style filmstrip: extract frames progressively (disk-cached)
    var filmFrames by remember { mutableStateOf<List<Bitmap?>>(emptyList()) }
    var scrubTimeMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(durationMs, uri) {
        if (durationMs > 0) {
            loadFilmstrip(context, uri, headers, cacheKey, durationMs) { frames ->
                filmFrames = frames
            }
        }
    }

    // Nearest extracted frame shown in the main view while scrubbing
    val scrubFrame: Bitmap? = if (scrubbing && filmFrames.isNotEmpty() && durationMs > 0) {
        val idx = ((scrubTimeMs.toFloat() / durationMs) * (filmFrames.size - 1))
            .roundToInt().coerceIn(0, filmFrames.size - 1)
        filmFrames[idx] ?: filmFrames.firstOrNull { it != null }
    } else null

    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                }
            },
            update = { view ->
                // Player instance changes when uri changes; rebind so the
                // view never keeps a released player.
                if (view.player !== player) view.player = player
            },
            modifier = Modifier.fillMaxSize()
        )

        // Playback error overlay: a failure must never look like a silent
        // black screen.
        playerError?.let { err ->
            Column(
                Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
                    .background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    err,
                    color = Color.White,
                    fontSize = 14.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = {
                    playerError = null
                    player.prepare()
                    player.playWhenReady = true
                }) {
                    Text("重试", color = Color(0xFF8AB4F8), fontSize = 15.sp)
                }
            }
        }

        // While scrubbing, the main view shows the frame under the playhead
        if (scrubbing && scrubFrame != null) {
            Image(
                bitmap = scrubFrame.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Double-tap sides: -10s / +10s ; single tap toggles chrome (Samsung-style)
        Row(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .pointerInput(player) {
                        detectTapGestures(
                            onTap = { onToggleChrome() },
                            onDoubleTap = {
                                player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0))
                            }
                        )
                    }
            )
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .pointerInput(player) {
                        detectTapGestures(
                            onTap = { onToggleChrome() },
                            onDoubleTap = {
                                player.seekTo(
                                    (player.currentPosition + 10_000).coerceAtMost(durationMs)
                                )
                            }
                        )
                    }
            )
        }

        // Subtitle overlay
        val activeCues = subtitleTracks.getOrNull(activeTrack)?.second
        val currentCue = activeCues?.firstOrNull {
            positionMs in it.startMs..it.endMs
        }
        if (currentCue != null) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = subBottomDp.dp, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val lines = when (subtitleMode) {
                    com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL ->
                        listOf(currentCue.text)
                    com.cjy.gallery.subtitle.SubtitleMode.CHINESE ->
                        listOf(currentCue.translated ?: currentCue.text)
                    com.cjy.gallery.subtitle.SubtitleMode.BILINGUAL ->
                        listOfNotNull(currentCue.translated, currentCue.text)
                }
                lines.forEach { line ->
                    Text(
                        line,
                        color = Color.White,
                        fontSize = subFontSize.sp,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = subBgAlpha))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
        }

        // Live stream note
        if (player.isCurrentMediaItemLive) {
            Text(
                "直播流：拉画面预览不可用",
                color = Color.White,
                fontSize = 12.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .background(Color.Black.copy(alpha = 0.5f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }

        // Subtitle generation progress
        if (generating) {
            AlertDialog(
                onDismissRequest = {},
                title = { Text("生成字幕") },
                text = {
                    Column {
                        Text(genStage)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(
                            progress = { genFraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = {
                        genJob?.cancel()
                        generating = false
                    }) { Text("取消") }
                }
            )
        }
        subtitleError?.let { err ->
            AlertDialog(
                onDismissRequest = { subtitleError = null },
                title = { Text("字幕") },
                text = { Text(err) },
                confirmButton = {
                    TextButton(onClick = { subtitleError = null }) { Text("知道了") }
                }
            )
        }

        // Center play indicator when paused (tap to play)
        if (!isPlaying && !scrubbing && playerError == null) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .pointerInput(player) {
                        detectTapGestures(onTap = { player.play() })
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "播放",
                    tint = Color.White,
                    modifier = Modifier.size(44.dp)
                )
            }
        }

        // Bottom controls (spring slide/fade with viewer chrome)
        androidx.compose.animation.AnimatedVisibility(
            visible = chromeVisible,
            enter = androidx.compose.animation.slideInVertically(
                animationSpec = androidx.compose.animation.core.spring(
                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                    stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                )
            ) { it } + androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.slideOutVertically(
                animationSpec = androidx.compose.animation.core.spring(
                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                    stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                )
            ) { it } + androidx.compose.animation.fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.45f))
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            // Samsung-style filmstrip scrubber: drag the strip under the
            // fixed center playhead; main view follows live.
            FilmstripScrubber(
                frames = filmFrames,
                durationMs = durationMs,
                positionMs = positionMs,
                isPlaying = isPlaying,
                onScrubStart = {
                    wasPlayingBeforeScrub = player.isPlaying
                    player.pause()
                    scrubbing = true
                },
                onScrub = { t ->
                    scrubTimeMs = t
                    player.seekTo(t)
                },
                onScrubEnd = { t ->
                    scrubbing = false
                    player.seekTo(t)
                    if (wasPlayingBeforeScrub) player.play()
                },
                onTogglePlay = {
                    if (player.isPlaying) player.pause() else player.play()
                }
            )

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (mediaItem != null) {
                    IconButton(onClick = {
                        val pos = player.currentPosition
                        scope.launch {
                            val saved = com.cjy.gallery.data.MediaOps
                                .captureFrame(context, mediaItem, pos)
                            android.widget.Toast.makeText(
                                context,
                                if (saved != null) "已保存当前帧" else "截取失败",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                            if (saved != null) onMediaSaved()
                        }
                    }) {
                        Icon(
                            Icons.Filled.PhotoCamera,
                            contentDescription = "截取当前帧",
                            tint = Color.White
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    speed = when (speed) {
                        0.5f -> 1f
                        1f -> 1.5f
                        1.5f -> 2f
                        else -> 0.5f
                    }
                    player.setPlaybackSpeed(speed)
                }) {
                    Text("${speed}x", color = Color.White, fontSize = 13.sp)
                }
                IconButton(onClick = {
                    muted = !muted
                    player.volume = if (muted) 0f else 1f
                }) {
                    Icon(
                        if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                        contentDescription = "静音",
                        tint = Color.White
                    )
                }
                Box {
                    IconButton(onClick = { showTrackMenu = true }) {
                        Icon(
                            Icons.Filled.Subtitles,
                            contentDescription = "字幕",
                            tint = if (activeTrack >= 0) Color(0xFF8AB4F8) else Color.White
                        )
                    }
                    DropdownMenu(
                        expanded = showTrackMenu,
                        onDismissRequest = { showTrackMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("关闭字幕") },
                            onClick = { activeTrack = -1; showTrackMenu = false }
                        )
                        subtitleTracks.forEachIndexed { idx, (name, _) ->
                            DropdownMenuItem(
                                text = { Text(if (idx == activeTrack) "✓ $name" else name) },
                                onClick = { activeTrack = idx; showTrackMenu = false }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("生成字幕") },
                            onClick = { showTrackMenu = false; generateSubtitles() }
                        )
                        DropdownMenuItem(
                            text = { Text("选择字幕文件…") },
                            onClick = {
                                showTrackMenu = false
                                subtitlePicker.launch(arrayOf("*/*"))
                            }
                        )
                        HorizontalDivider()
                        listOf(
                            com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL to "原文",
                            com.cjy.gallery.subtitle.SubtitleMode.CHINESE to "中文",
                            com.cjy.gallery.subtitle.SubtitleMode.BILINGUAL to "双语"
                        ).forEach { (mode, label) ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (subtitleMode == mode) "✓ $label" else label
                                    )
                                },
                                onClick = {
                                    subtitleMode = mode
                                    com.cjy.gallery.subtitle.SubtitleTranslator
                                        .setSubtitleMode(context, mode)
                                    showTrackMenu = false
                                    val cues = subtitleTracks.getOrNull(activeTrack)?.second
                                    if (cues != null &&
                                        mode != com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL &&
                                        cues.any { it.translated == null }
                                    ) {
                                        scope.launch {
                                            com.cjy.gallery.subtitle.SubtitleTranslator
                                                .translateCues(context, cues)
                                            // force recompose
                                            subtitleTracks = subtitleTracks.toList()
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
                IconButton(onClick = {
                    looping = !looping
                    player.repeatMode = if (looping) Player.REPEAT_MODE_ONE
                    else Player.REPEAT_MODE_OFF
                }) {
                    Icon(
                        Icons.Filled.Repeat,
                        contentDescription = "循环播放",
                        tint = if (looping) Color(0xFF8AB4F8) else Color.White
                    )
                }
                if (mediaItem != null) {
                    IconButton(onClick = {
                        trimRange = 0f..1f
                        showTrim = true
                    }) {
                        Icon(
                            Icons.Filled.ContentCut,
                            contentDescription = "剪辑",
                            tint = Color.White
                        )
                    }
                }
                IconButton(onClick = onFullscreen) {
                    Icon(
                        Icons.Filled.Fullscreen,
                        contentDescription = "全屏",
                        tint = Color.White
                    )
                }
            }
        }
        } // AnimatedVisibility

        // Trim dialog
        if (showTrim && mediaItem != null) {
            AlertDialog(
                onDismissRequest = { if (!trimming) showTrim = false },
                title = { Text("剪辑视频") },
                text = {
                    Column {
                        Text(
                            "保留 ${formatTime((durationMs * trimRange.start).toLong())}" +
                                " – ${formatTime((durationMs * trimRange.endInclusive).toLong())}" +
                                "，导出为新视频（原视频不动）"
                        )
                        Spacer(Modifier.height(12.dp))
                        androidx.compose.material3.RangeSlider(
                            value = trimRange,
                            onValueChange = { trimRange = it },
                            valueRange = 0f..1f,
                            enabled = !trimming
                        )
                        if (trimming) {
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(
                                progress = { trimProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = !trimming,
                        onClick = {
                            trimming = true
                            scope.launch {
                                val saved = com.cjy.gallery.data.MediaOps.trimVideo(
                                    context, mediaItem,
                                    (durationMs * trimRange.start).toLong(),
                                    (durationMs * trimRange.endInclusive).toLong()
                                ) { f -> trimProgress = f }
                                trimming = false
                                showTrim = false
                                android.widget.Toast.makeText(
                                    context,
                                    if (saved != null) "剪辑已保存" else "剪辑失败",
                                    android.widget.Toast.LENGTH_SHORT
                                ).show()
                                if (saved != null) onMediaSaved()
                            }
                        }
                    ) { Text("导出") }
                },
                dismissButton = {
                    TextButton(enabled = !trimming, onClick = { showTrim = false }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}

/**
 * Samsung Gallery-style filmstrip scrubber.
 *
 * A strip of real frame thumbnails sits at the bottom; a fixed center
 * playhead marks the position. Dragging moves the strip under the playhead
 * and the main view follows live. During playback the strip auto-scrolls.
 * A time pill above the strip center shows "current / total" with the
 * pause/play button inside.
 */
@Composable
private fun FilmstripScrubber(
    frames: List<Bitmap?>,
    durationMs: Long,
    positionMs: Long,
    isPlaying: Boolean,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    onTogglePlay: () -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scrollState = androidx.compose.foundation.rememberScrollState()
    val cellW = 54.dp
    val cellH = 64.dp
    var scrubbing by remember { mutableStateOf(false) }
    var displayTimeMs by remember { mutableLongStateOf(positionMs) }
    var lastSeekAt by remember { mutableLongStateOf(0L) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewportW = maxWidth
        val cellWPx = with(density) { cellW.toPx() }
        val count = frames.size.coerceAtLeast(1)
        val maxScrollPx = ((count - 1) * cellWPx).coerceAtLeast(1f)
        val sidePad = ((viewportW - cellW) / 2).coerceAtLeast(0.dp)

        fun timeForScroll(scrollPx: Int): Long =
            if (durationMs <= 0) 0L
            else (durationMs * (scrollPx / maxScrollPx)).toLong().coerceIn(0, durationMs)

        fun scrollForTime(t: Long): Int =
            if (durationMs <= 0) 0
            else (maxScrollPx * t / durationMs).roundToInt()

        // Track scroll position: user drag => scrub; programmatic => ignore
        LaunchedEffect(scrollState.value) {
            if (scrollState.isScrollInProgress) {
                if (!scrubbing) {
                    scrubbing = true
                    onScrubStart()
                }
                val t = timeForScroll(scrollState.value)
                displayTimeMs = t
                val now = System.currentTimeMillis()
                if (now - lastSeekAt >= 80) {
                    lastSeekAt = now
                    onScrub(t)
                }
            }
        }
        LaunchedEffect(scrollState.isScrollInProgress) {
            if (!scrollState.isScrollInProgress && scrubbing) {
                scrubbing = false
                onScrubEnd(timeForScroll(scrollState.value))
            }
        }
        // Auto-scroll during playback
        LaunchedEffect(positionMs, scrubbing) {
            if (!scrubbing && !scrollState.isScrollInProgress && durationMs > 0) {
                displayTimeMs = positionMs
                val target = scrollForTime(positionMs)
                if (kotlin.math.abs(scrollState.value - target) > 2) {
                    scrollState.scrollTo(target)
                }
            }
        }

        Column(Modifier.fillMaxWidth()) {
            // Time pill (pause button + current / total), centered above strip
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onTogglePlay,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        "${formatTime(displayTimeMs)} / ${formatTime(durationMs)}",
                        color = Color.White,
                        fontSize = 13.sp
                    )
                }
            }
            Spacer(Modifier.height(6.dp))

            Box(Modifier.fillMaxWidth().height(cellH + 8.dp)) {
                Row(
                    Modifier
                        .fillMaxSize()
                        .horizontalScroll(scrollState)
                        .padding(horizontal = sidePad),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (frames.isEmpty()) {
                        // Placeholder cells while frames extract
                        repeat(12) {
                            Box(
                                Modifier.size(cellW, cellH)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.DarkGray)
                            )
                        }
                    } else {
                        frames.forEachIndexed { idx, bmp ->
                            Box(
                                Modifier.size(cellW, cellH)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.DarkGray)
                                    .pointerInput(idx) {
                                        detectTapGestures {
                                            scope.launch {
                                                scrollState.animateScrollTo(
                                                    (idx * cellWPx).roundToInt()
                                                )
                                            }
                                        }
                                    }
                            ) {
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
                // Fixed center playhead
                Box(
                    Modifier
                        .align(Alignment.Center)
                        .width(3.dp)
                        .height(cellH + 8.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color.White)
                )
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                )
            }
        }
    }
}

/**
 * Extract filmstrip frames progressively with a per-video disk cache
 * (cacheDir/filmstrip/<keyHash>/f<i>.jpg). ~0.5s spacing for short clips,
 * capped at 100 frames for long ones. Placeholders (nulls) are emitted
 * first and filled in as extraction proceeds.
 */
private suspend fun loadFilmstrip(
    context: android.content.Context,
    uri: Uri,
    headers: Map<String, String>,
    cacheKey: String,
    durationMs: Long,
    onUpdate: (List<Bitmap?>) -> Unit
) {
    val count = when {
        durationMs <= 0 -> 0
        durationMs <= 60_000 -> (durationMs / 500).toInt().coerceIn(12, 120)
        else -> 100
    }
    if (count <= 0) return
    val frames = MutableList<Bitmap?>(count) { null }
    onUpdate(frames.toList())
    withContext(Dispatchers.IO) {
        val dir = java.io.File(
            context.cacheDir,
            "filmstrip/${cacheKey.hashCode().toString(16)}_$count"
        ).apply { mkdirs() }
        // Disk cache first
        var allCached = true
        for (i in 0 until count) {
            val f = java.io.File(dir, "f$i.jpg")
            if (f.exists() && f.length() > 0) {
                frames[i] = android.graphics.BitmapFactory.decodeFile(f.absolutePath)
            } else {
                allCached = false
            }
        }
        if (frames.any { it != null }) onUpdate(frames.toList())
        if (allCached) return@withContext

        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme == "http" || uri.scheme == "https") {
                retriever.setDataSource(uri.toString(), headers)
            } else {
                retriever.setDataSource(context, uri)
            }
            for (i in 0 until count) {
                if (frames[i] != null) continue
                val tMs = if (count == 1) 0L else durationMs * i / (count - 1)
                val bmp = try {
                    retriever.getScaledFrameAtTime(
                        tMs * 1000,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        162, 192
                    ) ?: retriever.getFrameAtTime(
                        tMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )?.let { raw ->
                        val ratio = 162f / raw.width.coerceAtLeast(1)
                        if (raw.width > 162) {
                            Bitmap.createScaledBitmap(
                                raw, 162,
                                (raw.height * ratio).roundToInt().coerceAtLeast(1), true
                            )
                        } else raw
                    }
                } catch (e: Exception) {
                    null
                }
                if (bmp != null) {
                    frames[i] = bmp
                    runCatching {
                        java.io.FileOutputStream(java.io.File(dir, "f$i.jpg")).use {
                            bmp.compress(Bitmap.CompressFormat.JPEG, 75, it)
                        }
                    }
                    onUpdate(frames.toList())
                }
            }
        } catch (e: Exception) {
            // Filmstrip is best-effort; playback works without it
        } finally {
            runCatching { retriever.release() }
        }
    }
}
