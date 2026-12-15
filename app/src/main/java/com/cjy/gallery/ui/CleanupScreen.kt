package com.cjy.gallery.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cjy.gallery.data.AnalysisCache
import com.cjy.gallery.data.AnalysisWorker
import com.cjy.gallery.data.Cleanup
import com.cjy.gallery.data.MediaItem

/**
 * Smart-cleanup screen: a category overview （大文件/重复视频/
 * 模糊照片/截图/录屏/下载残留 with counts) first; tapping a
 * category opens its review list where items are checked
 * explicitly. Nothing is ever auto-deleted — confirmed items go
 * to the trash via [onTrash] and stay recoverable.
 *
 * Results come from the background [AnalysisWorker] via
 * [AnalysisCache], so the screen opens instantly with numbers
 * ready and refreshes in place. 重新扫描 forces a full pass
 * (progress shown, cancellable, survives leaving the page).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CleanupScreen(
    items: List<MediaItem>,
    onTrash: (MediaItem) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current

    var snapshot by remember { mutableStateOf(AnalysisCache.load(context, items)) }
    var categories by remember {
        mutableStateOf(snapshot?.cleanup ?: emptyList())
    }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var reviewCategoryId by remember { mutableStateOf<String?>(null) }
    var showConfirm by remember { mutableStateOf(false) }

    val workInfos by androidx.work.WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkFlow(AnalysisWorker.UNIQUE_NAME)
        .collectAsState(initial = emptyList())
    val workInfo = workInfos.firstOrNull()
    val running = workInfo?.state == androidx.work.WorkInfo.State.RUNNING ||
        workInfo?.state == androidx.work.WorkInfo.State.ENQUEUED
    val fraction = workInfo?.progress?.getFloat(AnalysisWorker.KEY_FRACTION, 0f) ?: 0f
    val doneCount = workInfo?.progress?.getInt(AnalysisWorker.KEY_DONE, 0) ?: 0
    val totalCount = workInfo?.progress?.getInt(AnalysisWorker.KEY_TOTAL, 0) ?: 0

    LaunchedEffect(Unit) {
        if (snapshot == null) AnalysisWorker.enqueueIncremental(context)
    }
    // Re-resolve cached results once the library finishes loading.
    LaunchedEffect(items.size) {
        if (categories.isEmpty()) {
            snapshot = AnalysisCache.load(context, items)
            categories = snapshot?.cleanup ?: categories
        }
    }
    LaunchedEffect(workInfo?.state) {
        if (workInfo?.state == androidx.work.WorkInfo.State.SUCCEEDED) {
            snapshot = AnalysisCache.load(context, items)
            categories = snapshot?.cleanup ?: categories
            selected = emptySet()
        }
    }

    val reviewCategory = categories.firstOrNull { it.id == reviewCategoryId }

    // Build-40 regression fix: this overlay had no BackHandler, so
    // system back fell through to the activity and exited the app
    // (user retest 2026-12-15). Back pops one level: review list →
    // category overview → close to the gallery grid.
    androidx.activity.compose.BackHandler {
        if (reviewCategory != null) {
            reviewCategoryId = null
            selected = emptySet()
        } else {
            onClose()
        }
    }
    val selectedItems = remember(categories, selected) {
        categories.flatMap { it.items }.filter { it.id in selected }
    }
    val selectedBytes = selectedItems.sumOf { it.sizeBytes }

    Scaffold(
        topBar = {
            // Scaffold + TopAppBar handle status-bar insets in every
            // posture (the old hand-rolled header overlapped the
            // clock/battery).
            TopAppBar(
                title = {
                    Text(reviewCategory?.title ?: "智能清理")
                },
                navigationIcon = {
                    IconButton(onClick = {
                        if (reviewCategory != null) {
                            reviewCategoryId = null
                            selected = emptySet()
                        } else onClose()
                    }) {
                        Icon(
                            if (reviewCategory != null) Icons.Filled.ArrowBack
                            else Icons.Filled.Close,
                            contentDescription = if (reviewCategory != null) "返回" else "关闭"
                        )
                    }
                },
                actions = {
                    if (running) {
                        TextButton(onClick = { AnalysisWorker.cancel(context) }) {
                            Text("取消")
                        }
                    } else {
                        TextButton(onClick = { AnalysisWorker.enqueueFull(context) }) {
                            Text("重新扫描")
                        }
                    }
                }
            )
        },
        bottomBar = {
            // Selection bar slides in only inside a review list
            // with a non-empty selection; safe-area padded.
            AnimatedVisibility(
                visible = reviewCategory != null && selectedItems.isNotEmpty(),
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut()
            ) {
                Surface(tonalElevation = 3.dp) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "已选 ${selectedItems.size} 项 · 共 ${formatCleanupBytes(selectedBytes)}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        Button(onClick = { showConfirm = true }) {
                            Text("移到回收站")
                        }
                    }
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    snapshot?.lastRunLabel ?: "尚未检测",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (running) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "后台更新中" +
                            if (totalCount > 0) " · 已分析 $doneCount/共 $totalCount" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (running) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            when {
                reviewCategory != null -> {
                    ReviewList(
                        category = reviewCategory,
                        selected = selected,
                        onToggle = { id ->
                            selected = if (id in selected) selected - id else selected + id
                        },
                        onSelectAll = {
                            selected = selected + reviewCategory.items.map { it.id }
                        },
                        onClear = {
                            selected = selected -
                                reviewCategory.items.map { it.id }.toSet()
                        }
                    )
                }

                categories.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                if (running) "正在后台分析" else "没有发现可清理项",
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (running && totalCount > 0) {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    "已分析 $doneCount/共 $totalCount",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(categories, key = { it.id }) { category ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        reviewCategoryId = category.id
                                        // Duplicate-video extras arrive
                                        // pre-checked for review.
                                        selected = category.preselectedIds
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        category.title,
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        "${category.items.size} 项 · " +
                                            formatCleanupBytes(category.totalBytes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    Icons.Filled.ChevronRight,
                                    contentDescription = "查看"
                                )
                            }
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        }
                        item {
                            Text(
                                "点分类逐项复核，确认后才移到回收站（可恢复），不会自动删除。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("移到回收站？") },
            text = {
                Text(
                    "共 ${selectedItems.size} 项（${formatCleanupBytes(selectedBytes)}），" +
                        "移入后可在回收站恢复。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val toTrash = selectedItems
                    showConfirm = false
                    toTrash.forEach(onTrash)
                    val trashedIds = toTrash.map { it.id }.toSet()
                    categories = categories.mapNotNull { category ->
                        val remaining = category.items.filter { it.id !in trashedIds }
                        if (remaining.isEmpty()) null
                        else category.copy(
                            items = remaining,
                            preselectedIds = category.preselectedIds - trashedIds
                        )
                    }
                    selected = emptySet()
                }) { Text("移到回收站") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ReviewList(
    category: Cleanup.Category,
    selected: Set<Long>,
    onToggle: (Long) -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "${category.items.size} 项 · ${formatCleanupBytes(category.totalBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onSelectAll) { Text("全选") }
            TextButton(onClick = onClear) { Text("清空") }
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(category.items, key = { it.cacheKey }) { item ->
                CleanupItemRow(
                    item = item,
                    checked = item.id in selected,
                    onToggle = { onToggle(item.id) }
                )
            }
        }
    }
}

@Composable
private fun CleanupItemRow(
    item: MediaItem,
    checked: Boolean,
    onToggle: () -> Unit
) {
    val context = LocalContext.current
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        AsyncImage(
            model = ImageRequest.Builder(context)
                .data(item.uri)
                .size(160)
                .crossfade(true)
                .build(),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp))
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp)
        ) {
            Text(
                item.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                buildString {
                    append(formatCleanupBytes(item.sizeBytes))
                    if (item.isVideo && item.durationMs > 0) {
                        append(" · ")
                        append(formatCleanupDuration(item.durationMs))
                    }
                    append(" · ")
                    append(item.bucketName)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatCleanupBytes(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024L * 1024 -> "%.1f KB".format(bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024))
    else -> "%.2f GB".format(bytes / (1024.0 * 1024 * 1024))
}

private fun formatCleanupDuration(ms: Long): String {
    val totalSec = ms / 1000
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
