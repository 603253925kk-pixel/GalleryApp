package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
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
import androidx.compose.runtime.rememberUpdatedState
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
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

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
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
    onPlaybackError: ((String) -> Unit)? = null,
    // Start playback at this position (dialogue-search jump, bookmarks).
    startPositionMs: Long = 0L,
    // Called on ExoPlayer error when the libmpv fallback engine should
    // take over (caller swaps in MpvPlayer). Null = show error UI.
    onUseFallbackEngine: (() -> Unit)? = null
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
                } else if (uri.toString().contains(".mpd", ignoreCase = true)) {
                    itemBuilder.setMimeType(
                        androidx.media3.common.MimeTypes.APPLICATION_MPD
                    )
                }
                setMediaItem(itemBuilder.build())
                prepare()
                if (startPositionMs > 0) seekTo(startPositionMs)
                playWhenReady = autoPlay
            }
    }

    // All per-video state is keyed by uri so switching videos in the same
    // composition slot never leaks duration/frames/downgrade state (M5).
    var isPlaying by remember(uri) { mutableStateOf(autoPlay) }
    var playerError by remember(uri) { mutableStateOf<String?>(null) }
    var durationMs by remember(uri) { mutableLongStateOf(0L) }
    // Playback position lives in a stable holder updated every display
    // frame. Only leaf readers (strip offset, time pill, subtitle cue via
    // derivedStateOf) subscribe to it, so the chrome does not recompose
    // per frame.
    val positionState = remember(uri) { mutableLongStateOf(0L) }
    var muted by remember { mutableStateOf(false) }
    var speed by remember { mutableFloatStateOf(1f) }
    var looping by remember { mutableStateOf(false) }
    var showTrim by remember(uri) { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }

    // ---- AI enhancement (realtime GL pipeline) ----
    val enhanceParams = remember { com.cjy.gallery.player.EnhanceParams() }
    // Single reused GlEffect instance (M1): a fresh EnhanceEffect per
    // apply forced Media3 to rebuild the whole GL pipeline.
    val enhanceEffect = remember {
        com.cjy.gallery.player.EnhanceEffect(enhanceParams)
    }
    var enhanceMode by remember {
        mutableStateOf(com.cjy.gallery.data.GalleryPrefs.enhanceMode(context))
    }
    var showEnhancePanel by remember { mutableStateOf(false) }
    var splitCompare by remember { mutableStateOf(false) }
    var splitPos by remember { mutableFloatStateOf(0.5f) }
    var videoW by remember(uri) { mutableIntStateOf(0) }
    var videoH by remember(uri) { mutableIntStateOf(0) }
    var videoRotation by remember(uri) { mutableIntStateOf(0) }
    var videoPar by remember(uri) { mutableFloatStateOf(1f) }
    var isHdr by remember(uri) { mutableStateOf(false) }
    var outputW by remember(uri) { mutableIntStateOf(0) }
    var outputH by remember(uri) { mutableIntStateOf(0) }
    // Performance guard: 0 = full, 1 = sharpen-only (no upscale), 2 = off.
    var downgradeLevel by remember(uri) { mutableIntStateOf(0) }
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    // Signature of the last applied effect list; identical re-applies are
    // skipped so the GL pipeline is not rebuilt (M1 black flash).
    var lastEffectKey by remember(uri) { mutableStateOf<String?>(null) }
    // Frame-drop guard bookkeeping (H2). All written on the main thread
    // (player listener callbacks + tickers) except the dropped-frame
    // counter, which the analytics callback increments atomically.
    var playbackStartMs by remember(uri) { mutableLongStateOf(0L) }
    var lastSeekMs by remember(uri) { mutableLongStateOf(0L) }
    var thermalStatus by remember(uri) { mutableIntStateOf(0) }
    var extractionCount by remember(uri) { mutableIntStateOf(0) }
    val droppedCounter = remember(uri) {
        java.util.concurrent.atomic.AtomicInteger(0)
    }

    fun detectHdr(): Boolean {
        val format = player.videoFormat ?: return false
        val transfer = format.colorInfo?.colorTransfer
        if (transfer == androidx.media3.common.C.COLOR_TRANSFER_ST2084 ||
            transfer == androidx.media3.common.C.COLOR_TRANSFER_HLG
        ) return true
        val mime = format.sampleMimeType ?: format.codecs ?: ""
        return mime.contains("dolby-vision", ignoreCase = true) ||
            mime.contains("dvhe", ignoreCase = true) ||
            mime.contains("dvh1", ignoreCase = true)
    }

    fun applyEnhance() {
        val mode = if (downgradeLevel >= 2) {
            com.cjy.gallery.player.EnhanceMode.OFF
        } else enhanceMode
        enhanceParams.applyMode(mode)
        enhanceParams.split =
            if (splitCompare && mode != com.cjy.gallery.player.EnhanceMode.OFF) {
                splitPos
            } else -1f
        // HDR: skip enhancement entirely so the SDR shader can never
        // crush PQ/HLG highlights (M3). The shader also has an HDR-safe
        // branch as a second line of defense.
        if (mode == com.cjy.gallery.player.EnhanceMode.OFF || isHdr) {
            val key = if (isHdr) "HDR_SKIP" else "OFF"
            if (lastEffectKey != key) {
                lastEffectKey = key
                player.setVideoEffects(emptyList())
            }
            outputW = videoW
            outputH = videoH
            enhanceParams.splitVideoLeft = 0f
            enhanceParams.splitVideoWidth = 1f
            return
        }
        // Wait for the first non-zero video size before touching the GL
        // pipeline (M1): applying at size 0 and again at first size
        // rebuilt the pipeline twice and flashed black at start.
        if (videoW <= 0 || videoH <= 0) return
        val viewW = playerViewRef?.width ?: 0
        val viewH = playerViewRef?.height ?: 0
        val out = if (downgradeLevel >= 1) null
        else com.cjy.gallery.player.enhanceOutputSize(
            videoW, videoH, videoRotation, videoPar, viewW, viewH
        )
        // Split-compare geometry (L17): Presentation SCALE_TO_FIT may pad
        // the output frame; express the visible video rect so the shader
        // can place the split line on the video, not the padded frame.
        if (out != null) {
            val par = if (videoPar > 0f) videoPar else 1f
            var dispW = videoW * par
            var dispH = videoH.toFloat()
            val rot = ((videoRotation % 360) + 360) % 360
            if (rot == 90 || rot == 270) {
                val tmp = dispW; dispW = dispH; dispH = tmp
            }
            val videoAspect = dispW / dispH.coerceAtLeast(1f)
            val outAspect = out.first.toFloat() / out.second.coerceAtLeast(1)
            if (outAspect > videoAspect) {
                val widthRatio = videoAspect / outAspect
                enhanceParams.splitVideoLeft = (1f - widthRatio) / 2f
                enhanceParams.splitVideoWidth = widthRatio
            } else {
                enhanceParams.splitVideoLeft = 0f
                enhanceParams.splitVideoWidth = 1f
            }
            outputW = out.first
            outputH = out.second
        } else {
            enhanceParams.splitVideoLeft = 0f
            enhanceParams.splitVideoWidth = 1f
            outputW = videoW
            outputH = videoH
        }
        val key = "$mode|$downgradeLevel|${out?.first}x${out?.second}"
        if (lastEffectKey == key) return
        lastEffectKey = key
        val effects = mutableListOf<androidx.media3.common.Effect>()
        // Upscale FIRST, sharpen at output resolution (2026-12-15 fix):
        // sharpening at source res then bilinear-upscaling measured
        // edge-energy 1.00x (no visible change); sharpening after the
        // upscale measures ~1.46x at BALANCED. The shader is 13 taps —
        // still cheap at <=1440p on the W25 GPU; the drop guard falls
        // back to source-res sharpen-only (level 1) if needed.
        if (out != null) {
            effects += androidx.media3.effect.Presentation.createForWidthAndHeight(
                out.first, out.second,
                androidx.media3.effect.Presentation.LAYOUT_SCALE_TO_FIT
            )
        }
        effects += enhanceEffect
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

    fun upgradeEnhance() {
        if (downgradeLevel <= 0) return
        downgradeLevel--
        applyEnhance()
        android.widget.Toast.makeText(
            context,
            if (downgradeLevel == 0) "AI增强已恢复全开（播放流畅）"
            else "AI增强已升档（播放流畅）",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }
    var trimRange by remember(uri) { mutableStateOf(0f..1f) }
    var trimming by remember(uri) { mutableStateOf(false) }
    var trimProgress by remember(uri) { mutableFloatStateOf(0f) }

    // Scrub state
    var scrubbing by remember(uri) { mutableStateOf(false) }
    var wasPlayingBeforeScrub by remember(uri) { mutableStateOf(false) }

    // ---- Playback advanced: AB loop, bookmarks, chapters, cast, PiP ----
    var abA by remember(uri) { mutableStateOf<Long?>(null) }
    var abB by remember(uri) { mutableStateOf<Long?>(null) }
    var showBookmarks by remember(uri) { mutableStateOf(false) }
    var bookmarks by remember(uri) {
        mutableStateOf(com.cjy.gallery.data.Bookmarks.list(context, cacheKey))
    }
    var bookmarkNoteDraft by remember(uri) { mutableStateOf("") }
    var showChapters by remember(uri) { mutableStateOf(false) }
    var chapters by remember(uri) {
        mutableStateOf<List<com.cjy.gallery.data.Chapters.Chapter>>(emptyList())
    }
    var chaptersLoading by remember(uri) { mutableStateOf(false) }
    var showCast by remember(uri) { mutableStateOf(false) }
    var isInPip by remember { mutableStateOf(false) }
    var boost2x by remember { mutableStateOf(false) }
    var speedBeforeBoost by remember { mutableFloatStateOf(1f) }

    // ---- Subtitle state ----
    var subtitleTracks by remember(uri) {
        mutableStateOf<List<Pair<String, List<com.cjy.gallery.subtitle.SubtitleCue>>>>(emptyList())
    }
    var activeTrack by remember(uri) { mutableIntStateOf(-1) } // -1 = off
    var subtitleMode by remember {
        mutableStateOf(com.cjy.gallery.subtitle.SubtitleTranslator.subtitleMode(context))
    }
    // Background subtitle generation (WorkManager queue): the sheet is
    // dismissible, generation continues while watching/switching/leaving.
    var showGenSheet by remember(uri) { mutableStateOf(false) }
    val genQueue by com.cjy.gallery.subtitle.SubtitleGenQueue.state
        .collectAsState()
    val genState = genQueue.firstOrNull { it.item.cacheKey == cacheKey && it.active }
        ?: genQueue.firstOrNull { it.item.cacheKey == cacheKey }
    var genAttached by remember(uri) { mutableStateOf(false) }
    var showTrackMenu by remember(uri) { mutableStateOf(false) }
    // Cue list sheet opened from the subtitle dropdown menu (the
    // side-panel tab alone was undiscoverable — 2026-12-21 field
    // report: user opened the 字幕 menu and found no list).
    var showCueSheet by remember(uri) { mutableStateOf(false) }
    var showDeleteSubDialog by remember(uri) { mutableStateOf(false) }
    var subtitleError by remember(uri) { mutableStateOf<String?>(null) }
    val subPrefs = remember {
        context.getSharedPreferences("subtitle_settings", android.content.Context.MODE_PRIVATE)
    }
    val subFontSize = subPrefs.getFloat("font_size", 18f)
    val subBgAlpha = subPrefs.getFloat("bg_alpha", 0.55f)
    val subBottomDp = subPrefs.getFloat("bottom_dp", 110f)
    // Per-video subtitle timing offset (persisted), applied as
    // position - offset when looking up the active cue.
    var subOffsetMs by remember(uri) {
        mutableLongStateOf(subPrefs.getLong("offset_$cacheKey", 0L))
    }
    fun setSubOffset(ms: Long) {
        subOffsetMs = ms.coerceIn(-30_000L, 30_000L)
        subPrefs.edit().putLong("offset_$cacheKey", subOffsetMs).apply()
    }
    // Embedded text tracks (ExoPlayer): when active, cues come from
    // Player.Listener.onCues instead of parsed subtitle files.
    var embeddedActive by remember(uri) { mutableStateOf(false) }
    var embeddedCueTexts by remember(uri) { mutableStateOf<List<String>>(emptyList()) }
    var embeddedTracks by remember(uri) {
        mutableStateOf<List<Pair<String, androidx.media3.common.Tracks.Group>>>(emptyList())
    }
    val srtExportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument(
            "application/x-subrip"
        )
    ) { target ->
        if (target != null) {
            val cues = subtitleTracks.getOrNull(activeTrack)?.second
            if (cues != null) {
                scope.launch {
                    val ok = withContext(Dispatchers.IO) {
                        runCatching {
                            val srt = com.cjy.gallery.subtitle.SubtitleParser.cuesToSrt(
                                cues,
                                useTranslated = subtitleMode !=
                                    com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL
                            )
                            context.contentResolver.openOutputStream(target)?.use {
                                it.write(srt.toByteArray(Charsets.UTF_8))
                            } ?: error("open failed")
                            true
                        }.getOrDefault(false)
                    }
                    android.widget.Toast.makeText(
                        context,
                        if (ok) "字幕已导出" else "字幕导出失败",
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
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
            // Generated-subtitle cache is per model tier; scan every
            // tier (selected first) so subtitles generated by an
            // older/other model still load instead of looking lost.
            val model = com.cjy.gallery.subtitle.ModelManager.selectedModel(context)
            val tiers = listOf(model) +
                com.cjy.gallery.subtitle.AsrModel.entries.filter { it != model }
            for (tier in tiers) {
                val cache = com.cjy.gallery.subtitle.Transcriber
                    .cacheFile(context, cacheKey, tier)
                if (!cache.exists()) continue
                val cues = com.cjy.gallery.subtitle.SubtitleParser
                    .cuesFromJson(cache.readText())
                if (cues.isNotEmpty()) {
                    tracks.add("自动字幕" to cues)
                    break
                }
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
        // Enqueue into the background worker; the progress sheet can be
        // dismissed and generation keeps going (also across videos).
        com.cjy.gallery.subtitle.SubtitleGenQueue.enqueue(
            context,
            com.cjy.gallery.subtitle.SubtitleGenQueue.GenItem(
                cacheKey = cacheKey,
                uri = uri.toString(),
                name = displayName,
                modelId = model.id,
                translate = subtitleMode !=
                    com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL,
                durationMs = durationMs
            )
        )
        genAttached = false
        showGenSheet = true
    }

    // Track whose cues the tap-to-seek list shows: the active one,
    // or the first loaded track when subtitles are toggled off
    // (tapping a line then also switches that track on). Without
    // the fallback the list claimed "暂无字幕" while tracks existed.
    val listTrackIdx = when {
        activeTrack in subtitleTracks.indices -> activeTrack
        subtitleTracks.isNotEmpty() -> 0
        else -> -1
    }
    // Fine-sentence cues for the tap-to-seek list (2026-12-21):
    // long ASR cues are split at punctuation so list jumps land
    // on the sentence the user tapped, not 30s earlier.
    val listCuesRaw = subtitleTracks.getOrNull(listTrackIdx)?.second
    val fineListCues = remember(listCuesRaw) {
        listCuesRaw?.let {
            com.cjy.gallery.subtitle.SubtitleParser.splitFineCues(it)
        }
    }

    fun deleteGeneratedSubtitles() {
        // Stop a queued/running generation for this video first,
        // or the worker would write the cache right back.
        com.cjy.gallery.subtitle.SubtitleGenQueue.cancel(context, cacheKey)
        scope.launch {
            val deleted = withContext(Dispatchers.IO) {
                com.cjy.gallery.subtitle.Transcriber
                    .deleteCachedSubtitles(context, cacheKey)
            }
            val removedIdx = subtitleTracks.indexOfFirst { it.first == "自动字幕" }
            if (removedIdx >= 0) {
                subtitleTracks = subtitleTracks.filterIndexed { i, _ -> i != removedIdx }
                activeTrack = when {
                    activeTrack == removedIdx -> -1
                    activeTrack > removedIdx -> activeTrack - 1
                    else -> activeTrack
                }
            }
            // Keep a stale finished queue item from re-attaching
            // (or erroring on) the just-deleted cache.
            genAttached = true
            android.widget.Toast.makeText(
                context,
                if (deleted > 0) "字幕已删除，可重新生成" else "没有可删除的生成字幕",
                android.widget.Toast.LENGTH_SHORT
            ).show()
        }
    }

    // When the background job for this video finishes, attach the fresh
    // subtitles immediately (if the video is still open) and toast.
    LaunchedEffect(genState?.done, genState?.error) {
        val st = genState ?: return@LaunchedEffect
        if (st.done && !genAttached) {
            genAttached = true
            val model = com.cjy.gallery.subtitle.ModelManager.selectedModel(context)
            val cues = withContext(Dispatchers.IO) {
                runCatching {
                    val cache = com.cjy.gallery.subtitle.Transcriber
                        .cacheFile(context, cacheKey, model)
                    if (cache.exists()) {
                        com.cjy.gallery.subtitle.SubtitleParser
                            .cuesFromJson(cache.readText())
                    } else emptyList()
                }.getOrDefault(emptyList())
            }
            if (cues.isNotEmpty()) {
                subtitleTracks = subtitleTracks.filter { it.first != "自动字幕" } +
                    ("自动字幕" to cues)
                activeTrack = subtitleTracks.size - 1
                android.widget.Toast.makeText(
                    context, "字幕已生成", android.widget.Toast.LENGTH_SHORT
                ).show()
            } else {
                // Build-87: a finished job with zero cues used to
                // close silently — the user just saw no subtitles
                // and no reason. Say why.
                subtitleError = "没识别到语音：这条视频可能没有说话，或声音太小。可以换个模型再试"
            }
        }
        if (st.error != null && showGenSheet) {
            subtitleError = st.error
            showGenSheet = false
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
                    if (playbackStartMs == 0L) {
                        playbackStartMs = System.currentTimeMillis()
                    }
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int
            ) {
                // Seek flushes drop frames; the drop guard ignores the
                // 2s after any seek (H2).
                if (reason == Player.DISCONTINUITY_REASON_SEEK ||
                    reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT
                ) {
                    lastSeekMs = System.currentTimeMillis()
                }
            }

            override fun onCues(cueGroup: androidx.media3.common.text.CueGroup) {
                // Embedded subtitle cues (only shown when an embedded
                // track is the active subtitle source).
                embeddedCueTexts = cueGroup.cues.mapNotNull { it.text?.toString() }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                embeddedTracks = tracks.groups
                    .filter { it.type == androidx.media3.common.C.TRACK_TYPE_TEXT }
                    .map { group ->
                        val fmt = group.getTrackFormat(0)
                        val label = listOfNotNull(fmt.label, fmt.language)
                            .joinToString(" · ").ifEmpty { "内嵌字幕" }
                        "内嵌字幕($label)" to group
                    }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                com.cjy.gallery.data.PlaybackLog.error(
                    context, displayName, "ExoPlayer",
                    "${error.errorCodeName} · ${error.message ?: ""}"
                )
                // ExoPlayer cannot handle this file: hand over to the
                // libmpv fallback engine when the caller supports it.
                if (onUseFallbackEngine != null &&
                    com.cjy.gallery.player.MpvEngine.libraryLoaded
                ) {
                    com.cjy.gallery.data.PlaybackLog.record(
                        context, displayName, "fallback",
                        "ExoPlayer 失败（${error.errorCodeName}），切换 libmpv"
                    )
                    onUseFallbackEngine.invoke()
                    return
                }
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

    // AI enhancement wiring: track source size/rotation/HDR, apply
    // effects once the size is known, and count dropped frames for the
    // guard ticker below. No applyEnhance() at setup time (M1): the
    // first non-zero video size triggers the single initial apply.
    DisposableEffect(player) {
        val sizeListener = object : Player.Listener {
            override fun onVideoSizeChanged(size: androidx.media3.common.VideoSize) {
                if (size.width > 0 && size.height > 0) {
                    videoW = size.width
                    videoH = size.height
                    videoRotation = size.unappliedRotationDegrees
                    videoPar = size.pixelWidthHeightRatio
                    isHdr = detectHdr()
                    applyEnhance()
                }
            }
        }
        val analytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onDroppedVideoFrames(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                droppedFrames: Int,
                elapsedMs: Long
            ) {
                // Only accumulate here; the 5s ticker evaluates windows
                // (so clean windows are observed too, H2).
                droppedCounter.addAndGet(droppedFrames)
            }

            override fun onVideoInputFormatChanged(
                eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                format: androidx.media3.common.Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?
            ) {
                val hdr = detectHdr()
                if (hdr != isHdr) {
                    isHdr = hdr
                    applyEnhance()
                }
            }
        }
        player.addListener(sizeListener)
        player.addAnalyticsListener(analytics)
        onDispose {
            player.removeListener(sizeListener)
            player.removeAnalyticsListener(analytics)
        }
    }

    // Frame-drop guard (H2): 5s windows, but a window only counts when
    // playback is past the 10s start grace, no seek in the last 2s, no
    // filmstrip/fine extraction running, and not scrubbing. Three
    // consecutive bad windows downgrade one level; 30s of clean playback
    // steps back up one level (unless thermally throttled).
    LaunchedEffect(player, uri) {
        var consecutiveBad = 0
        var cleanMs = 0L
        while (true) {
            kotlinx.coroutines.delay(5_000)
            val drops = droppedCounter.getAndSet(0)
            if (enhanceMode == com.cjy.gallery.player.EnhanceMode.OFF ||
                isHdr || !player.isPlaying
            ) {
                consecutiveBad = 0
                cleanMs = 0
                continue
            }
            val now = System.currentTimeMillis()
            val suppressed = playbackStartMs == 0L ||
                now - playbackStartMs < 10_000 ||
                now - lastSeekMs < 2_000 ||
                extractionCount > 0 ||
                scrubbing
            if (suppressed) {
                consecutiveBad = 0
                cleanMs = 0
                continue
            }
            if (drops > 30) {
                consecutiveBad++
                cleanMs = 0
                if (consecutiveBad >= 3) {
                    consecutiveBad = 0
                    downgradeEnhance("播放掉帧")
                }
            } else {
                consecutiveBad = 0
                cleanMs += 5_000
                val thermallyBlocked = android.os.Build.VERSION.SDK_INT >= 29 &&
                    thermalStatus >= android.os.PowerManager.THERMAL_STATUS_SEVERE
                if (cleanMs >= 30_000 && downgradeLevel > 0 && !thermallyBlocked) {
                    cleanMs = 0
                    upgradeEnhance()
                }
            }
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

    // Thermal guard: CRITICAL disables enhancement immediately (no
    // consecutive-window requirement); SEVERE drops to sharpen-only.
    // Recovery is left to the drop guard's clean-playback step-up, which
    // stays blocked while thermal status is SEVERE or worse.
    LaunchedEffect(player) {
        val pm = context.getSystemService(android.content.Context.POWER_SERVICE)
            as android.os.PowerManager
        while (true) {
            kotlinx.coroutines.delay(3_000)
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val status = pm.currentThermalStatus
                thermalStatus = status
                if (status >= android.os.PowerManager.THERMAL_STATUS_CRITICAL) {
                    if (enhanceMode != com.cjy.gallery.player.EnhanceMode.OFF &&
                        downgradeLevel < 2
                    ) {
                        downgradeLevel = 2
                        applyEnhance()
                        android.widget.Toast.makeText(
                            context,
                            "AI增强已自动关闭（设备发热）",
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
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
                    // AB loop: jump back to A when B is reached.
                    val b = abB
                    val a = abA
                    if (a != null && b != null && b > a &&
                        positionState.longValue >= b
                    ) {
                        player.seekTo(a)
                        positionState.longValue = a
                    }
                }
                if (durationMs <= 0) durationMs = player.duration.coerceAtLeast(0)
            }
        }
    }

    // PiP: poll the activity's PiP state (no callback override in
    // MainActivity) and handle RemoteAction play/pause broadcasts.
    LaunchedEffect(player) {
        val activity = context as? android.app.Activity ?: return@LaunchedEffect
        while (true) {
            isInPip = activity.isInPictureInPictureMode
            delay(500)
        }
    }
    DisposableEffect(player) {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(
                ctx: android.content.Context?,
                intent: android.content.Intent?
            ) {
                when (intent?.getStringExtra("action")) {
                    "play" -> player.play()
                    "pause" -> player.pause()
                }
            }
        }
        val filter = android.content.IntentFilter("com.cjy.gallery.PIP_CONTROL")
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }
    fun enterPip() {
        val activity = context as? android.app.Activity ?: return
        if (android.os.Build.VERSION.SDK_INT < 26) return
        val w = if (videoW > 0) videoW else 16
        val h = if (videoH > 0) videoH else 9
        val ratio = android.util.Rational(w, h)
            .let {
                // PiP requires aspect ratio within 0.418..2.39.
                val f = it.toFloat()
                if (f < 0.42f || f > 2.39f) android.util.Rational(16, 9) else it
            }
        fun action(name: String, title: String, icon: Int): android.app.RemoteAction {
            val intent = android.content.Intent("com.cjy.gallery.PIP_CONTROL")
                .setPackage(context.packageName)
                .putExtra("action", name)
            val pi = android.app.PendingIntent.getBroadcast(
                context, name.hashCode(), intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or
                    android.app.PendingIntent.FLAG_IMMUTABLE
            )
            return android.app.RemoteAction(
                android.graphics.drawable.Icon.createWithResource(context, icon),
                title, title, pi
            )
        }
        val params = android.app.PictureInPictureParams.Builder()
            .setAspectRatio(ratio)
            .setActions(
                listOf(
                    action("play", "播放", android.R.drawable.ic_media_play),
                    action("pause", "暂停", android.R.drawable.ic_media_pause)
                )
            )
            .build()
        runCatching { activity.enterPictureInPictureMode(params) }
    }

    // Samsung-style filmstrip: extract frames progressively (disk-cached).
    // Keyed by uri only (L4): duration micro-updates from ExoPlayer must
    // not restart extraction and flash the strip; the effect waits for
    // the first positive duration instead.
    var filmFrames by remember(uri) { mutableStateOf<List<Bitmap?>>(emptyList()) }
    var scrubTimeMs by remember(uri) { mutableLongStateOf(0L) }
    var filmGen by remember(uri) { mutableIntStateOf(0) }
    LaunchedEffect(uri) {
        val dur = snapshotFlow { durationMs }.first { it > 0 }
        val gen = ++filmGen
        extractionCount++
        try {
            loadFilmstrip(
                context, uri, headers, cacheKey, dur,
                startFraction = if (dur > 0) {
                    positionState.longValue.toFloat() / dur
                } else 0f
            ) { frames ->
                if (gen == filmGen) filmFrames = frames
            }
        } finally {
            extractionCount--
        }
    }

    // Fine frames: 1s-spaced extraction in a ±30s window around the
    // scrub position, extracted ONLY while scrubbing (H3) — normal
    // playback must not continuously burn decoder/CPU on previews.
    // Jobs are serialized (cancel+join previous) and generation-guarded
    // so a stale job can never overwrite newer frames. Memory is capped
    // by a 32MB byte budget over a ±30s window; evicted bitmaps are
    // recycled (H4).
    var fineFrames by remember(uri) { mutableStateOf<Map<Int, Bitmap>>(emptyMap()) }
    var fineJob by remember(uri) { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    // Release strip/preview bitmaps promptly when leaving the
    // player instead of waiting for GC (~15MB filmstrip + up to
    // 32MB fine frames).
    DisposableEffect(uri) {
        onDispose {
            // Defer recycling briefly: on a fast video switch
            // the outgoing composition may still draw these
            // bitmaps for a frame or two, and drawing a
            // recycled bitmap crashes. 400ms later nothing
            // references them.
            val doomed = filmFrames.filterNotNull() + fineFrames.values
            android.os.Handler(android.os.Looper.getMainLooper())
                .postDelayed({ doomed.forEach { it.recycle() } }, 400)
        }
    }
    var fineGen by remember(uri) { mutableIntStateOf(0) }
    val fineBucket by remember(uri) {
        derivedStateOf { (scrubTimeMs / 15_000L).toInt() }
    }

    fun mergeFine(loaded: Map<Int, Bitmap>, centerMs: Long) {
        if (loaded.isEmpty()) return
        val centerSec = (centerMs / 1000).toInt()
        val merged = LinkedHashMap<Int, Bitmap>()
        merged.putAll(fineFrames)
        merged.putAll(loaded)
        val evicted = mutableListOf<Bitmap>()
        // Window cap: keep ±30s around the scrub center.
        val outOfWindow = merged.keys.filter { abs(it - centerSec) > 30 }
        outOfWindow.forEach { sec -> merged.remove(sec)?.let { evicted += it } }
        // Byte-budget cap (~32MB): evict farthest-from-center first.
        fun bytesOf(b: Bitmap): Long =
            runCatching { b.allocationByteCount.toLong() }
                .getOrElse { b.byteCount.toLong() }
        var totalBytes = merged.values.sumOf { bytesOf(it) }
        if (totalBytes > 32L * 1024 * 1024) {
            val byDistance = merged.keys.sortedByDescending { abs(it - centerSec) }
            for (sec in byDistance) {
                if (totalBytes <= 32L * 1024 * 1024) break
                val bmp = merged.remove(sec) ?: continue
                totalBytes -= bytesOf(bmp)
                evicted += bmp
            }
        }
        val newMap = merged.toMap()
        fineFrames = newMap
        val kept = newMap.values.toSet()
        val currentSec = (scrubTimeMs / 1000).toInt()
        evicted.forEach { bmp ->
            if (bmp !in kept && !bmp.isRecycled) {
                // Never recycle the frame the preview may still show.
                val stillShown = fineFrames[currentSec] === bmp
                if (!stillShown) bmp.recycle()
            }
        }
    }

    LaunchedEffect(scrubbing, fineBucket, uri) {
        if (!scrubbing) {
            fineJob?.cancel()
            return@LaunchedEffect
        }
        val dur = durationMs
        if (dur <= 0) return@LaunchedEffect
        val center = scrubTimeMs
        val gen = ++fineGen
        val prev = fineJob
        fineJob = scope.launch {
            // Serialize extraction: the previous job fully stops before
            // the new retriever opens (H3).
            prev?.cancel()
            prev?.join()
            extractionCount++
            try {
                loadFineWindow(context, uri, headers, cacheKey, dur, center) { loaded ->
                    if (gen == fineGen) mergeFine(loaded, center)
                }
            } finally {
                extractionCount--
            }
        }
    }

    // Background pre-extraction (scheme 4): after opening, walk the
    // whole film in 60s chunks filling the fine-frame disk cache, so
    // scrub previews hit cache instead of extracting live. Pauses
    // while scrubbing (the live window job owns the decoder then)
    // and paces itself inside loadFineWindow(diskOnly).
    LaunchedEffect(uri) {
        val dur = snapshotFlow { durationMs }.first { it > 0 }
        if (dur < 30_000L) return@LaunchedEffect
        kotlinx.coroutines.delay(2_000)
        prunePreviewCache(context, cacheKey)
        var center = 30_000L
        while (center < dur + 30_000L) {
            while (scrubbing) kotlinx.coroutines.delay(500)
            extractionCount++
            try {
                loadFineWindow(
                    context, uri, headers, cacheKey, dur, center,
                    diskOnly = true
                ) { }
            } finally {
                extractionCount--
            }
            center += 60_000L
        }
    }

    // Nearest extracted frame shown in the main view while scrubbing:
    // nearest fine (1s) frame when available, else the nearest non-null
    // coarse strip frame by index distance (L2 — never the first frame
    // just because the exact cell is still extracting).
    val scrubFrame: Bitmap? = if (scrubbing && durationMs > 0) {
        val sec = (scrubTimeMs / 1000).toInt()
        fineFrames[sec]
            ?: fineFrames.entries
                .filter { abs(it.key - sec) <= 5 }
                .minByOrNull { abs(it.key - sec) }?.value
            ?: if (filmFrames.isNotEmpty()) {
                val idx = ((scrubTimeMs.toFloat() / durationMs) * (filmFrames.size - 1))
                    .roundToInt().coerceIn(0, filmFrames.size - 1)
                filmFrames[idx] ?: run {
                    // Distance-limited fallback: a far-away frame (e.g.
                    // the black REC head frame while scrubbing minute
                    // 5) is worse than no preview at all.
                    var best: Bitmap? = null
                    var bestDist = Int.MAX_VALUE
                    filmFrames.forEachIndexed { i, bmp ->
                        if (bmp != null) {
                            val dist = abs(i - idx)
                            if (dist < bestDist) {
                                bestDist = dist
                                best = bmp
                            }
                        }
                    }
                    val cellMs = if (filmFrames.size > 1)
                        durationMs / (filmFrames.size - 1) else durationMs
                    if (bestDist != Int.MAX_VALUE &&
                        bestDist * cellMs <= 15_000L
                    ) best else null
                }
            } else null
    } else null

    // Foldable player layouts: inner screen adds a right side panel
    // (info / chapters / subtitles / AI), half-opened (flex) puts the
    // video on the top half and the full control deck below the hinge.
    // The player and every state holder above survive the switch —
    // only containers change, playback never resets.
    val fold = LocalFoldState.current
    BoxWithConstraints(modifier.background(Color.Black)) {
        val flex = fold.isTabletop
        val expandedPanel = !flex && maxWidth >= 720.dp
        val totalHeight = maxHeight

        @Composable
        fun BottomChrome() {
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
                // Playback-advanced actions shared by compact + wide bars.
                @Composable
                fun androidx.compose.foundation.layout.RowScope.AdvancedActions() {
                    VideoAction(
                        icon = Icons.Filled.List,
                        label = "章节",
                        showLabel = showLabels && !scrubbing,
                        labelAlpha = labelAlpha,
                        modifier = Modifier.weight(1f)
                    ) {
                        val item = mediaItem
                        if (item == null) {
                            android.widget.Toast.makeText(
                                context, "云端/网络视频暂不支持章节",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            showChapters = true
                            if (chapters.isEmpty() && !chaptersLoading) {
                                chaptersLoading = true
                                scope.launch {
                                    val cues = if (activeTrack in subtitleTracks.indices) {
                                        subtitleTracks[activeTrack].second
                                    } else emptyList()
                                    chapters = com.cjy.gallery.data.Chapters
                                        .compute(context, item, cues)
                                    chaptersLoading = false
                                }
                            }
                        }
                    }
                    VideoAction(
                        icon = Icons.Filled.Bookmark,
                        label = "书签",
                        tint = if (bookmarks.isNotEmpty()) MaterialTheme.colorScheme.primary
                        else Color.White,
                        showLabel = showLabels && !scrubbing,
                        labelAlpha = labelAlpha,
                        modifier = Modifier.weight(1f)
                    ) { showBookmarks = true }
                    VideoAction(
                        icon = Icons.Filled.RepeatOne,
                        label = when {
                            abA == null -> "AB循环"
                            abB == null -> "设B点"
                            else -> "AB开"
                        },
                        tint = if (abA != null) MaterialTheme.colorScheme.primary else Color.White,
                        showLabel = showLabels && !scrubbing,
                        labelAlpha = labelAlpha,
                        modifier = Modifier.weight(1f)
                    ) {
                        when {
                            abA == null -> abA = player.currentPosition
                            abB == null -> {
                                val pos = player.currentPosition
                                if (pos > (abA ?: 0L)) {
                                    abB = pos
                                    player.seekTo(abA ?: 0L)
                                } else {
                                    abA = pos
                                }
                            }
                            else -> {
                                abA = null
                                abB = null
                            }
                        }
                    }
                    VideoAction(
                        icon = Icons.Filled.Cast,
                        label = "投屏",
                        showLabel = showLabels && !scrubbing,
                        labelAlpha = labelAlpha,
                        modifier = Modifier.weight(1f)
                    ) {
                        if (mediaItem == null) {
                            android.widget.Toast.makeText(
                                context, "云端/网络视频暂不支持投屏",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            showCast = true
                        }
                    }
                    VideoAction(
                        icon = Icons.Filled.PictureInPictureAlt,
                        label = "小窗",
                        showLabel = showLabels && !scrubbing,
                        labelAlpha = labelAlpha,
                        modifier = Modifier.weight(1f)
                    ) { enterPip() }
                }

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
                            tint = if (activeTrack >= 0) MaterialTheme.colorScheme.primary else Color.White,
                            showLabel = showLabels && !scrubbing,
                            labelAlpha = labelAlpha
                        ) { showTrackMenu = true }
                        DropdownMenu(
                            expanded = showTrackMenu,
                            onDismissRequest = { showTrackMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("关闭字幕") },
                                onClick = {
                                    activeTrack = -1
                                    embeddedActive = false
                                    player.trackSelectionParameters =
                                        player.trackSelectionParameters.buildUpon()
                                            .setTrackTypeDisabled(
                                                androidx.media3.common.C.TRACK_TYPE_TEXT,
                                                true
                                            ).build()
                                    showTrackMenu = false
                                }
                            )
                            subtitleTracks.forEachIndexed { idx, (name, _) ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            if (idx == activeTrack && !embeddedActive) {
                                                "✓ $name"
                                            } else name
                                        )
                                    },
                                    onClick = {
                                        activeTrack = idx
                                        embeddedActive = false
                                        player.trackSelectionParameters =
                                            player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(
                                                    androidx.media3.common.C.TRACK_TYPE_TEXT,
                                                    true
                                                ).build()
                                        showTrackMenu = false
                                    }
                                )
                            }
                            embeddedTracks.forEach { (name, group) ->
                                DropdownMenuItem(
                                    text = { Text(if (embeddedActive) "✓ $name" else name) },
                                    onClick = {
                                        embeddedActive = true
                                        player.trackSelectionParameters =
                                            player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(
                                                    androidx.media3.common.C.TRACK_TYPE_TEXT,
                                                    false
                                                )
                                                .setOverrideForType(
                                                    androidx.media3.common.TrackSelectionOverride(
                                                        group.mediaTrackGroup, 0
                                                    )
                                                ).build()
                                        showTrackMenu = false
                                    }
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
                            if (activeTrack >= 0 && !embeddedActive) {
                                DropdownMenuItem(
                                    text = { Text("导出字幕（SRT）") },
                                    onClick = {
                                        showTrackMenu = false
                                        val base = displayName.substringBeforeLast('.')
                                            .ifEmpty { "subtitle" }
                                        srtExportLauncher.launch("$base.srt")
                                    }
                                )
                            }
                            if (subtitleTracks.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("字幕列表（点字跳播）") },
                                    onClick = {
                                        showTrackMenu = false
                                        showCueSheet = true
                                    }
                                )
                            }
                            if (subtitleTracks.any { it.first == "自动字幕" }) {
                                DropdownMenuItem(
                                    text = { Text("删除字幕") },
                                    onClick = {
                                        showTrackMenu = false
                                        showDeleteSubDialog = true
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "字幕偏移 ${if (subOffsetMs >= 0) "+" else ""}" +
                                            "${subOffsetMs / 1000.0}s（点按调整）"
                                    )
                                },
                                onClick = { /* keep menu open for +/- rows */ }
                            )
                            DropdownMenuItem(
                                text = { Text("字幕提前 0.5 秒") },
                                onClick = { setSubOffset(subOffsetMs + 500) }
                            )
                            DropdownMenuItem(
                                text = { Text("字幕延后 0.5 秒") },
                                onClick = { setSubOffset(subOffsetMs - 500) }
                            )
                            DropdownMenuItem(
                                text = { Text("偏移归零") },
                                onClick = { setSubOffset(0) }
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
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))
                            )
                        )
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(top = 24.dp),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Column(
                        Modifier.widthIn(max = 720.dp).fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(top = 6.dp, bottom = 8.dp)
                    ) {
                        // Time pill + frame scrubber (drag strip under the
                        // fixed center playhead; main view follows live).
                        // key(uri) resets all scrubber-internal state
                        // (list scroll, scrub flags) per video (M5).
                        key(uri) {
                        FilmstripScrubber(
                            frames = filmFrames,
                            durationMs = durationMs,
                            positionState = positionState,
                            isPlaying = isPlaying,
                            onScrubStart = {
                                wasPlayingBeforeScrub = player.isPlaying
                                scrubTimeMs = positionState.longValue
                                player.pause()
                                scrubbing = true
                            },
                            onScrub = { t ->
                                // Preview only while dragging: seeking the
                                // player on every scrub tick makes long-GOP
                                // video (8s+ keyframes) pile up exact seeks
                                // that fight each other and fling the
                                // position back to the head. One exact
                                // seek on release (onScrubEnd) instead.
                                scrubTimeMs = t
                            },
                            onScrubEnd = { t ->
                                scrubbing = false
                                // Seed the position holder with the target
                                // so the strip does not flash back to the
                                // pre-seek position for a frame (L1).
                                positionState.longValue = t
                                scrubTimeMs = t
                                lastSeekMs = System.currentTimeMillis()
                                player.seekTo(t)
                                if (wasPlayingBeforeScrub) player.play()
                            },
                            onTogglePlay = {
                                if (player.isPlaying) player.pause() else player.play()
                            }
                        )
                        }

                        // Secondary actions panel (compact screens)
                        androidx.compose.animation.AnimatedVisibility(
                            visible = showMore && !wide,
                            enter = androidx.compose.animation.expandVertically() +
                                androidx.compose.animation.fadeIn(),
                            exit = androidx.compose.animation.shrinkVertically() +
                                androidx.compose.animation.fadeOut()
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 6.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Color.Black.copy(alpha = 0.35f))
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                            ) {
                            Row(
                                Modifier.fillMaxWidth().height(56.dp),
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
                                    tint = if (looping) MaterialTheme.colorScheme.primary else Color.White,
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
                                    ) MaterialTheme.colorScheme.primary else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { showEnhancePanel = !showEnhancePanel }
                            }
                            Row(
                                Modifier.fillMaxWidth().height(56.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                AdvancedActions()
                            }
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
                                    .clip(RoundedCornerShape(16.dp))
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
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                    com.cjy.gallery.player.EnhanceMode.entries.forEach { mode ->
                                        val selected = enhanceMode == mode
                                        Box(
                                            Modifier
                                                .pressScale()
                                                .clip(RoundedCornerShape(50))
                                                .background(
                                                    if (selected) MaterialTheme.colorScheme.primary
                                                    else Color.White.copy(alpha = 0.15f)
                                                )
                                                .clickable { setEnhanceMode(mode) }
                                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                mode.label,
                                                color = if (selected) MaterialTheme.colorScheme.onPrimary
                                                else Color.White,
                                                style = MaterialTheme.typography.bodySmall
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
                                                isHdr ->
                                                    append(" · HDR视频已跳过增强以保画质")
                                                downgradeLevel >= 2 ->
                                                    append(" · 已自动关闭（性能保护）")
                                                downgradeLevel == 1 ->
                                                    append(" · 仅锐化（性能保护）")
                                                videoH >= 1440 ->
                                                    append(" · 源已是高清，只做锐化色彩")
                                            }
                                        }
                                    },
                                    color = Color(0xFFB0BEC5), style = MaterialTheme.typography.labelSmall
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
                                            color = Color.White, style = MaterialTheme.typography.bodySmall,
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
                                        color = Color(0xFFB0BEC5), style = MaterialTheme.typography.labelSmall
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
                                tint = if (isFavorite) StatusColors.FavoritePink else Color.White,
                                showLabel = showLabels && !scrubbing,
                                labelAlpha = labelAlpha,
                                modifier = Modifier.weight(1f)
                            ) { onFavorite() }
                            VideoAction(
                                icon = if (muted) Icons.Filled.VolumeOff
                                else Icons.Filled.VolumeUp,
                                label = "静音",
                                tint = if (muted) MaterialTheme.colorScheme.primary else Color.White,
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
                                    tint = if (looping) MaterialTheme.colorScheme.primary else Color.White,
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
                                    ) MaterialTheme.colorScheme.primary else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { showEnhancePanel = !showEnhancePanel }
                                AdvancedActions()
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
                                    tint = if (showMore) MaterialTheme.colorScheme.primary else Color.White,
                                    showLabel = showLabels && !scrubbing,
                                    labelAlpha = labelAlpha,
                                    modifier = Modifier.weight(1f)
                                ) { showMore = !showMore }
                            }
                        }
                    }
                }
            }
        } // BottomChrome

        @Composable
        fun Stage(stageModifier: Modifier, showBottomChrome: Boolean) {
        Box(stageModifier) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    this.player = player
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    playerViewRef = this
                    // Re-cap the upscale output when the view size changes
                    // (fold/rotate, M2). applyEnhance skips unchanged
                    // effect lists, so this never rebuilds needlessly.
                    addOnLayoutChangeListener { _, l, t, r, b, ol, ot, orr, ob ->
                        if (r - l != orr - ol || b - t != ob - ot) {
                            applyEnhance()
                        }
                    }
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
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
                Spacer(Modifier.height(12.dp))
                TextButton(onClick = {
                    playerError = null
                    player.prepare()
                    player.playWhenReady = true
                }) {
                    Text(
                        "重试", color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium
                    )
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
                                    // Enhancement on: long-press compares original.
                                    enhanceParams.showOriginal = true
                                } else {
                                    // Enhancement off: long-press = 2x speed.
                                    speedBeforeBoost = speed
                                    player.setPlaybackSpeed(2f)
                                    boost2x = true
                                }
                            },
                            onPress = {
                                tryAwaitRelease()
                                enhanceParams.showOriginal = false
                                if (boost2x) {
                                    boost2x = false
                                    player.setPlaybackSpeed(speedBeforeBoost)
                                }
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
                                } else {
                                    speedBeforeBoost = speed
                                    player.setPlaybackSpeed(2f)
                                    boost2x = true
                                }
                            },
                            onPress = {
                                tryAwaitRelease()
                                enhanceParams.showOriginal = false
                                if (boost2x) {
                                    boost2x = false
                                    player.setPlaybackSpeed(speedBeforeBoost)
                                }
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
        val chromeClearance = if (flex) {
            navBottom + 8.dp
        } else {
            navBottom + 220.dp +
                (if (showMore) 64.dp else 0.dp) +
                (if (showEnhancePanel) 170.dp else 0.dp) +
                (if (scrubbing) 12.dp else 0.dp)
        }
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
        val currentCue by remember(activeCues, subOffsetMs) {
            derivedStateOf {
                val pos = positionState.longValue - subOffsetMs
                activeCues?.firstOrNull { pos in it.startMs..it.endMs }
            }
        }
        // Local capture: smart cast does not apply to delegated properties.
        val cue = currentCue
        // Fine sentences of the displayed track, for prev/next
        // stepping without opening the list (2026-12-21).
        val activeFineCues = remember(activeCues) {
            activeCues?.let {
                com.cjy.gallery.subtitle.SubtitleParser.splitFineCues(it)
            }
        }
        fun stepSubtitle(dir: Int) {
            val fines = activeFineCues ?: return
            if (fines.isEmpty()) return
            val pos = positionState.longValue - subOffsetMs
            val target = if (dir > 0) {
                fines.firstOrNull { it.startMs > pos + 250 } ?: fines.last()
            } else {
                val cur = fines.lastOrNull { pos >= it.startMs }
                if (cur != null && pos - cur.startMs > 1200) cur
                else fines.lastOrNull { it.startMs < (cur?.startMs ?: pos) }
                    ?: fines.first()
            }
            player.seekTo((target.startMs + subOffsetMs).coerceAtLeast(0))
            player.play()
        }
        // Tapping the subtitle line opens the cue list overlay;
        // the menu entry stays as a second way in.
        val canOpenCueList = subtitleTracks.isNotEmpty()
        if (embeddedActive && embeddedCueTexts.isNotEmpty() && !showCueSheet) {
            Crossfade(
                targetState = embeddedCueTexts,
                animationSpec = tween(120),
                label = "embeddedCue",
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = subBottom, start = 16.dp, end = 16.dp)
            ) { texts ->
                SubtitleBlock(
                    lines = texts.mapIndexed { i, line ->
                        SubtitleLine(line, main = i == 0)
                    },
                    fontSize = subFontSize,
                    bgAlpha = subBgAlpha,
                    onClick = if (canOpenCueList) {
                        { showCueSheet = true }
                    } else null
                )
            }
        } else if (cue != null && !showCueSheet) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = subBottom, start = 8.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (canOpenCueList) {
                    SubtitleStepButton(prev = true) { stepSubtitle(-1) }
                }
                Crossfade(
                    targetState = cue,
                    animationSpec = tween(120),
                    label = "cue",
                    modifier = Modifier.weight(1f, fill = false)
                ) { c ->
                    val lines = when (subtitleMode) {
                        com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL ->
                            listOf(SubtitleLine(c.text, main = true))
                        com.cjy.gallery.subtitle.SubtitleMode.CHINESE ->
                            listOf(SubtitleLine(c.translated ?: c.text, main = true))
                        com.cjy.gallery.subtitle.SubtitleMode.BILINGUAL ->
                            c.translated?.let { tr ->
                                listOf(
                                    SubtitleLine(tr, main = true),
                                    SubtitleLine(c.text, main = false)
                                )
                            } ?: listOf(SubtitleLine(c.text, main = true))
                    }
                    SubtitleBlock(
                        lines = lines,
                        fontSize = subFontSize,
                        bgAlpha = subBgAlpha,
                        onClick = if (canOpenCueList) {
                            { showCueSheet = true }
                        } else null
                    )
                }
                if (canOpenCueList) {
                    SubtitleStepButton(prev = false) { stepSubtitle(1) }
                }
            }
        }

        // Live stream note
        if (player.isCurrentMediaItemLive) {
            Text(
                "直播流：拉画面预览不可用",
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp)
                    .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }

        // Tap-to-seek cue list as a translucent overlay
        // (2026-12-21, replaces the modal bottom sheet that hid
        // most of the video): the video keeps playing visibly
        // behind it, tapping a line seeks without closing, and
        // tapping outside or the ✕ dismisses. Portrait docks to
        // the bottom ~42%, landscape to the right edge.
        if (showCueSheet) {
            val config =
                androidx.compose.ui.platform.LocalConfiguration.current
            val landscape = config.screenWidthDp > config.screenHeightDp
            Box(
                Modifier.fillMaxSize()
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { showCueSheet = false }
            )
            Column(
                Modifier
                    .align(
                        if (landscape) Alignment.CenterEnd
                        else Alignment.BottomCenter
                    )
                    .then(
                        if (landscape) {
                            Modifier.fillMaxHeight().width(340.dp)
                        } else {
                            Modifier.fillMaxWidth()
                                .height((config.screenHeightDp * 0.42f).dp)
                        }
                    )
                    .background(
                        Color.Black.copy(alpha = 0.74f),
                        if (landscape) {
                            RoundedCornerShape(
                                topStart = 20.dp, bottomStart = 20.dp
                            )
                        } else {
                            RoundedCornerShape(
                                topStart = 20.dp, topEnd = 20.dp
                            )
                        }
                    )
                    .clickable(
                        interactionSource = remember {
                            MutableInteractionSource()
                        },
                        indication = null
                    ) { /* consume: taps on the panel keep it open */ }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "字幕列表（点字跳播）",
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { showCueSheet = false }) {
                        Icon(
                            Icons.Filled.Close,
                            contentDescription = "关闭字幕列表",
                            tint = Color.White
                        )
                    }
                }
                if (fineListCues.isNullOrEmpty()) {
                    Text(
                        "暂无字幕：生成或选择字幕文件后，这里会出现可点跳播的字幕列表",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.7f)
                    )
                } else {
                    SubtitleCueList(
                        cues = fineListCues,
                        positionState = positionState,
                        subOffsetMs = subOffsetMs,
                        subtitleMode = subtitleMode,
                        modifier = Modifier.weight(1f),
                        onSeek = { targetMs ->
                            if (listTrackIdx >= 0) {
                                activeTrack = listTrackIdx
                                embeddedActive = false
                                player.trackSelectionParameters =
                                    player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(
                                            androidx.media3.common.C.TRACK_TYPE_TEXT, true
                                        ).build()
                            }
                            player.seekTo(
                                (targetMs + subOffsetMs).coerceAtLeast(0)
                            )
                            player.play()
                        }
                    )
                }
            }
        }

        if (showDeleteSubDialog) {
            AlertDialog(
                onDismissRequest = { showDeleteSubDialog = false },
                title = { Text("删除字幕") },
                text = {
                    Text(
                        "删除这个视频已生成的字幕？删除后可以点「生成字幕」" +
                            "用当前模型重新生成，外挂/内嵌字幕不受影响。"
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showDeleteSubDialog = false
                        deleteGeneratedSubtitles()
                    }) { Text("删除") }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteSubDialog = false }) {
                        Text("取消")
                    }
                }
            )
        }

        // Background subtitle generation: dismissible progress sheet.
        // Closing it (swipe/back/后台生成) does NOT stop generation.
        if (showGenSheet && genState != null && !genState.done) {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { showGenSheet = false },
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp)
                ) {
                    Text(
                        "生成字幕",
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${genState.stage} · ${(genState.fraction * 100).toInt()}%",
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { genState.fraction.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "生成在后台进行：可以继续看这个视频、切换到别的视频，" +
                            "甚至离开应用；生成完成后会自动挂上字幕。",
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = {
                            com.cjy.gallery.subtitle.SubtitleGenQueue
                                .cancel(context, cacheKey)
                            showGenSheet = false
                        }) { Text("取消生成") }
                        Spacer(Modifier.width(8.dp))
                        if (genState.paused) {
                            TextButton(onClick = {
                                com.cjy.gallery.subtitle.SubtitleGenQueue
                                    .setPaused(context, false)
                            }) { Text("继续") }
                        } else if (genState.active) {
                            TextButton(onClick = {
                                com.cjy.gallery.subtitle.SubtitleGenQueue
                                    .setPaused(context, true)
                            }) { Text("暂停") }
                        }
                        Spacer(Modifier.width(8.dp))
                        androidx.compose.material3.Button(
                            onClick = { showGenSheet = false }
                        ) { Text("后台生成") }
                    }
                    Text(
                        "想盯着进度也可以留在这个页面等它完成（立即生成并等待）。",
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        // In-player generation chip (tap to reopen the sheet).
        if (genState != null && !genState.done && genState.error == null) {
            Row(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(top = 48.dp, start = 12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .pointerInput(Unit) {
                        detectTapGestures(onTap = { showGenSheet = true })
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "字幕生成中 ${(genState.fraction * 100).toInt()}% · ${genState.stage}",
                    color = Color.White,
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall
                )
            }
        }
        // Long-press 2x indicator.
        if (boost2x) {
            Text(
                "2x 快进中",
                color = Color.White,
                style = androidx.compose.material3.MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 5.dp)
            )
        }
        // AB loop indicator.
        if (abA != null) {
            Text(
                if (abB != null) {
                    "A-B 循环 ${formatTime(abA!!)} – ${formatTime(abB!!)}"
                } else {
                    "已设 A 点 ${formatTime(abA!!)}，再点一次设 B"
                },
                color = Color.White,
                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = if (boost2x) 84.dp else 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            )
        }
        subtitleError?.let { err ->
            AlertDialog(
                onDismissRequest = { subtitleError = null },
                title = { Text("字幕", style = MaterialTheme.typography.titleMedium) },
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

        if (showBottomChrome) {
            androidx.compose.animation.AnimatedVisibility(
                visible = chromeVisible && !isInPip,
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
            ) { BottomChrome() }
        }


        // Bookmarks sheet
        if (showBookmarks) {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { showBookmarks = false },
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp)
                ) {
                    Text(
                        "书签",
                        style = androidx.compose.material3.MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(
                            value = bookmarkNoteDraft,
                            onValueChange = { bookmarkNoteDraft = it },
                            label = { Text("备注（可空）") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        androidx.compose.material3.Button(onClick = {
                            com.cjy.gallery.data.Bookmarks.add(
                                context, cacheKey, player.currentPosition,
                                bookmarkNoteDraft.trim()
                            )
                            bookmarks = com.cjy.gallery.data.Bookmarks
                                .list(context, cacheKey)
                            bookmarkNoteDraft = ""
                        }) { Text("记下当前 ${formatTime(player.currentPosition)}") }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (bookmarks.isEmpty()) {
                        Text(
                            "还没有书签。看到想标记的地方，点上面按钮记下来。",
                            color = androidx.compose.material3.MaterialTheme
                                .colorScheme.onSurfaceVariant
                        )
                    } else {
                        bookmarks.forEach { bm ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .pointerInput(bm.posMs) {
                                        detectTapGestures(onTap = {
                                            player.seekTo(bm.posMs)
                                            showBookmarks = false
                                        })
                                    }
                                    .padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    formatTime(bm.posMs),
                                    style = androidx.compose.material3.MaterialTheme
                                        .typography.bodyMedium
                                )
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    bm.note.ifEmpty { "（无备注）" },
                                    modifier = Modifier.weight(1f),
                                    style = androidx.compose.material3.MaterialTheme
                                        .typography.bodyMedium
                                )
                                TextButton(onClick = {
                                    com.cjy.gallery.data.Bookmarks.remove(
                                        context, cacheKey, bm.posMs
                                    )
                                    bookmarks = com.cjy.gallery.data.Bookmarks
                                        .list(context, cacheKey)
                                }) { Text("删除") }
                            }
                        }
                    }
                }
            }
        }

        // Chapters sheet (+ clip/GIF/reel export)
        if (showChapters && mediaItem != null) {
            if (chaptersLoading) {
                AlertDialog(
                    onDismissRequest = { showChapters = false },
                    title = { Text("章节", style = MaterialTheme.typography.titleMedium) },
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.CircularProgressIndicator(
                                Modifier.size(20.dp)
                            )
                            Spacer(Modifier.width(12.dp))
                            Text("正在分析画面和字幕…")
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showChapters = false }) { Text("取消") }
                    }
                )
            } else {
                ChaptersSheet(
                    chapters = chapters,
                    currentMs = positionState.longValue,
                    onSeek = { ms ->
                        player.seekTo(ms)
                        showChapters = false
                    },
                    onExportClip = { range ->
                        scope.launch {
                            val r = com.cjy.gallery.data.HighlightExport.exportClip(
                                context, mediaItem, range.first, range.last
                            )
                            android.widget.Toast.makeText(
                                context,
                                if (r.isSuccess) "片段已保存到相册"
                                else "导出失败：${r.exceptionOrNull()?.message}",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            if (r.isSuccess) onMediaSaved()
                        }
                    },
                    onExportGif = { range ->
                        scope.launch {
                            val r = com.cjy.gallery.data.HighlightExport.exportGif(
                                context, mediaItem, range.first, range.last
                            )
                            android.widget.Toast.makeText(
                                context,
                                if (r.isSuccess) "GIF 已保存到相册"
                                else "导出失败：${r.exceptionOrNull()?.message}",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            if (r.isSuccess) onMediaSaved()
                        }
                    },
                    onExportReel = {
                        scope.launch {
                            val segments = com.cjy.gallery.data.HighlightExport
                                .suggestHighlightSegments(chapters, durationMs)
                            val r = com.cjy.gallery.data.HighlightExport
                                .exportHighlightReel(context, mediaItem, segments)
                            android.widget.Toast.makeText(
                                context,
                                if (r.isSuccess) "精彩集锦已保存到相册"
                                else "导出失败：${r.exceptionOrNull()?.message}",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                            if (r.isSuccess) onMediaSaved()
                        }
                    },
                    onClose = { showChapters = false }
                )
            }
        }

        // DLNA cast sheet
        if (showCast && mediaItem != null) {
            CastSheet(item = mediaItem, onClose = { showCast = false })
        }

        // Trim dialog
        if (showTrim && mediaItem != null) {
            AlertDialog(
                onDismissRequest = { if (!trimming) showTrim = false },
                title = { Text("剪辑视频", style = MaterialTheme.typography.titleMedium) },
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
        } // Stage Box
        } // Stage

        @Composable
        fun PlayerSidePanel() {
            var panelTab by androidx.compose.runtime.saveable.rememberSaveable {
                mutableIntStateOf(0)
            }
            Column(
                Modifier.width(320.dp).fillMaxHeight()
                    .background(Color(0xFF141419))
                    .windowInsetsPadding(WindowInsets.statusBars)
            ) {
                androidx.compose.material3.TabRow(
                    selectedTabIndex = panelTab,
                    containerColor = Color(0xFF141419),
                    contentColor = Color.White
                ) {
                    listOf("信息", "章节", "字幕", "AI增强").forEachIndexed { idx, label ->
                        androidx.compose.material3.Tab(
                            selected = panelTab == idx,
                            onClick = { panelTab = idx },
                            text = { Text(label, style = MaterialTheme.typography.bodySmall) }
                        )
                    }
                }
                when (panelTab) {
                    0 -> Column(
                        Modifier.weight(1f).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            displayName.ifEmpty { mediaItem?.name ?: "视频" },
                            color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        @Composable
                        fun infoRow(label: String, value: String) {
                            Row(Modifier.fillMaxWidth()) {
                                Text(label, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    value, color = Color.White, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        if (videoW > 0) infoRow("分辨率", "${videoW}×${videoH}")
                        if (outputW > 0 && outputW != videoW) {
                            infoRow("增强输出", "${outputW}×${outputH}")
                        }
                        if (durationMs > 0) infoRow("时长", formatTime(durationMs))
                        mediaItem?.let { item ->
                            infoRow("大小", formatBytes(item.sizeBytes))
                            infoRow("相册", item.bucketName)
                            if (item.relativePath.isNotEmpty()) {
                                infoRow("路径", item.relativePath)
                            }
                            item.badge?.let { infoRow("格式", it) }
                        }
                        if (isHdr) infoRow("动态范围", "HDR")
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            androidx.compose.material3.Button(
                                onClick = onFavorite,
                                modifier = Modifier.weight(1f)
                            ) { Text(if (isFavorite) "已收藏" else "收藏") }
                            androidx.compose.material3.Button(
                                onClick = onShare,
                                modifier = Modifier.weight(1f)
                            ) { Text("分享") }
                        }
                        androidx.compose.material3.OutlinedButton(
                            onClick = onShowDetails,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("完整详情") }
                        androidx.compose.material3.OutlinedButton(
                            onClick = onOpenMediaStrip,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("切换到其他媒体") }
                    }
                    1 -> Column(Modifier.weight(1f)) {
                        if (mediaItem == null) {
                            Text(
                                "云端/网络视频暂不支持章节",
                                color = Color.Gray, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(16.dp)
                            )
                        } else if (chapters.isEmpty()) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    "按画面切换和字幕停顿自动分章，点章节直接跳播。",
                                    color = Color.Gray, style = MaterialTheme.typography.bodySmall
                                )
                                Spacer(Modifier.height(12.dp))
                                androidx.compose.material3.Button(
                                    onClick = {
                                        if (!chaptersLoading) {
                                            chaptersLoading = true
                                            scope.launch {
                                                val cues =
                                                    if (activeTrack in subtitleTracks.indices) {
                                                        subtitleTracks[activeTrack].second
                                                    } else emptyList()
                                                chapters =
                                                    com.cjy.gallery.data.Chapters
                                                        .compute(context, mediaItem, cues)
                                                chaptersLoading = false
                                            }
                                        }
                                    },
                                    enabled = !chaptersLoading,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (chaptersLoading) "分析中…" else "生成章节")
                                }
                            }
                        } else {
                            androidx.compose.foundation.lazy.LazyColumn(
                                Modifier.weight(1f)
                            ) {
                                items(
                                    chapters, key = { it.startMs }
                                ) { chapter ->
                                    val active = positionState.longValue in
                                        chapter.startMs until chapter.endMs
                                    Row(
                                        Modifier.fillMaxWidth()
                                            .heightIn(min = 52.dp)
                                            .background(
                                                if (active) Color.White.copy(alpha = 0.1f)
                                                else Color.Transparent
                                            )
                                            .clickable { player.seekTo(chapter.startMs) }
                                            .padding(horizontal = 14.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            formatTime(chapter.startMs),
                                            color = if (active) MaterialTheme.colorScheme.primary
                                            else Color.Gray,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            chapter.title,
                                            color = Color.White, style = MaterialTheme.typography.bodySmall,
                                            maxLines = 2,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    2 -> Column(
                        Modifier.weight(1f).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "字幕轨道", color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        androidx.compose.material3.TextButton(
                            onClick = {
                                activeTrack = -1
                                embeddedActive = false
                                player.trackSelectionParameters =
                                    player.trackSelectionParameters.buildUpon()
                                        .setTrackTypeDisabled(
                                            androidx.media3.common.C.TRACK_TYPE_TEXT, true
                                        ).build()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                if (activeTrack < 0 && !embeddedActive) "✓ 关闭字幕" else "关闭字幕",
                                color = Color.White
                            )
                        }
                        subtitleTracks.forEachIndexed { idx, (name, _) ->
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    activeTrack = idx
                                    embeddedActive = false
                                    player.trackSelectionParameters =
                                        player.trackSelectionParameters.buildUpon()
                                            .setTrackTypeDisabled(
                                                androidx.media3.common.C.TRACK_TYPE_TEXT, true
                                            ).build()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    if (idx == activeTrack && !embeddedActive) "✓ $name" else name,
                                    color = Color.White
                                )
                            }
                        }
                        embeddedTracks.forEach { (name, group) ->
                            androidx.compose.material3.TextButton(
                                onClick = {
                                    embeddedActive = true
                                    player.trackSelectionParameters =
                                        player.trackSelectionParameters.buildUpon()
                                            .setTrackTypeDisabled(
                                                androidx.media3.common.C.TRACK_TYPE_TEXT, false
                                            )
                                            .setOverrideForType(
                                                androidx.media3.common.TrackSelectionOverride(
                                                    group.mediaTrackGroup, 0
                                                )
                                            ).build()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (embeddedActive) "✓ $name" else name, color = Color.White)
                            }
                        }
                        HorizontalDivider(color = Color.DarkGray)
                        Text(
                            "显示模式", color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(
                                com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL to "原文",
                                com.cjy.gallery.subtitle.SubtitleMode.CHINESE to "中文",
                                com.cjy.gallery.subtitle.SubtitleMode.BILINGUAL to "双语"
                            ).forEach { (mode, label) ->
                                val selected = subtitleMode == mode
                                Box(
                                    Modifier.pressScale()
                                        .clip(RoundedCornerShape(50))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primary
                                            else Color.White.copy(alpha = 0.15f)
                                        )
                                        .clickable {
                                            subtitleMode = mode
                                            com.cjy.gallery.subtitle.SubtitleTranslator
                                                .setSubtitleMode(context, mode)
                                            val cues =
                                                subtitleTracks.getOrNull(activeTrack)?.second
                                            if (cues != null &&
                                                mode != com.cjy.gallery.subtitle
                                                    .SubtitleMode.ORIGINAL &&
                                                cues.any { it.translated == null }
                                            ) {
                                                scope.launch {
                                                    com.cjy.gallery.subtitle
                                                        .SubtitleTranslator
                                                        .translateCues(context, cues)
                                                    subtitleTracks = subtitleTracks.toList()
                                                }
                                            }
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        label,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "偏移 ${if (subOffsetMs >= 0) "+" else ""}${subOffsetMs / 1000.0}s",
                                color = Color.White, style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            androidx.compose.material3.TextButton(
                                onClick = { setSubOffset(subOffsetMs + 500) }
                            ) { Text("提前") }
                            androidx.compose.material3.TextButton(
                                onClick = { setSubOffset(subOffsetMs - 500) }
                            ) { Text("延后") }
                            androidx.compose.material3.TextButton(
                                onClick = { setSubOffset(0) }
                            ) { Text("归零") }
                        }
                        HorizontalDivider(color = Color.DarkGray)
                        if (genState != null && !genState.done) {
                            Text(
                                "字幕生成中 ${(genState.fraction * 100).toInt()}% · ${genState.stage}",
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall
                            )
                            LinearProgressIndicator(
                                progress = { genState.fraction.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        androidx.compose.material3.Button(
                            onClick = { generateSubtitles() },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("生成字幕（后台）") }
                        androidx.compose.material3.OutlinedButton(
                            onClick = { subtitlePicker.launch(arrayOf("*/*")) },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("选择字幕文件…") }
                        HorizontalDivider(color = Color.DarkGray)
                        Text(
                            "字幕列表（点字跳播）", color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        when {
                            embeddedActive -> Text(
                                "内嵌字幕暂不支持列表跳播",
                                color = Color.Gray,
                                style = MaterialTheme.typography.bodySmall
                            )
                            fineListCues.isNullOrEmpty() -> Text(
                                "暂无字幕：生成或选择字幕文件后，这里会出现可点跳播的字幕列表",
                                color = Color.Gray,
                                style = MaterialTheme.typography.bodySmall
                            )
                            else -> SubtitleCueList(
                                cues = fineListCues,
                                positionState = positionState,
                                subOffsetMs = subOffsetMs,
                                subtitleMode = subtitleMode,
                                modifier = Modifier.weight(1f),
                                onSeek = { targetMs ->
                                    if (listTrackIdx >= 0) {
                                        activeTrack = listTrackIdx
                                        embeddedActive = false
                                        player.trackSelectionParameters =
                                            player.trackSelectionParameters.buildUpon()
                                                .setTrackTypeDisabled(
                                                    androidx.media3.common.C.TRACK_TYPE_TEXT, true
                                                ).build()
                                    }
                                    player.seekTo(
                                        (targetMs + subOffsetMs).coerceAtLeast(0)
                                    )
                                    player.play()
                                }
                            )
                        }
                        if (activeTrack >= 0 && !embeddedActive) {
                            androidx.compose.material3.OutlinedButton(
                                onClick = {
                                    val base = displayName.substringBeforeLast('.')
                                        .ifEmpty { "subtitle" }
                                    srtExportLauncher.launch("$base.srt")
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("导出字幕（SRT）") }
                        }
                        if (subtitleTracks.any { it.first == "自动字幕" }) {
                            androidx.compose.material3.OutlinedButton(
                                onClick = { showDeleteSubDialog = true },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("删除字幕") }
                        }
                    }
                    else -> Column(
                        Modifier.weight(1f).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            "AI增强", color = Color.White,
                            style = MaterialTheme.typography.titleMedium
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            com.cjy.gallery.player.EnhanceMode.entries.forEach { mode ->
                                val selected = enhanceMode == mode
                                Box(
                                    Modifier.pressScale()
                                        .clip(RoundedCornerShape(50))
                                        .background(
                                            if (selected) MaterialTheme.colorScheme.primary
                                            else Color.White.copy(alpha = 0.15f)
                                        )
                                        .clickable { setEnhanceMode(mode) }
                                        .padding(horizontal = 12.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        mode.label,
                                        color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                        Text(
                            buildString {
                                append("当前：${enhanceMode.label}")
                                if (enhanceMode != com.cjy.gallery.player.EnhanceMode.OFF) {
                                    if (outputW > 0) append(" · 输出 ${outputW}×${outputH}")
                                    if (videoW > 0) append("（源 ${videoW}×${videoH}）")
                                    when {
                                        isHdr -> append(" · HDR视频已跳过增强以保画质")
                                        downgradeLevel >= 2 -> append(" · 已自动关闭（性能保护）")
                                        downgradeLevel == 1 -> append(" · 仅锐化（性能保护）")
                                        videoH >= 1440 -> append(" · 源已是高清，只做锐化色彩")
                                    }
                                }
                            },
                            color = Color(0xFFB0BEC5), style = MaterialTheme.typography.labelMedium
                        )
                        if (enhanceMode != com.cjy.gallery.player.EnhanceMode.OFF) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "原画对比（左原画右增强）",
                                    color = Color.White, style = MaterialTheme.typography.bodySmall,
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
                                color = Color(0xFFB0BEC5), style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
        }

        @Composable
        fun FlexDeck() {
            Column(
                Modifier.fillMaxSize().background(Color(0xFF101014))
                    .windowInsetsPadding(WindowInsets.navigationBars)
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        displayName.ifEmpty { mediaItem?.name ?: "视频" },
                        color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        "半折模式 · 控制台",
                        color = Color.Gray, style = MaterialTheme.typography.labelSmall
                    )
                }
                Box(Modifier.weight(1f)) { BottomChrome() }
            }
        }

        when {
            flex -> Column(Modifier.fillMaxSize()) {
                Stage(
                    Modifier.fillMaxWidth().height(fold.topPaneHeight(totalHeight)),
                    showBottomChrome = false
                )
                Box(Modifier.weight(1f)) { FlexDeck() }
            }
            expandedPanel -> Row(Modifier.fillMaxSize()) {
                Stage(Modifier.weight(1f).fillMaxHeight(), showBottomChrome = true)
                PlayerSidePanel()
            }
            else -> Stage(Modifier.fillMaxSize(), showBottomChrome = true)
        }
    }
}

/**
 * One bottom-bar action: >=48dp touch target, icon (or text glyph for
 * speed) plus an optional label that fades out while scrubbing / at large
 * font scales so neighbours never collide.
 */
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

/** One rendered subtitle line; [main] lines are full-size semibold. */
/**
 * Tappable subtitle cue list (2026-12-21): tap a line to seek the
 * video to that line; tap a single character to seek to that
 * character's moment (char times interpolated by spoken weight
 * inside the cue — our subtitle data carries no word timestamps).
 * The playing line is highlighted with a karaoke-style
 * current-character marker and the list auto-scrolls to follow
 * it. A manual scroll pauses following for a few seconds so the
 * list never fights the user's finger. [onSeek] receives a target
 * time in cue-time domain (before the subtitle offset is added).
 */
@Composable
private fun SubtitleCueList(
    cues: List<com.cjy.gallery.subtitle.SubtitleCue>,
    positionState: androidx.compose.runtime.MutableLongState,
    subOffsetMs: Long,
    subtitleMode: com.cjy.gallery.subtitle.SubtitleMode,
    modifier: Modifier = Modifier,
    onSeek: (Long) -> Unit
) {
    val listState = rememberLazyListState()
    val currentIndex by remember(cues, subOffsetMs) {
        derivedStateOf {
            val pos = positionState.longValue - subOffsetMs
            val exact = cues.indexOfFirst { pos in it.startMs..it.endMs }
            // Between cues (silence gaps) keep the last started
            // line highlighted instead of dropping to none.
            if (exact >= 0) exact else cues.indexOfLast { pos >= it.startMs }
        }
    }
    var followPausedUntil by remember { mutableLongStateOf(0L) }
    var autoScrolling by remember { mutableStateOf(false) }
    // (cue index, char index) of the last character tap; flashes
    // briefly so the user sees exactly which character was hit.
    var tappedChar by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(tappedChar) {
        if (tappedChar != null) {
            kotlinx.coroutines.delay(700)
            tappedChar = null
        }
    }
    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && !autoScrolling) {
            followPausedUntil = System.currentTimeMillis() + 5_000
        }
    }
    LaunchedEffect(currentIndex) {
        if (currentIndex < 0) return@LaunchedEffect
        if (System.currentTimeMillis() < followPausedUntil) {
            return@LaunchedEffect
        }
        // Wait for the first layout so the centering offset uses
        // a real viewport height (on open it is still 0).
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .first { it > 0 }
        if (System.currentTimeMillis() < followPausedUntil) {
            return@LaunchedEffect
        }
        autoScrolling = true
        try {
            val vp = listState.layoutInfo.viewportSize.height
            val itemH = listState.layoutInfo.visibleItemsInfo
                .firstOrNull { it.index == currentIndex }?.size ?: 0
            // Negative offset scrolls past the item start so the
            // current line sits mid-viewport, not pinned to top.
            val offset = if (vp > 0) -(vp / 2 - itemH / 2) else 0
            listState.animateScrollToItem(currentIndex, offset)
        } finally {
            autoScrolling = false
        }
    }
    androidx.compose.foundation.lazy.LazyColumn(modifier) {
        itemsIndexed(
            cues, key = { idx, cue -> "$idx-${cue.startMs}" }
        ) { idx, cue ->
            val active = idx == currentIndex
            Row(
                Modifier.fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .background(
                        if (active) Color.White.copy(alpha = 0.18f)
                        else Color.Transparent
                    )
                    .clickable { onSeek(cue.startMs) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    formatTime(cue.startMs),
                    color = if (active) MaterialTheme.colorScheme.primary
                    else Color.White.copy(alpha = 0.55f),
                    style = MaterialTheme.typography.labelMedium
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    val mainText = when (subtitleMode) {
                        com.cjy.gallery.subtitle.SubtitleMode.ORIGINAL -> cue.text
                        else -> cue.translated ?: cue.text
                    }
                    CueCharText(
                        text = mainText,
                        cue = cue,
                        active = active,
                        positionState = positionState,
                        subOffsetMs = subOffsetMs,
                        flashChar = if (tappedChar?.first == idx) {
                            tappedChar!!.second
                        } else -1,
                        onCharTap = { charIdx, targetMs ->
                            tappedChar = idx to charIdx
                            onSeek(targetMs)
                        }
                    )
                    if (subtitleMode ==
                        com.cjy.gallery.subtitle.SubtitleMode.BILINGUAL &&
                        cue.translated != null
                    ) {
                        Text(
                            cue.text,
                            color = Color.White.copy(alpha = 0.6f),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * One cue's main text with per-character tap-to-seek
 * (2026-12-21): tapping a character seeks to that character's
 * interpolated moment inside the cue. The tap detector only
 * fires on a clean tap (no drag), so list scrolling is
 * unaffected; taps outside the glyphs fall through to the
 * row's whole-line seek. On the active line the character
 * currently being spoken carries a karaoke marker so the
 * user can see the seek land where they tapped.
 */
@Composable
private fun CueCharText(
    text: String,
    cue: com.cjy.gallery.subtitle.SubtitleCue,
    active: Boolean,
    positionState: androidx.compose.runtime.MutableLongState,
    subOffsetMs: Long,
    flashChar: Int,
    onCharTap: (charIdx: Int, targetMs: Long) -> Unit
) {
    val weights = remember(text) { charWeights(text) }
    val totalWeight = remember(weights) {
        weights.sum().coerceAtLeast(0.001f)
    }
    val speakingChar by remember(cue, weights, subOffsetMs, active) {
        derivedStateOf {
            if (!active) -1 else charIndexAtMs(
                cue, weights, totalWeight,
                positionState.longValue - subOffsetMs
            )
        }
    }
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val accent = MaterialTheme.colorScheme.primary
    val annotated = remember(text, speakingChar, flashChar, accent) {
        buildAnnotatedString {
            append(text)
            if (speakingChar in text.indices) {
                addStyle(
                    SpanStyle(background = accent.copy(alpha = 0.35f)),
                    speakingChar,
                    speakingChar + charSpanLen(text, speakingChar)
                )
            }
            if (flashChar in text.indices) {
                addStyle(
                    SpanStyle(
                        background = accent.copy(alpha = 0.8f),
                        color = Color.White
                    ),
                    flashChar,
                    flashChar + charSpanLen(text, flashChar)
                )
            }
        }
    }
    Text(
        annotated,
        color = if (active) Color.White
        else Color.White.copy(alpha = 0.88f),
        fontWeight = if (active) FontWeight.SemiBold
        else FontWeight.Normal,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 2,
        onTextLayout = { layoutResult = it },
        modifier = Modifier.pointerInput(text) {
            detectTapGestures { offset ->
                val lr = layoutResult ?: return@detectTapGestures
                if (text.isEmpty()) return@detectTapGestures
                val raw = lr.getOffsetForPosition(offset)
                    .coerceIn(0, text.length - 1)
                val idx = snapToCodePointStart(text, raw)
                onCharTap(
                    idx,
                    charSeekMs(cue, weights, totalWeight, idx)
                )
            }
        }
    )
}

/** UTF-16 length of the code point starting at [idx]. */
private fun charSpanLen(text: String, idx: Int): Int =
    Character.charCount(text.codePointAt(idx))

/** Moves a tap landing on a low surrogate back to its pair start. */
private fun snapToCodePointStart(text: String, idx: Int): Int =
    if (idx > 0 && Character.isLowSurrogate(text[idx])) idx - 1 else idx

/**
 * Spoken-duration weight per UTF-16 char: CJK/kana/hangul
 * syllables count full, Latin letters and digits about half
 * (words are spoken faster per character), sentence-final
 * punctuation carries a short pause. Used to interpolate a
 * character's moment inside its cue.
 */
private fun charWeights(text: String): FloatArray {
    val w = FloatArray(text.length)
    for (i in text.indices) {
        val ch = text[i]
        w[i] = when {
            ch == '\n' || ch == ' ' || ch == '　' -> 0.3f
            ch in "。！？；…" -> 0.8f
            ch in "，、：,.!?;:" -> 0.5f
            ch.code in 0x3400..0x9FFF ||
                ch.code in 0x3040..0x30FF ||
                ch.code in 0xAC00..0xD7AF -> 1.0f
            else -> 0.5f
        }
    }
    return w
}

/** Start moment of character [charIdx] inside [cue]. */
private fun charSeekMs(
    cue: com.cjy.gallery.subtitle.SubtitleCue,
    weights: FloatArray,
    totalWeight: Float,
    charIdx: Int
): Long {
    val span = (cue.endMs - cue.startMs).coerceAtLeast(0)
    var before = 0f
    for (i in 0 until charIdx.coerceIn(0, weights.size)) {
        before += weights[i]
    }
    return (cue.startMs + (span * before / totalWeight).toLong())
        .coerceIn(cue.startMs, cue.endMs)
}

/** Character being spoken at [ms] inside [cue], or -1 before it. */
private fun charIndexAtMs(
    cue: com.cjy.gallery.subtitle.SubtitleCue,
    weights: FloatArray,
    totalWeight: Float,
    ms: Long
): Int {
    val span = (cue.endMs - cue.startMs).coerceAtLeast(0)
    if (span == 0L || weights.isEmpty() || ms < cue.startMs) return -1
    val target = (ms - cue.startMs).toFloat() / span * totalWeight
    var acc = 0f
    for (i in weights.indices) {
        acc += weights[i]
        if (target < acc) return i
    }
    return weights.lastIndex
}

private data class SubtitleLine(val text: String, val main: Boolean)

/**
 * Round prev/next-sentence button flanking the subtitle line
 * (2026-12-21): step one fine sentence without opening the list.
 */
@Composable
private fun SubtitleStepButton(prev: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(40.dp)
            .background(Color.Black.copy(alpha = 0.55f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            if (prev) Icons.Filled.SkipPrevious else Icons.Filled.SkipNext,
            contentDescription = if (prev) "上一句" else "下一句",
            tint = Color.White,
            modifier = Modifier.size(22.dp)
        )
    }
}

/**
 * Subtitle block: one rounded backing for the whole cue (not a
 * black strip per line), main line semibold at the user's size,
 * secondary (original-language) lines smaller and dimmer.
 */
@Composable
private fun SubtitleBlock(
    lines: List<SubtitleLine>,
    fontSize: Float,
    bgAlpha: Float,
    onClick: (() -> Unit)? = null
) {
    // Display caps (2026-12-20 field report): a degenerate cue with
    // hundreds of repeated characters covered half the screen. Each
    // line shows at most 2 wrapped rows with ellipsis, at most 2
    // lines render, and the whole block stays within ~18% of the
    // screen height. The relay also collapses repeats server-side;
    // this guards embedded/legacy cues too.
    val screenHeightDp =
        androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    Column(
        Modifier
            .heightIn(max = (screenHeightDp * 0.18f).dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = bgAlpha), RoundedCornerShape(12.dp))
            // Tap the subtitle line to open the cue list overlay.
            .then(
                if (onClick != null) Modifier.clickable { onClick() }
                else Modifier
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        lines.take(2).forEach { line ->
            Text(
                line.text,
                color = if (line.main) Color.White else Color.White.copy(alpha = 0.75f),
                fontSize = if (line.main) fontSize.sp else (fontSize * 0.78f).sp,
                fontWeight = if (line.main) FontWeight.SemiBold else FontWeight.Normal,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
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
            .pressScale()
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
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                modifier = Modifier.height(24.dp)
            )
        }
        if (showLabel) {
            Text(
                label,
                color = Color.White.copy(alpha = labelAlpha),
                style = MaterialTheme.typography.labelSmall,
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

        // Geometry is part of every effect/pointer key below (H6): a
        // fold/rotate changes cellPx/totalPx, and stale captures made
        // drag/tap land at the wrong time. rememberUpdatedState gives
        // the long-lived collectors the freshest geometry as well.
        val cellPxState by rememberUpdatedState(cellPx)
        val totalPxState by rememberUpdatedState(totalPx)
        val durationState by rememberUpdatedState(durationMs)
        fun timeForPxFresh(px: Float): Long {
            val dur = durationState
            val total = totalPxState.coerceAtLeast(1f)
            return if (dur <= 0) 0L
            else (dur * (px / total)).toLong().coerceIn(0, dur)
        }
        fun currentPxFresh(): Float =
            listState.firstVisibleItemIndex * cellPxState +
                listState.firstVisibleItemScrollOffset
        var tapJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

        fun endScrub() {
            if (!scrubbing) return
            val t = timeForPxFresh(currentPxFresh())
            // Seed the pill/strip target before handing off so the strip
            // does not flash back toward the old position (L1).
            displayTimeState.longValue = t
            scrubbing = false
            dragEnded = false
            onScrubEnd(t)
        }

        // Single source of truth for scrub end (H1): the Stop/Cancel
        // handler itself waits for the scroll to settle. snapshotFlow
        // emits the current value immediately, so a gentle release with
        // no fling (isScrollInProgress already false before Stop) still
        // ends the scrub — the old two-collector design could wait
        // forever for a false-transition that had already happened.
        LaunchedEffect(listState) {
            listState.interactionSource.interactions.collect { interaction ->
                when (interaction) {
                    is DragInteraction.Start -> {
                        dragEnded = false
                        tapJob?.cancel()
                        if (!scrubbing) {
                            scrubbing = true
                            onScrubStart()
                        }
                    }
                    is DragInteraction.Stop, is DragInteraction.Cancel -> {
                        dragEnded = true
                        scope.launch {
                            snapshotFlow { listState.isScrollInProgress }
                                .first { !it }
                            if (dragEnded) endScrub()
                        }
                    }
                }
            }
        }
        // While scrubbing: strip position -> time. The strip itself moves
        // with the finger unthrottled; only player seeks are throttled.
        LaunchedEffect(listState, durationMs, count, cellPx, totalPx) {
            snapshotFlow {
                listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
            }.collect { (idx, off) ->
                if (scrubbing) {
                    val t = timeForPxFresh(idx * cellPxState + off)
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
        // fractional pixel offset for the current playback time. Sub-
        // half-pixel moves are skipped (L1) so a paused strip does not
        // churn scrollToItem at 120Hz.
        LaunchedEffect(durationMs, count, cellPx, totalPx) {
            var lastPx = -1f
            while (true) {
                withFrameMillis { }
                if (!scrubbing && !listState.isScrollInProgress &&
                    durationMs > 0 && count > 1
                ) {
                    val pos = positionState.value.coerceIn(0, durationMs)
                    displayTimeState.longValue = pos
                    val px = totalPx * pos / durationMs
                    if (abs(px - lastPx) >= 0.5f) {
                        lastPx = px
                        val idx = (px / cellPx).toInt().coerceIn(0, count - 1)
                        val off = (px - idx * cellPx).roundToInt()
                        listState.scrollToItem(idx, off)
                    }
                } else {
                    lastPx = -1f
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
                        .clip(RoundedCornerShape(24.dp))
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
                        style = MaterialTheme.typography.bodySmall,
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
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.DarkGray)
                            )
                        }
                    } else {
                        items(frames.size) { idx ->
                            val bmp = frames[idx]
                            Box(
                                Modifier.size(cellW, cellH)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.DarkGray)
                                    .pointerInput(idx, cellPx, totalPx, durationMs, count) {
                                        detectTapGestures {
                                            // Tap goes through scrub-start
                                            // like a drag (M4) so
                                            // wasPlayingBeforeScrub is set
                                            // and a paused video never
                                            // starts playing on its own. A
                                            // new tap cancels the previous
                                            // tap animation.
                                            tapJob?.cancel()
                                            tapJob = scope.launch {
                                                if (!scrubbing) {
                                                    scrubbing = true
                                                    onScrubStart()
                                                }
                                                try {
                                                    listState.animateScrollToItem(idx)
                                                    val t = timeForPxFresh(
                                                        idx * cellPxState
                                                    )
                                                    displayTimeState.longValue = t
                                                    scrubbing = false
                                                    dragEnded = false
                                                    onScrubEnd(t)
                                                } catch (e: CancellationException) {
                                                    // Superseded by a newer
                                                    // tap or a real drag;
                                                    // that path owns the
                                                    // scrub end.
                                                }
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
                        .clip(RoundedCornerShape(8.dp))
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
    startFraction: Float = 0f,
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
        // Disk cache first. A file that exists but decodes to null is a
        // corrupt/partial write — treat it as a miss and delete it so
        // the cell is not permanently dark (L5).
        var allCached = true
        for (i in 0 until count) {
            currentCoroutineContext().ensureActive()
            val f = java.io.File(dir, "f$i.jpg")
            if (f.exists() && f.length() > 0) {
                val decoded =
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath)
                if (decoded != null) {
                    frames[i] = decoded
                } else {
                    allCached = false
                    runCatching { f.delete() }
                }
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
            // Extract outward from the playhead first: the strip
            // shows frames around the current position, so those
            // must land first. Sequential 0..N extraction left the
            // visible cells gray for minutes whenever the CPU was
            // busy (e.g. subtitle generation running alongside).
            val startIdx = (startFraction.coerceIn(0f, 1f) * (count - 1))
                .toInt().coerceIn(0, count - 1)
            val order = (0 until count).sortedBy { kotlin.math.abs(it - startIdx) }
            var extracted = 0
            for (i in order) {
                // Cooperative cancellation every iteration (H3): a
                // cancelled job must stop instead of fighting playback.
                currentCoroutineContext().ensureActive()
                if (frames[i] != null) continue
                val tMs = if (count == 1) 0L else durationMs * i / (count - 1)
                // getScaledFrameAtTime THROWS on aspect-ratio
                // mismatch (landscape video into a 162x192 box)
                // instead of returning null — with both calls in
                // one try, the throw skipped the getFrameAtTime
                // fallback entirely and every frame stayed null
                // (permanently gray strip). Each attempt gets
                // its own runCatching now.
                fun grabFrame(): Bitmap? {
                    runCatching {
                        retriever.getScaledFrameAtTime(
                            tMs * 1000,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            162, 192
                        )
                    }.getOrNull()?.let { return it }
                    val raw = runCatching {
                        retriever.getFrameAtTime(
                            tMs * 1000,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                        )
                    }.getOrNull() ?: return null
                    val ratio = 162f / raw.width.coerceAtLeast(1)
                    if (raw.width <= 162) return raw
                    val scaled = Bitmap.createScaledBitmap(
                        raw, 162,
                        (raw.height * ratio).roundToInt().coerceAtLeast(1), true
                    )
                    // Recycle the full-res raw after scaling (L6):
                    // a 4K frame is ~33MB transient.
                    if (scaled !== raw) raw.recycle()
                    return scaled
                }
                var bmp = grabFrame()
                if (bmp == null) {
                    // A busy decoder (playback + background work)
                    // can transiently return no frame; one retry
                    // after a breather instead of a permanent hole.
                    kotlinx.coroutines.delay(300)
                    bmp = grabFrame()
                }
                currentCoroutineContext().ensureActive()
                if (bmp != null) {
                    frames[i] = bmp
                    // Atomic cache write: tmp + rename (L5), so a process
                    // death mid-write never leaves a truncated jpg.
                    runCatching {
                        val target = java.io.File(dir, "f$i.jpg")
                        val tmp = java.io.File(dir, "f$i.jpg.tmp")
                        java.io.FileOutputStream(tmp).use {
                            bmp.compress(Bitmap.CompressFormat.JPEG, 75, it)
                        }
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    }
                    // Batch UI updates (first frame immediately so
                    // the strip never sits fully gray): emitting per
                    // frame recomposes the strip ~100 times.
                    extracted++
                    if (extracted == 1 || extracted % 3 == 0) {
                        onUpdate(frames.toList())
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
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
    diskOnly: Boolean = false,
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
        // Preview frames are decoded at ~320px wide — the scrub preview
        // never needs 480px, and 61 frames at 480x480 was ~160MB (H4).
        fun scaleDown(bmp: Bitmap): Bitmap {
            if (bmp.width <= 320) return bmp
            val ratio = 320f / bmp.width
            val scaled = Bitmap.createScaledBitmap(
                bmp, 320,
                (bmp.height * ratio).roundToInt().coerceAtLeast(1), true
            )
            if (scaled !== bmp) bmp.recycle()
            return scaled
        }
        val result = mutableMapOf<Int, Bitmap>()
        val cachedSecs = mutableSetOf<Int>()
        for (s in from..to) {
            currentCoroutineContext().ensureActive()
            val f = java.io.File(dir, "s$s.jpg")
            if (diskOnly && f.exists() && f.length() > 0) {
                // Background pre-extraction only fills the disk cache;
                // decoding cached frames into memory would be waste.
                cachedSecs += s
                continue
            }
            if (f.exists() && f.length() > 0) {
                val decoded =
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath)
                if (decoded != null) {
                    result[s] = scaleDown(decoded)
                } else {
                    // Corrupt cache entry: delete so it re-extracts (L5).
                    runCatching { f.delete() }
                }
            }
        }
        if (result.isNotEmpty() && !diskOnly) onLoaded(result.toMap())
        val missing = (from..to).filter { it !in result && it !in cachedSecs }
        if (missing.isEmpty()) return@withContext

        val retriever = MediaMetadataRetriever()
        try {
            if (uri.scheme == "http" || uri.scheme == "https") {
                retriever.setDataSource(uri.toString(), headers)
            } else {
                retriever.setDataSource(context, uri)
            }
            for (s in missing) {
                // Cooperative cancellation every iteration (H3).
                currentCoroutineContext().ensureActive()
                // OPTION_CLOSEST_SYNC: preview frames snap to the
                // nearest keyframe instead of exact-decoding from up
                // to 8s back per frame, which starved the player
                // decoder during scrubbing on long-GOP video.
                // Each attempt is runCatching-wrapped:
                // getScaledFrameAtTime throws on some aspect ratios,
                // and the throw must not skip the full-frame fallback.
                fun grabFine(): Bitmap? {
                    runCatching {
                        retriever.getScaledFrameAtTime(
                            s * 1_000_000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            320, 320
                        )
                    }.getOrNull()?.let { return it }
                    val raw = runCatching {
                        retriever.getFrameAtTime(
                            s * 1_000_000L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                        )
                    }.getOrNull() ?: return null
                    return scaleDown(raw)
                }
                var bmp = grabFine()
                if (bmp == null) {
                    // A busy decoder (playback + background work)
                    // can transiently return no frame; one retry
                    // after a breather instead of a permanent hole.
                    kotlinx.coroutines.delay(300)
                    bmp = grabFine()
                }
                currentCoroutineContext().ensureActive()
                if (bmp != null) {
                    runCatching {
                        val target = java.io.File(dir, "s$s.jpg")
                        val tmp = java.io.File(dir, "s$s.jpg.tmp")
                        java.io.FileOutputStream(tmp).use {
                            bmp.compress(Bitmap.CompressFormat.JPEG, 80, it)
                        }
                        if (!tmp.renameTo(target)) {
                            tmp.copyTo(target, overwrite = true)
                            tmp.delete()
                        }
                    }
                    if (diskOnly) {
                        bmp.recycle()
                        // Pace background extraction so it never
                        // starves playback decoding.
                        kotlinx.coroutines.delay(30)
                    } else {
                        result[s] = bmp
                        if (result.size % 10 == 0) onLoaded(result.toMap())
                    }
                }
            }
            if (!diskOnly) onLoaded(result.toMap())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Fine frames are best-effort
        } finally {
            runCatching { retriever.release() }
        }
    }
}

/**
 * Cap the scrub-preview disk caches (filmstrip + finefilm) at ~300MB
 * total: delete oldest per-video directories first, never the current
 * video's. Runs on IO before background pre-extraction starts.
 */
private suspend fun prunePreviewCache(
    context: android.content.Context,
    keepCacheKey: String
) {
    withContext(Dispatchers.IO) {
        runCatching {
            val keepHash = keepCacheKey.hashCode().toString(16)
            val dirs = listOf("filmstrip", "finefilm").flatMap { name ->
                java.io.File(context.cacheDir, name)
                    .listFiles()?.filter { it.isDirectory } ?: emptyList()
            }
            fun dirBytes(d: java.io.File): Long =
                d.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            var total = dirs.sumOf { dirBytes(it) }
            val cap = 300L * 1024 * 1024
            if (total <= cap) return@runCatching
            val oldestFirst = dirs
                .filter { !it.name.startsWith(keepHash) }
                .sortedBy { it.lastModified() }
            for (d in oldestFirst) {
                if (total <= cap) break
                val bytes = dirBytes(d)
                if (d.deleteRecursively()) total -= bytes
            }
        }
    }
}
