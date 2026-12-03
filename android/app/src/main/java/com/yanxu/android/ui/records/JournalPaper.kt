package com.yanxu.android.ui.records

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import com.yanxu.android.theme.FarmColors
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal object JournalPalette {
    val paper = FarmColors.Paper.toArgb()
    val white = FarmColors.Surface.toArgb()
    val ink = FarmColors.Ink.toArgb()
    val olive = FarmColors.Olive.toArgb()
    val quiet = FarmColors.Quiet.toArgb()
    val clay = FarmColors.Amber.toArgb()
    val rule = FarmColors.Border.toArgb()
    val sage = FarmColors.Selected.toArgb()
    val peach = FarmColors.AmberLight.toArgb()
    val shadow = FarmColors.Ink.copy(alpha = .06f).toArgb()
}

internal object JournalFonts {
    val body: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val label: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val title: Typeface = Typeface.create("serif", Typeface.BOLD)
    val serif: Typeface = Typeface.create("serif", Typeface.NORMAL)
}

internal enum class JournalFrame(val top: Boolean, val bottom: Boolean) {
    PAGE(true, true), START(true, false), CONTINUATION(false, false), END(false, true);

    companion object {
        fun forChapter(index: Int, count: Int): JournalFrame = when {
            count == 1 -> PAGE
            index == 0 -> START
            index == count - 1 -> END
            else -> CONTINUATION
        }
    }
}

/** All positions are in print units. A measuring pass never opens a drawable or asset. */
internal class JournalPaper(
    private val context: Context,
    private val canvas: Canvas? = null,
    private val scale: Float = 1f,
) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    val isDrawing: Boolean get() = canvas != null

    fun typeset(
        value: String,
        width: Int,
        size: Float,
        color: Int = JournalPalette.ink,
        face: Typeface = JournalFonts.body,
        align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
    ): StaticLayout {
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            textSize = size
            typeface = face
            this.color = color
        }
        return StaticLayout.Builder.obtain(value, 0, value.length, textPaint, width)
            .setAlignment(align)
            .setBreakStrategy(Layout.BREAK_STRATEGY_HIGH_QUALITY)
            .setHyphenationFrequency(Layout.HYPHENATION_FREQUENCY_NONE)
            .setLineSpacing(1f, 1f)
            .setIncludePad(true)
            .build()
    }

    fun place(layout: StaticLayout, x: Float, top: Float): Float {
        if (canvas != null) {
            val state = canvas.save()
            canvas.translate(x, top)
            layout.draw(canvas)
            canvas.restoreToCount(state)
        }
        return top + layout.height
    }

    fun write(
        value: String,
        x: Float,
        top: Float,
        width: Int,
        size: Float,
        color: Int = JournalPalette.ink,
        face: Typeface = JournalFonts.body,
        align: Layout.Alignment = Layout.Alignment.ALIGN_NORMAL,
    ): Float = place(typeset(value, width, size, color, face, align), x, top)

    private fun paint(color: Int, stroke: Float = 0f): Paint = pen.apply {
        this.color = color
        style = if (stroke > 0f) Paint.Style.STROKE else Paint.Style.FILL
        strokeWidth = stroke
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun line(x1: Float, y1: Float, x2: Float, y2: Float, color: Int, weight: Float = 1.5f) {
        canvas?.drawLine(x1, y1, x2, y2, paint(color, weight))
    }

    fun box(left: Float, top: Float, right: Float, bottom: Float, color: Int, radius: Float = 0f, stroke: Float = 0f) {
        canvas?.drawRoundRect(left, top, right, bottom, radius, radius, paint(color, stroke))
    }

    fun circle(x: Float, y: Float, radius: Float, color: Int, stroke: Float = 0f) {
        canvas?.drawCircle(x, y, radius, paint(color, stroke))
    }

    private fun path(color: Int, stroke: Float = 0f, shape: Path.() -> Unit) {
        canvas?.drawPath(Path().apply(shape), paint(color, stroke))
    }

    /** File bounds are read only when painting; even the large furniture master is sampled for its slot. */
    fun sprite(path: String, left: Float, top: Float, width: Float, height: Float, fallback: String = path) {
        val target = canvas ?: return
        val edge = ceil(max(width, height) * scale).toInt().coerceAtLeast(1)
        val bitmap = decodeAsset(path, edge) ?: fallback.takeIf { it != path }?.let { decodeAsset(it, edge) }
            ?: error("这幅手记插画暂时无法读取")
        try {
            val ratio = min(width / bitmap.width, height / bitmap.height)
            val w = bitmap.width * ratio
            val h = bitmap.height * ratio
            val x = left + (width - w) / 2
            val y = top + (height - h) / 2
            val brush = paint(0xFFFFFFFF.toInt()).apply { isFilterBitmap = false }
            target.drawBitmap(bitmap, null, RectF(x, y, x + w, y + h), brush)
        } finally {
            bitmap.recycle()
        }
    }

    private fun decodeAsset(path: String, edge: Int): Bitmap? = try {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(path).use { BitmapFactory.decodeStream(it, null, options) }
        val longest = max(options.outWidth, options.outHeight)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (longest / options.inSampleSize / 2 >= edge) options.inSampleSize *= 2
        options.inScaled = false
        context.assets.open(path).use { BitmapFactory.decodeStream(it, null, options) }
    } catch (_: IOException) {
        null
    }

    fun frame(height: Int, edges: JournalFrame) {
        val target = canvas ?: return
        val width = JournalRenderer.DESIGN_WIDTH.toFloat()
        fun outline(inset: Float, radius: Float): Path {
            val top = if (edges.top) inset else -4f
            val bottom = if (edges.bottom) height - inset else height + 4f
            val upperRadius = if (edges.top) radius else 0f
            val lowerRadius = if (edges.bottom) radius else 0f
            return Path().apply {
                addRoundRect(RectF(inset, top, width - inset, bottom),
                    floatArrayOf(upperRadius, upperRadius, upperRadius, upperRadius,
                        lowerRadius, lowerRadius, lowerRadius, lowerRadius), Path.Direction.CW)
            }
        }
        val outside = outline(14f, 24f)
        target.drawPath(outside, paint(JournalPalette.white))
        target.drawPath(outside, paint(JournalPalette.rule, 1.5f))
        target.drawPath(outline(25f, 14f), paint(JournalPalette.sage, 1.4f))
        if (edges.top) {
            cornerSprig(25f, 27f, 1f, 1f)
            cornerSprig(width - 25f, 27f, -1f, 1f)
        }
        if (edges.bottom) {
            cornerSprig(25f, height - 27f, 1f, -1f)
            cornerSprig(width - 25f, height - 27f, -1f, -1f)
        }
    }

    private fun cornerSprig(x: Float, y: Float, horizontal: Float, vertical: Float) {
        val target = canvas ?: return
        val state = target.save()
        target.translate(x, y)
        target.scale(horizontal, vertical)
        path(JournalPalette.olive, 1.5f) {
            moveTo(0f, 27f)
            cubicTo(6f, 14f, 16f, 5f, 29f, 1f)
        }
        path(JournalPalette.olive) {
            moveTo(8f, 15f); quadTo(0f, 12f, 5f, 4f); quadTo(12f, 8f, 8f, 15f); close()
            moveTo(11f, 12f); quadTo(18f, 10f, 24f, 15f); quadTo(15f, 19f, 11f, 12f); close()
            moveTo(18f, 7f); quadTo(17f, 2f, 22f, -2f); quadTo(26f, 3f, 18f, 7f); close()
        }
        circle(31f, 1f, 2.3f, JournalPalette.clay)
        target.restoreToCount(state)
    }

    fun chapterIcon(section: JournalSection, x: Float, y: Float, size: Float) {
        val target = canvas ?: return
        val state = target.save()
        target.translate(x, y)
        target.scale(size / 48f, size / 48f)
        val warm = section == JournalSection.COOKING || section == JournalSection.PHOTOS
        val ink = if (warm) JournalPalette.clay else JournalPalette.olive
        circle(24f, 24f, 24f, if (warm) JournalPalette.peach else JournalPalette.sage)
        when (section) {
            JournalSection.BASKET -> {
                path(ink, 2f) { moveTo(17f, 20f); quadTo(24f, 6f, 31f, 20f) }
                path(ink, 2f) { moveTo(11f, 21f); lineTo(37f, 21f); lineTo(33f, 33f); lineTo(15f, 33f); close() }
                line(21f, 25f, 21f, 29f, ink)
                line(27f, 25f, 27f, 29f, ink)
            }
            JournalSection.NUTRITION -> {
                path(ink, 2f) { moveTo(12f, 31f); lineTo(12f, 34f); lineTo(36f, 34f) }
                line(18f, 27f, 18f, 22f, ink, 3f)
                line(25f, 27f, 25f, 14f, ink, 3f)
                line(32f, 27f, 32f, 18f, ink, 3f)
            }
            JournalSection.COOKING -> {
                path(ink, 2f) { moveTo(14f, 23f); lineTo(14f, 29f); quadTo(14f, 33f, 19f, 33f); lineTo(29f, 33f); quadTo(34f, 33f, 34f, 29f); lineTo(34f, 23f) }
                line(10f, 23f, 38f, 23f, ink, 2f)
                path(ink, 2f) { moveTo(20f, 18f); quadTo(17f, 15f, 21f, 12f) }
                path(ink, 2f) { moveTo(27f, 18f); quadTo(24f, 15f, 28f, 12f) }
            }
            JournalSection.PHOTOS -> {
                box(11f, 19f, 37f, 33f, ink, 3f, 2f)
                path(ink, 2f) { moveTo(17f, 19f); lineTo(20f, 15f); lineTo(28f, 15f); lineTo(31f, 19f) }
                circle(24f, 26f, 4f, ink, 2f)
            }
            JournalSection.COVER, JournalSection.TABLE -> {
                path(ink, 2f) { moveTo(11f, 24f); lineTo(37f, 24f); quadTo(34f, 34f, 24f, 34f); quadTo(14f, 34f, 11f, 24f); close() }
                line(20f, 36f, 28f, 36f, ink, 2f)
                line(24f, 20f, 32f, 12f, ink, 2f)
                line(29f, 20f, 37f, 13f, ink, 2f)
            }
        }
        target.restoreToCount(state)
    }

    fun photoMat(rect: RectF) {
        val left = rect.left - 8f
        val top = rect.top - 8f
        val right = rect.right + 8f
        val bottom = rect.bottom + 8f
        box(left, top + 2f, right, bottom + 2f, JournalPalette.shadow, 16f)
        box(left, top, right, bottom, JournalPalette.white, 16f)
        box(left, top, right, bottom, JournalPalette.rule, 16f, 1f)
        box(rect.left, rect.top, rect.right, rect.bottom, JournalPalette.paper, 10f)
    }
}
