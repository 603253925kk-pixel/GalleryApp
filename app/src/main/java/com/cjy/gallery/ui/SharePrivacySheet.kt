package com.cjy.gallery.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import com.cjy.gallery.data.SharePrivacy
import kotlinx.coroutines.launch

private data class SizePreset(val label: String, val maxDim: Int?)

private val SIZE_PRESETS = listOf(
    SizePreset("原图", null),
    SizePreset("高清 1920", 1920),
    SizePreset("小图 1280", 1280)
)

/**
 * Privacy-aware share sheet: strip EXIF/location, optional face mosaic,
 * size presets and watermark, then hand the prepared copy to the system
 * share chooser. Videos are shared as the original file (with a note).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharePrivacySheet(
    item: MediaItem,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var stripExif by remember { mutableStateOf(true) }
    var mosaicFaces by remember { mutableStateOf(false) }
    var sizePreset by remember { mutableStateOf(SIZE_PRESETS[0]) }
    var watermark by remember { mutableStateOf("") }
    var preparing by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = { if (!preparing) onDismiss() }) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text("隐私分享", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))

            // Preview thumbnail (video frames come from the app ImageLoader).
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(item.uri)
                        .size(720)
                        .crossfade(true)
                        .build(),
                    contentDescription = item.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .height(180.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                item.name,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Spacer(Modifier.height(12.dp))

            if (item.isVideo) {
                Text(
                    "视频暂不支持去元数据，将分享原文件",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                PrivacySwitchRow(
                    title = "去除定位与 EXIF",
                    subtitle = "不带拍摄地点、相机等信息",
                    checked = stripExif,
                    enabled = !preparing,
                    onCheckedChange = { stripExif = it }
                )
                PrivacySwitchRow(
                    title = "人脸打码",
                    subtitle = "自动识别人脸并打上马赛克",
                    checked = mosaicFaces,
                    enabled = !preparing,
                    onCheckedChange = { mosaicFaces = it }
                )
                Spacer(Modifier.height(8.dp))
                Text("图片尺寸", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                Row {
                    SIZE_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = sizePreset == preset,
                            onClick = { sizePreset = preset },
                            enabled = !preparing,
                            label = { Text(preset.label) },
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = watermark,
                    onValueChange = { watermark = it },
                    label = { Text("水印文字（可选）") },
                    placeholder = { Text("例如：@我的相册") },
                    singleLine = true,
                    enabled = !preparing,
                    modifier = Modifier.fillMaxWidth()
                )
                if (!stripExif && (mosaicFaces || sizePreset.maxDim != null || watermark.isNotBlank())) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "提示：打码、缩放或加水印需要重新生成图片，EXIF 仍会被去除",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = {
                    preparing = true
                    scope.launch {
                        val options = SharePrivacy.Options(
                            stripExif = stripExif,
                            maxDim = if (item.isVideo) null else sizePreset.maxDim,
                            mosaicFaces = !item.isVideo && mosaicFaces,
                            watermark = if (item.isVideo) null else watermark
                        )
                        val result = SharePrivacy.prepare(context, item, options)
                        preparing = false
                        result.onSuccess { uri ->
                            val mime = context.contentResolver.getType(uri)
                                ?: MediaOps.mimeOf(item)
                            try {
                                context.startActivity(
                                    Intent.createChooser(
                                        SharePrivacy.shareIntent(context, uri, mime),
                                        "分享到"
                                    )
                                )
                                onDismiss()
                            } catch (e: ActivityNotFoundException) {
                                Toast.makeText(context, "没有可用的分享应用", Toast.LENGTH_SHORT).show()
                            }
                        }.onFailure { e ->
                            Toast.makeText(
                                context,
                                "处理失败：${e.message ?: "未知错误"}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                enabled = !preparing,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (preparing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Text("  处理中…", fontSize = 15.sp)
                } else {
                    Text("分享", fontSize = 15.sp)
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun PrivacySwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}
