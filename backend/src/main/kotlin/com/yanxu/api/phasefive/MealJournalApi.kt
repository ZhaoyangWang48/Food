package com.yanxu.api.phasefive

import com.yanxu.api.market.PriceUnits
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasefour.NutritionService
import com.yanxu.api.phasefour.MenuNutritionView
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.MathContext
import java.time.Duration
import java.time.LocalDateTime

data class MealJournal(
    val title: String, val occasion: String, val servedAt: LocalDateTime?, val plannedTime: Boolean,
    val people: Int, val durationMinutes: Long?, val dishes: List<JournalDish>,
    val ingredients: List<JournalIngredient>, val nutrition: JournalNutrition, val moments: List<JournalMoment>,
    val menuNutrition: MenuNutritionView,
)

data class JournalDish(val name: String, val assetKey: String, val servings: BigDecimal)
data class JournalIngredient(val name: String, val assetKey: String, val quantity: BigDecimal, val unit: String)
data class JournalMoment(val at: LocalDateTime, val caption: String)
data class JournalNutrition(
    val basis: String, val kcal: BigDecimal?, val protein: BigDecimal?, val fat: BigDecimal?, val carbs: BigDecimal?,
    val partial: Boolean, val missing: List<String>,
)

@RestController
class MealJournalController(private val journals: MealJournalService) {
    @GetMapping("/api/v1/history/{mealId}/journal")
    fun get(@PathVariable mealId: Long) = journals.get(mealId)
}

@Service
class MealJournalService(private val jdbc: JdbcTemplate, private val nutrition: NutritionService) {
    private data class Header(val title: String, val occasion: String, val planned: LocalDateTime?, val status: String, val people: Int)
    private data class MenuDish(val itemId: Long, val recipeId: Long, val dish: JournalDish)
    private data class Task(val itemId: Long, val title: String?, val completed: Boolean, val start: LocalDateTime?, val end: LocalDateTime?)
    private data class IngredientKey(val id: Long?, val unlinkedName: String?, val unit: String)
    private val dishKey = Regex("dish\\.[a-z0-9_]{1,70}")
    private val ingredientKey = Regex("ingredient\\.[a-z0-9_]{1,70}")

    @Transactional(readOnly = true)
    fun get(mealId: Long): MealJournal {
        val workspace = WorkspaceRequestContext.workspaceId()
        val meal = jdbc.query("""SELECT m.title,m.occasion,m.serve_at,m.status,
            (SELECT COUNT(*) FROM meal_participants p WHERE p.meal_id=m.id AND p.active=TRUE) AS people
            FROM meals m WHERE m.id=? AND m.workspace_id=?""", { row, _ ->
            Header(row.getString("title"), row.getString("occasion"), row.getObject("serve_at", LocalDateTime::class.java),
                row.getString("status"), row.getInt("people"))
        }, mealId, workspace).firstOrNull() ?: throw NoSuchElementException("聚餐不存在")
        require(meal.status == "COMPLETED") { "餐后手账仅用于已完成的聚餐" }

        val menu = jdbc.query("""SELECT mi.id,mi.recipe_id,mi.servings,r.name,r.asset_key
            FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id
            WHERE mi.meal_id=? AND (r.workspace_id=? OR r.catalog_origin='BUILTIN') ORDER BY mi.id""", { row, _ ->
            MenuDish(row.getLong("id"), row.getLong("recipe_id"), JournalDish(row.getString("name"),
                row.getString("asset_key")?.takeIf(dishKey::matches) ?: "dish.plate", row.getBigDecimal("servings")))
        }, mealId, workspace)
        val dishesByItem = menu.associate { it.itemId to it.dish }
        val tasks = jdbc.query("""SELECT t.menu_item_id,t.short_title,t.state,t.actual_started_at,t.actual_completed_at
            FROM cooking_tasks t JOIN menu_items mi ON mi.id=t.menu_item_id AND mi.meal_id=t.meal_id AND mi.recipe_id=t.recipe_id
            WHERE t.meal_id=? ORDER BY t.menu_item_id,t.step_order""", { row, _ ->
            Task(row.getLong("menu_item_id"), row.getString("short_title")?.trim()?.takeIf(String::isNotEmpty), row.getString("state") == "COMPLETED",
                row.getObject("actual_started_at", LocalDateTime::class.java), row.getObject("actual_completed_at", LocalDateTime::class.java))
        }, mealId).filter { it.itemId in dishesByItem }
        val started = tasks.mapNotNull { it.start }.minOrNull()
        val ended = tasks.mapNotNull { it.end }.maxOrNull()
        val duration = if (started != null && ended != null && ended >= started) Duration.between(started, ended).toMinutes() else null
        val table = nutrition.menuSummary(menu.map { it.recipeId to it.dish.servings })
        return MealJournal(meal.title, meal.occasion, ended ?: meal.planned, ended == null && meal.planned != null,
            meal.people, duration, menu.map { it.dish }, ingredients(mealId, workspace), mealNutrition(mealId, workspace, table),
            moments(tasks, dishesByItem, started, ended), table)
    }

    private fun ingredients(mealId: Long, workspace: Long): List<JournalIngredient> {
        val lines = jdbc.query("""SELECT ri.ingredient_id,ri.display_name,ri.quantity,ri.unit,i.asset_key,
            mi.servings,r.servings AS recipe_servings
            FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id
            JOIN recipe_ingredients ri ON ri.recipe_id=r.id AND ri.used_in_recipe=TRUE
            LEFT JOIN ingredients i ON i.id=ri.ingredient_id
            WHERE mi.meal_id=? AND (r.workspace_id=? OR r.catalog_origin='BUILTIN')
            AND mi.servings>0 AND r.servings>0 ORDER BY mi.id,ri.id""", { row, _ ->
            val id = row.getLong("ingredient_id").takeUnless { row.wasNull() }
            val name = row.getString("display_name").trim()
            val asset = row.getString("asset_key")?.takeIf(ingredientKey::matches) ?: "ingredient.pantry"
            val (quantity, unit) = standardMeasure(row.getBigDecimal("quantity"), row.getString("unit").trim())
            val scaled = quantity.multiply(row.getBigDecimal("servings")).divide(row.getBigDecimal("recipe_servings"), MathContext.DECIMAL128)
            IngredientKey(id, name.takeIf { id == null }, unit) to JournalIngredient(name, asset, scaled, unit)
        }, mealId, workspace)
        return lines.groupBy({ it.first }, { it.second }).values.map { portions ->
            val total = portions.sumOf { it.quantity }.round(MathContext.DECIMAL64).stripTrailingZeros()
            portions.first().copy(quantity = total.setScale(total.scale().coerceAtLeast(0)))
        }
    }

    private fun standardMeasure(quantity: BigDecimal, unit: String): Pair<BigDecimal, String> {
        PriceUnits.quantityToBase(quantity, unit, "克")?.let { return it to "克" }
        PriceUnits.quantityToBase(quantity, unit, "毫升")?.let { return it to "毫升" }
        return quantity to if (unit == "枚") "个" else unit
    }

    private fun mealNutrition(mealId: Long, workspace: Long, menu: MenuNutritionView): JournalNutrition {
        if (menu.dishCount == 0) return JournalNutrition("MENU", null, null, null, null, true, listOf("本餐未记录菜品"))
        val recorded = jdbc.query("""SELECT SUM(e.kcal) AS kcal,SUM(e.protein_grams) AS protein,
            SUM(e.fat_grams) AS fat,SUM(e.carbs_grams) AS carbs
            FROM photo_food_entries e JOIN meal_photos p ON p.id=e.photo_id AND p.meal_id=e.meal_id AND p.status='ACTIVE'
            JOIN menu_items mi ON mi.meal_id=e.meal_id AND mi.recipe_id=e.recipe_id JOIN recipes r ON r.id=mi.recipe_id
            WHERE e.meal_id=? AND (r.workspace_id=? OR r.catalog_origin='BUILTIN')
            HAVING COUNT(DISTINCT e.recipe_id)=? AND COUNT(*)=COUNT(CASE
                WHEN e.nutrition_status='ESTIMATED' AND e.consumed_servings>0 AND JSON_LENGTH(e.missing_json)=0
                AND e.kcal>=0 AND e.protein_grams>=0 AND e.fat_grams>=0 AND e.carbs_grams>=0 THEN 1 END)""", { row, _ ->
            JournalNutrition("RECORDED", row.getBigDecimal("kcal"), row.getBigDecimal("protein"),
                row.getBigDecimal("fat"), row.getBigDecimal("carbs"), false, emptyList())
        }, mealId, workspace, menu.dishCount).singleOrNull()
        return recorded ?: JournalNutrition("MENU", menu.kcal, menu.proteinGrams, menu.fatGrams,
            menu.carbsGrams, menu.status != "ESTIMATED", menu.missingIngredients)
    }

    private fun moments(tasks: List<Task>, dishes: Map<Long, JournalDish>, start: LocalDateTime?, end: LocalDateTime?): List<JournalMoment> {
        val result = mutableListOf<JournalMoment>()
        if (start != null) result += JournalMoment(start, "开始做饭")
        if (end == null) return result

        val finishes = tasks.groupBy { it.itemId }.mapNotNull { (itemId, steps) ->
            if (steps.all { it.completed && it.end != null }) {
                JournalMoment(steps.maxOf { requireNotNull(it.end) }, "${dishes.getValue(itemId).name}做好了")
            } else null
        }.sortedBy { it.at }
        val earlierDishes = finishes.filter { it.at < end }
        val middle = if (earlierDishes.size <= 4) earlierDishes else (0..3).map { earlierDishes[it * earlierDishes.lastIndex / 3] }
        result += middle
        if (middle.size < 4) {
            val usedTimes = (result.map { it.at } + end).toMutableSet()
            val steps = tasks.filter { it.completed && it.end != null && it.title != null }.sortedBy { it.end }
            result += steps.mapNotNull { step ->
                val at = requireNotNull(step.end)
                if (usedTimes.add(at)) JournalMoment(at, "${dishes.getValue(step.itemId).name} · ${step.title}") else null
            }.take(4 - middle.size)
        }
        val lastDish = finishes.lastOrNull { it.at == end }
        val lastNamedStep = tasks.lastOrNull { it.completed && it.end == end && it.title != null }
        val caption = when {
            lastDish == null -> lastNamedStep?.let { "${dishes.getValue(it.itemId).name} · ${it.title}" } ?: "最后一个有记录的步骤完成"
            finishes.size == dishes.size -> "${lastDish.caption}，整桌上菜"
            else -> lastDish.caption
        }
        result += JournalMoment(end, caption)
        return result.sortedBy { it.at }
    }
}
