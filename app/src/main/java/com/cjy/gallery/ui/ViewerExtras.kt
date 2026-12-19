package com.cjy.gallery.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.cjy.gallery.data.GalleryPrefs
import com.cjy.gallery.data.HiddenStore
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import com.cjy.gallery.data.ThumbLoader
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

private fun fmtDate(ms: Long): String =
    if (ms <= 0) "未知"
    else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsSheet(item: MediaItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var exif by remember { mutableStateOf<MediaOps.ExifInfo?>(null) }
    var vinfo by remember { mutableStateOf<MediaOps.VideoInfo?>(null) }
    var exifReload by remember { mutableStateOf(0) }
    // L13: request ACCESS_MEDIA_LOCATION only when EXIF details open, so
    // the shooting location can be un-redacted; re-read EXIF after grant.
    val locationLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { exifReload++ }
    LaunchedEffect(item.id, exifReload) {
        if (item.isVideo) {
            vinfo = MediaOps.readVideoInfo(context, item)
        } else {
            if (exifReload == 0 &&
                ContextCompat.checkSelfPermission(
                    context, android.Manifest.permission.ACCESS_MEDIA_LOCATION
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                locationLauncher.launch(android.Manifest.permission.ACCESS_MEDIA_LOCATION)
            }
            exif = MediaOps.readExif(context, item)
        }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Text("详情", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            DetailRow("文件名", item.name)
            DetailRow("大小", formatBytes(item.sizeBytes))
            if (item.isVideo) {
                DetailRow("时长", formatTime(item.durationMs))
                val w = vinfo?.width ?: item.width
                val h = vinfo?.height ?: item.height
                if (w > 0) DetailRow("分辨率", "${w} × $h")
                vinfo?.codec?.let { DetailRow("编码", it) }
                vinfo?.let { if (it.bitrateKbps > 0) DetailRow("码率", "${it.bitrateKbps} kbps") }
            } else {
                if (item.width > 0) DetailRow("尺寸", "${item.width} × ${item.height}")
                exif?.camera?.let { DetailRow("相机", it) }
                exif?.aperture?.let { DetailRow("光圈", it) }
                exif?.iso?.let { DetailRow("ISO", it) }
                exif?.exposure?.let { DetailRow("快门", it) }
                exif?.focal?.let { DetailRow("焦距", it) }
                exif?.dateTime?.let { DetailRow("拍摄时间", it) }
            }
            DetailRow("日期", fmtDate(item.displayDateMs))
            DetailRow("相册", item.bucketName)
            DetailRow("路径", item.filePath ?: item.relativePath.ifEmpty { item.uri.toString() })
            exif?.latLng?.let { (lat, lng) ->
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(
                                Intent.ACTION_VIEW,
                                Uri.parse("geo:$lat,$lng?q=$lat,$lng")
                            )
                        )
                    }
                }) { Text("在地图中查看拍摄地点") }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 32.dp).padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.35f)
        )
        Text(
            value,
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(0.65f)
        )
    }
}

@Composable
fun OcrDialog(item: MediaItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var text by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(item.id) {
        text = withContext(Dispatchers.IO) {
            runCatching {
                val bmp = MediaOps.loadBitmap(context, item, 2048) ?: return@runCatching null
                val recognizer = TextRecognition.getClient(
                    ChineseTextRecognizerOptions.Builder().build()
                )
                val result = suspendCancellableCoroutine<String?> { cont ->
                    recognizer.process(InputImage.fromBitmap(bmp, 0))
                        .addOnSuccessListener { cont.resume(it.text) }
                        .addOnFailureListener { cont.resume(null) }
                }
                recognizer.close()
                result
            }.getOrNull()
        }
        if (text == null) failed = true
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("提取文字") },
        text = {
            Column(Modifier.height(320.dp).verticalScroll(rememberScrollState())) {
                when {
                    failed -> Text("识别失败")
                    text == null -> Text("识别中…")
                    text!!.isBlank() -> Text("没有识别到文字")
                    else -> Text(text!!, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            if (!text.isNullOrBlank()) {
                TextButton(onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ocr", text))
                    Toast.makeText(context, "已复制", Toast.LENGTH_SHORT).show()
                }) { Text("复制") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlbumPickerSheet(
    albums: List<Pair<String, String>>, // name to relativePath
    title: String,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
            Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.height(360.dp)) {
                items(albums) { (name, path) ->
                    Text(
                        name,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth()
                            .clickable { onPick(path) }
                            .padding(vertical = 12.dp)
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Hidden album screen: biometric or PIN gate, restore/delete entries. */
@Composable
fun HiddenAlbumScreen(onClose: () -> Unit, onRestored: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var unlocked by remember { mutableStateOf(false) }
    var pinInput by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf(HiddenStore.entries(context)) }
    var authTried by remember { mutableStateOf(false) }
    // Build-40: hidden-album delete is permanent (vault copies are
    // app-private; routing them through the system trash would
    // expose them), so it always confirms first.
    var pendingDelete by remember { mutableStateOf<HiddenStore.HiddenEntry?>(null) }

    fun tryBiometric() {
        val activity = context as? FragmentActivity ?: return
        val can = BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        if (can != BiometricManager.BIOMETRIC_SUCCESS) return
        val prompt = BiometricPrompt(
            activity, ContextCompat.getMainExecutor(context),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    unlocked = true
                }
            }
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("解锁隐藏相册")
                .setNegativeButtonText("用 PIN")
                .build()
        )
    }

    // L10: with neither a PIN nor usable biometrics the album must not
    // open on a tap — first entry requires setting a PIN.
    val biometricAvailable = remember {
        BiometricManager.from(context)
            .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }
    var pinSet by remember { mutableStateOf(GalleryPrefs.hiddenPin(context) != null) }
    val needsPinSetup = !pinSet && !biometricAvailable
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        if (!authTried) {
            authTried = true
            if (biometricAvailable) tryBiometric()
            // else: PIN entry (or PIN setup when needsPinSetup) below
        }
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = MaterialTheme.colorScheme.onBackground)
            }
            Text("隐藏相册", color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleLarge)
        }
        if (!unlocked) {
            Column(
                Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(16.dp))
                if (needsPinSetup) {
                    Text(
                        "首次使用隐藏相册，请先设置一个 PIN",
                        color = MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = newPin,
                        onValueChange = { newPin = it.filter { c -> c.isDigit() }.take(8) },
                        label = { Text("设置 PIN（4-8 位数字）") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = confirmPin,
                        onValueChange = { confirmPin = it.filter { c -> c.isDigit() }.take(8) },
                        label = { Text("再次输入 PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        when {
                            newPin.length < 4 ->
                                Toast.makeText(context, "PIN 至少 4 位", Toast.LENGTH_SHORT).show()
                            newPin != confirmPin ->
                                Toast.makeText(context, "两次输入不一致", Toast.LENGTH_SHORT).show()
                            else -> {
                                GalleryPrefs.setHiddenPin(context, newPin)
                                pinSet = true
                                unlocked = true
                            }
                        }
                    }) { Text("设置并进入") }
                } else if (pinSet) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.filter { c -> c.isDigit() }.take(8) },
                        label = { Text("输入 PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = {
                        if (pinInput == GalleryPrefs.hiddenPin(context)) unlocked = true
                        else Toast.makeText(context, "PIN 不正确", Toast.LENGTH_SHORT).show()
                    }) { Text("解锁") }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { tryBiometric() }) { Text("用指纹/面容解锁") }
                } else {
                    Button(onClick = { tryBiometric() }) { Text("验证身份") }
                }
            }
        } else if (entries.isEmpty()) {
            EmptyState(
                icon = Icons.Filled.Lock,
                title = "还没有隐藏的照片",
                description = "在查看器里点「隐藏」后，照片会出现在这里",
                modifier = Modifier.fillMaxSize()
            )
        } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            items(entries, key = { it.id }) { entry ->
                var bmp by remember(entry.id) { mutableStateOf<android.graphics.Bitmap?>(null) }
                LaunchedEffect(entry.id) {
                    bmp = withContext(Dispatchers.IO) {
                        runCatching {
                            if (entry.isVideo) {
                                val r = android.media.MediaMetadataRetriever()
                                try {
                                    r.setDataSource(entry.file(context).absolutePath)
                                    // Scaled frame: a full-res 4K frame
                                    // is ~33MB for a grid cell.
                                    r.getScaledFrameAtTime(
                                        0,
                                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                                        512, 512
                                    ) ?: r.getFrameAtTime(0)
                                } finally {
                                    r.release()
                                }
                            } else {
                                // Sample to <=512px from bounds: a
                                // fixed inSampleSize=4 still decodes
                                // a 100MP photo to ~25MP (~100MB).
                                val path = entry.file(context).absolutePath
                                val bounds = android.graphics.BitmapFactory.Options()
                                    .apply { inJustDecodeBounds = true }
                                android.graphics.BitmapFactory.decodeFile(path, bounds)
                                var sample = 1
                                while (bounds.outWidth / sample > 512 ||
                                    bounds.outHeight / sample > 512
                                ) sample *= 2
                                android.graphics.BitmapFactory.decodeFile(
                                    path,
                                    android.graphics.BitmapFactory.Options()
                                        .apply { inSampleSize = sample }
                                )
                            }
                        }.getOrNull()
                    }
                }
                Column {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clip(RoundedCornerShape(8.dp))
                    ) {
                        bmp?.let {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = entry.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                        IconButton(onClick = {
                            scope.launch {
                                if (HiddenStore.restore(context, entry)) {
                                    entries = HiddenStore.entries(context)
                                    onRestored()
                                    Toast.makeText(context, "已恢复", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }) {
                            Icon(Icons.Filled.RestoreFromTrash, contentDescription = "恢复", tint = MaterialTheme.colorScheme.onSurface)
                        }
                        IconButton(onClick = { pendingDelete = entry }) {
                            Icon(Icons.Filled.Delete, contentDescription = "彻底删除", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
        }
    }

    pendingDelete?.let { entry ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("彻底删除") },
            text = {
                Text("「${entry.name}」彻底删除后无法恢复，确定删除吗？")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    HiddenStore.deleteForever(context, entry)
                    entries = HiddenStore.entries(context)
                }) { Text("彻底删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            }
        )
    }
}
