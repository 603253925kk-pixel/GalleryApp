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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import kotlin.math.roundToInt

private enum class EditorTool { ENHANCE, FILTER, ADJUST, CROP }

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

/**
 * Photo editor: enhance （增强）, filters, adjustments, crop/rotate/flip.
 * Always saves as a copy (original untouched).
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
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(item.id) {
        source = MediaOps.loadBitmap(context, item, 2048)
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
        if (cropRect != Rect(0f, 0f, 1f, 1f)) {
            bmp = cropBitmap(bmp, cropRect)
        }
        return applyMatrix(bmp, currentMatrix())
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
                val preview = remember(src, filterIdx, brightness, contrast, saturation, rotation, flipH, enhanced) {
                    applyMatrix(rotateBitmap(src, rotation, flipH), currentMatrix())
                }
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    Image(
                        bitmap = preview.asImageBitmap(),
                        contentDescription = item.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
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
                    Text("拖动边框调整裁剪范围", color = Color.Gray, fontSize = 12.sp)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf(
                    EditorTool.ENHANCE to "增强",
                    EditorTool.FILTER to "滤镜",
                    EditorTool.ADJUST to "调整",
                    EditorTool.CROP to "裁剪"
                ).forEach { (t, label) ->
                    FilterChip(
                        selected = tool == t,
                        onClick = { tool = t },
                        label = { Text(label) }
                    )
                }
            }
        }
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
                .clip(RoundedCornerShape(2.dp))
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
                .clip(RoundedCornerShape(14.dp))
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
                .clip(RoundedCornerShape(14.dp))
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
