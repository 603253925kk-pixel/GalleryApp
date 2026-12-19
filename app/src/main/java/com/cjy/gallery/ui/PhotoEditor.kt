package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.widget.Toast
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Redo
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Row(
            Modifier.fillMaxWidth().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.Close, contentDescription = "取消", tint = Color.White)
            }
            Text("编辑", color = Color.White, fontSize = 17.sp, modifier = Modifier.weight(1f))
            // Read historyVersion so undo/redo enablement recomposes.
            val canUndo = overlays.historyVersion.let { overlays.canUndo }
            val canRedo = overlays.historyVersion.let { overlays.canRedo }
            IconButton(onClick = { overlays.undo() }, enabled = canUndo) {
                Icon(
                    Icons.Filled.Undo, contentDescription = "撤销",
                    tint = if (canUndo) Color.White else Color.Gray
                )
            }
            IconButton(onClick = { overlays.redo() }, enabled = canRedo) {
                Icon(
                    Icons.Filled.Redo, contentDescription = "重做",
                    tint = if (canRedo) Color.White else Color.Gray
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

        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val src = source
            if (src == null) {
                Text("加载中…", color = Color.Gray)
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
                    // Fitted image rect: overlays and the crop frame map onto
                    // this rect (not the whole box), so coordinates line up
                    // with the picture under letterboxing.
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

        // Tool panels
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
            when (tool) {
                EditorTool.ENHANCE -> {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        FilterChip(
                            selected = enhanced,
                            onClick = { enhanced = !enhanced },
                            label = { Text("✨ 一键增强") }
                        )
                        FilterChip(
                            selected = false,
                            onClick = { rotation = (rotation + 90f) % 360f },
                            label = { Text("旋转 90°") }
                        )
                        FilterChip(
                            selected = flipH,
                            onClick = { flipH = !flipH },
                            label = { Text("水平翻转") }
                        )
                    }
                }
                EditorTool.FILTER -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(FILTERS.indices.toList()) { idx ->
                            FilterChip(
                                selected = filterIdx == idx,
                                onClick = { filterIdx = idx },
                                label = { Text(FILTERS[idx].name) }
                            )
                        }
                    }
                }
                EditorTool.ADJUST -> {
                    AdjustSlider("亮度", brightness, -80f..80f) { brightness = it }
                    AdjustSlider("对比度", contrast, 0.5f..1.8f) { contrast = it }
                    AdjustSlider("饱和度", saturation, 0f..2f) { saturation = it }
                }
                EditorTool.CROP -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(
                            listOf<Pair<String, Float?>>(
                                "自由" to null, "1:1" to 1f, "4:3" to 4f / 3f,
                                "3:4" to 3f / 4f, "16:9" to 16f / 9f, "9:16" to 9f / 16f
                            )
                        ) { (label, ratio) ->
                            FilterChip(
                                selected = cropRatio == ratio,
                                onClick = {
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
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "拉直 ${"%.1f".format(straighten)}°",
                            color = Color.White, fontSize = 13.sp,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        Slider(
                            value = straighten,
                            onValueChange = { straighten = if (abs(it) < 0.3f) 0f else it },
                            valueRange = -15f..15f,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text("拖动边框调整裁剪范围", color = Color.Gray, fontSize = 12.sp)
                }
                EditorTool.DRAW -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = overlays.penKind == PenKind.PEN,
                            onClick = { overlays.penKind = PenKind.PEN },
                            label = { Text("画笔") }
                        )
                        FilterChip(
                            selected = overlays.penKind == PenKind.MARKER,
                            onClick = { overlays.penKind = PenKind.MARKER },
                            label = { Text("马克笔") }
                        )
                        FilterChip(
                            selected = overlays.penKind == PenKind.ERASER,
                            onClick = { overlays.penKind = PenKind.ERASER },
                            label = { Text("橡皮") }
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    ColorRow(selected = overlays.penColor) { overlays.penColor = it }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("粗细", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
                        Slider(
                            value = overlays.penWidthRel,
                            onValueChange = { overlays.penWidthRel = it },
                            valueRange = 0.002f..0.03f,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Text("在图片上拖动绘制，橡皮擦过整条笔画", color = Color.Gray, fontSize = 12.sp)
                }
                EditorTool.STICKER -> {
                    val selectedSticker = overlays.selected as? StickerElement
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("形状", "日期", "地点", "表情").forEachIndexed { idx, label ->
                            FilterChip(
                                selected = stickerCategory == idx,
                                onClick = { stickerCategory = idx },
                                label = { Text(label) }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (stickerCategory) {
                            0 -> items(SHAPE_STICKERS) { kind ->
                                StickerChoice(kind, overlays.stickerColor, null) {
                                    overlays.addSticker(kind, viewCenterSrc(), null)
                                }
                            }
                            1 -> item {
                                StickerChoice(StickerKind.DATE, overlays.stickerColor, dateStickerPayload()) {
                                    overlays.addSticker(StickerKind.DATE, viewCenterSrc(), dateStickerPayload())
                                }
                            }
                            2 -> item {
                                StickerChoice(StickerKind.LOCATION, overlays.stickerColor, LOCATION_STICKER_DEFAULT) {
                                    overlays.addSticker(
                                        StickerKind.LOCATION, viewCenterSrc(), LOCATION_STICKER_DEFAULT
                                    )
                                }
                            }
                            else -> items(EMOJI_STICKERS) { emoji ->
                                StickerChoice(StickerKind.EMOJI, overlays.stickerColor, emoji) {
                                    overlays.addSticker(StickerKind.EMOJI, viewCenterSrc(), emoji)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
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
                            Text("大小", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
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
                                TextButton(onClick = {
                                    openTextDialog(
                                        TextEditTarget.EditSticker(selectedSticker.id),
                                        selectedSticker.textPayload ?: ""
                                    )
                                }) {
                                    Icon(Icons.Filled.Edit, contentDescription = null, tint = Color.White)
                                    Text(" 编辑文字", color = Color.White)
                                }
                            }
                            TextButton(onClick = { overlays.deleteSelected() }) {
                                Icon(Icons.Filled.Delete, contentDescription = null, tint = Color.White)
                                Text(" 删除", color = Color.White)
                            }
                        }
                    }
                    Text("点选贴纸后拖动移动，双指缩放旋转", color = Color.Gray, fontSize = 12.sp)
                }
                EditorTool.TEXT -> {
                    val selectedText = overlays.selected as? TextElement
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { openTextDialog(TextEditTarget.NewText, "") }) {
                            Icon(Icons.Filled.Add, contentDescription = null, tint = Color.White)
                            Text(" 添加文本", color = Color.White)
                        }
                        listOf(
                            TextStyleKind.FILL to "填充",
                            TextStyleKind.OUTLINE to "描边",
                            TextStyleKind.SHADOW to "阴影"
                        ).forEach { (style, label) ->
                            FilterChip(
                                selected = (selectedText?.style ?: overlays.textStyle) == style,
                                onClick = {
                                    overlays.textStyle = style
                                    selectedText?.let { sel ->
                                        overlays.commitUpdate(sel.id) { (it as TextElement).copy(style = style) }
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    ColorRow(selected = selectedText?.color ?: overlays.textColor) { c ->
                        overlays.textColor = c
                        selectedText?.let { sel ->
                            overlays.commitUpdate(sel.id) { (it as TextElement).copy(color = c) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("字号", color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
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
                    }
                    if (selectedText != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                openTextDialog(TextEditTarget.EditText(selectedText.id), selectedText.text)
                            }) {
                                Icon(Icons.Filled.Edit, contentDescription = null, tint = Color.White)
                                Text(" 编辑", color = Color.White)
                            }
                            TextButton(onClick = { overlays.deleteSelected() }) {
                                Icon(Icons.Filled.Delete, contentDescription = null, tint = Color.White)
                                Text(" 删除", color = Color.White)
                            }
                        }
                    }
                    Text("点选文本后拖动移动，双指缩放旋转，再点一次重新编辑", color = Color.Gray, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            LazyRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(
                    listOf(
                        EditorTool.ENHANCE to "增强",
                        EditorTool.FILTER to "滤镜",
                        EditorTool.ADJUST to "调整",
                        EditorTool.CROP to "裁剪",
                        EditorTool.DRAW to "绘图",
                        EditorTool.STICKER to "贴纸",
                        EditorTool.TEXT to "文本"
                    )
                ) { (t, label) ->
                    FilterChip(
                        selected = tool == t,
                        onClick = { tool = t },
                        label = { Text(label) }
                    )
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
private fun ColorRow(selected: Color, onPick: (Color) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(EDITOR_PALETTE) { c ->
            Box(
                Modifier
                    .size(30.dp)
                    .clip(CircleShape)
                    .background(c)
                    .border(
                        width = if (c == selected) 2.dp else 1.dp,
                        color = if (c == selected) MaterialTheme.colorScheme.primary else Color.Gray,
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
            .size(52.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color.DarkGray)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        StickerPreview(kind, color, payload, Modifier.fillMaxSize().padding(5.dp))
    }
}

@Composable
private fun AdjustSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CropOverlay(rect: Rect, ratio: Float?, onRect: (Rect) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { maxHeight.toPx() }
        val left = (rect.left * wPx).roundToInt()
        val top = (rect.top * hPx).roundToInt()
        val w = (rect.width * wPx).roundToInt()
        val h = (rect.height * hPx).roundToInt()

        // Dim outside
        Box(
            Modifier
                .offset { IntOffset(left, top) }
                .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                .clip(RoundedCornerShape(8.dp))
                .background(Color.White.copy(alpha = 0.08f))
        )
        // Border + corner handles (drag corners to resize, drag inside to move)
        Box(
            Modifier
                .offset { IntOffset(left, top) }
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
        // Bottom-right handle
        Box(
            Modifier
                .offset { IntOffset(left + w - 14, top + h - 14) }
                .size(28.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .pointerInput(rect) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        var nr = (rect.right + drag.x / wPx).coerceIn(rect.left + 0.05f, 1f)
                        var nb = (rect.bottom + drag.y / hPx).coerceIn(rect.top + 0.05f, 1f)
                        if (ratio != null) {
                            nb = (rect.top + (nr - rect.left) / ratio).coerceAtMost(1f)
                            nr = rect.left + (nb - rect.top) * ratio
                        }
                        onRect(Rect(rect.left, rect.top, nr, nb))
                    }
                }
        )
        // Top-left handle
        Box(
            Modifier
                .offset { IntOffset(left - 14, top - 14) }
                .size(28.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White)
                .pointerInput(rect) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        val nl = (rect.left + drag.x / wPx).coerceIn(0f, rect.right - 0.05f)
                        val nt = (rect.top + drag.y / hPx).coerceIn(0f, rect.bottom - 0.05f)
                        onRect(Rect(nl, nt, rect.right, rect.bottom))
                    }
                }
        )
    }
}
