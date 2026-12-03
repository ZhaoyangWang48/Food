package com.yanxu.android.ui.records

import com.yanxu.android.data.list
import com.yanxu.android.data.numberText
import com.yanxu.android.data.str
import org.json.JSONObject
import java.math.RoundingMode
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.sqrt

internal enum class JournalSection(val label: String) {
    COVER("开席菜单"), BASKET("这一篮食材"), NUTRITION("本餐营养"),
    COOKING("灶台手记"), PHOTOS("下厨留影"), TABLE("一桌好菜"),
}

internal data class JournalDish(val name: String, val assetKey: String?, val servings: String)
internal data class JournalIngredient(val name: String, val assetKey: String?, val amount: String)
internal data class JournalNutrition(
    val basis: String, val kcal: String?, val protein: String?, val fat: String?, val carbs: String?, val note: String,
)
internal data class JournalMoment(val time: String, val caption: String)
internal data class MealJournal(
    val title: String, val occasion: String, val date: String, val people: Int, val duration: String?,
    val dishes: List<JournalDish>, val ingredients: List<JournalIngredient>,
    val nutrition: JournalNutrition, val moments: List<JournalMoment>,
    val nutritionDishes: List<MenuDishEstimate> = emptyList(), val recordedNutrition: JournalNutrition? = null,
) {
    fun hasContent(chapter: JournalSection, photoCount: Int): Boolean = when (chapter) {
        JournalSection.PHOTOS -> photoCount > 0
        JournalSection.COOKING -> moments.isNotEmpty()
        else -> true
    }
}

private val mealDate = DateTimeFormatter.ofPattern("yyyy年M月d日 HH:mm")
private val timeOnly = DateTimeFormatter.ofPattern("HH:mm")
private val dayAndTime = DateTimeFormatter.ofPattern("M月d日 HH:mm")

internal fun readMealJournal(raw: JSONObject): MealJournal {
    val served = raw.str("servedAt").takeIf(String::isNotBlank)?.let(LocalDateTime::parse)
    val nutrition = raw.getJSONObject("nutrition")
    val menu = raw.optJSONObject("menuNutrition")?.menuEstimate()
    val missing = nutrition.optJSONArray("missing")?.let { names ->
        (0 until names.length()).map { names.getString(it).substringBefore('（') }.distinct()
    }.orEmpty()
    val knownKcal = numberText(nutrition.str("kcal")).ifBlank { null }
    val notes = buildList {
        if (knownKcal != null && nutrition.optBoolean("partial")) add("仅汇总可估算的部分")
        if (missing.isNotEmpty()) add("暂缺数据：" + missing.joinToString("、"))
        if (knownKcal != null) add("按菜谱估算，仅供参考")
    }
    val legacy = JournalNutrition(
        if (nutrition.getString("basis") == "RECORDED") "按已记录食用份量" else "按整桌菜单份量",
        knownKcal, numberText(nutrition.str("protein")).ifBlank { null },
        numberText(nutrition.str("fat")).ifBlank { null }, numberText(nutrition.str("carbs")).ifBlank { null },
        notes.joinToString(" · "),
    )
    return MealJournal(
        title = raw.getString("title"), occasion = raw.str("occasion"),
        date = served?.let { (if (raw.optBoolean("plannedTime")) "原定 " else "") + mealDate.format(it) }.orEmpty(),
        people = raw.getInt("people"),
        duration = raw.str("durationMinutes").toLongOrNull()?.let {
            if (it == 0L) "不到 1 分钟" else "${it} 分钟"
        },
        dishes = raw.list("dishes").map {
            JournalDish(it.getString("name"), it.str("assetKey").ifBlank { null }, numberText(it.str("servings")))
        },
        ingredients = raw.list("ingredients").map {
            JournalIngredient(it.getString("name"), it.str("assetKey").ifBlank { null },
                ingredientAmount(it.str("quantity"), it.str("unit")))
        },
        nutrition = menu?.let {
            val note = buildList {
                if (it.status == "PARTIAL") add("仅汇总可估算的部分")
                if (it.missing.isNotEmpty()) add("暂缺数据：${it.missing.joinToString("、")}")
                if (it.dishCount == 0) add("本餐还没有菜单菜品")
            }
            JournalNutrition("按整桌菜单份量 · ${it.dishCount} 道菜", it.amounts.kcal,
                it.amounts.protein, it.amounts.fat, it.amounts.carbs, note.joinToString(" · "))
        } ?: legacy,
        nutritionDishes = menu?.dishes.orEmpty(),
        recordedNutrition = legacy.takeIf { menu != null && nutrition.str("basis") == "RECORDED" },
        moments = raw.list("moments").map {
            val at = LocalDateTime.parse(it.getString("at"))
            val format = if (at.toLocalDate() == served?.toLocalDate()) timeOnly else dayAndTime
            JournalMoment(format.format(at), it.getString("caption"))
        },
    )
}

private fun ingredientAmount(value: String, unit: String): String {
    val quantity = value.toBigDecimalOrNull()?.stripTrailingZeros() ?: return "用量未记"
    if (quantity.scale() <= 2) return "${quantity.toPlainString()} $unit".trimEnd()
    val rounded = quantity.setScale(2, RoundingMode.HALF_UP)
    if (quantity.signum() > 0 && rounded.signum() == 0) return "少于 0.01 $unit".trimEnd()
    return "约 ${rounded.stripTrailingZeros().toPlainString()} $unit".trimEnd()
}

/** Fit the actual measured layout within a pixel budget before allocating a bitmap. */
internal fun journalPixelWidth(height: Int, preview: Boolean): Int {
    require(height > 0)
    val ratio = height / JournalRenderer.DESIGN_WIDTH.toDouble()
    val pixels = if (preview) 2_000_000.0 else 10_000_000.0
    val maxEdge = if (preview) 4096 else 30_000
    val preferred = if (preview) 600.0 else 1080.0
    val width = floor(min(preferred, min(sqrt(pixels / ratio), maxEdge / ratio))).toInt()
    require(width >= (if (preview) 32 else 480)) { "这一张图片太长，请分段导出或减少过程照片" }
    return width
}
