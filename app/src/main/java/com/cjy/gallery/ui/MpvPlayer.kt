package com.cjy.gallery.ui

import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.cjy.gallery.player.MpvEngine
import kotlinx.coroutines.delay

/**
 * Fallback-engine player (libmpv) for formats ExoPlayer cannot handle.
 * Supports play/pause, seek bar + time, speed, audio/subtitle track
 * switching, external subtitle auto-add, and fullscreen. AI enhancement
 * is ExoPlayer-only and is noted as unavailable here.
 */
@Composable
fun MpvPlayer(
    uri: Uri,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = true,
    headers: Map<String, String> = emptyMap(),
    filePath: String? = null,
    displayName: String = "",
    chromeVisible: Boolean = true,
    onToggleChrome: () -> Unit = {},
    onFullscreen: () -> Unit = {},
    onPlaybackError: ((String) -> Unit)? = null,
    isFavorite: Boolean = false,
    onFavorite: () -> Unit = {},
    onShare: () -> Unit = {},
    onDelete: () -> Unit = {},
    startPositionMs: Long = 0L
) {
    val context = LocalContext.current
    val engine = remember { MpvEngine() }
    var engineReady by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var paused by remember { mutableStateOf(!autoPlay) }
    var speed by remember { mutableFloatStateOf(1f) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var tracks by remember { mutableStateOf<List<MpvEngine.Track>>(emptyList()) }
    var scrubbing by remember { mutableStateOf(false) }
    var scrubPos by remember { mutableFloatStateOf(0f) }
    var showAudioMenu by remember { mutableStateOf(false) }
    var showSubMenu by remember { mutableStateOf(false) }
    var videoInfo by remember { mutableStateOf("") }
    var startSeekDone by remember(uri) { mutableStateOf(false) }
    // L22: retry actually re-runs the load effect (incl. content://).
    var loadAttempt by remember(uri) { mutableIntStateOf(0) }
    // L22: the fd backing the CURRENT mpv file; closed only after a
    // replacement load has been issued (or on dispose).
    var currentPfd by remember { mutableStateOf<android.os.ParcelFileDescriptor?>(null) }

    // Surface may be created before the engine exists (AndroidView apply
    // runs before effects); keep the latest surface and (re)attach once
    // the engine is ready.
    var surfaceRef by remember { mutableStateOf<android.view.Surface?>(null) }

    DisposableEffect(engine) {
        engineReady = MpvEngine.libraryLoaded && engine.create()
        if (!engineReady) {
            errorText = "备用引擎不可用（libmpv 未加载）"
            onPlaybackError?.invoke("mpv-unavailable")
        }
        onDispose { engine.destroy() }
    }

    LaunchedEffect(engineReady, surfaceRef) {
        if (engineReady && surfaceRef != null && !engine.attachSurface(surfaceRef)) {
            // Build-40: native surface validation failed (transient
            // during fold/recreate). Log it and surface the retry UI
            // instead of crashing or black-screening silently.
            com.cjy.gallery.data.PlaybackLog.error(
                context, displayName.ifEmpty { uri.toString() }, "libmpv",
                "surface attach 校验失败（Surface 无效）"
            )
            errorText = "画面初始化失败，请重试"
        }
    }

    // Resolve a loadable target: real path, fd:// for content URIs, or URL.
    val loadTarget = remember(uri, filePath) {
        when {
            filePath != null -> filePath
            uri.scheme == "file" -> uri.path ?: uri.toString()
            uri.scheme == "http" || uri.scheme == "https" ||
                uri.scheme == "rtsp" -> uri.toString()
            else -> null // content:// handled via fd below
        }
    }
    // Surface-gated load: issuing loadfile before the Surface is
    // attached made vo=gpu fail to initialize (no wid) and mpv
    // never recovered — the "only 1 of 5 samples plays" race.
    // loadedKey prevents duplicate loads when the surface is
    // re-attached (fold/rotation) for the same file+attempt.
    var loadedKey by remember { mutableStateOf<String?>(null) }
    var hwdecFallbackTried by remember(uri) { mutableStateOf(false) }
    // Build-39: audio-device failures get their own fallback ladder
    // (aaudio → silent ao=null) instead of being misclassified as
    // hwdec failures and looping. Stage 0 = not tried, 1 = aaudio
    // tried, 2 = silent tried.
    var audioFallbackStage by remember(uri) { mutableIntStateOf(0) }
    var silentNotice by remember(uri) { mutableStateOf(false) }
    var lastLogError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(engineReady, uri, loadAttempt, surfaceRef) {
        if (!engineReady) return@LaunchedEffect
        if (surfaceRef == null) return@LaunchedEffect
        val key = "$uri|$loadAttempt"
        if (loadedKey == key) return@LaunchedEffect
        if (headers.isNotEmpty()) {
            engine.setProperty(
                "http-header-fields",
                headers.entries.joinToString(",") { "${it.key}: ${it.value}" }
            )
        }
        // L22: open the NEW fd first and only close the old one after
        // the replacement loadFile has been issued, so mpv never reads
        // from a closed descriptor.
        var newPfd: android.os.ParcelFileDescriptor? = null
        val target = loadTarget ?: run {
            val fd = runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")
            }.getOrNull()
            newPfd = fd
            if (fd != null) "fd://${fd.fd}" else null
        }
        if (target == null) {
            runCatching { newPfd?.close() }
            errorText = "无法打开该文件"
            return@LaunchedEffect
        }
        val oldPfd = currentPfd
        currentPfd = newPfd
        errorText = null
        lastLogError = null
        loadedKey = key
        com.cjy.gallery.data.PlaybackLog.decision(
            context, displayName.ifEmpty { uri.toString() }, "libmpv",
            if (hwdecFallbackTried) "软件解码重试" else "兼容引擎播放"
        )
        engine.loadFile(target)
        runCatching { oldPfd?.close() }
        if (!autoPlay) engine.pause()
        // Auto-add same-name sidecar subtitles next to real files.
        if (filePath != null) {
            val videoFile = java.io.File(filePath)
            val base = videoFile.nameWithoutExtension
            val dir = videoFile.parentFile
            listOf("srt", "ass", "ssa", "vtt").forEach { ext ->
                val sub = java.io.File(dir, "$base.$ext")
                if (sub.exists()) engine.addExternalSubtitle(sub.absolutePath)
            }
        }
    }

    DisposableEffect(engine) {
        onDispose {
            runCatching { currentPfd?.close() }
            currentPfd = null
        }
    }

    // M11: single collector over the SharedFlow — every event is
    // delivered exactly once, in order.
    LaunchedEffect(engine) {
        engine.events.collect { e ->
            when (e) {
            is MpvEngine.Event.FileLoaded -> {
                errorText = null
                durationMs = engine.durationMs
                if (!startSeekDone && startPositionMs > 0) {
                    startSeekDone = true
                    engine.seekToMs(startPositionMs)
                }
                tracks = engine.tracks()
                val w = engine.videoWidth
                val h = engine.videoHeight
                videoInfo = buildString {
                    if (w > 0) append("${w}×${h}")
                    if (engine.videoCodec.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(engine.videoCodec)
                    }
                    if (engine.audioCodec.isNotEmpty()) {
                        if (isNotEmpty()) append(" · ")
                        append(engine.audioCodec)
                    }
                }
            }
            is MpvEngine.Event.EndFile -> {
                if (e.reason == 4) {
                    // Classify before retrying (build-39): an audio-
                    // device init failure ("Could not open/initialize
                    // audio device") is NOT a decode failure — the old
                    // code misread it as hwdec failure, retried software
                    // decoding, hit the same audio error and looped.
                    val logText = lastLogError ?: ""
                    val isAudioError = logText.contains("audio device", true) ||
                        logText.contains("AudioTrack", true) ||
                        logText.contains("audio output", true) ||
                        logText.contains("AAudio", true) ||
                        logText.contains("OpenSL", true)
                    when {
                        isAudioError && audioFallbackStage == 0 -> {
                            audioFallbackStage = 1
                            engine.setProperty("ao", "aaudio")
                            errorText = "音频初始化失败，正在切换音频输出…"
                            com.cjy.gallery.data.PlaybackLog.record(
                                context, displayName, "fallback",
                                "libmpv · 音频设备初始化失败，切换 AAudio 输出"
                            )
                            loadAttempt++
                        }
                        isAudioError && audioFallbackStage == 1 -> {
                            // Last resort: keep the picture, drop the
                            // sound (ao=null) instead of failing outright.
                            audioFallbackStage = 2
                            silentNotice = true
                            engine.setProperty("ao", "null")
                            errorText = null
                            com.cjy.gallery.data.PlaybackLog.record(
                                context, displayName, "fallback",
                                "libmpv · 音频仍初始化失败，静音播放（ao=null）"
                            )
                            loadAttempt++
                        }
                        !isAudioError && !hwdecFallbackTried -> {
                            // mediacodec hwdec hard-fails on some exotic
                            // streams (black screen, no fallback in mpv):
                            // retry once with software decoding.
                            hwdecFallbackTried = true
                            engine.setProperty("hwdec", "no")
                            errorText = "硬件解码失败，正在切换软件解码…"
                            com.cjy.gallery.data.PlaybackLog.record(
                                context, displayName, "fallback",
                                "libmpv · hwdec=mediacodec 失败，切换软件解码"
                            )
                            loadAttempt++
                        }
                        else -> {
                            val detail = lastLogError?.take(160)
                            errorText = if (isAudioError) {
                                "音频初始化失败，无法播放声音" +
                                    (detail?.let { "\n$it" } ?: "")
                            } else {
                                "备用引擎播放失败" +
                                    (detail?.let { "\n$it" } ?: "")
                            }
                            com.cjy.gallery.data.PlaybackLog.error(
                                context, displayName, "libmpv",
                                "end-file error" + (detail?.let { " · $it" } ?: "")
                            )
                            onPlaybackError?.invoke("mpv-endfile-error")
                        }
                    }
                } else if (e.reason == 0) {
                    paused = true
                }
            }
            is MpvEngine.Event.LogError -> {
                // Keep for EndFile classification + diagnostics only.
                // Raw mpv English errors are never shown directly
                // (build-39): the overlay shows Chinese summaries.
                lastLogError = e.text
            }
            is MpvEngine.Event.VideoReconfig -> {
                // L22: refresh duration/tracks when the stream reconfigures.
                if (engine.durationMs > 0) durationMs = engine.durationMs
                tracks = engine.tracks()
            }
            else -> {}
            }
        }
    }

    LaunchedEffect(engineReady) {
        while (engineReady) {
            delay(250)
            if (!scrubbing) {
                positionMs = engine.positionMs.let {
                    if (durationMs > 0) it.coerceAtMost(durationMs) else it
                }
            }
            // L22: keep duration fresh (streams report it late / change).
            val d = engine.durationMs
            if (d > 0) durationMs = d
            paused = engine.isPaused
        }
    }

    // Foldable layouts mirror VideoPlayer: inner screen gets a right
    // info/track panel, half-opened puts controls in the bottom deck.
    val fold = LocalFoldState.current
    BoxWithConstraints(modifier.background(Color.Black)) {
        val flex = fold.isTabletop
        val expandedPanel = !flex && maxWidth >= 720.dp
        val totalHeight = maxHeight

        @Composable
        fun MpvChrome() {
            Column(
                Modifier.fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                // Scrub time pill (same shape as the ExoPlayer one):
                // floats above the slider while dragging.
                AnimatedVisibility(
                    visible = scrubbing,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.align(Alignment.CenterHorizontally)
                ) {
                    Box(
                        Modifier
                            .padding(bottom = 6.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                    ) {
                        Text(
                            formatTime((scrubPos * durationMs).toLong()) +
                                " / " + formatTime(durationMs),
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 720.dp)
                        .align(Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        formatTime(if (scrubbing) (scrubPos * durationMs).toLong()
                        else positionMs),
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Slider(
                        // L22: clamp to 0..1 — position can briefly exceed
                        // a stale duration and crash Slider's range check.
                        value = (if (scrubbing) scrubPos
                        else if (durationMs > 0) positionMs.toFloat() / durationMs
                        else 0f).coerceIn(0f, 1f),
                        onValueChange = {
                            scrubbing = true
                            scrubPos = it.coerceIn(0f, 1f)
                        },
                        onValueChangeFinished = {
                            engine.seekToMs(
                                (scrubPos.coerceIn(0f, 1f) * durationMs).toLong()
                                    .coerceIn(0, durationMs.coerceAtLeast(0))
                            )
                            scrubbing = false
                        },
                        modifier = Modifier.weight(1f),
                        enabled = durationMs > 0,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        )
                    )
                    Text(
                        formatTime(durationMs),
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    Modifier.fillMaxWidth().widthIn(max = 720.dp)
                        .align(Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    MpvAction(Icons.Filled.Replay10, "后退") {
                        engine.seekToMs((positionMs - 10_000).coerceAtLeast(0))
                    }
                    Box(
                        Modifier.size(52.dp).clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.2f))
                            .clickable {
                                if (paused) engine.play() else engine.pause()
                                paused = !paused
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                            contentDescription = if (paused) "播放" else "暂停",
                            tint = Color.White, modifier = Modifier.size(30.dp)
                        )
                    }
                    MpvAction(Icons.Filled.Forward10, "前进") {
                        engine.seekToMs(
                            (positionMs + 10_000).coerceAtMost(durationMs)
                        )
                    }
                    MpvAction(
                        icon = null,
                        label = "倍速",
                        textLabel = "${speed}x"
                    ) {
                        val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
                        val idx = speeds.indexOf(speed).let { if (it < 0) 2 else it }
                        speed = speeds[(idx + 1) % speeds.size]
                        engine.setSpeed(speed)
                    }
                    Box {
                        MpvAction(Icons.Filled.Audiotrack, "音轨") {
                            showAudioMenu = true
                        }
                        DropdownMenu(
                            expanded = showAudioMenu,
                            onDismissRequest = { showAudioMenu = false }
                        ) {
                            val audioTracks = tracks.filter { it.type == "audio" }
                            if (audioTracks.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("无可选音轨") },
                                    onClick = { showAudioMenu = false }
                                )
                            }
                            audioTracks.forEach { t ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            (if (t.selected) "✓ " else "") +
                                                trackLabel(t)
                                        )
                                    },
                                    onClick = {
                                        engine.selectAudioTrack(t.id)
                                        tracks = engine.tracks()
                                        showAudioMenu = false
                                    }
                                )
                            }
                        }
                    }
                    Box {
                        MpvAction(Icons.Filled.Subtitles, "字幕") {
                            showSubMenu = true
                        }
                        DropdownMenu(
                            expanded = showSubMenu,
                            onDismissRequest = { showSubMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("关闭字幕") },
                                onClick = {
                                    engine.disableSubtitles()
                                    tracks = engine.tracks()
                                    showSubMenu = false
                                }
                            )
                            HorizontalDivider()
                            tracks.filter { it.type == "sub" }.forEach { t ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            (if (t.selected) "✓ " else "") +
                                                trackLabel(t)
                                        )
                                    },
                                    onClick = {
                                        engine.selectSubtitleTrack(t.id)
                                        tracks = engine.tracks()
                                        showSubMenu = false
                                    }
                                )
                            }
                        }
                    }
                    MpvAction(Icons.Filled.Fullscreen, "全屏", onClick = onFullscreen)
                    MpvAction(
                        icon = if (isFavorite) Icons.Filled.Favorite
                        else Icons.Filled.FavoriteBorder,
                        label = "收藏",
                        tint = if (isFavorite) StatusColors.FavoritePink
                        else Color.White,
                        onClick = onFavorite
                    )
                    MpvAction(Icons.Filled.Share, "分享", onClick = onShare)
                    MpvAction(Icons.Filled.Delete, "删除", onClick = onDelete)
                }
            }
        }

        @Composable
        fun Stage(stageModifier: Modifier, showChrome: Boolean) {
        Box(stageModifier) {
        AndroidView(
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) {
                            surfaceRef = holder.surface
                            if (!engine.attachSurface(holder.surface)) {
                                com.cjy.gallery.data.PlaybackLog.error(
                                    context,
                                    displayName.ifEmpty { uri.toString() },
                                    "libmpv",
                                    "surfaceCreated attach 校验失败"
                                )
                                errorText = "画面初始化失败，请重试"
                            }
                        }

                        override fun surfaceChanged(
                            holder: SurfaceHolder, format: Int, width: Int, height: Int
                        ) {
                        }

                        override fun surfaceDestroyed(holder: SurfaceHolder) {
                            surfaceRef = null
                            engine.attachSurface(null)
                        }
                    })
                }
            },
            modifier = Modifier.fillMaxSize()
        )
        // Tap toggles chrome
        Box(
            Modifier.fillMaxSize().clickable { onToggleChrome() }
        )

        // Engine badge + AI note: top chrome, slides with the
        // same spring as the ExoPlayer top bar.
        AnimatedVisibility(
            visible = chromeVisible,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { -it } + fadeIn(),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopStart)
        ) {
        Column(
            Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                Modifier.clip(RoundedCornerShape(50))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    Modifier.size(8.dp).clip(CircleShape)
                        .background(Color(0xFF9C27B0))
                )
                Text(
                    "备用引擎 · mpv",
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.labelSmall
                )
            }
            if (videoInfo.isNotEmpty()) {
                Text(
                    videoInfo, color = Color(0xFFB0BEC5),
                    style = MaterialTheme.typography.labelSmall
                )
            }
            Text(
                "此引擎不支持 AI 增强",
                color = Color(0xFF90A4AE),
                style = MaterialTheme.typography.labelSmall
            )
            if (silentNotice) {
                Box(
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Color(0xFFB71C1C).copy(alpha = 0.85f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        "无声音（音频初始化失败）",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        }

        if (errorText != null) {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp)
                    .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(12.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    errorText!!, color = Color.White,
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.size(12.dp))
                TextButton(onClick = {
                    // L22: bump the attempt counter so the load effect
                    // re-runs for every target kind, content:// included.
                    // Build-39: a manual retry restarts the whole
                    // fallback ladder from the default AO/hwdec.
                    errorText = null
                    hwdecFallbackTried = false
                    audioFallbackStage = 0
                    silentNotice = false
                    engine.setProperty("ao", "audiotrack,aaudio,opensles")
                    engine.setProperty("hwdec", "mediacodec")
                    // Build-40: a manual retry also re-attaches the
                    // surface (covers the attach-validation failure
                    // path, where only the load effect would rerun).
                    surfaceRef?.let { engine.attachSurface(it) }
                    loadAttempt++
                }) { Text("重试", color = MaterialTheme.colorScheme.primary) }
            }
        }

        AnimatedVisibility(
            visible = showChrome && chromeVisible,
            enter = slideInVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeIn(),
            exit = slideOutVertically(
                spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
            ) { it } + fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) { MpvChrome() }
        }
        }

        @Composable
        fun MpvSidePanel() {
            Column(
                Modifier.width(320.dp).fillMaxHeight()
                    .background(Color(0xFF141419))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    displayName.ifEmpty { "视频" },
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    "备用引擎 · mpv", color = Color(0xFFCE93D8),
                    style = MaterialTheme.typography.labelMedium
                )
                if (videoInfo.isNotEmpty()) {
                    Text(
                        videoInfo, color = Color(0xFFB0BEC5),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                if (durationMs > 0) {
                    Text(
                        "时长 ${formatTime(durationMs)}",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text(
                    "此引擎不支持 AI 增强（主引擎支持）",
                    color = Color(0xFF90A4AE),
                    style = MaterialTheme.typography.labelMedium
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "音轨", color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                val audioTracks = tracks.filter { it.type == "audio" }
                if (audioTracks.isEmpty()) {
                    Text(
                        "无可选音轨", color = Color.Gray,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                audioTracks.forEach { t ->
                    TextButton(
                        onClick = {
                            engine.selectAudioTrack(t.id)
                            tracks = engine.tracks()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            (if (t.selected) "✓ " else "") + trackLabel(t),
                            color = Color.White
                        )
                    }
                }
                Text(
                    "字幕轨", color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
                TextButton(
                    onClick = {
                        engine.disableSubtitles()
                        tracks = engine.tracks()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("关闭字幕", color = Color.White) }
                tracks.filter { it.type == "sub" }.forEach { t ->
                    TextButton(
                        onClick = {
                            engine.selectSubtitleTrack(t.id)
                            tracks = engine.tracks()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            (if (t.selected) "✓ " else "") + trackLabel(t),
                            color = Color.White
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onFavorite, modifier = Modifier.weight(1f)) {
                        Text(if (isFavorite) "已收藏" else "收藏")
                    }
                    Button(onClick = onShare, modifier = Modifier.weight(1f)) {
                        Text("分享")
                    }
                }
                OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                    Text("删除")
                }
            }
        }

        @Composable
        fun MpvFlexDeck() {
            Column(
                Modifier.fillMaxSize().background(Color(0xFF101014))
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        displayName.ifEmpty { "视频" },
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "半折模式 · 控制台", color = Color.Gray,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                MpvChrome()
            }
        }

        when {
            flex -> Column(Modifier.fillMaxSize()) {
                Stage(
                    Modifier.fillMaxWidth().height(fold.topPaneHeight(totalHeight)),
                    showChrome = false
                )
                Box(Modifier.weight(1f)) { MpvFlexDeck() }
            }
            expandedPanel -> Row(Modifier.fillMaxSize()) {
                Stage(Modifier.weight(1f).fillMaxHeight(), showChrome = true)
                MpvSidePanel()
            }
            else -> Stage(Modifier.fillMaxSize(), showChrome = true)
        }
    }
}

/** Chrome action in the same shape as VideoPlayer's VideoAction:
 *  icon over an 11sp label (speed keeps its "1x" text form). */
@Composable
private fun MpvAction(
    icon: ImageVector?,
    label: String,
    tint: Color = Color.White,
    textLabel: String? = null,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .pressScale()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 2.dp, vertical = 2.dp)
    ) {
        if (icon != null) {
            Icon(
                icon, contentDescription = label, tint = tint,
                modifier = Modifier.size(24.dp)
            )
        } else {
            Text(
                textLabel ?: label,
                color = tint,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.height(24.dp)
            )
        }
        Text(
            label,
            color = Color.White,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1
        )
    }
}

private fun trackLabel(t: MpvEngine.Track): String = buildString {
    append(t.title.ifEmpty { "轨道 ${t.id}" })
    if (t.lang.isNotEmpty()) append(" · ${t.lang}")
    if (t.codec.isNotEmpty()) append(" · ${t.codec}")
}

/**
 * Routes a video to ExoPlayer (primary: HW decode, filmstrip, AI
 * enhancement) or to the libmpv fallback engine. Fallback formats open
 * in mpv directly; ExoPlayer failures switch to mpv automatically once.
 */
@Composable
fun VideoPlayerHost(
    item: com.cjy.gallery.data.MediaItem,
    modifier: Modifier = Modifier,
    autoPlay: Boolean = true,
    onFullscreen: () -> Unit = {},
    chromeVisible: Boolean = true,
    onToggleChrome: () -> Unit = {},
    onMediaSaved: () -> Unit = {},
    onFavorite: () -> Unit = {},
    onShare: () -> Unit = {},
    onDelete: () -> Unit = {},
    onOpenMediaStrip: () -> Unit = {},
    onShowDetails: () -> Unit = {},
    startPositionMs: Long = 0L
) {
    val context = LocalContext.current
    var useFallback by remember(item.cacheKey) {
        mutableStateOf(
            com.cjy.gallery.data.FormatSupport.needsMpvFallback(item.name) &&
                MpvEngine.libraryLoaded
        )
    }
    var switchedOnce by remember(item.cacheKey) { mutableStateOf(false) }

    if (useFallback) {
        MpvPlayer(
            uri = item.uri,
            modifier = modifier,
            autoPlay = autoPlay,
            filePath = item.filePath,
            displayName = item.name,
            chromeVisible = chromeVisible,
            onToggleChrome = onToggleChrome,
            onFullscreen = onFullscreen,
            isFavorite = item.isFavorite,
            onFavorite = onFavorite,
            onShare = onShare,
            onDelete = onDelete,
            startPositionMs = startPositionMs
        )
    } else {
        VideoPlayer(
            uri = item.uri,
            modifier = modifier,
            autoPlay = autoPlay,
            onFullscreen = onFullscreen,
            cacheKey = item.cacheKey,
            filePath = item.filePath,
            displayName = item.name,
            chromeVisible = chromeVisible,
            onToggleChrome = onToggleChrome,
            mediaItem = item,
            onMediaSaved = onMediaSaved,
            isFavorite = item.isFavorite,
            onFavorite = onFavorite,
            onShare = onShare,
            onDelete = onDelete,
            onOpenMediaStrip = onOpenMediaStrip,
            onShowDetails = onShowDetails,
            startPositionMs = startPositionMs,
            onPlaybackError = {
                if (!switchedOnce && MpvEngine.libraryLoaded) {
                    switchedOnce = true
                    useFallback = true
                    Toast.makeText(
                        context, "主引擎播放失败，已自动切换备用引擎",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        )
    }
}
