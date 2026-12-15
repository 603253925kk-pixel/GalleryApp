package com.cjy.gallery.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.cjy.gallery.data.Chapters
import java.io.File

private fun formatChapterTime(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/**
 * Bottom sheet listing auto-detected chapters. Tapping a chapter seeks
 * to its start and closes the sheet. Per-chapter actions export the
 * chapter (capped at 15s for GIF/clip ranges); the header action
 * exports a highlight reel assembled by the caller.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChaptersSheet(
    chapters: List<Chapters.Chapter>,
    currentMs: Long,
    onSeek: (Long) -> Unit,
    onExportClip: (LongRange) -> Unit,
    onExportGif: (LongRange) -> Unit,
    onExportReel: () -> Unit,
    onClose: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "章节",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Button(
                    onClick = onExportReel,
                    enabled = chapters.isNotEmpty()
                ) {
                    Text("导出精彩集锦")
                }
            }
            Spacer(Modifier.height(8.dp))

            if (chapters.isEmpty()) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "暂无章节",
                        fontSize = 16.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "未能识别出章节，可稍后重试",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(16.dp))
                    TextButton(onClick = onClose) { Text("关闭") }
                }
            } else {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 520.dp)
                ) {
                    items(chapters, key = { it.startMs }) { chapter ->
                        ChapterRow(
                            chapter = chapter,
                            isCurrent = currentMs in chapter.startMs until chapter.endMs,
                            onSeek = {
                                onSeek(chapter.startMs)
                                onClose()
                            },
                            onExportClip = {
                                onExportClip(exportRangeOf(chapter))
                            },
                            onExportGif = {
                                onExportGif(exportRangeOf(chapter))
                            }
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

/** Export range for a chapter: start .. min(end, start + 15s), inclusive. */
private fun exportRangeOf(chapter: Chapters.Chapter): LongRange {
    val endExclusive = minOf(chapter.endMs, chapter.startMs + 15_000L)
    return chapter.startMs until endExclusive.coerceAtLeast(chapter.startMs + 1)
}

@Composable
private fun ChapterRow(
    chapter: Chapters.Chapter,
    isCurrent: Boolean,
    onSeek: () -> Unit,
    onExportClip: () -> Unit,
    onExportGif: () -> Unit
) {
    val container = if (isCurrent) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(container)
            .clickable { onSeek() }
            .padding(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(width = 96.dp, height = 54.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
            ) {
                val thumb = chapter.thumbPath
                if (thumb != null) {
                    AsyncImage(
                        model = File(thumb),
                        contentDescription = chapter.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(width = 96.dp, height = 54.dp)
                    )
                } else {
                    Text(
                        formatChapterTime(chapter.startMs),
                        modifier = Modifier.align(Alignment.Center),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    chapter.title,
                    fontSize = 15.sp,
                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    "${formatChapterTime(chapter.startMs)} – ${formatChapterTime(chapter.endMs)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isCurrent) {
                    Text(
                        "正在播放",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            TextButton(onClick = onExportClip) { Text("导出片段") }
            TextButton(onClick = onExportGif) { Text("导出GIF") }
        }
    }
}

/** Small chip that jumps playback to the best cover frame. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HighlightCoverButton(onClick: () -> Unit) {
    AssistChip(
        onClick = onClick,
        label = { Text("精彩封面") }
    )
}
