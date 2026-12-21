package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Size
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import android.widget.Toast
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cjy.gallery.data.GalleryPrefs
import com.cjy.gallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class OrganizeAction { KEEP, TRASH, FAVORITE, MOVE }

private fun formatResidueSize(bytes: Long): String = when {
    bytes >= 1_073_741_824L -> "%.2f GB".format(bytes / 1_073_741_824.0)
    bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

data class LastAction(
    val item: MediaItem,
    val action: OrganizeAction,
    val fromPath: String = "",
    val toPath: String = ""
)

/**
 * Organize session state, hoisted to the host (build-40): opening
 * the viewer from a card swaps the whole shell composition, so
 * progress kept in OrganizeMode-local `remember` would reset.
 * The host owns one session per filter key; back from the viewer
 * returns to the same card with progress intact.
 */
class OrganizeSessionState(val snapshot: List<MediaItem>) {
    var index by mutableIntStateOf(0)
    // Full undo history (newest last): undo walks back card by
    // card through everything done this session, not just the
    // single most recent action.
    val history = mutableStateListOf<LastAction>()
}

/**
 * Slidebox-style organizer: one item full-screen.
 * Swipe right = keep, swipe left = trash, swipe up = favorite.
 * Buttons mirror the gestures; undo restores the last action.
 * Tapping the card opens the standard viewer/player (build-40).
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OrganizeMode(
    items: List<MediaItem>,
    // H8: snapshot the queue on entry. Trash/move reloads shrink `items`,
    // so advancing an index into the live list would skip the next unseen
    // item (double advance). Progress counts against the snapshot; the
    // current card resolves live by id so favorite state stays fresh.
    session: OrganizeSessionState,
    albumPaths: List<Pair<String, String>>, // (display name, relativePath)
    onTrash: (MediaItem) -> Unit,
    // Trash the whole orphan game-residue folder of the current
    // card (one trash entry, restorable). Only offered on cards
    // tagged 游戏残留.
    onTrashGameFolder: (MediaItem) -> Unit = {},
    onFavorite: (MediaItem) -> Unit,
    onMove: (MediaItem, String) -> Unit,
    onBackup: (MediaItem) -> Unit = {},
    onUndo: (LastAction) -> Unit,
    onExit: () -> Unit,
    // Build-40: tap the card (or its expand icon) to open the full
    // viewer/player for the current item.
    onOpenItem: (MediaItem) -> Unit = {},
    // Delete an album from the move picker: photos move to Pictures/
    // root and the album entry is removed (same semantics as the
    // album menu's 删除相册（照片保留）).
    onDeleteAlbum: (path: String, name: String) -> Unit = { _, _ -> },
    // Clear saved organize progress so every item is queued again.
    onResetProgress: () -> Unit = {},
    // Inner screen: card in the center, album target rail on the right
    // (tap a target or drag the card onto it to move).
    expanded: Boolean = false
) {
    val context = LocalContext.current
    val snapshot = session.snapshot
    val liveById = remember(items) { items.associateBy { it.id } }
    var index by session::index
    val history = session.history
    val lastAction = history.lastOrNull()
    var showAlbumPicker by remember { mutableStateOf(false) }
    // Orphan game-residue card awaiting whole-folder trash confirm.
    var pendingGameFolder by remember { mutableStateOf<MediaItem?>(null) }
    // Undo in flight: the reversal (restore/unfavorite/move-back)
    // lands asynchronously — direct write, consent dialog, then
    // reload. Build-87: index and history only commit once the
    // live item proves the reversal landed. The old flow
    // decremented immediately and waited on undoingId forever:
    // a denied consent or failed restore wedged the card on the
    // trashed item with a latched load error (build-86 report:
    // 点回退还是不显示图片).
    var pendingUndo by remember { mutableStateOf<LastAction?>(null) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    // Card animation state (UI batch): advance() plays a 220ms
    // fly-out first and commits index/history/callbacks only
    // after it finishes; `exiting` blocks re-entry (buttons,
    // drags, undo, external-delete auto-advance) meanwhile.
    // animX/animY are the single source of card position: drags
    // snap them, release springs them back, advance animates
    // them off screen.
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val animX = remember { Animatable(0f) }
    val animY = remember { Animatable(0f) }
    val exitAlpha = remember { Animatable(1f) }
    val exitScale = remember { Animatable(1f) }
    // Start at the entrance pose so the first frame is already
    // mid-entrance instead of flashing full-size for one frame.
    val enterScale = remember { Animatable(0.94f) }
    val enterAlpha = remember { Animatable(0f) }
    var exiting by remember { mutableStateOf(false) }
    var justExited by remember { mutableStateOf(false) }

    val total = snapshot.size
    // Build-87 (Gemini review): app-trash restore re-scans the
    // file under a NEW MediaStore id, and a moved scanned file
    // changes id too — resolving live strictly by snapshot id
    // then reads "externally deleted" and instantly re-trashes
    // the card the user just restored. Fall back to same
    // name+size, non-trashed.
    fun resolveLive(snap: MediaItem): MediaItem? =
        liveById[snap.id] ?: items.firstOrNull {
            it.name == snap.name && it.sizeBytes == snap.sizeBytes && !it.isTrashed
        }
    val current = snapshot.getOrNull(index)?.let { resolveLive(it) ?: it }

    // Build-40: if the current card was deleted outside organize
    // (e.g. in the viewer opened from the card), count it as
    // processed and move on instead of showing a stale card.
    LaunchedEffect(liveById, index) {
        // A fly-out is committing this card; the effect re-runs
        // on the index change that follows and judges the new
        // card then.
        if (exiting) return@LaunchedEffect
        val snapItem = snapshot.getOrNull(index) ?: return@LaunchedEffect
        val live = resolveLive(snapItem)
        // Cache-dir cards in a stale snapshot (built before the
        // build-85 exclusion): they can never become live again,
        // so skip them silently — pushing a fake TRASH history
        // entry would poison undo.
        if (com.cjy.gallery.data.FormatSupport.isExcludedPath(
                snapItem.filePath ?: snapItem.relativePath
            )
        ) {
            index++
            return@LaunchedEffect
        }
        // Game-residue cards whose whole folder was trashed:
        // skip silently too — per-item undo cannot restore one
        // file out of a folder entry (restore lives in the
        // trash tab, for the folder as a whole).
        val residueRoot = snapItem.gameResidueRoot
        if (residueRoot != null && !java.io.File(residueRoot).exists()) {
            index++
            return@LaunchedEffect
        }
        if (snapItem.id == pendingUndo?.item?.id) {
            // Undo in flight for this card: the confirm effect
            // below owns it; don't mistake the restore gap for a
            // fresh external deletion.
            return@LaunchedEffect
        }
        if (live == null || live.isTrashed) {
            history.add(
                LastAction(
                    snapItem, OrganizeAction.TRASH, fromPath = snapItem.relativePath
                )
            )
            index++
        }
    }

    // Undo confirm: commit (pop history, step back) only when the
    // live item proves the reversal landed. App-trash restores
    // re-scan into a NEW MediaStore id, so for TRASH a vanished
    // row plus a same-name live item also counts as landed.
    LaunchedEffect(liveById, pendingUndo) {
        val la = pendingUndo ?: return@LaunchedEffect
        val live = resolveLive(la.item)
        // Scanned items carry an absolute parent path while
        // MediaStore rows carry a relative one; compare after
        // stripping storage roots (Gemini review).
        fun normPath(p: String): String = p.trimEnd('/')
            .removePrefix("/storage/emulated/0/")
            .removePrefix("/sdcard/")
        val landed = when (la.action) {
            OrganizeAction.TRASH -> live != null && !live.isTrashed
            OrganizeAction.FAVORITE -> live != null && !live.isFavorite
            OrganizeAction.MOVE -> live != null &&
                normPath(live.relativePath) == normPath(la.fromPath)
            OrganizeAction.KEEP -> true
        }
        if (landed) {
            history.remove(la)
            if (index > 0) index--
            pendingUndo = null
        }
    }

    // Undo timeout: consent denied or restore failed — release
    // the card, keep the history entry so undo can be retried,
    // and say so instead of wedging on a broken card. 60s, not
    // 15 (Gemini review): a system consent dialog the user is
    // still reading must not expire mid-decision.
    LaunchedEffect(pendingUndo) {
        val la = pendingUndo ?: return@LaunchedEffect
        delay(60_000)
        if (pendingUndo == la) {
            pendingUndo = null
            Toast.makeText(
                context, "恢复没完成，再点一次撤销重试", Toast.LENGTH_LONG
            ).show()
        }
    }

    // Entrance: cards arriving without a fly-out (first card,
    // undo step-back, external skip) scale/fade in. Cards
    // revealed by a fly-out are already on screen as the
    // backdrop, so they skip the entrance (no shrink-pop).
    LaunchedEffect(current?.id) {
        if (justExited) {
            justExited = false
            return@LaunchedEffect
        }
        if (current == null) return@LaunchedEffect
        enterScale.snapTo(0.94f)
        enterAlpha.snapTo(0f)
        launch { enterScale.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 300f)) }
        launch { enterAlpha.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 300f)) }
    }

    fun advance(action: OrganizeAction, toPath: String = "") {
        // No swiping while an undo is unconfirmed: index/history
        // commit on landing, a swipe now would desync both.
        // Same while a fly-out is running.
        if (pendingUndo != null || exiting) return
        val item = current ?: return
        exiting = true
        scope.launch {
            // Fly out first (220ms FastOutLinearIn), commit after:
            // the card keeps showing its content while it leaves,
            // and a cancelled scope (leaving organize mid-flight)
            // simply re-queues the card unreviewed.
            val widthPx = with(density) { configuration.screenWidthDp.dp.toPx() }
            val heightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
            val spec = tween<Float>(220, easing = FastOutLinearInEasing)
            coroutineScope {
                launch { exitAlpha.animateTo(0f, spec) }
                when (action) {
                    OrganizeAction.TRASH ->
                        launch { animX.animateTo(-widthPx * 0.9f, spec) }
                    OrganizeAction.FAVORITE -> {
                        launch { animY.animateTo(-heightPx * 0.5f, spec) }
                        launch { exitScale.animateTo(0.7f, spec) }
                    }
                    else ->
                        launch { animX.animateTo(widthPx * 0.9f, spec) }
                }
            }
            history.add(
                LastAction(item, action, fromPath = item.relativePath, toPath = toPath)
            )
            if (history.size > 500) history.removeAt(0)
            // Persist progress: every reviewed card (keep included) is
            // marked organized so the next session starts from unreviewed
            // items instead of making the user re-swipe everything.
            com.cjy.gallery.data.GalleryPrefs.markOrganized(
                context,
                com.cjy.gallery.data.GalleryPrefs.organizeKey(
                    item.id, item.sizeBytes, item.dateAddedSec
                )
            )
            when (action) {
                OrganizeAction.KEEP -> {}
                OrganizeAction.TRASH -> onTrash(item)
                OrganizeAction.FAVORITE -> onFavorite(item)
                OrganizeAction.MOVE -> onMove(item, toPath)
            }
            animX.snapTo(0f)
            animY.snapTo(0f)
            exitAlpha.snapTo(1f)
            exitScale.snapTo(1f)
            offsetX = 0f
            offsetY = 0f
            justExited = true
            index++
            exiting = false
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        // Top bar
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onExit) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                "整理模式", color = Color.White,
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.weight(1f))
            Text(
                if (total == 0) "0/0" else "${(index + 1).coerceAtMost(total)}/$total",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
            var showResetConfirm by remember { mutableStateOf(false) }
            IconButton(onClick = { showResetConfirm = true }) {
                Icon(
                    Icons.Filled.RestartAlt,
                    contentDescription = "重置整理进度",
                    tint = Color.White
                )
            }
            if (showResetConfirm) {
                AlertDialog(
                    onDismissRequest = { showResetConfirm = false },
                    title = { Text("重置整理进度？", style = MaterialTheme.typography.titleMedium) },
                    text = { Text("已整理过的照片会重新出现在整理队列里，照片本身不受影响。") },
                    confirmButton = {
                        TextButton(onClick = {
                            showResetConfirm = false
                            onResetProgress()
                        }) { Text("重置") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
                    }
                )
            }
            IconButton(
                onClick = {
                    val la = lastAction ?: return@IconButton
                    if (pendingUndo != null) return@IconButton
                    com.cjy.gallery.data.GalleryPrefs.unmarkOrganized(
                        context,
                        com.cjy.gallery.data.GalleryPrefs.organizeKey(
                            la.item.id, la.item.sizeBytes, la.item.dateAddedSec
                        )
                    )
                    // KEEP has nothing to reverse: commit at once.
                    // Everything else commits in the confirm
                    // effect once the live item proves it landed.
                    if (la.action == OrganizeAction.KEEP) {
                        history.removeAt(history.lastIndex)
                        if (index > 0) index--
                    } else {
                        pendingUndo = la
                        onUndo(la)
                    }
                },
                enabled = lastAction != null && pendingUndo == null && !exiting
            ) {
                Icon(
                    Icons.Filled.Undo,
                    contentDescription = "撤销",
                    tint = if (lastAction != null && pendingUndo == null && !exiting) {
                        Color.White
                    } else {
                        Color.Gray
                    }
                )
            }
        }
        androidx.compose.material3.LinearWavyProgressIndicator(
            progress = { if (total == 0) 0f else index.toFloat() / total },
            modifier = Modifier.fillMaxWidth().height(6.dp),
            color = MaterialTheme.colorScheme.primary
        )

        if (current == null) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "整理完了 🎉", color = Color.White,
                        style = MaterialTheme.typography.titleLarge
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = onExit) { Text("返回相册") }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onResetProgress) {
                        Text("重置进度，重新整理全部")
                    }
                }
            }
            return@Column
        }

        @Composable
        fun CardArea(areaModifier: Modifier) {
        val cur = current ?: return
        val thresholdPx = with(LocalDensity.current) { 90.dp.toPx() }
        val backdropShiftPx = with(LocalDensity.current) { 10.dp.toPx() }
        val next = snapshot.getOrNull(index + 1)?.let { resolveLive(it) ?: it }
        fun springBack() {
            scope.launch {
                launch { animX.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 350f)) }
                animY.animateTo(0f, spring(dampingRatio = 0.75f, stiffness = 350f))
            }
        }
        Box(
            areaModifier
                .padding(12.dp)
                // Inner screen: long-press drag the card onto an album
                // target. Quick swipes still win (drag needs long-press).
                .mediaDragSource(expanded, cur.id) { emptySet() }
                .pointerInput(cur.id, thresholdPx) {
                    detectDragGestures(
                        onDragStart = {
                            if (!exiting) {
                                // Grab mid-spring: continue from the
                                // card's current visual position.
                                offsetX = animX.value
                                offsetY = animY.value
                                dragging = true
                            }
                        },
                        onDragEnd = {
                            dragging = false
                            if (!exiting) {
                                when {
                                    offsetX > thresholdPx -> advance(OrganizeAction.KEEP)
                                    offsetX < -thresholdPx -> advance(OrganizeAction.TRASH)
                                    offsetY < -thresholdPx -> advance(OrganizeAction.FAVORITE)
                                    else -> springBack()
                                }
                            }
                            offsetX = 0f
                            offsetY = 0f
                        },
                        onDragCancel = {
                            dragging = false
                            offsetX = 0f
                            offsetY = 0f
                            if (!exiting) springBack()
                        }
                    ) { change, drag ->
                        change.consume()
                        if (!exiting) {
                            offsetX += drag.x
                            offsetY += drag.y
                            // Direct follow (no spring lag while
                            // dragging); snap cancels any settle
                            // animation still running.
                            val sx = offsetX
                            val sy = offsetY
                            scope.launch {
                                animX.snapTo(sx)
                                animY.snapTo(sy)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Next-card backdrop: revealed as the front card is
            // dragged away (scale 0.96→1, alpha 0.5→1, rises
            // 10dp→0), so the queue never shows a void mid-swipe.
            if (next != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = (maxOf(abs(animX.value), abs(animY.value)) / thresholdPx)
                                .coerceIn(0f, 1f)
                            scaleX = 0.96f + 0.04f * p
                            scaleY = scaleX
                            alpha = 0.5f + 0.5f * p
                            translationY = backdropShiftPx * (1f - p)
                        }
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.Black)
                ) {
                    CardContent(next)
                }
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .offset { IntOffset(animX.value.roundToInt(), animY.value.roundToInt()) }
                    .graphicsLayer {
                        rotationZ = (animX.value / 12f).coerceIn(-12f, 12f)
                        alpha = exitAlpha.value * enterAlpha.value
                        scaleX = exitScale.value * enterScale.value
                        scaleY = scaleX
                    }
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.Black)
                    // Build-40: tap opens the full viewer/player.
                    // detectTapGestures cancels once movement passes
                    // touch slop, so swipe-to-organize (parent drag
                    // detector) and long-press drag-to-album keep
                    // working; the !dragging guard is belt-and-braces.
                    .pointerInput(cur.id) {
                        detectTapGestures(
                            onTap = { if (!dragging && !exiting) onOpenItem(cur) }
                        )
                    }
            ) {
                CardContent(cur)
                // Swipe hint overlays: fade/scale in with drag
                // progress toward the threshold.
                val progressX = animX.value / thresholdPx
                val progressY = animY.value / thresholdPx
                when {
                    progressX > 0.05f -> HintBadge(
                        "保留", Color(0xFF2E7D32), Alignment.TopStart,
                        progress = progressX.coerceIn(0f, 1f)
                    )
                    progressX < -0.05f -> HintBadge(
                        "回收站", Color(0xFFC62828), Alignment.TopEnd,
                        progress = (-progressX).coerceIn(0f, 1f)
                    )
                    progressY < -0.05f -> HintBadge(
                        "收藏", Color(0xFFAD1457), Alignment.TopCenter,
                        progress = (-progressY).coerceIn(0f, 1f)
                    )
                }
                // Undo in flight: the card on screen is still the
                // next one (index steps back only when the
                // reversal lands), so the restoring state is an
                // overlay on whatever card is showing — an
                // id-matched placeholder could never render
                // (Gemini review).
                if (pendingUndo != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.White)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "恢复中…",
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
                // Orphan game-residue badge on the card itself.
                if (cur.gameResidueDir != null) {
                    Row(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Folder,
                            contentDescription = null,
                            tint = Color(0xFFFFCC80),
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "游戏残留",
                            color = Color(0xFFFFCC80),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
                // Build-40: explicit "open" affordance (tap target
                // mirrors tapping anywhere on the card).
                IconButton(
                    onClick = { onOpenItem(cur) },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.5f))
                ) {
                    Icon(
                        Icons.Filled.OpenInFull,
                        contentDescription = "打开查看",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }


        }

        if (expanded) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                CardArea(Modifier.weight(1f).fillMaxHeight())
                OrganizeAlbumRail(
                    albumPaths = albumPaths,
                    currentPath = current.relativePath,
                    onPick = { path, name ->
                        if (pendingUndo == null && !exiting) {
                            android.widget.Toast.makeText(
                                context, "移动到「$name」", android.widget.Toast.LENGTH_SHORT
                            ).show()
                            advance(OrganizeAction.MOVE, toPath = path)
                        }
                    },
                    onNewAlbum = { showAlbumPicker = true },
                    onDropCurrent = { path, name ->
                        if (pendingUndo == null && !exiting) {
                            android.widget.Toast.makeText(
                                context, "移动到「$name」", android.widget.Toast.LENGTH_SHORT
                            ).show()
                            advance(OrganizeAction.MOVE, toPath = path)
                        }
                    },
                    onDeleteAlbum = onDeleteAlbum,
                    currentId = current.id
                )
            }
        } else {
            CardArea(Modifier.weight(1f).fillMaxWidth())
        }

        Text(
            "${current.name} · ${current.bucketName}",
            color = Color.LightGray,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        // Orphan game residue: badge + whole-folder trash. The
        // folder belongs to a game that is no longer installed,
        // so deleting it folder-by-folder frees the space
        // without hundreds of single-card swipes.
        if (current.gameResidueDir != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.errorContainer)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "游戏残留 · ${current.gameResidueDir}",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.width(8.dp))
                TextButton(
                    onClick = { pendingGameFolder = current },
                    enabled = !exiting && pendingUndo == null
                ) {
                    Text(
                        "删除整个文件夹",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))

        // Portrait (cover screen): the recent-move quick row sits
        // right on the card screen, so one tap moves the card
        // without opening the album picker. The expanded layout
        // already carries the same row inside the album rail.
        // Hidden in short split-screen windows so the action
        // buttons can never be pushed off screen.
        val tallEnough =
            androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp > 600
        if (!expanded && tallEnough) {
            Box(Modifier.padding(horizontal = 16.dp)) {
                RecentMoveTargetsRow(
                    albums = albumPaths,
                    currentPath = current.relativePath,
                    onPick = { path, name ->
                        // advance() silently drops input while an
                        // undo is pending; don't toast a move that
                        // will not happen.
                        if (pendingUndo == null && !exiting) {
                            android.widget.Toast.makeText(
                                context, "移动到「$name」", android.widget.Toast.LENGTH_SHORT
                            ).show()
                            advance(OrganizeAction.MOVE, toPath = path)
                        }
                    },
                    refreshKey = current.id
                )
            }
        }

        // Action buttons
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActionButton(Icons.Filled.Delete, "删除", MaterialTheme.colorScheme.error, enabled = !exiting) {
                advance(OrganizeAction.TRASH)
            }
            ActionButton(Icons.Filled.Folder, "移动", MaterialTheme.colorScheme.onSurface, enabled = !exiting) {
                showAlbumPicker = true
            }
            ActionButton(
                androidx.compose.material.icons.Icons.Filled.CloudUpload, "备份",
                MaterialTheme.colorScheme.onSurface, enabled = !exiting
            ) {
                onBackup(current)
                advance(OrganizeAction.KEEP)
            }
            ActionButton(Icons.Filled.Favorite, "收藏", StatusColors.FavoritePink, enabled = !exiting) {
                advance(OrganizeAction.FAVORITE)
            }
            ActionButton(Icons.Filled.Check, "保留", MaterialTheme.colorScheme.onSurface, enabled = !exiting) {
                advance(OrganizeAction.KEEP)
            }
        }
        Text(
            "点卡片打开查看 · 右滑保留 · 左滑删除 · 上滑收藏",
            color = Color.Gray,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp)
        )
    }

    pendingGameFolder?.let { target ->
        val dirInfo = com.cjy.gallery.data.GameDataDetector.orphanDirs.value
            .firstOrNull { it.path == target.gameResidueRoot }
        AlertDialog(
            onDismissRequest = { pendingGameFolder = null },
            title = { Text("删除整个游戏残留文件夹？", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "「${target.gameResidueDir}」是已卸载游戏留下的文件夹" +
                        (dirInfo?.let {
                            "，共 ${it.fileCount} 个文件（其中图片/视频 ${it.mediaCount} 个），" +
                                "占用 ${formatResidueSize(it.totalBytes)}"
                        } ?: "") +
                        "。整个文件夹将移入回收站，在回收站里可以恢复；" +
                        "彻底删除需要在回收站里再确认。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingGameFolder = null
                    onTrashGameFolder(target)
                }) { Text("移入回收站", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingGameFolder = null }) { Text("取消") }
            }
        )
    }

    if (showAlbumPicker) {
        AlbumPickerDialog(
            albums = albumPaths,
            currentPath = current?.relativePath ?: "",
            isVideo = current?.isVideo == true,
            onDismiss = { showAlbumPicker = false },
            onPick = { path, albumName ->
                showAlbumPicker = false
                if (pendingUndo == null && !exiting) {
                    android.widget.Toast.makeText(
                        context, "移动到「$albumName」", android.widget.Toast.LENGTH_SHORT
                    ).show()
                    advance(OrganizeAction.MOVE, toPath = path)
                }
            },
            onDeleteAlbum = onDeleteAlbum
        )
    }
}


/**
 * Slidebox-style quick row for the move picker: albums the user
 * most recently moved items into, newest first (the newest chip is
 * highlighted). Detected from actual move history recorded in
 * GalleryPrefs; only albums that still exist and are not the
 * item's current album are offered. Renders nothing until the
 * user has moved something at least once.
 */
@Composable
internal fun RecentMoveTargetsRow(
    albums: List<Pair<String, String>>,
    currentPath: String,
    onPick: (path: String, albumName: String) -> Unit,
    // Pass a value that changes after each move (e.g. the current
    // card id) so a long-lived rail re-reads the move history
    // instead of showing a stale order.
    refreshKey: Any? = Unit
) {
    val context = LocalContext.current
    val recents = remember(albums, currentPath, refreshKey) {
        val byPath = albums.distinctBy { it.second.trimEnd('/') }
            .associateBy { it.second.trimEnd('/') }
        GalleryPrefs.recentMoveTargets(context, 12)
            .mapNotNull { (_, path) -> byPath[path.trimEnd('/')] }
            .filter { it.second.trimEnd('/') != currentPath.trimEnd('/') }
            .take(6)
    }
    if (recents.isEmpty()) return
    Column {
        Text(
            "最近挪到",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(top = 2.dp, bottom = 6.dp)
        )
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            recents.forEachIndexed { i, (name, path) ->
                val chipContent =
                    if (i == 0) MaterialTheme.colorScheme.onPrimary
                    else MaterialTheme.colorScheme.onSurface
                Row(
                    Modifier
                        .pressScale()
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            if (i == 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                        .clickable { onPick(path, name) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = chipContent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        name, color = chipContent,
                        style = MaterialTheme.typography.bodySmall, maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/**
 * Inner-screen organize target rail: tap an album to move the current
 * card there, or drag the card onto it. Swipe gestures and the bottom
 * buttons keep working exactly as on the cover screen.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OrganizeAlbumRail(
    albumPaths: List<Pair<String, String>>,
    currentPath: String,
    currentId: Long,
    onPick: (String, String) -> Unit,
    onNewAlbum: () -> Unit,
    onDropCurrent: (String, String) -> Unit,
    onDeleteAlbum: (String, String) -> Unit = { _, _ -> }
) {
    val railContext = LocalContext.current
    var dropHighlight by remember { mutableStateOf<String?>(null) }
    var showNameDialog by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    val visible = remember(albumPaths, query) {
        val deduped = albumPaths.distinctBy { it.second.trimEnd('/') }
        val q = query.trim()
        if (q.isEmpty()) deduped
        else deduped.filter { it.first.contains(q, ignoreCase = true) }
    }
    Column(
        Modifier.width(260.dp).fillMaxHeight()
            .background(Color(0xFF101014))
            .padding(vertical = 8.dp)
    ) {
        Text(
            "移动到相册",
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
        Text(
            "点相册直接移动 · 长按卡片拖过来 · 长按相册删除",
            color = Color.Gray,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 14.dp)
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = {
                Text(
                    "搜索相册", color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            },
            leadingIcon = {
                Icon(Icons.Filled.Search, contentDescription = "搜索相册", tint = Color.Gray, modifier = Modifier.size(18.dp))
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { query = "" }) {
                        Icon(Icons.Filled.Close, contentDescription = "清空搜索", tint = Color.Gray, modifier = Modifier.size(18.dp))
                    }
                }
            },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp)
        )
        Spacer(Modifier.height(8.dp))
        if (query.isEmpty()) {
            Box(Modifier.padding(horizontal = 10.dp)) {
                RecentMoveTargetsRow(albumPaths, currentPath, refreshKey = currentId, onPick = onPick)
            }
        }
        if (visible.isEmpty()) {
            Text(
                "没有匹配的相册",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            )
        }
        LazyColumn(Modifier.weight(1f)) {
            items(visible, key = { it.second.trimEnd('/') }) { (name, path) ->
                val isCurrent = path.trimEnd('/') == currentPath.trimEnd('/')
                val highlighted = dropHighlight == path
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .mediaDropTarget(
                            onHover = { hover ->
                                dropHighlight = if (hover) path else null
                            },
                            onDrop = { ids ->
                                if (currentId in ids && !isCurrent) {
                                    onDropCurrent(path, name)
                                }
                            }
                        )
                        .background(
                            if (highlighted) Color.White.copy(alpha = 0.14f)
                            else Color.Transparent
                        )
                        .then(
                            if (highlighted) {
                                Modifier.border(
                                    2.dp, MaterialTheme.colorScheme.primary,
                                    RoundedCornerShape(8.dp)
                                )
                            } else Modifier
                        )
                        .combinedClickable(
                            enabled = !isCurrent,
                            onClick = { onPick(path, name) },
                            onLongClick = { pendingDelete = name to path }
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = if (isCurrent) Color.Gray else Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        name,
                        color = if (isCurrent) Color.Gray else Color.White,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    if (isCurrent) {
                        Text(
                            "当前", color = Color.Gray,
                            style = MaterialTheme.typography.labelSmall
                        )
                    } else if (highlighted) {
                        Text(
                            "松手移动", color = MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                }
            }
        }
        TextButton(
            // Open the name dialog directly: routing through the
            // full picker made the user tap 新建 twice.
            onClick = { showNameDialog = true },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp)
        ) {
            Icon(Icons.Filled.CreateNewFolder, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text("新建相册并移动")
        }
    }
    pendingDelete?.let { (delName, delPath) ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除相册？", style = MaterialTheme.typography.titleMedium) },
            text = { Text("相册「$delName」里的照片会移到「Pictures」根目录，不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteAlbum(delPath, delName)
                    pendingDelete = null
                }) { Text("删除相册", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
    if (showNameDialog) {
        var newName by remember { mutableStateOf("") }
        val trimmed = newName.trim()
        val invalidChars = trimmed.any { it in "/\\:*?\"<>|" }
        val nameValid = trimmed.isNotEmpty() && !invalidChars &&
            trimmed != "." && trimmed != ".." &&
            albumPaths.none { it.first.equals(trimmed, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { showNameDialog = false },
            title = { Text("新建相册", style = MaterialTheme.typography.titleMedium) },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    label = { Text("相册名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val album = com.cjy.gallery.data.GalleryPrefs
                            .addCustomAlbum(railContext, trimmed)
                        showNameDialog = false
                        onPick(album.relativePath, album.name)
                    },
                    enabled = nameValid
                ) { Text("新建并移动") }
            },
            dismissButton = {
                TextButton(onClick = { showNameDialog = false }) { Text("取消") }
            }
        )
    }
}

/**
 * Card media content shared by the front card and the
 * next-card backdrop (image-only for the backdrop: same
 * rendering, no overlays or gestures).
 */
@Composable
private fun CardContent(item: MediaItem) {
    if (item.isTrashed) {
        // Trashed: the content URI is unreadable, so don't even
        // attempt a load — a failed load latches the painter in
        // Error and the card stays broken after the restore
        // lands (build-86 report).
        Box(
            Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "已在回收站",
                    tint = Color.LightGray,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "已在回收站",
                    color = Color.LightGray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    } else if (item.isVideo) {
        VideoThumb(item)
    } else {
        // Explicit load states: a bare AsyncImage over the
        // black card background renders as an eternal gray
        // slab on decode failure (build-84 field report) —
        // indistinguishable from a hang. Show progress while
        // loading and a broken-image mark on failure, like the
        // grid. Keyed by isTrashed too (build-87): a request
        // remembered by id alone never re-executes after
        // trash→restore, so the Error state latched forever.
        val cardContext = LocalContext.current
        val painter = coil.compose.rememberAsyncImagePainter(
            model = remember(item.id, item.isTrashed) {
                coil.request.ImageRequest.Builder(cardContext)
                    .data(item.uri)
                    .size(1080)
                    .memoryCacheKey("org-${item.id}-${item.isTrashed}")
                    .diskCacheKey("org-${item.id}-${item.isTrashed}")
                    .build()
            }
        )
        when (painter.state) {
            is coil.compose.AsyncImagePainter.State.Error -> {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.BrokenImage,
                            contentDescription = "无法显示",
                            tint = Color.LightGray,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "图片无法显示",
                            color = Color.LightGray,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
            is coil.compose.AsyncImagePainter.State.Loading,
            is coil.compose.AsyncImagePainter.State.Empty -> {
                Box(
                    Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = Color.White)
                }
            }
            else -> {
                Image(
                    painter = painter,
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
    }
}

@Composable
private fun HintBadge(text: String, color: Color, alignment: Alignment, progress: Float) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = alignment) {
        Text(
            text,
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier
                .graphicsLayer {
                    alpha = progress
                    scaleX = 0.8f + 0.2f * progress
                    scaleY = scaleX
                }
                .clip(RoundedCornerShape(8.dp))
                .background(color.copy(alpha = 0.92f))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    iconTint: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    // M3 tonal: neutral surfaceContainerHigh disc; color is
    // reserved for the danger (error) and favorite (pink) icons.
    // Disabled during the fly-out so a tap can't fire side
    // effects (backup) for a card that is already leaving.
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(56.dp)
                .pressScale()
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .pointerInput(Unit) {
                    detectDragGestures { _, _ -> }
                },
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = onClick,
                enabled = enabled,
                modifier = Modifier.fillMaxSize()
            ) {
                Icon(
                    icon,
                    contentDescription = label,
                    tint = if (enabled) iconTint
                    else iconTint.copy(alpha = 0.4f)
                )
            }
        }
        Text(
            label,
            color = if (enabled) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlbumPickerDialog(
    albums: List<Pair<String, String>>,
    currentPath: String,
    isVideo: Boolean,
    onDismiss: () -> Unit,
    onPick: (path: String, albumName: String) -> Unit,
    onDeleteAlbum: (path: String, albumName: String) -> Unit = { _, _ -> }
) {
    var showNameDialog by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<Pair<String, String>?>(null) }
    val visible = remember(albums, query) {
        // Same relative path can appear twice (two volumes /
        // buckets): dedupe so list keys stay unique.
        val deduped = albums.distinctBy { it.second.trimEnd('/') }
        val q = query.trim()
        if (q.isEmpty()) deduped
        else deduped.filter { it.first.contains(q, ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动到相册", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("搜索相册") },
                    leadingIcon = {
                        Icon(Icons.Filled.Search, contentDescription = "搜索相册")
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "清空搜索")
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                if (query.isEmpty()) {
                    RecentMoveTargetsRow(albums, currentPath, onPick)
                }
                if (visible.isEmpty()) {
                    Text(
                        "没有匹配的相册",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
                // Scrollable, height-bounded list: with many albums the
                // old plain Column pushed the new-album field off-screen
                // and the confirm button stayed greyed forever.
                if (visible.isNotEmpty()) {
                    Text(
                        "长按相册可删除",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                }
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp)
                ) {
                    items(visible, key = { it.second.trimEnd('/') }) { (name, path) ->
                        val isCurrent = path.trimEnd('/') == currentPath.trimEnd('/')
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .combinedClickable(
                                    enabled = !isCurrent,
                                    onClick = { onPick(path, name) },
                                    onLongClick = { pendingDelete = name to path }
                                )
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Folder,
                                contentDescription = null,
                                tint = if (isCurrent) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(24.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                name,
                                color = if (isCurrent) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCurrent) {
                                Text(
                                    "当前",
                                    color = MaterialTheme.colorScheme
                                        .onSurfaceVariant,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(
                    onClick = { showNameDialog = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.Filled.CreateNewFolder,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("新建相册并移动")
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
    pendingDelete?.let { (delName, delPath) ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除相册？", style = MaterialTheme.typography.titleMedium) },
            text = { Text("相册「$delName」里的照片会移到「Pictures」根目录，不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteAlbum(delPath, delName)
                    pendingDelete = null
                }) { Text("删除相册", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
    if (showNameDialog) {
        var newName by remember { mutableStateOf("") }
        val trimmed = newName.trim()
        val invalidChars = trimmed.any { it in "/\\:*?\"<>|" }
        val nameValid = trimmed.isNotEmpty() && !invalidChars &&
            trimmed != "." && trimmed != ".." &&
            albums.none { it.first.equals(trimmed, ignoreCase = true) }
        AlertDialog(
            onDismissRequest = { showNameDialog = false },
            title = { Text("新建相册", style = MaterialTheme.typography.titleMedium) },
            text = {
                Column {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("相册名") },
                        singleLine = true,
                        isError = newName.isNotEmpty() && !nameValid,
                        supportingText = {
                            Text(
                                when {
                                    invalidChars -> "名字里不能有 / \\ : * ? \" < > |"
                                    albums.any {
                                        it.first.equals(trimmed, ignoreCase = true)
                                    } -> "已有同名相册，直接在列表里选它即可"
                                    else -> "建好后当前文件会直接移进去"
                                }
                            )
                        }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val base = if (isVideo) "Movies/" else "Pictures/"
                        onPick("$base$trimmed/", trimmed)
                    },
                    enabled = nameValid
                ) { Text("新建并移动") }
            },
            dismissButton = {
                TextButton(onClick = { showNameDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
fun VideoThumb(item: MediaItem) {
    val context = LocalContext.current
    // Keyed by isTrashed too (build-87): keyed by id alone, a
    // thumbnail attempted while trashed latched loadDone=true
    // with bmp=null and never retried after restore.
    var bmp by remember(item.id, item.isTrashed) { mutableStateOf<Bitmap?>(null) }
    var loadDone by remember(item.id, item.isTrashed) { mutableStateOf(false) }
    LaunchedEffect(item.id, item.isTrashed) {
        if (item.isTrashed) {
            loadDone = true
            return@LaunchedEffect
        }
        bmp = withContext(Dispatchers.IO) {
            try {
                // Full fallback chain (disk cache → MediaStore thumb →
                // MediaMetadataRetriever mid-frame → mpv). The old
                // loadThumbnail-only path latched "封面无法显示" on
                // files MediaStore had not thumbnailed yet (2026-12-21).
                com.cjy.gallery.data.ThumbLoader.loadCover(context, item)
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Swallowing cancellation here flipped the card
                // into a false "broken" state while being swiped
                // away; let it propagate.
                throw e
            } catch (e: Exception) {
                null
            }
        }
        loadDone = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (bmp != null) {
            Image(
                bitmap = bmp!!.asImageBitmap(),
                contentDescription = item.name,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
        } else if (loadDone) {
            // Frame extraction finished with nothing: mark it
            // broken instead of spinning forever.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(
                    Icons.Filled.BrokenImage,
                    contentDescription = "无法显示",
                    tint = Color.LightGray,
                    modifier = Modifier.size(48.dp)
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    "封面无法显示", color = Color.LightGray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        } else {
            CircularProgressIndicator(color = Color.White)
        }
        // Play badge only over a real frame (or while loading):
        // over the broken state it would cover the failure mark.
        if (bmp != null || !loadDone) {
            Box(
                Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.Filled.PlayArrow,
                    contentDescription = "视频",
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
        Text(
            formatTime(item.durationMs),
            color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

fun absFloat(f: Float): Float = abs(f)
