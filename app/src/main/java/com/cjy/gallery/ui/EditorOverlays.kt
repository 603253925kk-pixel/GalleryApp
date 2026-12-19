package com.cjy.gallery.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * Overlay elements (strokes, stickers, texts) for the photo editor.
 *
 * Coordinate contract (preview and save must agree):
 * - Element positions are stored in SOURCE-image normalized coordinates
 *   (0..1 of the original bitmap's width/height). Sizes (stroke width,
 *   sticker size, font size) are stored as fractions of the source width.
 * - [EditorTransform] maps source pixels to "working image" pixels:
 *   flip + 90-degree rotation (the existing rotateBitmap step), then
 *   straighten rotation with a centered inscribed-rect crop. All steps are
 *   rigid (rotation/flip) plus translation, so pixel lengths are preserved:
 *   a size of s (fraction of source width) is s * srcW pixels in working
 *   space, in the final cropped bitmap, and s * srcW * displayScale on
 *   screen.
 * - The user crop rect is normalized in working-image space (existing
 *   semantics). Final bitmap pixels = working pixels - crop origin pixels.
 * - Drawing is implemented once against android.graphics.Canvas; the
 *   preview feeds it a scaled canvas, saving feeds it the bitmap canvas.
 */

enum class PenKind { PEN, MARKER, ERASER }

enum class TextStyleKind { FILL, OUTLINE, SHADOW }

sealed interface OverlayElement {
    val id: Long
    val center: Offset
    val rotation: Float
}

data class StrokeElement(
    override val id: Long,
    val points: List<Offset>,
    val color: Color,
    val widthRel: Float,
    val marker: Boolean
) : OverlayElement {
    override val center: Offset get() = points.firstOrNull() ?: Offset.Zero
    override val rotation: Float get() = 0f
}

data class StickerElement(
    override val id: Long,
    val kind: StickerKind,
    override val center: Offset,
    val sizeRel: Float,
    override val rotation: Float,
    val color: Color,
    val textPayload: String?
) : OverlayElement

data class TextElement(
    override val id: Long,
    val text: String,
    override val center: Offset,
    val sizeRel: Float,
    override val rotation: Float,
    val color: Color,
    val style: TextStyleKind
) : OverlayElement

val EDITOR_PALETTE = listOf(
    Color(0xFFF44336), Color(0xFFFF9800), Color(0xFFFFEB3B), Color(0xFF4CAF50),
    Color(0xFF2196F3), Color(0xFF9C27B0), Color(0xFFE91E63), Color.Black, Color.White
)

/**
 * Maps between source-image pixels and working-image pixels (after
 * flip/rotate-90/straighten). Mirrors the bitmap pipeline in PhotoEditor:
 * rotateBitmap (flip first, then rotate, bounds-translated) followed by
 * straightenBitmap (rotate about center, bounds-translated, then centered
 * inscribed-rect crop).
 */
class EditorTransform(
    val srcW: Int,
    val srcH: Int,
    rotation: Float,
    flipH: Boolean,
    straightenDeg: Float
) {
    val baseW: Int
    val baseH: Int
    val outW: Int
    val outH: Int
    private val srcToOut: Matrix
    private val outToSrc: Matrix

    init {
        // Step 1: flip (first) then rotate, matching rotateBitmap's
        // postScale-then-postRotate matrix, then translate bounds to origin.
        val rotateM = Matrix().apply { setRotate(rotation, srcW / 2f, srcH / 2f) }
        val m1 = Matrix()
        if (flipH) {
            val flipM = Matrix().apply { setScale(-1f, 1f, srcW / 2f, srcH / 2f) }
            m1.setConcat(rotateM, flipM)
        } else {
            m1.set(rotateM)
        }
        val bounds = RectF(0f, 0f, srcW.toFloat(), srcH.toFloat())
        m1.mapRect(bounds)
        baseW = bounds.width().roundToInt().coerceAtLeast(1)
        baseH = bounds.height().roundToInt().coerceAtLeast(1)
        val m1t = Matrix()
        m1t.setConcat(Matrix().apply { setTranslate(-bounds.left, -bounds.top) }, m1)

        // Step 2: straighten rotation + inscribed-rect crop.
        if (straightenDeg == 0f) {
            outW = baseW
            outH = baseH
            srcToOut = m1t
        } else {
            val r = Matrix().apply { setRotate(straightenDeg, baseW / 2f, baseH / 2f) }
            val b2 = RectF(0f, 0f, baseW.toFloat(), baseH.toFloat())
            r.mapRect(b2)
            val expW = b2.width().roundToInt()
            val expH = b2.height().roundToInt()
            val k = inscribedScale(baseW, baseH, straightenDeg)
            outW = (baseW * k).roundToInt().coerceAtLeast(1)
            outH = (baseH * k).roundToInt().coerceAtLeast(1)
            val insetX = (expW - outW) / 2
            val insetY = (expH - outH) / 2
            val m2a = Matrix()
            m2a.setConcat(Matrix().apply { setTranslate(-b2.left, -b2.top) }, r)
            val m2 = Matrix()
            m2.setConcat(Matrix().apply { setTranslate(-insetX.toFloat(), -insetY.toFloat()) }, m2a)
            srcToOut = Matrix()
            srcToOut.setConcat(m2, m1t)
        }
        outToSrc = Matrix()
        srcToOut.invert(outToSrc)
    }

    private fun map(matrix: Matrix, p: Offset): Offset {
        val pts = floatArrayOf(p.x, p.y)
        matrix.mapPoints(pts)
        return Offset(pts[0], pts[1])
    }

    /** Source normalized (0..1) -> working-image pixels. */
    fun srcToOutPx(pNorm: Offset): Offset =
        map(srcToOut, Offset(pNorm.x * srcW, pNorm.y * srcH))

    /** Working-image pixels -> source normalized (0..1). */
    fun outPxToSrc(pPx: Offset): Offset {
        val p = map(outToSrc, pPx)
        return Offset(p.x / srcW, p.y / srcH)
    }

    fun srcToOutNorm(pNorm: Offset): Offset {
        val px = srcToOutPx(pNorm)
        return Offset(px.x / outW, px.y / outH)
    }

    fun outNormToSrc(pNorm: Offset): Offset =
        outPxToSrc(Offset(pNorm.x * outW, pNorm.y * outH))

    /**
     * Orientation of the source image's +x axis in working space at
     * [centerSrcNorm]: returns (angleDegrees, mirrored). Derived from the
     * mapped axis vectors, so it stays correct for every flip/rotation/
     * straighten combination.
     */
    fun axisAt(centerSrcNorm: Offset): Pair<Float, Boolean> {
        val c = Offset(centerSrcNorm.x * srcW, centerSrcNorm.y * srcH)
        val o = map(srcToOut, c)
        val vx = map(srcToOut, Offset(c.x + 100f, c.y)) - o
        val vy = map(srcToOut, Offset(c.x, c.y + 100f)) - o
        val mirrored = (vx.x * vy.y - vx.y * vy.x) < 0f
        // Drawing decomposes the linear part as R(angle) * S(-1,1) when
        // mirrored. R(angle) * S maps +x to (-cos, -sin), so the angle
        // comes from the negated x-axis vector in that case; using the
        // raw vx angle would flip elements vertically under a flip.
        val angle = if (mirrored) {
            Math.toDegrees(atan2(-vx.y.toDouble(), -vx.x.toDouble())).toFloat()
        } else {
            Math.toDegrees(atan2(vx.y.toDouble(), vx.x.toDouble())).toFloat()
        }
        return angle to mirrored
    }
}

/** Scale of the largest centered same-aspect rect that fits after rotating by [deg]. */
fun inscribedScale(w: Int, h: Int, deg: Float): Float {
    val rad = Math.toRadians(abs(deg).toDouble())
    val c = cos(rad)
    val s = sin(rad)
    val k = min(w / (w * c + h * s), h / (w * s + h * c))
    return k.toFloat().coerceIn(0.05f, 1f)
}

/**
 * Rotates [src] by [deg] (straighten) and crops to the centered inscribed
 * rect so no transparent corners remain. Returns [src] itself at 0 degrees.
 */
fun straightenBitmap(src: Bitmap, deg: Float): Bitmap {
    if (deg == 0f) return src
    val m = Matrix()
    m.postRotate(deg, src.width / 2f, src.height / 2f)
    val rotated = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
    val k = inscribedScale(src.width, src.height, deg)
    val iw = (src.width * k).roundToInt().coerceIn(1, rotated.width)
    val ih = (src.height * k).roundToInt().coerceIn(1, rotated.height)
    val x = ((rotated.width - iw) / 2).coerceAtLeast(0)
    val y = ((rotated.height - ih) / 2).coerceAtLeast(0)
    return Bitmap.createBitmap(rotated, x, y, iw, ih)
}

// ---------------------------------------------------------------------------
// Element state + shared undo history
// ---------------------------------------------------------------------------

class OverlayState {
    var elements by mutableStateOf<List<OverlayElement>>(emptyList())
        private set
    var selectedId by mutableStateOf<Long?>(null)
    var currentStroke by mutableStateOf<List<Offset>>(emptyList())
    /** Eraser cursor position in display px, null when not erasing. */
    var eraserPos by mutableStateOf<Offset?>(null)
    var historyVersion by mutableIntStateOf(0)
        private set

    var penKind by mutableStateOf(PenKind.PEN)
    var penColor by mutableStateOf(EDITOR_PALETTE[0])
    var penWidthRel by mutableFloatStateOf(0.008f)
    var stickerColor by mutableStateOf(EDITOR_PALETTE[0])
    var textColor by mutableStateOf(Color.White)
    var textStyle by mutableStateOf(TextStyleKind.FILL)
    var textSizeRel by mutableFloatStateOf(0.08f)

    private val undoStack = ArrayDeque<List<OverlayElement>>()
    private val redoStack = ArrayDeque<List<OverlayElement>>()
    private var nextId = 1L
    private var gestureSnapshot: List<OverlayElement>? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val selected: OverlayElement? get() = elements.firstOrNull { it.id == selectedId }

    private fun trim(stack: ArrayDeque<List<OverlayElement>>) {
        while (stack.size > 50) stack.removeFirst()
    }

    /** Snapshots the current list onto the undo stack (call before a mutation). */
    fun pushHistory() {
        undoStack.addLast(elements)
        trim(undoStack)
        redoStack.clear()
        historyVersion++
    }

    fun commit(newElements: List<OverlayElement>) {
        pushHistory()
        elements = newElements
    }

    /** Captures a snapshot at gesture start; [endGesture] files it if changed. */
    fun beginGesture() {
        gestureSnapshot = elements
    }

    fun endGesture() {
        val snap = gestureSnapshot ?: return
        gestureSnapshot = null
        if (snap != elements) {
            undoStack.addLast(snap)
            trim(undoStack)
            redoStack.clear()
            historyVersion++
        }
    }

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.addLast(elements)
        trim(redoStack)
        elements = undoStack.removeLast()
        if (selectedId != null && elements.none { it.id == selectedId }) selectedId = null
        historyVersion++
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.addLast(elements)
        trim(undoStack)
        elements = redoStack.removeLast()
        if (selectedId != null && elements.none { it.id == selectedId }) selectedId = null
        historyVersion++
    }

    fun resetAll() {
        elements = emptyList()
        undoStack.clear()
        redoStack.clear()
        selectedId = null
        currentStroke = emptyList()
        historyVersion++
    }

    fun addStroke(points: List<Offset>) {
        if (points.isEmpty()) return
        val stroke = StrokeElement(
            id = nextId++,
            points = points,
            color = penColor,
            widthRel = penWidthRel,
            marker = penKind == PenKind.MARKER
        )
        commit(elements + stroke)
    }

    fun addSticker(kind: StickerKind, center: Offset, payload: String?) {
        val sizeRel = when (kind) {
            StickerKind.DATE -> 0.22f
            StickerKind.LOCATION -> 0.2f
            StickerKind.EMOJI -> 0.14f
            else -> 0.18f
        }
        val el = StickerElement(nextId++, kind, center, sizeRel, 0f, stickerColor, payload)
        commit(elements + el)
        selectedId = el.id
    }

    fun addText(text: String, center: Offset) {
        val el = TextElement(nextId++, text, center, textSizeRel, 0f, textColor, textStyle)
        commit(elements + el)
        selectedId = el.id
    }

    fun updateElement(id: Long, update: (OverlayElement) -> OverlayElement) {
        elements = elements.map { if (it.id == id) update(it) else it }
    }

    /** Replaces the element list without touching history (mid-gesture). */
    fun setElementsTransient(newElements: List<OverlayElement>) {
        elements = newElements
    }

    fun commitUpdate(id: Long, update: (OverlayElement) -> OverlayElement) {
        commit(elements.map { if (it.id == id) update(it) else it })
    }

    fun deleteSelected() {
        val id = selectedId ?: return
        commit(elements.filterNot { it.id == id })
        selectedId = null
    }
}

// ---------------------------------------------------------------------------
// Drawing (single implementation for preview and save)
// ---------------------------------------------------------------------------

private fun textPaint(el: TextElement, sizePx: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    color = el.color.toArgb()
    textSize = sizePx
    textAlign = Paint.Align.CENTER
    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    when (el.style) {
        TextStyleKind.FILL -> style = Paint.Style.FILL
        TextStyleKind.OUTLINE -> {
            style = Paint.Style.STROKE
            strokeWidth = sizePx * 0.07f
            strokeJoin = Paint.Join.ROUND
        }
        TextStyleKind.SHADOW -> {
            style = Paint.Style.FILL
            setShadowLayer(sizePx * 0.1f, 0f, sizePx * 0.05f, android.graphics.Color.argb(160, 0, 0, 0))
        }
    }
}

/** Measured text box (width, height) in px at [sizePx] font size. */
fun textBoxSize(text: String, sizePx: Float): Size {
    val p = Paint().apply {
        textSize = sizePx
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val lines = text.split("\n")
    val w = lines.maxOfOrNull { p.measureText(it) } ?: 0f
    return Size(w, lines.size * sizePx * 1.25f)
}

private fun drawTextElement(canvas: Canvas, el: TextElement, sizePx: Float) {
    val p = textPaint(el, sizePx)
    val lines = el.text.split("\n")
    val lineH = sizePx * 1.25f
    var baseline = -lines.size * lineH / 2f + sizePx * 0.85f
    for (line in lines) {
        canvas.drawText(line, 0f, baseline, p)
        baseline += lineH
    }
}

/** Element local box (width, height) in working-image px, for hit tests/selection. */
fun elementBoxSize(el: OverlayElement, transform: EditorTransform): Size = when (el) {
    is StrokeElement -> Size.Zero
    is StickerElement -> {
        val sizePx = el.sizeRel * transform.srcW
        val h = sizePx * stickerBoxHeightFactor(el.kind)
        val w = if (el.kind == StickerKind.LOCATION) {
            maxOf(sizePx, locationTextWidthPx(el.textPayload ?: LOCATION_STICKER_DEFAULT, sizePx) * 1.15f)
        } else {
            sizePx
        }
        Size(w, h)
    }
    is TextElement -> textBoxSize(el.text, el.sizeRel * transform.srcW)
}

/**
 * Matrix mapping element-local px (origin at element center, working-image
 * px units) to target px: translate to center, apply image axis rotation,
 * mirror, element rotation, then uniform [scale] and [offsetPx].
 */
fun elementMatrix(
    transform: EditorTransform,
    el: OverlayElement,
    scale: Float,
    offsetPx: Offset
): Matrix {
    val centerOut = transform.srcToOutPx(el.center)
    val (axisDeg, mirror) = transform.axisAt(el.center)
    val t = Matrix().apply {
        setTranslate(centerOut.x * scale + offsetPx.x, centerOut.y * scale + offsetPx.y)
    }
    val rAxis = Matrix().apply { setRotate(axisDeg) }
    val sMir = Matrix().apply { if (mirror) setScale(-1f, 1f) }
    val rEl = Matrix().apply { setRotate(el.rotation) }
    val s = Matrix().apply { setScale(scale, scale) }
    val tmp1 = Matrix().apply { setConcat(rAxis, sMir) }
    val tmp2 = Matrix().apply { setConcat(tmp1, rEl) }
    val tmp3 = Matrix().apply { setConcat(tmp2, s) }
    return Matrix().apply { setConcat(t, tmp3) }
}

private fun strokePath(pointsPx: List<Offset>): Path {
    val path = Path()
    if (pointsPx.isEmpty()) return path
    path.moveTo(pointsPx[0].x, pointsPx[0].y)
    if (pointsPx.size == 2) {
        path.lineTo(pointsPx[1].x, pointsPx[1].y)
        return path
    }
    for (i in 1 until pointsPx.size - 1) {
        val mid = Offset(
            (pointsPx[i].x + pointsPx[i + 1].x) / 2f,
            (pointsPx[i].y + pointsPx[i + 1].y) / 2f
        )
        path.quadTo(pointsPx[i].x, pointsPx[i].y, mid.x, mid.y)
    }
    path.lineTo(pointsPx.last().x, pointsPx.last().y)
    return path
}

fun drawStroke(
    canvas: Canvas,
    pointsPx: List<Offset>,
    color: Color,
    widthPx: Float,
    marker: Boolean
) {
    if (pointsPx.isEmpty()) return
    val effectiveWidth = if (marker) widthPx * 2f else widthPx
    if (pointsPx.size == 1) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb()
            alpha = if (marker) 115 else 255
        }
        canvas.drawCircle(pointsPx[0].x, pointsPx[0].y, effectiveWidth / 2f, p)
        return
    }
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        alpha = if (marker) 115 else 255
        style = Paint.Style.STROKE
        strokeWidth = effectiveWidth
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    canvas.drawPath(strokePath(pointsPx), p)
}

/**
 * Draws all elements onto [canvas]. Target px = working px * [scale] +
 * [offsetPx]. For saving: scale=1, offsetPx = -crop origin. For preview:
 * scale = displayScale, offsetPx = 0 (the canvas is the fitted image rect).
 */
fun drawElements(
    canvas: Canvas,
    elements: List<OverlayElement>,
    transform: EditorTransform,
    scale: Float,
    offsetPx: Offset
) {
    for (el in elements) {
        when (el) {
            is StrokeElement -> {
                val pts = el.points.map { p ->
                    val out = transform.srcToOutPx(p)
                    Offset(out.x * scale + offsetPx.x, out.y * scale + offsetPx.y)
                }
                drawStroke(canvas, pts, el.color, el.widthRel * transform.srcW * scale, el.marker)
            }
            is StickerElement -> {
                canvas.save()
                canvas.concat(elementMatrix(transform, el, scale, offsetPx))
                drawSticker(canvas, el.kind, el.sizeRel * transform.srcW, el.color, el.textPayload)
                canvas.restore()
            }
            is TextElement -> {
                canvas.save()
                canvas.concat(elementMatrix(transform, el, scale, offsetPx))
                drawTextElement(canvas, el, el.sizeRel * transform.srcW)
                canvas.restore()
            }
        }
    }
}

/**
 * Draws overlays onto the final (cropped, color-graded) bitmap.
 * [cropOriginPx] is the crop rect's top-left in working-image pixels,
 * computed with the same rounding cropBitmap uses.
 */
fun drawOverlaysOnBitmap(
    bitmap: Bitmap,
    elements: List<OverlayElement>,
    transform: EditorTransform,
    cropOriginPx: Offset
) {
    if (elements.isEmpty()) return
    val canvas = Canvas(bitmap)
    drawElements(canvas, elements, transform, 1f, Offset(-cropOriginPx.x, -cropOriginPx.y))
}

/** Topmost sticker/text under [posPx] (display px), or null. Strokes are not selectable. */
fun hitTestElement(
    elements: List<OverlayElement>,
    transform: EditorTransform,
    posPx: Offset,
    displayScale: Float
): OverlayElement? {
    for (el in elements.asReversed()) {
        if (el is StrokeElement) continue
        val m = elementMatrix(transform, el, displayScale, Offset.Zero)
        val inv = Matrix()
        if (!m.invert(inv)) continue
        val pts = floatArrayOf(posPx.x, posPx.y)
        inv.mapPoints(pts)
        val box = elementBoxSize(el, transform)
        val pad = box.width * 0.08f + 4f
        if (abs(pts[0]) <= box.width / 2f + pad && abs(pts[1]) <= box.height / 2f + pad) {
            return el
        }
    }
    return null
}

// ---------------------------------------------------------------------------
// Preview layer: rendering + gestures
// ---------------------------------------------------------------------------

enum class OverlayMode { NONE, DRAW, STICKER, TEXT }

@Composable
fun OverlayLayer(
    state: OverlayState,
    transform: EditorTransform,
    cropRect: Rect,
    mode: OverlayMode,
    onEditText: (TextElement) -> Unit,
    onEditStickerText: (StickerElement) -> Unit,
    modifier: Modifier = Modifier
) {
    var layerModifier = modifier
    when (mode) {
        OverlayMode.DRAW -> {
            layerModifier = layerModifier
                .pointerInput(state, transform) {
                    // A plain tap drops a dot (drag detection needs slop).
                    val displayScale = size.width.toFloat() / transform.outW
                    detectTapGestures(onTap = { offset ->
                        if (state.penKind == PenKind.ERASER) {
                            state.beginGesture()
                            eraseAt(state, transform, offset, displayScale)
                            state.endGesture()
                        } else {
                            state.addStroke(
                                listOf(
                                    transform.outPxToSrc(
                                        Offset(offset.x / displayScale, offset.y / displayScale)
                                    )
                                )
                            )
                        }
                    })
                }
                .pointerInput(state, transform) {
                val displayScale = size.width.toFloat() / transform.outW
                fun toSrc(pos: Offset): Offset =
                    transform.outPxToSrc(Offset(pos.x / displayScale, pos.y / displayScale))
                detectDragGestures(
                    onDragStart = { offset ->
                        if (state.penKind == PenKind.ERASER) {
                            state.beginGesture()
                            state.eraserPos = offset
                            eraseAt(state, transform, offset, displayScale)
                        } else {
                            state.currentStroke = listOf(toSrc(offset))
                        }
                    },
                    onDragEnd = {
                        if (state.penKind == PenKind.ERASER) {
                            state.eraserPos = null
                            state.endGesture()
                        } else {
                            state.addStroke(state.currentStroke)
                            state.currentStroke = emptyList()
                        }
                    },
                    onDragCancel = {
                        state.eraserPos = null
                        state.currentStroke = emptyList()
                        state.endGesture()
                    }
                ) { change, _ ->
                    change.consume()
                    if (state.penKind == PenKind.ERASER) {
                        state.eraserPos = change.position
                        eraseAt(state, transform, change.position, displayScale)
                    } else {
                        val pts = state.currentStroke
                        val last = pts.lastOrNull()
                        val pos = change.position
                        val farEnough = last == null || run {
                            val lastOut = transform.srcToOutPx(last)
                            val dx = pos.x - lastOut.x * displayScale
                            val dy = pos.y - lastOut.y * displayScale
                            dx * dx + dy * dy >= 9f
                        }
                        if (farEnough) state.currentStroke = pts + toSrc(pos)
                    }
                }
            }
        }
        OverlayMode.STICKER, OverlayMode.TEXT -> {
            layerModifier = layerModifier
                .pointerInput(state, transform) {
                    val displayScale = size.width.toFloat() / transform.outW
                    detectTapGestures(
                        onTap = { offset ->
                            val hit = hitTestElement(state.elements, transform, offset, displayScale)
                            if (hit == null) {
                                state.selectedId = null
                            } else if (hit.id == state.selectedId) {
                                when (hit) {
                                    is TextElement -> onEditText(hit)
                                    is StickerElement ->
                                        if (hit.kind == StickerKind.LOCATION) onEditStickerText(hit)
                                    is StrokeElement -> Unit
                                }
                            } else {
                                state.selectedId = hit.id
                            }
                        },
                        onDoubleTap = { offset ->
                            val hit = hitTestElement(state.elements, transform, offset, displayScale)
                            when (hit) {
                                is TextElement -> {
                                    state.selectedId = hit.id
                                    onEditText(hit)
                                }
                                is StickerElement -> {
                                    state.selectedId = hit.id
                                    if (hit.kind == StickerKind.LOCATION) onEditStickerText(hit)
                                }
                                else -> Unit
                            }
                        }
                    )
                }
                .pointerInput(state, transform) {
                    // Manual transform loop: this BOM's
                    // detectTransformGestures has no start/end
                    // callbacks, and the element hit-test + history
                    // push must happen once per gesture.
                    val displayScale = size.width.toFloat() / transform.outW
                    var targetId: Long? = null
                    var pinchOnly = false
                    var started = false
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) {
                                targetId = null
                                started = false
                                continue
                            }
                            if (!started) {
                                started = true
                                val centroid = Offset(
                                    pressed.map { it.position.x }.average().toFloat(),
                                    pressed.map { it.position.y }.average().toFloat()
                                )
                                val hit = hitTestElement(
                                    state.elements, transform, centroid, displayScale
                                )
                                targetId = hit?.id ?: state.selectedId
                                pinchOnly = hit == null
                                if (targetId != null) {
                                    state.selectedId = targetId
                                    state.pushHistory()
                                }
                            }
                            val id = targetId ?: continue
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            val rotation = event.calculateRotation()
                            // A gesture that started off-element may
                            // only pinch (zoom/rotate) the selected
                            // element, not drag it.
                            if (pinchOnly && zoom == 1f && rotation == 0f) continue
                            val el = state.elements.firstOrNull { it.id == id } ?: continue
                            val (_, mirror) = transform.axisAt(el.center)
                            val rotDelta = if (mirror) -rotation else rotation
                            val centerOut = transform.srcToOutNorm(el.center)
                            val newCenterOut = Offset(
                                (centerOut.x + pan.x / size.width).coerceIn(-0.1f, 1.1f),
                                (centerOut.y + pan.y / size.height).coerceIn(-0.1f, 1.1f)
                            )
                            val newCenter = transform.outNormToSrc(newCenterOut)
                            state.updateElement(id) { e ->
                                when (e) {
                                    is StickerElement -> e.copy(
                                        center = newCenter,
                                        sizeRel = (e.sizeRel * zoom).coerceIn(0.01f, 1.5f),
                                        rotation = e.rotation + rotDelta
                                    )
                                    is TextElement -> e.copy(
                                        center = newCenter,
                                        sizeRel = (e.sizeRel * zoom).coerceIn(0.01f, 1.5f),
                                        rotation = e.rotation + rotDelta
                                    )
                                    is StrokeElement -> e
                                }
                            }
                            event.changes.forEach {
                                if (it.positionChanged()) it.consume()
                            }
                        }
                    }
                }
        }
        OverlayMode.NONE -> Unit
    }

    ComposeCanvas(layerModifier) {
        val displayScale = size.width / transform.outW
        val elements = state.elements
        val selectedId = state.selectedId
        val currentStroke = state.currentStroke
        val eraserPos = state.eraserPos
        with(drawContext.canvas.nativeCanvas) {
            save()
            clipRect(
                cropRect.left * size.width, cropRect.top * size.height,
                cropRect.right * size.width, cropRect.bottom * size.height
            )
            drawElements(this, elements, transform, displayScale, Offset.Zero)
            if (currentStroke.isNotEmpty()) {
                val pts = currentStroke.map { p ->
                    val out = transform.srcToOutPx(p)
                    Offset(out.x * displayScale, out.y * displayScale)
                }
                drawStroke(
                    this, pts, state.penColor,
                    state.penWidthRel * transform.srcW * displayScale,
                    state.penKind == PenKind.MARKER
                )
            }
            restore()
            // Selection box (unclipped so it stays visible at crop edges).
            val sel = elements.firstOrNull { it.id == selectedId }
            if (sel != null && sel !is StrokeElement &&
                (mode == OverlayMode.STICKER || mode == OverlayMode.TEXT)
            ) {
                val box = elementBoxSize(sel, transform)
                val pad = box.width * 0.06f + 6f / displayScale
                save()
                concat(elementMatrix(transform, sel, displayScale, Offset.Zero))
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.rgb(138, 180, 248)
                    style = Paint.Style.STROKE
                    strokeWidth = 2f / displayScale
                }
                drawRect(-box.width / 2f - pad, -box.height / 2f - pad, box.width / 2f + pad, box.height / 2f + pad, p)
                restore()
            }
            if (eraserPos != null) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    style = Paint.Style.STROKE
                    strokeWidth = 2f
                }
                drawCircle(eraserPos.x, eraserPos.y, size.width * ERASER_RADIUS_FRACTION, p)
            }
        }
    }
}

/** Eraser radius as a fraction of the image width (display and working px alike). */
private const val ERASER_RADIUS_FRACTION = 0.035f

/** Stroke-level erase: removes strokes touched by the eraser circle at [posPx]. */
private fun eraseAt(state: OverlayState, transform: EditorTransform, posPx: Offset, displayScale: Float) {
    val radiusOut = transform.outW * ERASER_RADIUS_FRACTION
    val pointerOut = Offset(posPx.x / displayScale, posPx.y / displayScale)
    val erased = state.elements.filterIsInstance<StrokeElement>().filter { stroke ->
        val reach = radiusOut + stroke.widthRel * transform.srcW / 2f
        stroke.points.any { p ->
            val out = transform.srcToOutPx(p)
            val dx = out.x - pointerOut.x
            val dy = out.y - pointerOut.y
            dx * dx + dy * dy <= reach * reach
        }
    }
    if (erased.isNotEmpty()) {
        val ids = erased.map { it.id }.toSet()
        state.setElementsTransient(state.elements.filterNot { it.id in ids })
    }
}
