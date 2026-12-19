package com.cjy.gallery.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Face
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.cjy.gallery.data.CustomAlbum
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import com.cjy.gallery.data.PeoplePlaces
import com.cjy.gallery.data.ThumbLoader

/**
 * 「自动添加」规则编辑面板：给自建相册绑定人物/地点/场景，
 * 命中的照片会自动成为相册成员（虚拟成员，不移动文件）。
 * 对标 Google Photos 相册的「自动添加」设置。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutoAlbumRuleSheet(
    album: CustomAlbum,
    items: List<MediaItem>,
    onDismiss: () -> Unit,
    onSave: (
        personIds: List<Int>,
        placeIds: List<String>,
        sceneKeys: List<String>,
        notify: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    var snapshot by remember { mutableStateOf<PeoplePlaces.Snapshot?>(null) }
    var personIds by remember(album.relativePath) {
        mutableStateOf(album.autoPersonIds.toSet())
    }
    var placeIds by remember(album.relativePath) {
        mutableStateOf(album.autoPlaceIds.toSet())
    }
    var sceneKeys by remember(album.relativePath) {
        mutableStateOf(album.autoSceneKeys.toSet())
    }
    var notify by remember(album.relativePath) {
        mutableStateOf(album.autoNotify)
    }
    LaunchedEffect(items) {
        snapshot = PeoplePlaces.loadSnapshot(context, items)
    }
    val snap = snapshot
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                "自动添加 · ${album.name}",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                "选中的人物、地点或场景有新照片时，会自动加入这个相册；" +
                    "照片文件不会被移动。",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
            )
            if (snap == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(vertical = 24.dp)
                ) {
                    CircularProgressIndicator(Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        "正在读取整理结果…",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            } else {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    item { SectionTitle("自动添加人物") }
                    if (snap.persons.isEmpty()) {
                        item { EmptyHint("还没有识别出人物，等后台整理完成后再来选") }
                    }
                    lazyItems(snap.persons, key = { "p_" + it.id }) { person ->
                        RuleRow(
                            title = person.displayName,
                            subtitle = "${person.items.size} 张",
                            checked = person.id in personIds,
                            onToggle = {
                                personIds = if (person.id in personIds) {
                                    personIds - person.id
                                } else {
                                    personIds + person.id
                                }
                            }
                        ) { FaceAvatar(person, 44) }
                    }
                    item { SectionTitle("自动添加地点") }
                    if (snap.places.isEmpty()) {
                        item { EmptyHint("还没有地点，带定位的照片整理后会出现") }
                    }
                    lazyItems(snap.places, key = { "pl_" + it.id }) { place ->
                        RuleRow(
                            title = place.name,
                            subtitle = "${place.items.size} 张",
                            checked = place.id in placeIds,
                            onToggle = {
                                placeIds = if (place.id in placeIds) {
                                    placeIds - place.id
                                } else {
                                    placeIds + place.id
                                }
                            }
                        ) { CoverAvatar(place.items.firstOrNull(), 44) }
                    }
                    item { SectionTitle("自动添加场景") }
                    if (snap.scenes.isEmpty()) {
                        item { EmptyHint("还没有场景，照片打上标签后会出现") }
                    }
                    lazyItems(snap.scenes, key = { "s_" + it.key }) { scene ->
                        RuleRow(
                            title = scene.name,
                            subtitle = "${scene.items.size} 张",
                            checked = scene.key in sceneKeys,
                            onToggle = {
                                sceneKeys = if (scene.key in sceneKeys) {
                                    sceneKeys - scene.key
                                } else {
                                    sceneKeys + scene.key
                                }
                            }
                        ) { CoverAvatar(scene.items.firstOrNull(), 44) }
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "自动添加通知",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "系统添加照片时通知我",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Switch(checked = notify, onCheckedChange = { notify = it })
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
                Spacer(Modifier.weight(1f))
                Button(onClick = {
                    onSave(
                        personIds.toList(),
                        placeIds.toList(),
                        sceneKeys.toList(),
                        notify
                    )
                }) { Text("保存") }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(vertical = 8.dp)
    )
}

@Composable
private fun RuleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit,
    avatar: @Composable () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        avatar()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                subtitle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium
            )
        }
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
    }
}

/** 人物头像：最清晰一张的人脸裁剪（与人物页同口径）。 */
@Composable
private fun FaceAvatar(person: PeoplePlaces.PersonGroup, size: Int) {
    val context = LocalContext.current
    var bmp by remember(person.id, person.coverFace?.photoKey) {
        mutableStateOf<Bitmap?>(null)
    }
    LaunchedEffect(person.id, person.coverFace?.photoKey) {
        val cover = person.coverItem
        val face = person.coverFace
        bmp = if (cover != null && face != null) {
            val full = MediaOps.loadBitmap(context, cover, maxDim = 512)
            full?.let { src ->
                val mx = (face.w * 0.25f * src.width).toInt()
                val my = (face.h * 0.25f * src.height).toInt()
                val left = ((face.x * src.width).toInt() - mx)
                    .coerceIn(0, src.width - 1)
                val top = ((face.y * src.height).toInt() - my)
                    .coerceIn(0, src.height - 1)
                val w = ((face.w * src.width).toInt() + 2 * mx)
                    .coerceAtMost(src.width - left)
                val h = ((face.h * src.height).toInt() + 2 * my)
                    .coerceAtMost(src.height - top)
                if (w > 0 && h > 0) {
                    Bitmap.createBitmap(src, left, top, w, h)
                } else src
            }
        } else if (cover != null) {
            ThumbLoader.load(context, cover)
        } else null
    }
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = person.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                Icons.Filled.Face,
                contentDescription = person.displayName,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size((size / 2).dp)
            )
        }
    }
}

@Composable
private fun CoverAvatar(item: MediaItem?, size: Int) {
    val context = LocalContext.current
    var bmp by remember(item?.id) {
        mutableStateOf(item?.let { ThumbLoader.peek(it) })
    }
    LaunchedEffect(item?.id) {
        if (item != null && bmp == null) {
            bmp = ThumbLoader.load(context, item)
        }
    }
    Box(
        Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center
    ) {
        bmp?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
