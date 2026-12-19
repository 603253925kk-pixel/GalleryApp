package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoFixOff
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.Flip
import androidx.compose.material.icons.filled.Highlight
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoFilter
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material.icons.filled.TextFields
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.cjy.gallery.data.MediaItem
import com.cjy.gallery.data.MediaOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class EditorTool { ENHANCE, FILTER, ADJUST, CROP, DRAW, STICKER, TEXT }

private data class FilterPreset(val name: String, val matrix: FloatArray?)

private fun matrixOf(
    saturation: Float = 1f,
    contrast: Float = 1f,
    brightness: Float = 0f,
    sepia: Float = 0f,
    grayscale: Boolean = false,
    invert: Boolean = false
): ColorMatrix {
    val m = ColorMatrix()
    if (grayscale) m.setSaturation(0f) else m.setSaturation(saturation)
    if (sepia > 0f) {
        val s = ColorMatrix(
            floatArrayOf(
                0.393f, 0.769f, 0.189f, 0f, 0f,
                0.349f, 0.686f, 0.168f, 0f, 0f,
                0.272f, 0.534f, 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        val mix = ColorMatrix()
        val inv = 1f - sepia
        mix.set(
            floatArrayOf(
                inv + sepia * 0.393f, sepia * 0.769f, sepia * 0.189f, 0f, 0f,
                sepia * 0.349f, inv + sepia * 0.686f, sepia * 0.168f, 0f, 0f,
                sepia * 0.272f, sepia * 0.534f, inv + sepia * 0.131f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f
            )
        )
        m.postConcat(mix)
    }
    if (invert) {
        m.postConcat(
            ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        )
    }
    val t = (1f - contrast) * 128f + brightness
    m.postConcat(
        ColorMatrix(
            floatArrayOf(
                contrast, 0f, 0f, 0f, t,
                0f, contrast, 0f, 0f, t,
                0f, 0f, contrast, 0f, t,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )
    return m
}

private val FILTERS = listOf(
    FilterPreset("原图", null),
    FilterPreset("鲜艳", matrixOf(saturation = 1.45f, contrast = 1.12f).array),
    FilterPreset("暖阳", matrixOf(saturation = 1.15f, brightness = 12f, sepia = 0.35f).array),
    FilterPreset("复古", matrixOf(sepia = 0.75f, contrast = 0.92f, brightness = 6f).array),
    FilterPreset("黑白", matrixOf(grayscale = true, contrast = 1.15f).array),
    FilterPreset("冷调", matrixOf(saturation = 0.85f, contrast = 1.05f, brightness = -4f).array),
    FilterPreset("反色", matrixOf(invert = true).array)
)

private fun applyMatrix(src: Bitmap, matrix: ColorMatrix): Bitmap {
    val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
    canvas.drawBitmap(src, 0f, 0f, paint)
    return out
}

private fun rotateBitmap(src: Bitmap, degrees: Float, flipH: Boolean): Bitmap {
    val m = Matrix()
    if (flipH) m.postScale(-1f, 1f, src.width / 2f, src.height / 2f)
    m.postRotate(degrees, src.width / 2f, src.height / 2f)
    return Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
}

private fun cropBitmap(src: Bitmap, rect: Rect): Bitmap {
    val x = (rect.left * src.width).roundToInt().coerceIn(0, src.width - 1)
    val y = (rect.top * src.height).roundToInt().coerceIn(0, src.height - 1)
    val w = (rect.width * src.width).roundToInt().coerceIn(1, src.width - x)
    val h = (rect.height * src.height).roundToInt().coerceIn(1, src.height - y)
    return Bitmap.createBitmap(src, x, y, w, h)
}

private sealed interface TextEditTarget {
    data object NewText : TextEditTarget
    data class EditText(val id: Long) : TextEditTarget
    data class EditSticker(val id: Long) : TextEditTarget
}

/**
 * Photo editor: enhance （增强）, filters, adjustments, crop/rotate/flip/
 * straighten, draw, stickers, text. Always saves as a copy (original
 * untouched). Overlay elements live in source-image normalized coordinates
 * (see EditorOverlays.kt) so preview and saved output agree under every
 * rotate/flip/straighten/crop combination.
 */
@Composable
fun PhotoEditor(
    item: MediaItem,
    onClose: () -> Unit,
    onSaved: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf<Bitmap?>(null) }
    var tool by remember { mutableStateOf(EditorTool.ENHANCE) }
    var filterIdx by remember { mutableStateOf(0) }
    var brightness by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(1f) }
    var saturation by remember { mutableFloatStateOf(1f) }
    var rotation by remember { mutableFloatStateOf(0f) }
    var flipH by remember { mutableStateOf(false) }
    var enhanced by remember { mutableStateOf(false) }
    var cropRect by remember { mutableStateOf(Rect(0f, 0f, 1f, 1f)) }
    var cropRatio by remember { mutableStateOf<Float?>(null) }
    var straighten by remember { mutableFloatStateOf(0f) }
    var saving by remember { mutableStateOf(false) }
    val overlays = remember { OverlayState() }
    var showResetConfirm by remember { mutableStateOf(false) }
    var textEditTarget by remember { mutableStateOf<TextEditTarget?>(null) }
    var textInput by remember { mutableStateOf("") }
    var stickerCategory by remember { mutableIntStateOf(0) }
    var sliderActive by remember { mutableStateOf(false) }

    LaunchedEffect(item.id) {
        source = MediaOps.loadBitmap(context, item, 2048)
    }

    val transform = remember(source, rotation, flipH, straighten) {
        source?.let { EditorTransform(it.width, it.height, rotation, flipH, straighten) }
    }
    val filterThumbs = remember(source) {
        val src = source ?: return@remember emptyList<Bitmap>()
        val maxDim = 144f
        val scale = minOf(1f, maxDim / maxOf(src.width, src.height).toFloat())
        val thumb = Bitmap.createScaledBitmap(
            src,
            (src.width * scale).roundToInt().coerceAtLeast(1),
            (src.height * scale).roundToInt().coerceAtLeast(1),
            true
        )
        FILTERS.map { preset ->
            applyMatrix(thumb, preset.matrix?.let { ColorMatrix(it) } ?: ColorMatrix())
        }
    }

    fun currentMatrix(): ColorMatrix {
        var m = ColorMatrix()
        FILTERS.getOrNull(filterIdx)?.matrix?.let { m = ColorMatrix(it) }
        if (enhanced) {
            m.postConcat(matrixOf(saturation = 1.25f, contrast = 1.18f, brightness = 6f))
        }
        m.postConcat(matrixOf(saturation = saturation, contrast = contrast, brightness = brightness))
        return m
    }

    fun renderFinal(): Bitmap? {
        val src = source ?: return null
        var bmp = rotateBitmap(src, rotation, flipH)
        bmp = straightenBitmap(bmp, straighten)
        val preCropW = bmp.width
        val preCropH = bmp.height
        val full = Rect(0f, 0f, 1f, 1f)
        if (cropRect != full) {
            bmp = cropBitmap(bmp, cropRect)
        }
        bmp = applyMatrix(bmp, currentMatrix())
        if (overlays.elements.isNotEmpty()) {
            val t = EditorTransform(src.width, src.height, rotation, flipH, straighten)
            val origin = if (cropRect == full) {
                Offset.Zero
            } else {
                Offset(
                    (cropRect.left * preCropW).roundToInt().coerceIn(0, preCropW - 1).toFloat(),
                    (cropRect.top * preCropH).roundToInt().coerceIn(0, preCropH - 1).toFloat()
                )
            }
            drawOverlaysOnBitmap(bmp, overlays.elements, t, origin)
        }
        return bmp
    }

    fun viewCenterSrc(): Offset {
        val t = transform ?: return Offset(0.5f, 0.5f)
        val c = Offset(
            (cropRect.left + cropRect.right) / 2f,
            (cropRect.top + cropRect.bottom) / 2f
        )
        return t.outNormToSrc(c)
    }

    fun openTextDialog(target: TextEditTarget, initial: String) {
        textInput = initial
        textEditTarget = target
    }

    fun resetAll() {
        filterIdx = 0
        brightness = 0f
        contrast = 1f
        saturation = 1f
        rotation = 0f
        flipH = false
        enhanced = false
        cropRect = Rect(0f, 0f, 1f, 1f)
        cropRatio = null
        straighten = 0f
        overlays.resetAll()
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val bottomReserve = when (tool) {
            EditorTool.CROP -> 244.dp
            EditorTool.STICKER -> 340.dp
            EditorTool.TEXT -> 308.dp
            EditorTool.DRAW -> 272.dp
            EditorTool.ADJUST -> 248.dp
            EditorTool.FILTER -> 192.dp
            EditorTool.ENHANCE -> 160.dp
        }

        // Immersive stage: the picture owns the full screen behind the
        // floating bars. A tool-dependent bottom reserve keeps crop
        // handles and overlay elements clear of the control panel.
        Box(
            Modifier.fillMaxSize()
                .padding(top = 88.dp, bottom = bottomReserve),
            contentAlignment = Alignment.Center
        ) {
            val src = source
            if (src == null) {
                Text("加载中…", color = Color.White.copy(alpha = 0.72f))
            } else {
                val preview = remember(
                    src, filterIdx, brightness, contrast, saturation,
                    rotation, flipH, enhanced, straighten
                ) {
                    applyMatrix(
                        straightenBitmap(rotateBitmap(src, rotation, flipH), straighten),
                        currentMatrix()
                    )
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val imgAspect = preview.width.toFloat() / preview.height
                    val boxAspect = maxWidth / maxHeight
                    val dispW = if (imgAspect > boxAspect) maxWidth else maxHeight * imgAspect
                    val dispH = if (imgAspect > boxAspect) maxWidth / imgAspect else maxHeight
                    Box(Modifier.size(dispW, dispH).align(Alignment.Center)) {
                        Image(
                            bitmap = preview.asImageBitmap(),
                            contentDescription = item.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                        val t = transform
                        if (t != null) {
                            OverlayLayer(
                                state = overlays,
                                transform = t,
                                cropRect = cropRect,
                                mode = when (tool) {
                                    EditorTool.DRAW -> OverlayMode.DRAW
                                    EditorTool.STICKER -> OverlayMode.STICKER
                                    EditorTool.TEXT -> OverlayMode.TEXT
                                    else -> OverlayMode.NONE
                                },
                                onEditText = { openTextDialog(TextEditTarget.EditText(it.id), it.text) },
                                onEditStickerText = {
                                    openTextDialog(TextEditTarget.EditSticker(it.id), it.textPayload ?: "")
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        if (tool == EditorTool.CROP) {
                            CropOverlay(
                                rect = cropRect,
                                ratio = cropRatio,
                                onRect = { cropRect = it }
                            )
                        }
                    }
                }
            }
        }

        // Floating top bar.
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color.Black.copy(alpha = 0.56f))
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "取消", tint = Color.White)
            }
            Text(
                "编辑", color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f)
            )
            val canUndo = overlays.historyVersion.let { overlays.canUndo }
            val canRedo = overlays.historyVersion.let { overlays.canRedo }
            IconButton(onClick = { overlays.undo() }, enabled = canUndo) {
                Icon(
                    Icons.Filled.Undo, contentDescription = "撤销",
                    tint = if (canUndo) Color.White else Color.White.copy(alpha = 0.32f)
                )
            }
            IconButton(onClick = { overlays.redo() }, enabled = canRedo) {
                Icon(
                    Icons.Filled.Redo, contentDescription = "重做",
                    tint = if (canRedo) Color.White else Color.White.copy(alpha = 0.32f)
                )
            }
            IconButton(onClick = { showResetConfirm = true }) {
                Icon(Icons.Filled.RestartAlt, contentDescription = "恢复", tint = Color.White)
            }
            TextButton(
                enabled = source != null && !saving,
                onClick = {
                    saving = true
                    scope.launch {
                        val out = withContext(Dispatchers.Default) { renderFinal() }
                        val uri = out?.let { MediaOps.saveBitmapCopy(context, it, item.name) }
                        saving = false
                        if (uri != null) {
                            Toast.makeText(context, "已保存为副本", Toast.LENGTH_SHORT).show()
                            onSaved()
                            onClose()
                        } else {
                            Toast.makeText(context, "保存失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            ) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(" 保存副本", color = MaterialTheme.colorScheme.primary)
            }
        }

        // Bottom controls: contextual panel over a compact icon toolbar.
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Crossfade(targetState = tool, label = "editorPanel") { currentTool ->
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                ) {
                    when (currentTool) {
                        EditorTool.ENHANCE -> {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = { enhanced = !enhanced },
                                    modifier = Modifier.weight(1f).height(46.dp),
                                    shape = RoundedCornerShape(16.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (enhanced) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.primaryContainer
                                        },
                                        contentColor = if (enhanced) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        }
                                    )
                                ) {
                                    Icon(Icons.Filled.AutoAwesome, contentDescription = null)
                                    Text("  一键增强")
                                }
                                EditorIconAction(Icons.Filled.RotateRight, "旋转 90°") {
                                    rotation = (rotation + 90f) % 360f
                                }
                                EditorIconAction(Icons.Filled.Flip, "水平翻转", selected = flipH) {
                                    flipH = !flipH
                                }
                            }
                        }
                        EditorTool.FILTER -> {
                            if (filterThumbs.isEmpty()) {
                                Text("加载中…", color = Color.White.copy(alpha = 0.72f))
                            } else {
                                val thumbs = filterThumbs
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    items(FILTERS.indices.toList()) { idx ->
                                        val selected = filterIdx == idx
                                        Column(
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            modifier = Modifier.clickable { filterIdx = idx }
                                        ) {
                                            Image(
                                                bitmap = thumbs[idx].asImageBitmap(),
                                                contentDescription = FILTERS[idx].name,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.size(64.dp)
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .border(
                                                        width = if (selected) 2.dp else 1.dp,
                                                        color = if (selected) {
                                                            MaterialTheme.colorScheme.primary
                                                        } else {
                                                            Color.White.copy(alpha = 0.16f)
                                                        },
                                                        shape = RoundedCornerShape(14.dp)
                                                    )
                                            )
                                            Text(
                                                FILTERS[idx].name,
                                                color = if (selected) {
                                                    MaterialTheme.colorScheme.primary
                                                } else {
                                                    Color.White.copy(alpha = 0.82f)
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                modifier = Modifier.padding(top = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        EditorTool.ADJUST -> {
                            AdjustSlider(
                                Icons.Filled.LightMode, "亮度", brightness, -80f..80f,
                                "${brightness.roundToInt()}"
                            ) { brightness = it }
                            AdjustSlider(
                                Icons.Filled.Contrast, "对比度", contrast, 0.5f..1.8f,
                                "${(contrast * 100).roundToInt()}%"
                            ) { contrast = it }
                            AdjustSlider(
                                Icons.Filled.Palette, "饱和度", saturation, 0f..2f,
                                "${(saturation * 100).roundToInt()}%"
                            ) { saturation = it }
                        }
                        EditorTool.CROP -> {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                LazyRow(
                                    Modifier.weight(1f),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(
                                        listOf<Pair<String, Float?>>(
                                            "自由" to null, "1:1" to 1f, "3:4" to 3f / 4f,
                                            "4:3" to 4f / 3f, "9:16" to 9f / 16f, "16:9" to 16f / 9f
                                        )
                                    ) { (label, ratio) ->
                                        EditorPillButton(label, selected = cropRatio == ratio) {
                                            cropRatio = ratio
                                            if (ratio != null) {
                                                val w = 0.8f
                                                val h = (w / ratio).coerceAtMost(0.8f)
                                                val ww = h * ratio
                                                cropRect = Rect(
                                                    (1f - ww) / 2f, (1f - h) / 2f,
                                                    (1f + ww) / 2f, (1f + h) / 2f
                                                )
                                            }
                                        }
                                    }
                                }
                                EditorIconAction(Icons.Filled.RotateRight, "旋转 90°") {
                                    rotation = (rotation + 90f) % 360f
                                }
                                EditorIconAction(Icons.Filled.Flip, "水平翻转", selected = flipH) {
                                    flipH = !flipH
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.Straighten, contentDescription = "拉直",
                                    tint = Color.White.copy(alpha = 0.86f),
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    "拉直 ${"%.1f".format(straighten)}°",
                                    color = Color.White, style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(start = 6.dp, end = 8.dp)
                                )
                                Slider(
                                    value = straighten,
                                    onValueChange = { straighten = if (abs(it) < 0.3f) 0f else it },
                                    valueRange = -15f..15f,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            Text(
                                "拖动边框或四角调整裁剪范围",
                                color = Color.White.copy(alpha = 0.62f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        EditorTool.DRAW -> {
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                EditorSegmentButton(
                                    Icons.Filled.Create, "画笔",
                                    selected = overlays.penKind == PenKind.PEN,
                                    modifier = Modifier.weight(1f)
                                ) { overlays.penKind = PenKind.PEN }
                                EditorSegmentButton(
                                    Icons.Filled.Highlight, "马克笔",
                                    selected = overlays.penKind == PenKind.MARKER,
                                    modifier = Modifier.weight(1f)
                                ) { overlays.penKind = PenKind.MARKER }
                                EditorSegmentButton(
                                    Icons.Filled.AutoFixOff, "橡皮",
                                    selected = overlays.penKind == PenKind.ERASER,
                                    modifier = Modifier.weight(1f)
                                ) { overlays.penKind = PenKind.ERASER }
                            }
                            Spacer(Modifier.height(10.dp))
                            ColorRow(selected = overlays.penColor) { overlays.penColor = it }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "粗细", color = Color.White,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(end = 8.dp)
                                )
                                Slider(
                                    value = overlays.penWidthRel,
                                    onValueChange = { overlays.penWidthRel = it },
                                    valueRange = 0.002f..0.03f,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "${(overlays.penWidthRel * 1000).roundToInt()}",
                                    color = Color.White.copy(alpha = 0.72f),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            Text(
                                "在图片上拖动绘制，橡皮擦过整条笔画",
                                color = Color.White.copy(alpha = 0.62f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        EditorTool.STICKER -> {
                            val selectedSticker = overlays.selected as? StickerElement
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("形状", "日期", "地点", "表情").forEachIndexed { idx, label ->
                                    EditorPillButton(label, selected = stickerCategory == idx) {
                                        stickerCategory = idx
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            when (stickerCategory) {
                                0 -> LazyVerticalGrid(
                                    columns = GridCells.Fixed(6),
                                    modifier = Modifier.fillMaxWidth().height(96.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(SHAPE_STICKERS) { kind ->
                                        StickerChoice(kind, overlays.stickerColor, null) {
                                            overlays.addSticker(kind, viewCenterSrc(), null)
                                        }
                                    }
                                }
                                1 -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StickerChoice(StickerKind.DATE, overlays.stickerColor, dateStickerPayload()) {
                                        overlays.addSticker(StickerKind.DATE, viewCenterSrc(), dateStickerPayload())
                                    }
                                }
                                2 -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    StickerChoice(StickerKind.LOCATION, overlays.stickerColor, LOCATION_STICKER_DEFAULT) {
                                        overlays.addSticker(
                                            StickerKind.LOCATION, viewCenterSrc(), LOCATION_STICKER_DEFAULT
                                        )
                                    }
                                }
                                else -> LazyVerticalGrid(
                                    columns = GridCells.Fixed(6),
                                    modifier = Modifier.fillMaxWidth().height(96.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(EMOJI_STICKERS) { emoji ->
                                        StickerChoice(StickerKind.EMOJI, overlays.stickerColor, emoji) {
                                            overlays.addSticker(StickerKind.EMOJI, viewCenterSrc(), emoji)
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            ColorRow(selected = overlays.stickerColor) { c ->
                                overlays.stickerColor = c
                                selectedSticker?.let { sel ->
                                    if (sel.kind != StickerKind.EMOJI) {
                                        overlays.commitUpdate(sel.id) { (it as StickerElement).copy(color = c) }
                                    }
                                }
                            }
                            if (selectedSticker != null) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "大小", color = Color.White,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(end = 8.dp)
                                    )
                                    Slider(
                                        value = selectedSticker.sizeRel,
                                        onValueChange = { v ->
                                            if (!sliderActive) {
                                                overlays.beginGesture()
                                                sliderActive = true
                                            }
                                            overlays.updateElement(selectedSticker.id) {
                                                (it as StickerElement).copy(sizeRel = v)
                                            }
                                        },
                                        onValueChangeFinished = {
                                            overlays.endGesture()
                                            sliderActive = false
                                        },
                                        valueRange = 0.02f..0.6f,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (selectedSticker.kind == StickerKind.LOCATION) {
                                        EditorPillButton("改字", icon = Icons.Filled.Edit) {
                                            openTextDialog(
                                                TextEditTarget.EditSticker(selectedSticker.id),
                                                selectedSticker.textPayload ?: ""
                                            )
                                        }
                                    }
                                    EditorPillButton("删除", icon = Icons.Filled.Delete) {
                                        overlays.deleteSelected()
                                    }
                                }
                            }
                            Text(
                                "点选贴纸后拖动移动，双指缩放旋转",
                                color = Color.White.copy(alpha = 0.62f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        EditorTool.TEXT -> {
                            val selectedText = overlays.selected as? TextElement
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                EditorPillButton("添加文本", icon = Icons.Filled.Add) {
                                    openTextDialog(TextEditTarget.NewText, "")
                                }
                                listOf(
                                    TextStyleKind.FILL to "填充",
                                    TextStyleKind.OUTLINE to "描边",
                                    TextStyleKind.SHADOW to "阴影"
                                ).forEach { (style, label) ->
                                    EditorPillButton(
                                        label,
                                        selected = (selectedText?.style ?: overlays.textStyle) == style
                                    ) {
                                        overlays.textStyle = style
                                        selectedText?.let { sel ->
                                            overlays.commitUpdate(sel.id) { (it as TextElement).copy(style = style) }
                                        }
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            ColorRow(selected = selectedText?.color ?: overlays.textColor) { c ->
                                overlays.textColor = c
                                selectedText?.let { sel ->
                                    overlays.commitUpdate(sel.id) { (it as TextElement).copy(color = c) }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Filled.TextFields, contentDescription = "字号",
                                    tint = Color.White.copy(alpha = 0.86f),
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    "字号", color = Color.White,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(start = 6.dp, end = 8.dp)
                                )
                                Slider(
                                    value = selectedText?.sizeRel ?: overlays.textSizeRel,
                                    onValueChange = { v ->
                                        if (selectedText != null) {
                                            if (!sliderActive) {
                                                overlays.beginGesture()
                                                sliderActive = true
                                            }
                                            overlays.updateElement(selectedText.id) {
                                                (it as TextElement).copy(sizeRel = v)
                                            }
                                        } else {
                                            overlays.textSizeRel = v
                                        }
                                    },
                                    onValueChangeFinished = {
                                        overlays.endGesture()
                                        sliderActive = false
                                    },
                                    valueRange = 0.02f..0.25f,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "${((selectedText?.sizeRel ?: overlays.textSizeRel) * 100).roundToInt()}%",
                                    color = Color.White.copy(alpha = 0.72f),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            if (selectedText != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    EditorPillButton("编辑", icon = Icons.Filled.Edit) {
                                        openTextDialog(TextEditTarget.EditText(selectedText.id), selectedText.text)
                                    }
                                    EditorPillButton("删除", icon = Icons.Filled.Delete) {
                                        overlays.deleteSelected()
                                    }
                                }
                            }
                            Text(
                                "点选文本后拖动移动，双指缩放旋转，再点一次重新编辑",
                                color = Color.White.copy(alpha = 0.62f),
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
            }

            val toolState = rememberLazyListState()
            LaunchedEffect(tool) { toolState.animateScrollToItem(tool.ordinal) }
            LazyRow(
                state = toolState,
                modifier = Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.Black.copy(alpha = 0.82f))
                    .border(1.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(24.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(
                    listOf(
                        Triple(EditorTool.ENHANCE, "增强", Icons.Filled.AutoAwesome),
                        Triple(EditorTool.FILTER, "滤镜", Icons.Filled.PhotoFilter),
                        Triple(EditorTool.ADJUST, "调整", Icons.Filled.Tune),
                        Triple(EditorTool.CROP, "裁剪", Icons.Filled.Crop),
                        Triple(EditorTool.DRAW, "绘图", Icons.Filled.Brush),
                        Triple(EditorTool.STICKER, "贴纸", Icons.Filled.EmojiEmotions),
                        Triple(EditorTool.TEXT, "文本", Icons.Filled.TextFields)
                    )
                ) { (t, label, icon) ->
                    EditorToolButton(icon, label, selected = tool == t) { tool = t }
                }
            }
        }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("恢复原图？") },
            text = { Text("将清空全部调整、裁剪和绘制内容，此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    resetAll()
                    showResetConfirm = false
                }) { Text("恢复") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text("取消") }
            }
        )
    }

    textEditTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { textEditTarget = null },
            title = {
                Text(
                    when (target) {
                        is TextEditTarget.NewText -> "添加文本"
                        is TextEditTarget.EditText -> "编辑文本"
                        is TextEditTarget.EditSticker -> "地点名称"
                    }
                )
            },
            text = {
                OutlinedTextField(
                    value = textInput,
                    onValueChange = { textInput = it },
                    singleLine = target is TextEditTarget.EditSticker,
                    placeholder = { Text("输入文字") }
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    when (target) {
                        is TextEditTarget.NewText -> {
                            if (textInput.isNotBlank()) overlays.addText(textInput, viewCenterSrc())
                        }
                        is TextEditTarget.EditText -> {
                            if (textInput.isBlank()) {
                                overlays.commit(overlays.elements.filterNot { it.id == target.id })
                                overlays.selectedId = null
                            } else {
                                overlays.commitUpdate(target.id) { (it as TextElement).copy(text = textInput) }
                            }
                        }
                        is TextEditTarget.EditSticker -> {
                            overlays.commitUpdate(target.id) {
                                (it as StickerElement).copy(
                                    textPayload = textInput.ifBlank { LOCATION_STICKER_DEFAULT }
                                )
                            }
                        }
                    }
                    textEditTarget = null
                }) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { textEditTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun EditorToolButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(58.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
            )
            .clickable { onClick() }
            .padding(vertical = 6.dp)
    ) {
        Icon(
            icon, contentDescription = label,
            tint = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                Color.White.copy(alpha = 0.78f)
            },
            modifier = Modifier.size(22.dp)
        )
        Text(
            label,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                Color.White.copy(alpha = 0.78f)
            },
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1
        )
    }
}

@Composable
private fun EditorPillButton(
    label: String,
    selected: Boolean = false,
    icon: ImageVector? = null,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f)
            )
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f),
                RoundedCornerShape(50)
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        if (icon != null) {
            Icon(
                icon, contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    Color.White.copy(alpha = 0.9f)
                },
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(4.dp))
        }
        Text(
            label,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                Color.White.copy(alpha = 0.9f)
            },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1
        )
    }
}

@Composable
private fun EditorSegmentButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier.clip(RoundedCornerShape(14.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f)
            )
            .border(
                1.dp,
                if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.12f),
                RoundedCornerShape(14.dp)
            )
            .clickable { onClick() }
            .padding(vertical = 9.dp)
    ) {
        Icon(
            icon, contentDescription = null,
            tint = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                Color.White.copy(alpha = 0.9f)
            },
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            label,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                Color.White.copy(alpha = 0.9f)
            },
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1
        )
    }
}

@Composable
private fun EditorIconAction(
    icon: ImageVector,
    description: String,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(46.dp)
            .clip(CircleShape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f)
            )
    ) {
        Icon(
            icon, contentDescription = description,
            tint = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                Color.White.copy(alpha = 0.92f)
            }
        )
    }
}

@Composable
private fun ColorRow(selected: Color, onPick: (Color) -> Unit) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items(EDITOR_PALETTE) { c ->
            val isSelected = c == selected
            Box(
                Modifier
                    .size(if (isSelected) 36.dp else 28.dp)
                    .clip(CircleShape)
                    .background(c)
                    .border(
                        width = if (isSelected) 2.dp else 1.dp,
                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.24f),
                        shape = CircleShape
                    )
                    .clickable { onPick(c) }
            )
        }
    }
}

@Composable
private fun StickerChoice(
    kind: StickerKind,
    color: Color,
    payload: String?,
    onClick: () -> Unit
) {
    Box(
        Modifier
            .size(54.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.1f), RoundedCornerShape(14.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        StickerPreview(kind, color, payload, Modifier.fillMaxSize().padding(6.dp))
    }
}

@Composable
private fun AdjustSlider(
    icon: ImageVector,
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueText: String,
    onChange: (Float) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            icon, contentDescription = label,
            tint = Color.White.copy(alpha = 0.86f),
            modifier = Modifier.size(20.dp)
        )
        Text(
            label, color = Color.White,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(start = 6.dp, end = 8.dp)
        )
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
        Text(
            valueText,
            color = Color.White.copy(alpha = 0.72f),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.width(44.dp)
        )
    }
}

@Composable
private fun CropOverlay(rect: Rect, ratio: Float?, onRect: (Rect) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val left = rect.left * wPx
        val top = rect.top * hPx
        val right = rect.right * wPx
        val bottom = rect.bottom * hPx
        val w = right - left
        val h = bottom - top

        fun emit(r: Rect, corner: Int) {
            val minSize = 0.05f
            var l = r.left.coerceIn(0f, 1f - minSize)
            var t = r.top.coerceIn(0f, 1f - minSize)
            var rr = r.right.coerceIn(l + minSize, 1f)
            var bb = r.bottom.coerceIn(t + minSize, 1f)
            if (ratio != null) {
                when (corner) {
                    0 -> { // anchor bottom-right
                        var height = (rr - l) / ratio
                        t = bb - height
                        if (t < 0f) {
                            t = 0f
                            height = bb
                            l = (rr - height * ratio).coerceAtLeast(0f)
                        }
                    }
                    1 -> { // anchor bottom-left
                        var height = (rr - l) / ratio
                        t = bb - height
                        if (t < 0f) {
                            t = 0f
                            height = bb
                            rr = (l + height * ratio).coerceAtMost(1f)
                        }
                    }
                    2 -> { // anchor top-right
                        var height = (rr - l) / ratio
                        bb = t + height
                        if (bb > 1f) {
                            bb = 1f
                            height = bb - t
                            l = (rr - height * ratio).coerceAtLeast(0f)
                        }
                    }
                    else -> { // anchor top-left
                        var height = (rr - l) / ratio
                        bb = t + height
                        if (bb > 1f) {
                            bb = 1f
                            height = bb - t
                            rr = (l + height * ratio).coerceAtMost(1f)
                        }
                    }
                }
                if (rr - l < minSize || bb - t < minSize) return
            }
            onRect(Rect(l, t, rr, bb))
        }

        Canvas(Modifier.fillMaxSize()) {
            val dim = Color.Black.copy(alpha = 0.48f)
            drawRect(dim, Offset(0f, 0f), Size(size.width, top))
            drawRect(dim, Offset(0f, bottom), Size(size.width, size.height - bottom))
            drawRect(dim, Offset(0f, top), Size(left, h))
            drawRect(dim, Offset(right, top), Size(size.width - right, h))

            drawRect(
                color = Color.White,
                topLeft = Offset(left, top),
                size = Size(w, h),
                style = Stroke(width = 1.5.dp.toPx())
            )
            val grid = Color.White.copy(alpha = 0.55f)
            val gridStroke = 0.75.dp.toPx()
            drawLine(grid, Offset(left + w / 3f, top), Offset(left + w / 3f, bottom), gridStroke)
            drawLine(grid, Offset(left + w * 2f / 3f, top), Offset(left + w * 2f / 3f, bottom), gridStroke)
            drawLine(grid, Offset(left, top + h / 3f), Offset(right, top + h / 3f), gridStroke)
            drawLine(grid, Offset(left, top + h * 2f / 3f), Offset(right, top + h * 2f / 3f), gridStroke)

            val corner = 24.dp.toPx()
            val stroke = 3.dp.toPx()
            // Top-left
            drawLine(Color.White, Offset(left, top), Offset(left + corner, top), stroke)
            drawLine(Color.White, Offset(left, top), Offset(left, top + corner), stroke)
            // Top-right
            drawLine(Color.White, Offset(right - corner, top), Offset(right, top), stroke)
            drawLine(Color.White, Offset(right, top), Offset(right, top + corner), stroke)
            // Bottom-left
            drawLine(Color.White, Offset(left, bottom - corner), Offset(left, bottom), stroke)
            drawLine(Color.White, Offset(left, bottom), Offset(left + corner, bottom), stroke)
            // Bottom-right
            drawLine(Color.White, Offset(right - corner, bottom), Offset(right, bottom), stroke)
            drawLine(Color.White, Offset(right, bottom - corner), Offset(right, bottom), stroke)
        }

        // Drag inside to move the whole frame.
        Box(
            Modifier
                .offset { IntOffset(left.roundToInt(), top.roundToInt()) }
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .pointerInput(rect) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val dx = drag.x / wPx
                        val dy = drag.y / hPx
                        val nw = rect.width
                        val nh = rect.height
                        val nl = (rect.left + dx).coerceIn(0f, 1f - nw)
                        val nt = (rect.top + dy).coerceIn(0f, 1f - nh)
                        onRect(Rect(nl, nt, nl + nw, nt + nh))
                    }
                }
        )

        val handle = 40.dp
        val half = with(density) { (handle / 2).toPx() }.roundToInt()
        fun Modifier.cornerDrag(corner: Int): Modifier = pointerInput(rect, ratio) {
            detectDragGestures { change, drag ->
                change.consume()
                val dx = drag.x / wPx
                val dy = drag.y / hPx
                val next = when (corner) {
                    0 -> Rect(rect.left + dx, rect.top + dy, rect.right, rect.bottom)
                    1 -> Rect(rect.left, rect.top + dy, rect.right + dx, rect.bottom)
                    2 -> Rect(rect.left + dx, rect.top, rect.right, rect.bottom + dy)
                    else -> Rect(rect.left, rect.top, rect.right + dx, rect.bottom + dy)
                }
                emit(next, corner)
            }
        }

        Box(
            Modifier.offset { IntOffset(left.roundToInt() - half, top.roundToInt() - half) }
                .size(handle).cornerDrag(0)
        )
        Box(
            Modifier.offset { IntOffset(right.roundToInt() - half, top.roundToInt() - half) }
                .size(handle).cornerDrag(1)
        )
        Box(
            Modifier.offset { IntOffset(left.roundToInt() - half, bottom.roundToInt() - half) }
                .size(handle).cornerDrag(2)
        )
        Box(
            Modifier.offset { IntOffset(right.roundToInt() - half, bottom.roundToInt() - half) }
                .size(handle).cornerDrag(3)
        )
    }
}
