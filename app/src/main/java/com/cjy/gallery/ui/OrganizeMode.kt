package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Size
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cjy.gallery.data.MediaItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class OrganizeAction { KEEP, TRASH, FAVORITE, MOVE }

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
    // Item currently being un-done: its restore (trash/favorite/
    // move reversal) lands asynchronously, so for a few frames
    // the card is not live yet. The external-delete effect below
    // must not mistake that gap for a fresh deletion and
    // instantly re-trash the card the user just restored.
    var undoingId by remember { mutableStateOf<Long?>(null) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var offsetY by remember { mutableFloatStateOf(0f) }

    val total = snapshot.size
    val current = snapshot.getOrNull(index)?.let { liveById[it.id] ?: it }

    // Build-40: if the current card was deleted outside organize
    // (e.g. in the viewer opened from the card), count it as
    // processed and move on instead of showing a stale card.
    LaunchedEffect(liveById, index) {
        val snapItem = snapshot.getOrNull(index) ?: return@LaunchedEffect
        val live = liveById[snapItem.id]
        // Cache-dir cards in a stale snapshot (built before the
        // build-85 exclusion): they can never become live again,
        // so skip them silently — pushing a fake TRASH history
        // entry would poison undo and wedge undoingId forever.
        if (com.cjy.gallery.data.FormatSupport.isExcludedPath(
                snapItem.filePath ?: snapItem.relativePath
            )
        ) {
            if (snapItem.id == undoingId) undoingId = null
            index++
            return@LaunchedEffect
        }
        if (snapItem.id == undoingId) {
            // Undo in flight: wait for the restore to land
            // instead of treating the card as externally deleted.
            if (live != null && !live.isTrashed) undoingId = null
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

    fun advance(action: OrganizeAction, toPath: String = "") {
        val item = current ?: return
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
        offsetX = 0f
        offsetY = 0f
        index++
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
            Text("整理模式", color = Color.White, fontSize = 18.sp)
            Spacer(Modifier.weight(1f))
            Text(
                if (total == 0) "0/0" else "${(index + 1).coerceAtMost(total)}/$total",
                color = Color.White,
                fontSize = 15.sp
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
                    title = { Text("重置整理进度？") },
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
                    com.cjy.gallery.data.GalleryPrefs.unmarkOrganized(
                        context,
                        com.cjy.gallery.data.GalleryPrefs.organizeKey(
                            la.item.id, la.item.sizeBytes, la.item.dateAddedSec
                        )
                    )
                    undoingId = la.item.id
                    onUndo(la)
                    history.removeAt(history.lastIndex)
                    if (index > 0) index--
                },
                enabled = lastAction != null
            ) {
                Icon(
                    Icons.Filled.Undo,
                    contentDescription = "撤销",
                    tint = if (lastAction != null) Color.White else Color.Gray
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
                    Text("整理完了 🎉", color = Color.White, fontSize = 22.sp)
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
        Box(
            areaModifier
                .padding(12.dp)
                // Inner screen: long-press drag the card onto an album
                // target. Quick swipes still win (drag needs long-press).
                .mediaDragSource(expanded, cur.id, emptySet())
                .pointerInput(cur.id) {
                    detectDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = {
                            dragging = false
                            val threshold = 140f
                            when {
                                offsetX > threshold -> advance(OrganizeAction.KEEP)
                                offsetX < -threshold -> advance(OrganizeAction.TRASH)
                                offsetY < -threshold -> advance(OrganizeAction.FAVORITE)
                                else -> {
                                    offsetX = 0f
                                    offsetY = 0f
                                }
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            offsetX = 0f
                            offsetY = 0f
                        }
                    ) { change, drag ->
                        change.consume()
                        offsetX += drag.x
                        offsetY += drag.y
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            // Spring settle: stiff while dragging (follows finger), bouncy on release
            val settleSpec = if (dragging) {
                androidx.compose.animation.core.spring<Float>(
                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioNoBouncy,
                    stiffness = androidx.compose.animation.core.Spring.StiffnessHigh
                )
            } else {
                androidx.compose.animation.core.spring<Float>(
                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                    stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow
                )
            }
            val displayX by animateFloatAsState(offsetX, settleSpec, label = "cardX")
            val displayY by animateFloatAsState(offsetY, settleSpec, label = "cardY")
            val rotation by animateFloatAsState(
                displayX / 40f,
                androidx.compose.animation.core.spring(
                    dampingRatio = androidx.compose.animation.core.Spring.DampingRatioMediumBouncy,
                    stiffness = androidx.compose.animation.core.Spring.StiffnessMedium
                ),
                label = "rot"
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .offset { IntOffset(displayX.roundToInt(), displayY.roundToInt()) }
                    .graphicsLayer { rotationZ = rotation }
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.DarkGray)
                    // Build-40: tap opens the full viewer/player.
                    // detectTapGestures cancels once movement passes
                    // touch slop, so swipe-to-organize (parent drag
                    // detector) and long-press drag-to-album keep
                    // working; the !dragging guard is belt-and-braces.
                    .pointerInput(cur.id) {
                        detectTapGestures(
                            onTap = { if (!dragging) onOpenItem(cur) }
                        )
                    }
            ) {
                if (cur.isVideo) {
                    VideoThumb(cur)
                } else {
                    // Explicit load states: a bare AsyncImage over
                    // the DarkGray card background renders as an
                    // eternal gray slab on decode failure (build-84
                    // field report) — indistinguishable from a
                    // hang. Show progress while loading and a
                    // broken-image mark on failure, like the grid.
                    val cardContext = LocalContext.current
                    val painter = coil.compose.rememberAsyncImagePainter(
                        model = remember(cur.id) {
                            coil.request.ImageRequest.Builder(cardContext)
                                .data(cur.uri)
                                .size(1080)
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
                                        fontSize = 13.sp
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
                                contentDescription = cur.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
                // Swipe hint overlays
                when {
                    offsetX > 60f -> HintBadge("保留", Color(0xFF2E7D32), Alignment.TopStart)
                    offsetX < -60f -> HintBadge("回收站", Color(0xFFC62828), Alignment.TopEnd)
                    offsetY < -60f -> HintBadge("收藏", Color(0xFFAD1457), Alignment.TopCenter)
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
                        android.widget.Toast.makeText(
                            context, "移动到「$name」", android.widget.Toast.LENGTH_SHORT
                        ).show()
                        advance(OrganizeAction.MOVE, toPath = path)
                    },
                    onNewAlbum = { showAlbumPicker = true },
                    onDropCurrent = { path, name ->
                        android.widget.Toast.makeText(
                            context, "移动到「$name」", android.widget.Toast.LENGTH_SHORT
                        ).show()
                        advance(OrganizeAction.MOVE, toPath = path)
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
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        Spacer(Modifier.height(8.dp))

        // Action buttons
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            ActionButton(Icons.Filled.Delete, "删除", Color(0xFFC62828)) {
                advance(OrganizeAction.TRASH)
            }
            ActionButton(Icons.Filled.Folder, "移动", Color(0xFF1565C0)) {
                showAlbumPicker = true
            }
            ActionButton(
                androidx.compose.material.icons.Icons.Filled.CloudUpload, "备份", Color(0xFF00695C)
            ) {
                onBackup(current)
                advance(OrganizeAction.KEEP)
            }
            ActionButton(Icons.Filled.Favorite, "收藏", Color(0xFFAD1457)) {
                advance(OrganizeAction.FAVORITE)
            }
            ActionButton(Icons.Filled.Check, "保留", Color(0xFF2E7D32)) {
                advance(OrganizeAction.KEEP)
            }
        }
        Text(
            "点卡片打开查看 · 右滑保留 · 左滑删除 · 上滑收藏",
            color = Color.Gray,
            fontSize = 12.sp,
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp)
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
                android.widget.Toast.makeText(
                    context, "移动到「$albumName」", android.widget.Toast.LENGTH_SHORT
                ).show()
                advance(OrganizeAction.MOVE, toPath = path)
            },
            onDeleteAlbum = onDeleteAlbum
        )
    }
}


/**
 * Inner-screen organize target rail: tap an album to move the current
 * card there, or drag the card onto it. Swipe gestures and the bottom
 * buttons keep working exactly as on the cover screen.
 */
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
            color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
        )
        Text(
            "点相册直接移动，或长按卡片拖过来",
            color = Color.Gray, fontSize = 11.sp,
            modifier = Modifier.padding(horizontal = 14.dp)
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("搜索相册", color = Color.Gray, fontSize = 13.sp) },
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
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp)
        )
        Spacer(Modifier.height(8.dp))
        if (visible.isEmpty()) {
            Text(
                "没有匹配的相册",
                color = Color.Gray, fontSize = 13.sp,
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
                        .clickable(enabled = !isCurrent) { onPick(path, name) }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        Icons.Filled.Folder,
                        contentDescription = null,
                        tint = if (isCurrent) Color.Gray else Color.White,
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        name,
                        color = if (isCurrent) Color.Gray else Color.White,
                        fontSize = 14.sp,
                        modifier = Modifier.weight(1f)
                    )
                    if (isCurrent) {
                        Text("当前", color = Color.Gray, fontSize = 11.sp)
                    } else if (highlighted) {
                        Text(
                            "松手移动", color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp
                        )
                    } else {
                        IconButton(onClick = { pendingDelete = name to path }) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = "删除相册 $name",
                                tint = Color(0xFFFF5252),
                                modifier = Modifier.size(18.dp)
                            )
                        }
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
            title = { Text("删除相册？") },
            text = { Text("相册「$delName」里的照片会移到「Pictures」根目录，不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteAlbum(delPath, delName)
                    pendingDelete = null
                }) { Text("删除相册", color = Color(0xFFFF5252)) }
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
            title = { Text("新建相册") },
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

@Composable
private fun HintBadge(text: String, color: Color, alignment: Alignment) {
    Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = alignment) {
        Text(
            text,
            color = Color.White,
            fontSize = 20.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(color.copy(alpha = 0.85f))
                .padding(horizontal = 14.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(color)
                .pointerInput(Unit) {
                    detectDragGestures { _, _ -> }
                },
            contentAlignment = Alignment.Center
        ) {
            IconButton(onClick = onClick, modifier = Modifier.fillMaxSize()) {
                Icon(icon, contentDescription = label, tint = Color.White)
            }
        }
        Text(label, color = Color.White, fontSize = 12.sp)
    }
}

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
        title = { Text("移动到相册") },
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
                if (visible.isEmpty()) {
                    Text(
                        "没有匹配的相册",
                        color = Color.Gray,
                        modifier = Modifier.padding(vertical = 16.dp)
                    )
                }
                // Scrollable, height-bounded list: with many albums the
                // old plain Column pushed the new-album field off-screen
                // and the confirm button stayed greyed forever.
                androidx.compose.foundation.lazy.LazyColumn(
                    modifier = Modifier.heightIn(max = 320.dp)
                ) {
                    items(visible, key = { it.second.trimEnd('/') }) { (name, path) ->
                        val isCurrent = path.trimEnd('/') == currentPath.trimEnd('/')
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isCurrent) { onPick(path, name) }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Folder,
                                contentDescription = null,
                                tint = if (isCurrent) Color.Gray else Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                name,
                                color = if (isCurrent) Color.Gray else Color.White,
                                modifier = Modifier.weight(1f)
                            )
                            if (isCurrent) {
                                Text("当前", color = Color.Gray, fontSize = 12.sp)
                            } else {
                                IconButton(onClick = { pendingDelete = name to path }) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "删除相册 $name",
                                        tint = Color(0xFFFF5252),
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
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
            title = { Text("删除相册？") },
            text = { Text("相册「$delName」里的照片会移到「Pictures」根目录，不会被删除。") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteAlbum(delPath, delName)
                    pendingDelete = null
                }) { Text("删除相册", color = Color(0xFFFF5252)) }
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
            title = { Text("新建相册") },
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
    var bmp by remember(item.id) { mutableStateOf<Bitmap?>(null) }
    var loadDone by remember(item.id) { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        bmp = withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= 29) {
                    context.contentResolver.loadThumbnail(item.uri, Size(720, 720), null)
                } else {
                    val opts = BitmapFactory.Options()
                    context.contentResolver.openInputStream(item.uri)?.use {
                        BitmapFactory.decodeStream(it, null, opts)
                    }
                }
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
                Text("封面无法显示", color = Color.LightGray, fontSize = 13.sp)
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
            fontSize = 13.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(10.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.6f))
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

fun absFloat(f: Float): Float = abs(f)
