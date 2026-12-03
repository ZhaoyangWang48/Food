package com.yanxu.android.ui.records

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.Layout.Alignment.ALIGN_CENTER
import android.text.Layout.Alignment.ALIGN_OPPOSITE
import com.yanxu.android.data.PixelAssetRegistry
import com.yanxu.android.ui.components.DiningFurnitureSprites
import com.yanxu.android.ui.components.recipeCoverPath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal object JournalRenderer {
    const val DESIGN_WIDTH = 720
    const val MAX_PIXELS = 12_000_000L
    const val MAX_EDGE = 32_760

    fun height(
        context: Context,
        journal: MealJournal,
        sections: List<JournalSection>,
        photoCount: Int,
        hasTablePhoto: Boolean,
    ): Int {
        require(photoCount >= 0) { "照片数量无效" }
        val page = JournalPage(JournalPaper(context), journal, photoCount, hasTablePhoto)
        return totalHeight(sections.map { page.section(it) })
    }

    /** The caller transfers ownership of each decoded photo. Only one photo is held at a time. */
    suspend fun render(
        context: Context,
        journal: MealJournal,
        sections: List<JournalSection>,
        photos: List<String>,
        tablePhoto: String?,
        width: Int,
        previewFrame: JournalFrame? = null,
        photo: suspend (String, Int) -> Bitmap,
    ): Bitmap {
        var output: Bitmap? = null
        try {
            return withContext(Dispatchers.Default) {
                require(width in 1..MAX_EDGE) { "手记图片尺寸超出范围" }
                require(previewFrame == null || sections.size == 1)
                val measure = JournalPage(JournalPaper(context), journal, photos.size, tablePhoto != null)
                val heights = sections.map { measure.section(it) }
                val height = totalHeight(heights)
                val outputHeight = ceil(height.toDouble() * width / DESIGN_WIDTH).toLong()
                require(outputHeight in 1..MAX_EDGE.toLong() && width * outputHeight <= MAX_PIXELS) {
                    "这张手记较长，请缩小图片或按章节保存"
                }
                currentCoroutineContext().ensureActive()
                val bitmap = Bitmap.createBitmap(width, outputHeight.toInt(), Bitmap.Config.ARGB_8888)
                output = bitmap
                val canvas = Canvas(bitmap)
                canvas.drawColor(JournalPalette.paper)
                val scale = width.toFloat() / DESIGN_WIDTH
                canvas.scale(scale, scale)
                val paper = JournalPaper(context, canvas, scale)
                val windows = mutableListOf<JournalPhotoWindow>()
                val page = JournalPage(paper, journal, photos.size, tablePhoto != null, windows)
                sections.forEachIndexed { index, section ->
                    currentCoroutineContext().ensureActive()
                    val frame = previewFrame ?: JournalFrame.forChapter(index, sections.size)
                    paper.frame(heights[index], frame)
                    page.section(section, sign = frame.bottom)
                    for (window in windows) {
                        currentCoroutineContext().ensureActive()
                        val file = window.processIndex?.let(photos::get) ?: requireNotNull(tablePhoto)
                        val edge = ceil(max(window.rect.width(), window.rect.height()) * scale).toInt().coerceAtLeast(1)
                        val image = photo(file, edge)
                        try {
                            currentCoroutineContext().ensureActive()
                            paintPhoto(canvas, image, window)
                        } finally {
                            image.recycle()
                        }
                    }
                    windows.clear()
                    canvas.translate(0f, heights[index].toFloat())
                }
                currentCoroutineContext().ensureActive()
                bitmap
            }
        } catch (failure: Throwable) {
            // A finished image also needs releasing if cancellation prevents delivery to the caller.
            output?.recycle()
            if (failure is OutOfMemoryError) throw IllegalStateException("可用内存不足，请缩小图片或按章节保存", failure)
            throw failure
        }
    }

    private fun totalHeight(heights: List<Int>): Int {
        val total = heights.sumOf(Int::toLong)
        require(total in 1..Int.MAX_VALUE.toLong()) { "请选择要放进手记的章节" }
        return total.toInt()
    }

    private fun paintPhoto(canvas: Canvas, original: Bitmap, window: JournalPhotoWindow) {
        val image = if (original.config == Bitmap.Config.HARDWARE) {
            requireNotNull(original.copy(Bitmap.Config.ARGB_8888, false)) { "这张照片暂时无法读取" }
        } else original
        try {
            val rect = window.rect
            val scaleX = rect.width() / image.width
            val scaleY = rect.height() / image.height
            // The complete table stays visible. Process photos share a common contact-sheet crop.
            val ratio = if (window.processIndex == null) min(scaleX, scaleY) else max(scaleX, scaleY)
            val halfWidth = image.width * ratio / 2
            val halfHeight = image.height * ratio / 2
            val destination = RectF(rect.centerX() - halfWidth, rect.centerY() - halfHeight,
                rect.centerX() + halfWidth, rect.centerY() + halfHeight)
            val state = canvas.save()
            canvas.clipPath(Path().apply { addRoundRect(rect, 10f, 10f, Path.Direction.CW) })
            canvas.drawBitmap(image, null, destination, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
            canvas.restoreToCount(state)
        } finally {
            if (image !== original) image.recycle()
        }
    }
}

private data class JournalPhotoWindow(val processIndex: Int?, val rect: RectF)

/** Each chapter is also a complete page when exported on its own. */
private class JournalPage(
    private val paper: JournalPaper,
    private val journal: MealJournal,
    private val photoCount: Int,
    private val hasTablePhoto: Boolean,
    private val windows: MutableList<JournalPhotoWindow>? = null,
) {
    fun section(section: JournalSection, sign: Boolean = true): Int {
        val top = if (section == JournalSection.COVER) 0f else chapterHeading(section)
        val bottom = when (section) {
            JournalSection.COVER -> cover()
            JournalSection.BASKET -> ingredients(top)
            JournalSection.NUTRITION -> nutrition(top)
            JournalSection.COOKING -> cooking(top)
            JournalSection.PHOTOS -> photographs(top)
            JournalSection.TABLE -> table(top)
        }
        return ceil(signature(bottom + 27f, sign) + 36f).toInt()
    }

    private fun chapterHeading(section: JournalSection): Float {
        val title = paper.typeset(section.label, 500, 41f, face = JournalFonts.title)
        val meal = journal.title.takeIf(String::isNotBlank)?.let { paper.typeset(it, 500, 20f, JournalPalette.quiet) }
        val textHeight = title.height + (meal?.let { it.height + 3 } ?: 0)
        val top = 52f
        val height = max(66, textHeight)
        paper.chapterIcon(section, 63f, top + (height - 54f) / 2, 54f)
        val afterTitle = paper.place(title, 135f, top + (height - textHeight) / 2)
        if (meal != null) paper.place(meal, 136f, afterTitle + 3f)
        val ruleY = top + height + 18f
        paper.line(63f, ruleY, 657f, ruleY, JournalPalette.rule)
        return ruleY + 23f
    }

    private fun signature(top: Float, sign: Boolean): Float {
        val name = paper.typeset("宴序", 54, 18f, JournalPalette.quiet, JournalFonts.label, ALIGN_CENTER)
        if (!sign) return top + name.height
        val centerY = top + name.height / 2f
        paper.line(294f, centerY, 321f, centerY, JournalPalette.rule)
        paper.line(399f, centerY, 426f, centerY, JournalPalette.rule)
        return paper.place(name, 333f, top)
    }

    private fun cover(): Float {
        paper.chapterIcon(JournalSection.COVER, 63f, 48f, 44f)
        val brand = paper.typeset("宴序 · 餐食手账", 512, 22f, JournalPalette.olive, JournalFonts.label)
        paper.place(brand, 120f, 70f - brand.height / 2f)
        var y = paper.write(journal.title.ifBlank { "一餐手记" }, 62f, 111f, 596, 49f,
            face = JournalFonts.title) + 5f
        if (journal.occasion.isNotBlank()) {
            y = paper.write(journal.occasion, 64f, y, 590, 24f, JournalPalette.quiet) + 3f
        }
        y += 20f
        val details = listOf(
            "开席日期" to journal.date.ifBlank { "未记录" },
            "同桌人数" to if (journal.people > 0) "${journal.people} 人" else "未记录",
            "烹饪用时" to journal.duration?.takeIf(String::isNotBlank).orEmpty().ifBlank { "未记录" },
        )
        val values = details.map { paper.typeset(it.second, 178, 23f, face = JournalFonts.label, align = ALIGN_CENTER) }
        val labels = details.map { paper.typeset(it.first, 178, 18f, JournalPalette.quiet, align = ALIGN_CENTER) }
        val labelHeight = labels.maxOf { it.height }
        val valueHeight = values.maxOf { it.height }
        val stripHeight = 26f + labelHeight + 4f + valueHeight
        paper.box(63f, y, 657f, y + stripHeight, JournalPalette.paper, 16f)
        for (i in details.indices) {
            val x = 73f + i * 198f
            paper.place(labels[i], x, y + 11f)
            paper.place(values[i], x, y + 15f + labelHeight)
            if (i > 0) paper.line(x - 10f, y + 12f, x - 10f, y + stripHeight - 12f, JournalPalette.rule)
        }
        y += stripHeight + 26f
        val heading = paper.typeset("开席菜单", 152, 26f, JournalPalette.olive, JournalFonts.label)
        val middle = y + heading.height / 2f
        paper.line(194f, middle, 657f, middle, JournalPalette.rule)
        y = paper.place(heading, 63f, y) + 9f
        if (journal.dishes.isEmpty()) return emptyLine("这一餐尚未记录菜品", y)
        for (row in journal.dishes.chunked(2)) {
            val names = row.map { paper.typeset(it.name, 200, 24f, face = JournalFonts.serif) }
            val servings = row.map { dish -> dish.servings.takeIf(String::isNotBlank)?.let {
                paper.typeset("$it 份", 63, 18f, JournalPalette.quiet, align = ALIGN_OPPOSITE)
            } }
            val height = max(names.maxOf { it.height }, servings.maxOf { it?.height ?: 0 })
            row.indices.forEach { i ->
                val x = 64f + i * 306f
                paper.circle(x + 4f, y + 8f + height / 2, 2.8f, JournalPalette.clay)
                paper.place(names[i], x + 15f, y + 8f + (height - names[i].height) / 2)
                servings[i]?.let { paper.place(it, x + 222f, y + 8f + (height - it.height) / 2) }
                paper.line(x, y + height + 16f, x + 285f, y + height + 16f, JournalPalette.rule, 1f)
            }
            y += height + 17f
        }
        return y
    }

    private fun ingredients(top: Float): Float {
        if (journal.ingredients.isEmpty()) return emptyLine("这一餐尚未记录食材", top)
        val rows = journal.ingredients.chunked(3).map { row ->
            row.map { ingredient ->
                val name = paper.typeset(ingredient.name, 162, 24f, face = JournalFonts.label, align = ALIGN_CENTER)
                val amount = ingredient.amount.takeIf(String::isNotBlank)?.let {
                    paper.typeset(it, 160, 21f, JournalPalette.quiet, align = ALIGN_CENTER)
                }
                name to amount
            }
        }
        val heights = rows.map { row -> 99f + row.maxOf { (name, amount) -> name.height + (amount?.height ?: 0) } }
        var y = top
        rows.forEachIndexed { rowIndex, row ->
            val rowHeight = heights[rowIndex]
            val start = (720f - (row.size * 179f + (row.size - 1) * 10f)) / 2f
            row.forEachIndexed { column, (name, amount) ->
                val item = journal.ingredients[rowIndex * 3 + column]
                val x = start + column * 189f
                paper.box(x, y, x + 179f, y + rowHeight, JournalPalette.paper, 15f)
                val path = PixelAssetRegistry.path(PixelAssetRegistry.ingredientKey(item.assetKey, item.name))
                val pantry = "pixel_v1/ingredient.pantry.png"
                paper.sprite(path ?: pantry, x + 32f, y + 7f, 115f, 82f, pantry)
                val afterName = paper.place(name, x + (179f - name.width) / 2, y + 88f)
                amount?.let { paper.place(it, x + (179f - it.width) / 2, afterName) }
            }
            y += rowHeight + 10f
        }
        return y - 10f
    }

    private fun nutrition(top: Float): Float {
        val data = journal.nutrition
        val basis = data.basis.takeIf(String::isNotBlank)?.let {
            paper.typeset(it, 461, 22f, JournalPalette.olive, JournalFonts.label)
        }
        val energyLabel = paper.typeset("能量", 118, 26f, face = JournalFonts.title)
        val unknown = listOf(data.kcal, data.protein, data.fat, data.carbs).all { it == null }
        val energyText = data.kcal?.let { "$it 千卡" } ?: if (unknown) "暂无法估算" else "—"
        val energy = paper.typeset(energyText, 351, if (unknown) 32f else 43f,
            JournalPalette.clay, JournalFonts.title, ALIGN_OPPOSITE)
        val values = listOf("蛋白质" to data.protein, "脂肪" to data.fat, "碳水化合物" to data.carbs)
        val labels = values.map { paper.typeset(it.first, 150, 21f, JournalPalette.quiet, align = ALIGN_CENTER) }
        val amounts = values.map { (_, number) ->
            paper.typeset(number?.let { "$it 克" } ?: "—", 150, 27f, face = JournalFonts.label, align = ALIGN_CENTER)
        }
        val note = data.note.takeIf(String::isNotBlank)?.let { paper.typeset(it, 479, 20f, JournalPalette.quiet) }
        val basisTop = top + 25f
        val energyTop = basisTop + (basis?.let { it.height + 13f } ?: 0f)
        val energyHeight = max(energy.height, energyLabel.height)
        val line = energyTop + energyHeight + 16f
        val labelTop = line + 15f
        val amountTop = labelTop + labels.maxOf { it.height } + 3f
        val afterMacros = amountTop + amounts.maxOf { it.height } + 12f
        val noteTop = afterMacros + 19f
        val bottom = (note?.let { noteTop + it.height } ?: afterMacros) + 25f
        paper.box(75f, top, 645f, bottom, JournalPalette.paper, 20f)
        if (basis != null) {
            paper.box(114f, basisTop + 5f, 118f, basisTop + basis.height - 4f, JournalPalette.olive, 2f)
            paper.place(basis, 129f, basisTop)
        }
        paper.place(energyLabel, 114f, energyTop + (energyHeight - energyLabel.height) / 2)
        paper.place(energy, 245f, energyTop + (energyHeight - energy.height) / 2)
        paper.line(114f, line, 596f, line, JournalPalette.rule)
        labels.indices.forEach { i ->
            val x = 116f + 162f * i
            paper.place(labels[i], x, labelTop)
            paper.place(amounts[i], x, amountTop)
            if (i > 0) paper.line(x - 6f, labelTop + 4f, x - 6f, afterMacros - 8f, JournalPalette.rule)
        }
        if (note != null) {
            paper.line(114f, afterMacros + 3f, 596f, afterMacros + 3f, JournalPalette.rule)
            paper.place(note, 116f, noteTop)
        }
        var y = bottom + 5f
        journal.nutritionDishes.forEach { dish ->
            y = paper.place(paper.typeset("${dish.name} · ${dish.servingLabel}", 570, 24f,
                face = JournalFonts.label), 75f, y + 14f)
            val detail = buildList {
                add(dish.energyLabel)
                if (dish.amounts.kcal != null) add(dish.amounts.macroText())
                if (dish.missing.isNotEmpty()) add("暂缺：${dish.missing.joinToString("、")}")
            }.joinToString(" · ")
            y = paper.place(paper.typeset(detail, 570, 20f, JournalPalette.quiet), 75f, y + 4f)
            paper.line(75f, y + 6f, 645f, y + 6f, JournalPalette.rule)
        }
        journal.recordedNutrition?.let { intake ->
            y = paper.place(paper.typeset("照片摄入 · 按已记录食用份量", 570, 22f,
                JournalPalette.olive, JournalFonts.label), 75f, y + 18f)
            val amounts = NutritionAmounts(intake.kcal, intake.protein, intake.fat, intake.carbs)
            val intakeLine = intake.kcal?.let { "${it} kcal · ${amounts.macroText()}" } ?: "暂无法估算"
            y = paper.place(paper.typeset(intakeLine, 570, 20f, JournalPalette.quiet), 75f, y + 4f)
        }
        return y
    }

    private fun cooking(top: Float): Float {
        if (journal.moments.isEmpty()) return emptyLine("这一餐尚未留下烹饪时刻", top)
        var y = top
        journal.moments.forEachIndexed { index, moment ->
            val time = moment.time.takeIf(String::isNotBlank)?.let {
                paper.typeset(it, 516, 20f, JournalPalette.olive, JournalFonts.label)
            }
            val caption = paper.typeset(moment.caption, 516, 26f, face = JournalFonts.serif)
            val marker = y + 14f
            var captionTop = y
            if (time != null) captionTop = paper.place(time, 116f, y) + 3f
            val bottom = paper.place(caption, 116f, captionTop)
            val isLast = index == journal.moments.lastIndex
            if (!isLast) paper.line(83f, marker, 83f, bottom + 31f, JournalPalette.rule, 1.6f)
            paper.circle(83f, marker, 7f, if (isLast) JournalPalette.peach else JournalPalette.sage)
            paper.circle(83f, marker, 3f, if (isLast) JournalPalette.clay else JournalPalette.olive)
            y = bottom + if (isLast) 0f else 17f
        }
        return y
    }

    private fun photographs(top: Float): Float {
        if (photoCount == 0) return emptyLine("尚未选入过程照片", top)
        val rows = (photoCount.toLong() + 1) / 2
        val bottom = top + 8f + (rows - 1) * 238f + 215f
        if (windows == null) return bottom
        var index = 0
        var y = top + 8f
        while (index < photoCount) {
            val count = min(2, photoCount - index)
            repeat(count) { column ->
                val left = if (count == 1) 224f else 74f + column * 300f
                val rect = RectF(left, y, left + 272f, y + 204f)
                paper.photoMat(rect)
                windows.add(JournalPhotoWindow(index + column, rect))
            }
            index += count
            y += 238f
        }
        return bottom
    }

    private fun table(top: Float): Float {
        if (hasTablePhoto) {
            val rect = RectF(72f, top + 8f, 648f, top + 440f)
            paper.photoMat(rect)
            windows?.add(JournalPhotoWindow(null, rect))
            return rect.bottom + 11f
        }
        if (journal.dishes.isEmpty()) return emptyLine("这一餐尚未记录上桌的菜品", top)
        val table = requireNotNull(PixelAssetRegistry.path(DiningFurnitureSprites.TABLE))
        var y = top
        // A full table of seven keeps every illustration legible. Larger menus continue below in order.
        journal.dishes.chunked(7).forEachIndexed { groupIndex, dishes ->
            if (groupIndex > 0) {
                paper.line(120f, y + 12f, 600f, y + 12f, JournalPalette.rule)
                y += 31f
            }
            val edge = 428f
            val centerY = y + edge / 2
            paper.sprite(table, 146f, y, edge, edge)
            val size = when (dishes.size) { 1 -> 204f; 2 -> 157f; 3 -> 139f; 4 -> 125f; else -> 103f }
            val hasCenter = dishes.size == 1 || dishes.size == 7
            dishes.forEachIndexed { i, dish ->
                val centered = hasCenter && i == dishes.lastIndex
                val around = if (hasCenter) dishes.size - 1 else dishes.size
                val startAngle = if (dishes.size == 2) PI else -PI / 2
                val angle = startAngle + 2 * PI * i / around.coerceAtLeast(1)
                val radius = when (dishes.size) { 1 -> 0f; 2 -> 92f; 3 -> 106f; 4 -> 109f; else -> 125f }
                val cx = if (centered) 360f else 360f + cos(angle).toFloat() * radius
                val cy = if (centered) centerY else centerY + sin(angle).toFloat() * radius
                val fallback = "recipe_covers/plated_dish.png"
                val asset = recipeCoverPath(dish.name, dish.assetKey) ?: fallback
                paper.sprite(asset, cx - size / 2, cy - size / 2 - 4f, size, size, fallback)
                numberTag(groupIndex * 7 + i + 1, cx, cy + size * .39f)
            }
            y += edge + 14f
            dishes.chunked(2).forEachIndexed { rowIndex, row ->
                val names = row.map { paper.typeset(it.name, 237, 24f, face = JournalFonts.serif) }
                val h = max(29, names.maxOf { it.height })
                names.forEachIndexed { col, name ->
                    val x = 69f + col * 299f
                    val center = y + h / 2f
                    numberTag(groupIndex * 7 + rowIndex * 2 + col + 1, x + 19f, center)
                    paper.place(name, x + 45f, y + (h - name.height) / 2)
                }
                y += h + 8f
            }
        }
        return y
    }

    private fun numberTag(number: Int, cx: Float, cy: Float) {
        if (!paper.isDrawing) return
        val value = number.toString()
        val width = max(29, value.length * 11 + 10)
        paper.box(cx - width / 2f, cy - 13f, cx + width / 2f, cy + 13f, JournalPalette.white, 13f)
        paper.box(cx - width / 2f, cy - 13f, cx + width / 2f, cy + 13f, JournalPalette.rule, 13f, 1.5f)
        val type = paper.typeset(value, width, 17f, JournalPalette.ink, JournalFonts.label, ALIGN_CENTER)
        paper.place(type, cx - width / 2f, cy - type.height / 2f)
    }

    private fun emptyLine(message: String, top: Float): Float =
        paper.write(message, 78f, top + 15f, 564, 24f, JournalPalette.quiet, align = ALIGN_CENTER) + 15f
}
