package com.cjy.gallery.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.cjy.gallery.data.Cleanup
import com.cjy.gallery.data.MediaItem

/**
 * Smart-cleanup screen. Runs [Cleanup.scan], groups candidates by category,
 * and only ever moves user-confirmed items to the trash via [onTrash] —
 * nothing is auto-deleted. Duplicate-video extras arrive pre-selected.
 *
 * The scan runs once per [items] snapshot passed at first composition (and
 * again on 重新扫描); the parent refreshing [items] after a trash does not
 * retrigger the expensive scan — trashed rows are removed locally.
 */
@Composable
fun CleanupScreen(
    items: List<MediaItem>,
    onTrash: (MediaItem) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current

    var scanSeq by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(true) }
    var progressDone by remember { mutableIntStateOf(0) }
    var progressTotal by remember { mutableIntStateOf(0) }
    var categories by remember { mutableStateOf<List<Cleanup.Category>>(emptyList()) }
    var selected by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var expanded by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(scanSeq) {
        scanning = true
        progressDone = 0
        progressTotal = 0
        val result = Cleanup.scan(context, items) { done, total ->
            progressDone = done
            progressTotal = total
        }
        categories = result
        selected = result.flatMap { it.preselectedIds }.toSet()
        expanded = result.map { it.id }.toSet()
        scanning = false
    }

    val selectedItems = remember(categories, selected) {
        categories.flatMap { it.items }.filter { it.id in selected }
    }
    val selectedBytes = selectedItems.sumOf { it.sizeBytes }

    Column(Modifier.fillMaxSize()) {
        // Header
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "关闭")
            }
            Text(
                "智能清理",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = { scanSeq++ },
                enabled = !scanning
            ) { Text("重新扫描") }
        }

        when {
            scanning -> {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.height(48.dp))
                    Text("正在扫描…", style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(
                        progress = {
                            if (progressTotal > 0) {
                                progressDone.toFloat() / progressTotal
                            } else 0f
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (progressTotal > 0) "$progressDone / $progressTotal" else "准备中",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            categories.isEmpty() -> {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        "没有发现可清理项",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            else -> {
                LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                    categories.forEach { category ->
                        item(key = "header_${category.id}") {
                            CategoryHeader(
                                category = category,
                                selectedCount = category.items.count { it.id in selected },
                                expanded = category.id in expanded,
                                onToggleExpand = {
                                    expanded = if (category.id in expanded) {
                                        expanded - category.id
                                    } else {
                                        expanded + category.id
                                    }
                                },
                                onSelectAll = {
                                    selected = selected + category.items.map { it.id }
                                },
                                onClear = {
                                    selected = selected - category.items.map { it.id }.toSet()
                                }
                            )
                        }
                        if (category.id in expanded) {
                            items(category.items, key = { "${category.id}_${it.id}" }) { item ->
                                CleanupItemRow(
                                    item = item,
                                    checked = item.id in selected,
                                    onToggle = {
                                        selected = if (item.id in selected) {
                                            selected - item.id
                                        } else {
                                            selected + item.id
                                        }
                                    }
                                )
                            }
                        }
                        item(key = "divider_${category.id}") {
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        }
                    }
                }
            }
        }

        // Bottom action bar
        Surface(tonalElevation = 3.dp) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "已选 ${selectedItems.size} 项 · 共 ${formatCleanupBytes(selectedBytes)}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    onClick = { showConfirm = true },
                    enabled = selectedItems.isNotEmpty() && !scanning
                ) { Text("移到回收站") }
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
private fun CategoryHeader(
    category: Cleanup.Category,
    selectedCount: Int,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onSelectAll: () -> Unit,
    onClear: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggleExpand() }
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(category.title, style = MaterialTheme.typography.titleSmall)
            Text(
                "${category.items.size} 项 · ${formatCleanupBytes(category.totalBytes)}" +
                    if (selectedCount > 0) " · 已选 $selectedCount" else "",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        TextButton(onClick = onSelectAll) { Text("全选") }
        TextButton(onClick = onClear) { Text("清空") }
        Icon(
            if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
            contentDescription = if (expanded) "收起" else "展开"
        )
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
