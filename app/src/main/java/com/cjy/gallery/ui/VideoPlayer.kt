package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.asPaddingValues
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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameMillis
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
    onMediaSaved: () -> Unit = {},
    // Viewer-level actions surfaced in the video bottom bar (Samsung-style
    // single chrome: the viewer does not stack its own bar in video mode).
    isFavorite: Boolean = false,
    onFavorite: () -> Unit = {},
    onShare: () -> Unit = {},
    onDelete: () -> Unit = {},
    onOpenMediaStrip: () -> Unit = {},
    onShowDetails: () -> Unit = {},
    // Cloud streaming fallback hook: notified when playback fails so the
    // caller can offer download-then-play.
    onPlaybackError: ((String) -> Unit)? = null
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
    // Playback position lives in a stable holder updated every display
    // frame. Only leaf readers (strip offset, time pill, subtitle cue via
    // derivedStateOf) subscribe to it, so the chrome does not recompose
    // per frame.
    val positionState = remember { mutableLongStateOf(0L) }
    var muted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var looping by remember { mutableStateOf(false) }
    var showTrim by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }

    // ---- AI enhancement (realtime GL pipeline) ----
    val enhanceParams = remember { com.cjy.gallery.player.EnhanceParams() }
    var enhanceMode by remember {
        mutableStateOf(com.cjy.gallery.data.GalleryPrefs.enhanceMode(context))
    }
    var showEnhancePanel by remember { mutableStateOf(false) }
    var splitCompare by remember { mutableStateOf(false) }
    var splitPos by remember { mutableFloatStateOf(0.5f) }
    var videoW by remember { mutableIntStateOf(0) }
    var videoH by remember { mutableIntStateOf(0) }
    var outputW by remember { mutableIntStateOf(0) }
    var outputH by remember { mutableIntStateOf(0) }
    // Performance guard: 0 = full, 1 = sharpen-only (no upscale), 2 = off.
    var downgradeLevel by remember { mutableIntStateOf(0) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    fun applyEnhance() {
        val mode = if (downgradeLevel >= 2) {
            com.cjy.gallery.player.EnhanceMode.OFF
        } else enhanceMode
        enhanceParams.applyMode(mode)
        enhanceParams.split =
            if (splitCompare && mode != com.cjy.gallery.player.EnhanceMode.OFF) {
                splitPos
            } else -1f
        if (mode == com.cjy.gallery.player.EnhanceMode.OFF) {
            player.setVideoEffects(emptyList())
            outputW = videoW
            outputH = videoH
            return
        }
        val effects = mutableListOf<androidx.media3.common.Effect>()
        val out = if (downgradeLevel >= 1) null
        else com.cjy.gallery.player.enhanceOutputSize(videoW, videoH)
        if (out != null) {
            effects += androidx.media3.effect.Presentation.createForWidthAndHeight(
                out.first, out.second,
                androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT
            )
            outputW = out.first
            outputH = out.second
        } else {
            outputW = videoW
            outputH = videoH
        }
        effects += com.cjy.gallery.player.EnhanceEffect(enhanceParams)
        player.setVideoEffects(effects)
    }

    fun setEnhanceMode(mode: com.cjy.gallery.player.EnhanceMode) {
        enhanceMode = mode
        downgradeLevel = 0
        com.cjy.gallery.data.GalleryPrefs.setEnhanceMode(context, mode)
        applyEnhance()
    }

    fun downgradeEnhance(reason: String) {
        if (enhanceMode == com.cjy.gallery.player.EnhanceMode.OFF) return
        if (downgradeLevel >= 2) return
        downgradeLevel++
        applyEnhance()
        android.widget.Toast.makeText(
            context,
            if (downgradeLevel >= 2) "AI增强已自动关闭（$reason）"
            else "AI增强已降档为仅锐化（$reason）",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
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
                        context, cues,
                        onProgress = { f -> genFraction = f },
                        onStage = { s -> genStage = s }
                    )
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
                onPlaybackError?.invoke(error.errorCodeName)
            }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }

    // AI enhancement wiring: track source size, apply effects, and watch
    // dropped frames / thermals for the automatic downgrade guard.
    DisposableEffect(player) {
        val sizeListener = object : Player.Listener {
            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoW = size.width
                    videoH = size.height
                    applyEnhance()
                }
            }
        }
        var droppedWindow = 0
        var windowStartMs = System.currentTimeMillis()
        val analytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onDroppedVideoFrames(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long
            ) {
                val now = System.currentTimeMillis()
                if (now - windowStartMs > 5_000) {
                    droppedWindow = 0
                    windowStartMs = now
                }
                droppedWindow += droppedFrames
                if (droppedWindow > 30) {
                    droppedWindow = 0
                    windowStartMs = now
                    downgradeEnhance("播放掉帧")
                }
            }
        }
        player.addListener(sizeListener)
        player.addAnalyticsListener(analytics)
        applyEnhance()
        onDispose {
            player.removeListener(sizeListener)
            player.removeAnalyticsListener(analytics)
        }
    }

    // Split-compare position updates the shader uniform directly.
    LaunchedEffect(splitCompare, splitPos, enhanceMode, downgradeLevel) {
        enhanceParams.split =
            if (splitCompare &&
                enhanceMode != com.cjy.gallery.player.EnhanceMode.OFF &&
                downgradeLevel < 2
            ) splitPos else -1f
    }

    // Thermal guard: checked a few times per second from the frame loop
    // cadence via a slow ticker (not per frame).
    LaunchedEffect(player) {
        val pm = context.getSystemService(android.content.Context.POWER_SERVICE)
            as android.os.PowerManager
        while (true) {
            kotlinx.coroutines.delay(3_000)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val status = pm.currentThermalStatus
                if (status >= android.os.PowerManager.THERMAL_STATUS_CRITICAL) {
                    if (downgradeLevel < 2) {
                        downgradeLevel = 1
                        downgradeEnhance("设备发热")
                    }
                } else if (status >= android.os.PowerManager.THERMAL_STATUS_SEVERE) {
                    if (downgradeLevel < 1) downgradeEnhance("设备发热")
                }
            }
        }
    }

    // Pager pages become "current" after first composition; sync play state.
    LaunchedEffect(player, autoPlay) {
        player.playWhenReady = autoPlay
    }

    // Frame-clock position loop: the filmstrip glides continuously, so
    // position must advance every display frame, not in 200ms steps.
    LaunchedEffect(player, scrubbing) {
        while (true) {
            withFrameMillis {
                if (!scrubbing) {
                    positionState.longValue = player.currentPosition.coerceAtLeast(0)
                }
                if (durationMs <= 0) durationMs = player.duration.coerceAtLeast(0)
            }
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

    // Fine frames: 1s-spaced extraction in a ±30s window around the
    // playhead, so long videos (coarse strip = ~10s/cell) still scrub
    // with per-second preview precision. Window reloads when the
    // playhead crosses into a new 15s bucket.
    var fineFrames by remember { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    val fineBucket by remember {
        derivedStateOf {
            ((if (scrubbing) scrubTimeMs else positionState.longValue) / 15_000L).toInt()
        }
    }
    LaunchedEffect(fineBucket, durationMs, uri) {
        if (durationMs > 0) {
            val center = if (scrubbing) scrubTimeMs else positionState.longValue
            loadFineWindow(context, uri, headers, cacheKey, durationMs, center) { loaded ->
                fineFrames = (fineFrames + loaded).filterKeys {
                    kotlin.math.abs(it * 1000L - center) <= 90_000L
                }
            }
        }
    }

    // Nearest extracted frame shown in the main view while scrubbing:
    // fine (1s) frame when available, else the coarse strip frame.
    val scrubFrame: Bitmap? = if (scrubbing && durationMs > 0) {
        fineFrames[(scrubTimeMs / 1000).toInt()]
            ?: if (filmFrames.isNotEmpty()) {
                val idx = ((scrubTimeMs.toFloat() / durationMs) * (filmFrames.size - 1))
                    .roundToInt().coerceIn(0, filmFrames.size - 1)
                filmFrames[idx] ?: filmFrames.firstOrNull { it != null }
            } else null
    } else null

    Box(modifier.background(Color.Black)) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    playerViewRef = this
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
                            },
                            onLongPress = {
                                if (enhanceMode != com.cjy.gallery.player.EnhanceMode.OFF) {
                                    enhanceParams.showOriginal = true
                                }
                            },
                            onPress = {
                                tryAwaitRelease()
                                enhanceParams.showOriginal = false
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
                            },
                            onLongPress = {
                                if (enhanceMode != com.cjy.gallery.player.EnhanceMode.OFF) {
                                    enhanceParams.showOriginal = true
                                }
                            },
                            onPress = {
                                tryAwaitRelease()
                                enhanceParams.showOriginal = false
                            }
                        )
                    }
            )
        }

        // Subtitle overlay. Bottom offset always clears the bottom chrome
        // (time pill + scrubber + action bar + nav inset) when it is shown,
        // so subtitles never sit on top of the controls.
        val navBottom = WindowInsets.navigationBars.asPaddingValues()
            .calculateBottomPadding()
        val chromeClearance = navBottom + 196.dp +
            (if (showMore) 64.dp else 0.dp) +
            (if (showEnhancePanel) 170.dp else 0.dp) +
            (if (scrubbing) 12.dp else 0.dp)
        val subBottom by animateDpAsState(
            targetValue = if (chromeVisible) {
                maxOf(subBottomDp.dp, chromeClearance + 8.dp)
            } else {
                subBottomDp.dp
            },
            animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
            label = "subBottom"
        )
        val activeCues = subtitleTracks.getOrNull(activeTrack)?.second
        // derivedStateOf: the cue lookup re-runs per frame internally but
        // only invalidates readers when the cue itself changes.
        val currentCue by remember(activeCues) {
            derivedStateOf {
                activeCues?.firstOrNull {
                    positionState.longValue in it.startMs..it.endMs
                }
            }
        }
        // Local capture: smart cast does not apply to delegated properties.
        val cue = currentCue
        if (cue != null) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = subBottom, start = 16.dp, end = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val lines = when (subtitleMode) {
                    com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL ->
                        listOf(cue.text)
                    com.cjy.gallery.subtitle.SubtitleMode.CHINESE ->
                        listOf(cue.translated ?: cue.text)
                    com.cjy.gallery.subtitle.SubtitleMode.BILINGUAL ->
                        listOfNotNull(cue.translated, cue.text)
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

        // Bottom chrome (video mode owns the ONLY bottom bar; the viewer
        // suppresses its photo chrome for videos, Samsung-style).
        // Layout order top→bottom: time pill, frame scrubber, optional
        // "more" panel, action bar. Explicit heights + nav-bar insets keep
        // every element clear of its neighbours on any screen.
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
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val wide = maxWidth >= 720.dp
                val landscape = maxWidth > maxHeight
                val fontScale = LocalDensity.current.fontScale
                // Labels disappear (icons only) when they would collide:
                // large font scale or short landscape height.
                val showLabels = fontScale <= 1.3f && !landscape
                val labelAlpha by animateFloatAsState(
                    targetValue = if (scrubbing) 0f else 1f,
                    animationSpec = spring(
                        Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow
                    ),
                    label = "actionLabelAlpha"
                )
                val actionBarH by animateDpAsState(
                    targetValue = if (scrubbing || !showLabels) 52.dp else 64.dp,
                    animationSpec = spring(
                        Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow
                    ),
                    label = "actionBarH"
                )

                val speeds = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
                fun cycleSpeed() {
                    val idx = speeds.indexOf(speed).let { if (it < 0) 3 else it }
                    speed = speeds[(idx + 1) % speeds.size]
                    player.setPlaybackSpeed(speed)
                }
                fun captureFrame() {
                    val item = mediaItem ?: return
                    val pos = player.currentPosition
                    val enhanceActive =
                        enhanceMode != com.cjy.gallery.player.EnhanceMode.OFF &&
                            downgradeLevel < 2
                    scope.launch {
                        // With enhancement on, capture the enhanced frame
                        // straight from the player surface (PixelCopy);
                        // otherwise extract the original frame.
                        val saved = if (enhanceActive) {
                            captureEnhancedFrame(context, playerViewRef, item)
                                ?: com.cjy.gallery.data.MediaOps
                                    .captureFrame(context, item, pos)
                        } else {
                            com.cjy.gallery.data.MediaOps
                                .captureFrame(context, item, pos)
                        }
                        android.widget.Toast.makeText(
                            context,
                            if (saved != null) {
                                if (enhanceActive) "已保存当前帧（AI增强后）"
                                else "已保存当前帧"
                            } else "截取失败",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                        if (saved != null) onMediaSaved()
                    }
                }

                @Composable
                fun SubtitleButton(modifier: Modifier = Modifier) {
                    Box(modifier) {
                        VideoAction(
                            icon = Icons.Filled.Subtitles,
                            label = "字幕",
                            tint = if (activeTrack >= 0) Color(0xFF8AB4F8) else Color.White,
                            showLabel = showLabels && !scrubbing,
                            labelAlpha = labelAlpha
                        ) { showTrackMenu = true }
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
                                                subtitleTracks = subtitleTracks.toList()
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                Box(
                    Modifier.fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .windowInsetsPadding(WindowInsets.navigationBars),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        Modifier.widthIn(max = 720.dp).fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 6.dp, bottom = 8.dp)
                    ) {
                        // Time pill + frame scrubber (drag strip under the
                        // fixed center playhead; main view follows live)
                        FilmstripScrubber(
                            frames = filmFrames,
                            durationMs = durationMs,
                            positionState = positionState,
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

                        // Secondary actions panel (compact screens)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showMore && !wide,
                            enter = androidx.compose.animation.expandVertically() +
                                androidx.compose.animation.fadeIn(),
                            exit = androidx.compose.animation.shrinkVertically() +
                                androidx.compose.animation.fadeOut()
                        ) {
                            Row(
                                Modifier.fillMaxWidth().padding(top = 6.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black.copy(alpha = 0.35f))
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                    .height(56.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                VideoAction(
                                    icon = null,
                                    label = "倍速",
                                    textLabel = "${speed}x",
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { cycleSpeed() }
                                SubtitleButton(Modifier.weight(1f))
                                VideoAction(
                                    icon = Icons.Filled.Repeat,
                                    label = "循环",
                                    tint = if (looping) Color(0xFF8AB4F8) else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    looping = !looping
                                    player.repeatMode = if (looping) Player.REPEAT_MODE_ONE
                                    else Player.REPEAT_MODE_OFF
                                }
                                if (mediaItem != null) {
                                    VideoAction(
                                        icon = Icons.Filled.ContentCut,
                                        label = "剪辑",
                                        showLabel = showLabels && !scrubbing,
                                        labelAlpha = labelAlpha,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        trimRange = 0f..1f
                                        showTrim = true
                                    }
                                }
                                VideoAction(
                                    icon = Icons.Filled.GridView,
                                    label = "选图",
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { onOpenMediaStrip() }
                                VideoAction(
                                    icon = Icons.Filled.Info,
                                    label = "详情",
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { onShowDetails() }
                                VideoAction(
                                    icon = null,
                                    label = "AI增强",
                                    textLabel = "AI",
                                    tint = if (enhanceMode !=
                                        com.cjy.gallery.player.EnhanceMode.OFF
                                    ) Color(0xFF8AB4F8) else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { showEnhancePanel = !showEnhancePanel }
                            }
                        }

                        // AI enhancement panel
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showEnhancePanel,
                            enter = androidx.compose.animation.expandVertically() +
                                androidx.compose.animation.fadeIn(),
                            exit = androidx.compose.animation.shrinkVertically() +
                                androidx.compose.animation.fadeOut()
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 6.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        "AI增强", color = Color.White,
                                        fontSize = 14.sp, fontWeight = FontWeight.Bold
                                    )
                                    com.cjy.gallery.player.EnhanceMode.entries.forEach { mode ->
                                        val selected = enhanceMode == mode
                                        Box(
                                            Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(
                                                    if (selected) Color(0xFF8AB4F8)
                                                    else Color.White.copy(alpha = 0.15f)
                                                )
                                                .clickable { setEnhanceMode(mode) }
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                mode.label,
                                                color = if (selected) Color.Black
                                                else Color.White,
                                                fontSize = 13.sp
                                            )
                                        }
                                    }
                                }
                                Text(
                                    buildString {
                                        append("当前：${enhanceMode.label}")
                                        if (enhanceMode !=
                                            com.cjy.gallery.player.EnhanceMode.OFF
                                        ) {
                                            if (outputW > 0) {
                                                append(" · 输出 ${outputW}×${outputH}")
                                            }
                                            if (videoW > 0) {
                                                append("（源 ${videoW}×${videoH}）")
                                            }
                                            when {
                                                downgradeLevel >= 2 ->
                                                    append(" · 已自动关闭（性能保护）")
                                                downgradeLevel == 1 ->
                                                    append(" · 仅锐化（性能保护）")
                                                videoH >= 1440 ->
                                                    append(" · 源已是高清，只做锐化色彩")
                                            }
                                        }
                                    },
                                    color = Color(0xFFB0BEC5), fontSize = 11.sp
                                )
                                if (enhanceMode !=
                                    com.cjy.gallery.player.EnhanceMode.OFF
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            "原画对比（左原画右增强）",
                                            color = Color.White, fontSize = 13.sp,
                                            modifier = Modifier.weight(1f)
                                        )
                                        androidx.compose.material3.Switch(
                                            checked = splitCompare,
                                            onCheckedChange = { splitCompare = it }
                                        )
                                    }
                                    if (splitCompare) {
                                        androidx.compose.material3.Slider(
                                            value = splitPos,
                                            onValueChange = { splitPos = it },
                                            valueRange = 0.05f..0.95f
                                        )
                                    }
                                    Text(
                                        "长按画面可临时看原画；增强开启时截帧保存增强后的画面。",
                                        color = Color(0xFFB0BEC5), fontSize = 11.sp
                                    )
                                }
                            }
                        }

                        // Primary action bar
                        Row(
                            Modifier.fillMaxWidth().height(actionBarH)
                                .animateContentSize(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (mediaItem != null) {
                                VideoAction(
                                    icon = Icons.Filled.PhotoCamera,
                                    label = "截帧",
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { captureFrame() }
                            }
                            VideoAction(
                                icon = if (isFavorite) Icons.Filled.Favorite
                                else Icons.Filled.FavoriteBorder,
                                label = "收藏",
                                tint = if (isFavorite) Color(0xFFFF4081) else Color.White,
                                showLabel = showLabels && !scrubbing,
                                labelAlpha = labelAlpha,
                                modifier = Modifier.weight(1f)
                            ) { onFavorite() }
                            VideoAction(
                                icon = if (muted) Icons.Filled.VolumeOff
                                else Icons.Filled.VolumeUp,
                                label = "静音",
                                tint = if (muted) Color(0xFF8AB4F8) else Color.White,
                                showLabel = showLabels && !scrubbing,
                                labelAlpha = labelAlpha,
                                modifier = Modifier.weight(1f)
                            ) {
                                muted = !muted
                                player.volume = if (muted) 0f else 1f
                            }
                            if (wide) {
                                VideoAction(
                                    icon = null,
                                    label = "倍速",
                                    textLabel = "${speed}x",
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { cycleSpeed() }
                                SubtitleButton(Modifier.weight(1f))
                                VideoAction(
                                    icon = Icons.Filled.Repeat,
                                    label = "循环",
                                    tint = if (looping) Color(0xFF8AB4F8) else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    looping = !looping
                                    player.repeatMode = if (looping) Player.REPEAT_MODE_ONE
                                    else Player.REPEAT_MODE_OFF
                                }
                                if (mediaItem != null) {
                                    VideoAction(
                                        icon = Icons.Filled.ContentCut,
                                        label = "剪辑",
                                        showLabel = showLabels && !scrubbing,
                                        labelAlpha = labelAlpha,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        trimRange = 0f..1f
                                        showTrim = true
                                    }
                                }
                                VideoAction(
                                    icon = Icons.Filled.GridView,
                                    label = "选图",
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { onOpenMediaStrip() }
                                VideoAction(
                                    icon = null,
                                    label = "AI增强",
                                    textLabel = "AI",
                                    tint = if (enhanceMode !=
                                        com.cjy.gallery.player.EnhanceMode.OFF
                                    ) Color(0xFF8AB4F8) else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { showEnhancePanel = !showEnhancePanel }
                            }
                            VideoAction(
                                icon = Icons.Filled.Share,
                                label = "分享",
                                showLabel = showLabels && !scrubbing,
                                labelAlpha = labelAlpha,
                                modifier = Modifier.weight(1f)
                            ) { onShare() }
                            VideoAction(
                                icon = Icons.Filled.Delete,
                                label = "删除",
                                showLabel = showLabels && !scrubbing,
                                labelAlpha = labelAlpha,
                                modifier = Modifier.weight(1f)
                            ) { onDelete() }
                            VideoAction(
                                icon = Icons.Filled.Fullscreen,
                                label = "全屏",
                                showLabel = showLabels && !scrubbing,
                                labelAlpha = labelAlpha,
                                modifier = Modifier.weight(1f)
                            ) { onFullscreen() }
                            if (!wide) {
                                VideoAction(
                                    icon = Icons.Filled.MoreVert,
                                    label = "更多",
                                    tint = if (showMore) Color(0xFF8AB4F8) else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { showMore = !showMore }
                            }
                        }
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
 * One bottom-bar action: >=48dp touch target, icon (or text glyph for
 * speed) plus an optional label that fades out while scrubbing / at large
 * font scales so neighbours never collide.
 */
@Composable
/**
 * Captures the currently displayed (enhanced) frame from the player
 * surface via PixelCopy and saves it to the gallery. The surface holds
 * the letterboxed video, so the bitmap is cropped to the video area.
 */
private suspend fun captureEnhancedFrame(
    context: android.content.Context,
    playerView: PlayerView?,
    item: com.cjy.gallery.data.MediaItem
): android.net.Uri? {
    val surfaceView = playerView?.videoSurfaceView as? android.view.SurfaceView
        ?: return null
    if (surfaceView.width <= 0 || surfaceView.height <= 0) return null
    val bitmap = android.graphics.Bitmap.createBitmap(
        surfaceView.width, surfaceView.height, android.graphics.Bitmap.Config.ARGB_8888
    )
    val ok = kotlinx.coroutines.suspendCancellableCoroutine { cont ->
        try {
            android.view.PixelCopy.request(
                surfaceView, bitmap,
                { result ->
                    if (cont.isActive) {
                        cont.resumeWith(
                            Result.success(result == android.view.PixelCopy.SUCCESS)
                        )
                    }
                },
                android.os.Handler(android.os.Looper.getMainLooper())
            )
        } catch (e: Exception) {
            if (cont.isActive) cont.resumeWith(Result.success(false))
        }
    }
    if (!ok) return null
    // Crop letterbox bars: compare surface aspect with video aspect.
    val cropped = run {
        val vw = item.width
        val vh = item.height
        if (vw <= 0 || vh <= 0) bitmap
        else {
            val surfaceAspect = surfaceView.width.toFloat() / surfaceView.height
            val videoAspect = vw.toFloat() / vh
            if (kotlin.math.abs(surfaceAspect - videoAspect) < 0.01f) bitmap
            else if (surfaceAspect > videoAspect) {
                val w = (surfaceView.height * videoAspect).toInt().coerceAtLeast(1)
                val x = (surfaceView.width - w) / 2
                android.graphics.Bitmap.createBitmap(bitmap, x, 0, w, surfaceView.height)
            } else {
                val h = (surfaceView.width / videoAspect).toInt().coerceAtLeast(1)
                val y = (surfaceView.height - h) / 2
                android.graphics.Bitmap.createBitmap(bitmap, 0, y, surfaceView.width, h)
            }
        }
    }
    return com.cjy.gallery.data.MediaOps.saveBitmapCopy(
        context, cropped, item.name.substringBeforeLast('.') + "_frame_ai"
    )
}

private fun VideoAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector?,
    label: String,
    tint: Color = Color.White,
    textLabel: String? = null,
    showLabel: Boolean = true,
    labelAlpha: Float = 1f,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 2.dp, vertical = 2.dp)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(24.dp))
        } else {
            Text(
                textLabel ?: label,
                color = tint,
                fontSize = 14.sp,
                maxLines = 1,
                modifier = Modifier.height(24.dp)
            )
        }
        if (showLabel) {
            Text(
                label,
                color = Color.White.copy(alpha = labelAlpha),
                fontSize = 11.sp,
                maxLines = 1
            )
        }
    }
}

/**
 * Samsung Gallery-style filmstrip scrubber.
 *
 * A strip of real frame thumbnails sits at the bottom; a fixed center
 * playhead marks the position. Dragging moves the strip under the playhead
 * and the main view follows live. During playback the strip glides
 * continuously: its offset is driven from the player position every
 * display frame (fractional cell offsets via LazyListState.scrollToItem),
 * never in per-index or per-tick steps. A time pill above the strip center
 * shows "current / total" with the pause/play button inside; the pill
 * text recomposes only when the displayed second changes.
 */
@Composable
private fun FilmstripScrubber(
    frames: List<Bitmap?>,
    durationMs: Long,
    positionState: State<Long>,
    isPlaying: Boolean,
    onScrubStart: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubEnd: (Long) -> Unit,
    onTogglePlay: () -> Unit
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val cellW = 54.dp
    val spacing = 2.dp
    var scrubbing by remember { mutableStateOf(false) }
    var dragEnded by remember { mutableStateOf(false) }
    // The strip grows while scrubbing for a bigger grab target / preview.
    val cellH by animateDpAsState(
        targetValue = if (scrubbing) 68.dp else 56.dp,
        animationSpec = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow),
        label = "scrubCellH"
    )
    val displayTimeState = remember { mutableLongStateOf(positionState.value) }
    var lastSeekAt by remember { mutableLongStateOf(0L) }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val viewportW = maxWidth
        val cellPx = with(density) { (cellW + spacing).toPx() }
        val count = frames.size.coerceAtLeast(1)
        val totalPx = ((count - 1) * cellPx).coerceAtLeast(1f)
        val sidePad = ((viewportW - cellW) / 2).coerceAtLeast(0.dp)

        fun timeForPx(px: Float): Long =
            if (durationMs <= 0) 0L
            else (durationMs * (px / totalPx)).toLong().coerceIn(0, durationMs)

        fun currentPx(): Float =
            listState.firstVisibleItemIndex * cellPx +
                listState.firstVisibleItemScrollOffset

        // User drags only (DragInteraction distinguishes them from the
        // programmatic per-frame glide below).
        LaunchedEffect(listState) {
            listState.interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is DragInteraction.Start -> {
                        dragEnded = false
                        if (!scrubbing) {
                            scrubbing = true
                            onScrubStart()
                        }
                    }
                    is DragInteraction.Stop, is DragInteraction.Cancel -> {
                        dragEnded = true
                    }
                }
            }
        }
        // Scrub ends once the fling settles after the finger lifts.
        LaunchedEffect(listState) {
            snapshotFlow { listState.isScrollInProgress }.collect { inProgress ->
                if (!inProgress && scrubbing && dragEnded) {
                    scrubbing = false
                    dragEnded = false
                    onScrubEnd(timeForPx(currentPx()))
                }
            }
        }
        // While scrubbing: strip position -> time. The strip itself moves
        // with the finger unthrottled; only player seeks are throttled.
        LaunchedEffect(listState, durationMs, count) {
            snapshotFlow {
                listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            }.collect { (idx, off) ->
                if (scrubbing) {
                    val t = timeForPx(idx * cellPx + off)
                    displayTimeState.longValue = t
                    val now = System.currentTimeMillis()
                    if (now - lastSeekAt >= 80) {
                        lastSeekAt = now
                        onScrub(t)
                    }
                }
            }
        }
        // Playback glide: every display frame, position the strip at the
        // fractional pixel offset for the current playback time. No
        // animation, no steps — the strip moves a fraction of a pixel
        // per frame at 120Hz.
        LaunchedEffect(durationMs, count) {
            while (true) {
                withFrameMillis { }
                if (!scrubbing && !listState.isScrollInProgress &&
                    durationMs > 0 && count > 1
                ) {
                    val pos = positionState.value.coerceIn(0, durationMs)
                    displayTimeState.longValue = pos
                    val px = totalPx * pos / durationMs
                    val idx = (px / cellPx).toInt().coerceIn(0, count - 1)
                    val off = (px - idx * cellPx).roundToInt()
                    listState.scrollToItem(idx, off)
                }
            }
        }

        Column(Modifier.fillMaxWidth()) {
            // Time pill (pause button + current / total), centered above
            // the strip with its own reserved 40dp row — it can never sit
            // on top of the frames. Whole pill toggles play/pause. The
            // text reads a per-second derived state, so it recomposes
            // once per second, not per frame.
            val pillSec by remember {
                derivedStateOf { displayTimeState.longValue / 1000 }
            }
            Row(
                Modifier.fillMaxWidth().height(40.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black.copy(alpha = 0.65f))
                        .clickable { onTogglePlay() }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (isPlaying) "暂停" else "播放",
                        tint = Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "${formatTime(pillSec * 1000)} / ${formatTime(durationMs)}",
                        color = Color.White,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.height(6.dp))

            Box(Modifier.fillMaxWidth().height(cellH + 8.dp)) {
                LazyRow(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        horizontal = sidePad
                    ),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (frames.isEmpty()) {
                        // Placeholder cells while frames extract
                        items(12) {
                            Box(
                                Modifier.size(cellW, cellH)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.DarkGray)
                            )
                        }
                    } else {
                        items(frames.size) { idx ->
                            val bmp = frames[idx]
                            Box(
                                Modifier.size(cellW, cellH)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color.DarkGray)
                                    .pointerInput(idx) {
                                        detectTapGestures {
                                            scope.launch {
                                                scrubbing = true
                                                listState.animateScrollToItem(idx)
                                                scrubbing = false
                                                onScrubEnd(timeForPx(idx * cellPx))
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
                    // Batch UI updates: emitting per frame recomposes the
                    // strip ~100 times during extraction.
                    if (i % 6 == 5) onUpdate(frames.toList())
                }
            }
        } catch (e: Exception) {
            // Filmstrip is best-effort; playback works without it
        } finally {
            runCatching { retriever.release() }
        }
        onUpdate(frames.toList())
    }
}

/**
 * Extract 1s-spaced fine frames in a ±30s window around [centerMs] for
 * precise scrub previews on long videos. Disk-cached per second under
 * cacheDir/finefilm/<keyHash>/s<sec>.jpg; results are emitted in batches
 * keyed by whole second. Best-effort: failures leave the coarse strip
 * preview in place.
 */
private suspend fun loadFineWindow(
    context: android.content.Context,
    uri: Uri,
    headers: Map<String, String>,
    cacheKey: String,
    durationMs: Long,
    centerMs: Long,
    onLoaded: (Map<Int, Bitmap>) -> Unit
) {
    val centerSec = (centerMs / 1000).toInt()
    val maxSec = (durationMs / 1000).toInt()
    val from = (centerSec - 30).coerceAtLeast(0)
    val to = (centerSec + 30).coerceAtMost(maxSec)
    if (to < from) return
    withContext(Dispatchers.IO) {
        val dir = java.io.File(
            context.cacheDir,
            "finefilm/${cacheKey.hashCode().toString(16)}"
        ).apply { mkdirs() }
        val result = mutableMapOf<Int, Bitmap>()
        for (s in from..to) {
            val f = java.io.File(dir, "s$s.jpg")
            if (f.exists() && f.length() > 0) {
                android.graphics.BitmapFactory.decodeFile(f.absolutePath)
                    ?.let { result[s] = it }
            }
        }
        if (result.isNotEmpty()) onLoaded(result.toMap())
        val missing = (from..to).filter { it !in result }
        if (missing.isEmpty()) return@withContext

        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme == "http" || uri.scheme == "https") {
                retriever.setDataSource(uri.toString(), headers)
            } else {
                retriever.setDataSource(context, uri)
            }
            for (s in missing) {
                val bmp = try {
                    retriever.getScaledFrameAtTime(
                        s * 1_000_000L,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        480, 480
                    )
                } catch (e: Exception) {
                    null
                }
                if (bmp != null) {
                    result[s] = bmp
                    runCatching {
                        java.io.FileOutputStream(java.io.File(dir, "s$s.jpg")).use {
                            bmp.compress(Bitmap.CompressFormat.JPEG, 80, it)
                        }
                    }
                    if (result.size % 10 == 0) onLoaded(result.toMap())
                }
            }
            onLoaded(result.toMap())
        } catch (e: Exception) {
            // Fine frames are best-effort
        } finally {
            runCatching { retriever.release() }
        }
    }
}
