package com.cjy.gallery.ui

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** Sticker kinds offered by the editor sticker panel. */
enum class StickerKind {
    CIRCLE, SQUARE, RING, CROSS, CHECK, ARROW, DASHED_CIRCLE, SPARKLE,
    DATE, LOCATION, EMOJI
}

val SHAPE_STICKERS = listOf(
    StickerKind.CIRCLE, StickerKind.SQUARE, StickerKind.RING, StickerKind.CROSS,
    StickerKind.CHECK, StickerKind.ARROW, StickerKind.DASHED_CIRCLE, StickerKind.SPARKLE
)

val EMOJI_STICKERS = listOf(
    "😀", "😂", "🥰", "😎", "😭", "❤️", "👍", "🙏",
    "🔥", "⭐", "🎉", "💯", "🌸", "🍀", "🎂", "🐱"
)

/** Default location-sticker text; user-editable, never a real address. */
const val LOCATION_STICKER_DEFAULT = "地点"

/**
 * Date-sticker payload: three lines "day / WEEKDAY / yyyy.MM", frozen at
 * insertion time so the stamp never changes afterwards.
 */
fun dateStickerPayload(date: LocalDate = LocalDate.now()): String {
    val weekday = date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH).uppercase()
    return "${date.dayOfMonth}\n$weekday\n%04d.%02d".format(date.year, date.monthValue)
}

/** Bounding-box height factor (relative to sizePx) per kind, for hit testing. */
fun stickerBoxHeightFactor(kind: StickerKind): Float = when (kind) {
    StickerKind.DATE -> 1.05f
    StickerKind.LOCATION -> 1.15f
    else -> 1f
}

private fun basePaint(color: Color): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    this.color = color.toArgb()
}

private fun strokePaint(color: Color, width: Float): Paint = basePaint(color).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
}

/**
 * Draws a sticker centered at the canvas origin. [sizePx] is the bounding
 * box side in the caller's pixel space (source-image pixels for saving,
 * display pixels scaled for preview). [textPayload] carries the date lines,
 * the location name, or the emoji character depending on [kind].
 */
fun drawSticker(canvas: Canvas, kind: StickerKind, sizePx: Float, color: Color, textPayload: String?) {
    val s = sizePx
    when (kind) {
        StickerKind.CIRCLE -> {
            canvas.drawCircle(0f, 0f, s * 0.45f, basePaint(color))
        }
        StickerKind.SQUARE -> {
            val h = s * 0.42f
            canvas.drawRoundRect(-h, -h, h, h, s * 0.12f, s * 0.12f, basePaint(color))
        }
        StickerKind.RING -> {
            canvas.drawCircle(0f, 0f, s * 0.4f, strokePaint(color, s * 0.14f))
        }
        StickerKind.CROSS -> {
            val p = strokePaint(color, s * 0.16f)
            val h = s * 0.34f
            canvas.drawLine(-h, -h, h, h, p)
            canvas.drawLine(-h, h, h, -h, p)
        }
        StickerKind.CHECK -> {
            val p = strokePaint(color, s * 0.16f)
            val path = Path().apply {
                moveTo(-s * 0.38f, s * 0.02f)
                lineTo(-s * 0.1f, s * 0.3f)
                lineTo(s * 0.4f, -s * 0.32f)
            }
            canvas.drawPath(path, p)
        }
        StickerKind.ARROW -> {
            val p = strokePaint(color, s * 0.14f)
            val path = Path().apply {
                moveTo(-s * 0.42f, 0f)
                lineTo(s * 0.3f, 0f)
                moveTo(s * 0.04f, -s * 0.24f)
                lineTo(s * 0.42f, 0f)
                lineTo(s * 0.04f, s * 0.24f)
            }
            canvas.drawPath(path, p)
        }
        StickerKind.DASHED_CIRCLE -> {
            val p = strokePaint(color, s * 0.1f).apply {
                pathEffect = DashPathEffect(floatArrayOf(s * 0.12f, s * 0.09f), 0f)
            }
            canvas.drawCircle(0f, 0f, s * 0.42f, p)
        }
        StickerKind.SPARKLE -> {
            val path = Path()
            for (i in 0 until 8) {
                val angle = Math.toRadians(i * 45.0 - 90.0)
                val r = if (i % 2 == 0) s * 0.48f else s * 0.14f
                val x = (cos(angle) * r).toFloat()
                val y = (sin(angle) * r).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            canvas.drawPath(path, basePaint(color))
        }
        StickerKind.DATE -> drawDateSticker(canvas, s, color, textPayload ?: dateStickerPayload())
        StickerKind.LOCATION -> drawLocationSticker(canvas, s, color, textPayload ?: LOCATION_STICKER_DEFAULT)
        StickerKind.EMOJI -> {
            val p = basePaint(Color.Black).apply {
                textSize = s * 0.8f
                textAlign = Paint.Align.CENTER
            }
            val fm = p.fontMetrics
            canvas.drawText(textPayload ?: "😀", 0f, -(fm.ascent + fm.descent) / 2f, p)
        }
    }
}

private fun drawDateSticker(canvas: Canvas, s: Float, color: Color, payload: String) {
    val lines = payload.split("\n")
    val day = lines.getOrNull(0) ?: ""
    val weekday = lines.getOrNull(1) ?: ""
    val ym = lines.getOrNull(2) ?: ""
    val dayPaint = basePaint(color).apply {
        textSize = s * 0.52f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    val weekPaint = basePaint(color).apply {
        textSize = s * 0.15f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.12f
    }
    val ymPaint = basePaint(color).apply {
        textSize = s * 0.14f
        textAlign = Paint.Align.CENTER
    }
    val linePaint = strokePaint(color, s * 0.02f)
    // Layout: day on top, rule, weekday, rule, year-month.
    canvas.drawText(day, 0f, -s * 0.08f, dayPaint)
    canvas.drawLine(-s * 0.34f, s * 0.06f, s * 0.34f, s * 0.06f, linePaint)
    canvas.drawText(weekday, 0f, s * 0.24f, weekPaint)
    canvas.drawLine(-s * 0.34f, s * 0.32f, s * 0.34f, s * 0.32f, linePaint)
    canvas.drawText(ym, 0f, s * 0.5f, ymPaint)
}

private fun drawLocationSticker(canvas: Canvas, s: Float, color: Color, name: String) {
    val pin = Path().apply {
        val cy = -s * 0.16f
        val r = s * 0.24f
        moveTo(0f, s * 0.3f)
        cubicTo(-r * 0.9f, s * 0.08f, -r, cy + r * 0.4f, -r, cy)
        arcTo(-r, cy - r, r, cy + r, 180f, 180f, false)
        cubicTo(r, cy + r * 0.4f, r * 0.9f, s * 0.08f, 0f, s * 0.3f)
        close()
    }
    canvas.drawPath(pin, basePaint(color))
    canvas.drawCircle(0f, -s * 0.16f, s * 0.1f, basePaint(Color.White))
    val textPaint = basePaint(color).apply {
        textSize = s * 0.17f
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    canvas.drawText(name, 0f, s * 0.52f, textPaint)
}

/** Width in px of the location sticker's name text at [sizePx]; for hit boxes. */
fun locationTextWidthPx(name: String, sizePx: Float): Float {
    val p = Paint().apply {
        textSize = sizePx * 0.17f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    return p.measureText(name)
}

/** Mini preview used by the sticker panel; draws through the same code path. */
@Composable
fun StickerPreview(
    kind: StickerKind,
    color: Color,
    textPayload: String?,
    modifier: Modifier = Modifier
) {
    ComposeCanvas(modifier) {
        with(drawContext.canvas.nativeCanvas) {
            save()
            translate(size.width / 2f, size.height / 2f)
            drawSticker(this, kind, size.minDimension * 0.92f, color, textPayload)
            restore()
        }
    }
}
