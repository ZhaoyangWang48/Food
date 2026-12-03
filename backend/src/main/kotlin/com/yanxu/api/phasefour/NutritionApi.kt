package com.yanxu.api.phasefour

import com.yanxu.api.ops.WorkspaceRequestContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.ResultSet

private const val RECIPE_ESTIMATE_NOTE = "仅按菜谱原料和确认份量估算；烹饪损耗、额外调料及实际食用量可能不同，不能用于医疗判断"

data class NutrientInput(
    val sourceSystem: String,
    val sourceFoodId: String,
    val sourceRelease: String,
    val sourceDescription: String,
    val referenceUnit: String,
    val gramsPerUnit: BigDecimal,
    val kcalPer100g: BigDecimal,
    val proteinPer100g: BigDecimal,
    val fatPer100g: BigDecimal,
    val carbsPer100g: BigDecimal,
    val approximateMatch: Boolean = false,
)

data class NutrientView(val ingredientId: Long, val ingredientName: String, val sourceSystem: String, val sourceFoodId: String,
    val sourceRelease: String, val sourceDescription: String, val referenceUnit: String, val gramsPerUnit: BigDecimal,
    val kcalPer100g: BigDecimal, val proteinPer100g: BigDecimal, val fatPer100g: BigDecimal, val carbsPer100g: BigDecimal,
    val approximateMatch: Boolean)

data class RecipeNutritionView(val recipeId: Long, val recipeName: String, val servings: BigDecimal, val status: String,
    val kcal: BigDecimal?, val proteinGrams: BigDecimal?, val fatGrams: BigDecimal?, val carbsGrams: BigDecimal?,
    val missingIngredients: List<String>, val sources: List<String>, val approximate: Boolean,
    val note: String = RECIPE_ESTIMATE_NOTE)

data class MenuNutritionView(val status: String, val dishCount: Int, val calculatedDishCount: Int,
    val partialDishCount: Int, val unknownDishCount: Int, val kcal: BigDecimal?, val proteinGrams: BigDecimal?,
    val fatGrams: BigDecimal?, val carbsGrams: BigDecimal?, val missingIngredients: List<String>, val dishes: List<RecipeNutritionView>)

@RestController
class NutritionController(private val nutrition: NutritionService) {
    @GetMapping("/api/v1/nutrition/ingredients") fun ingredients() = nutrition.catalog()
    @PutMapping("/api/v1/nutrition/ingredients/{ingredientId}") fun ingredient(@PathVariable ingredientId: Long, @RequestBody input: NutrientInput) = nutrition.save(ingredientId, input)
    @GetMapping("/api/v1/nutrition/recipes/{recipeId}") fun recipe(@PathVariable recipeId: Long) = nutrition.recipe(recipeId)
    @GetMapping("/api/v1/meals/{mealId}/nutrition") fun meal(@PathVariable mealId: Long) = nutrition.meal(mealId)
}

@Service
class NutritionService(private val jdbc: JdbcTemplate) {
    @Transactional(readOnly = true)
    fun catalog(): List<NutrientView> = jdbc.query("""SELECT n.ingredient_id,i.name,n.source_system,n.source_food_id,n.source_release,
        n.source_description,n.reference_unit,n.grams_per_unit,n.kcal_per_100g,n.protein_per_100g,n.fat_per_100g,
        n.carbs_per_100g,n.approximate_match FROM ingredient_nutrition n JOIN ingredients i ON i.id=n.ingredient_id ORDER BY i.name""", { rs, _ ->
        NutrientView(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
            rs.getString(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getBigDecimal(10), rs.getBigDecimal(11), rs.getBigDecimal(12), rs.getBoolean(13))
    })

    @Transactional
    fun save(ingredientId: Long, input: NutrientInput): NutrientView {
        val unit = jdbc.query("SELECT base_unit FROM ingredients WHERE id=?", { rs, _ -> rs.getString(1) }, ingredientId).firstOrNull()
            ?: throw NoSuchElementException("食材不存在")
        require(input.sourceSystem == "USDA_FDC" && input.sourceFoodId.matches(Regex("[0-9]{1,12}"))) { "目前仅接受带 FDC 编号的核对数据" }
        require(input.sourceRelease.isNotBlank() && input.sourceRelease.length <= 40) { "来源版本不能为空" }
        require(input.sourceDescription.isNotBlank() && input.sourceDescription.length <= 255) { "来源食物描述不能为空" }
        require(input.referenceUnit == unit) { "换算单位必须与食材基础单位一致" }
        require(input.gramsPerUnit > BigDecimal.ZERO && input.gramsPerUnit <= BigDecimal(10000)) { "重量换算无效" }
        listOf(input.kcalPer100g, input.proteinPer100g, input.fatPer100g, input.carbsPer100g).forEach {
            require(it >= BigDecimal.ZERO && it <= BigDecimal(10000)) { "每百克营养数值无效" }
        }
        jdbc.update("""INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,source_description,
            reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g,approximate_match)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE source_system=VALUES(source_system),source_food_id=VALUES(source_food_id),
            source_release=VALUES(source_release),source_description=VALUES(source_description),reference_unit=VALUES(reference_unit),
            grams_per_unit=VALUES(grams_per_unit),kcal_per_100g=VALUES(kcal_per_100g),protein_per_100g=VALUES(protein_per_100g),
            fat_per_100g=VALUES(fat_per_100g),carbs_per_100g=VALUES(carbs_per_100g),approximate_match=VALUES(approximate_match)""",
            ingredientId, input.sourceSystem, input.sourceFoodId, input.sourceRelease, input.sourceDescription, input.referenceUnit,
            input.gramsPerUnit, input.kcalPer100g, input.proteinPer100g, input.fatPer100g, input.carbsPer100g, input.approximateMatch)
        return catalog().first { it.ingredientId == ingredientId }
    }

    @Transactional(readOnly = true)
    fun recipe(recipeId: Long, consumedServings: BigDecimal? = null): RecipeNutritionView =
        recipes(listOf(recipeId to consumedServings)).single()

    @Transactional(readOnly = true)
    fun recipes(requests: List<Pair<Long, BigDecimal?>>): List<RecipeNutritionView> =
        estimateRecipes(requests, BigDecimal(1000))

    /** Whole-menu portions can exceed the limit for an individual food entry. */
    @Transactional(readOnly = true)
    fun menuEstimates(requests: List<Pair<Long, BigDecimal?>>): List<RecipeNutritionView> =
        estimateRecipes(requests, null)

    @Transactional(readOnly = true)
    fun menuSummary(requests: List<Pair<Long, BigDecimal?>>): MenuNutritionView {
        val dishes = menuEstimates(requests)
        val calculated = dishes.count { it.kcal != null }
        val unknown = dishes.size - calculated
        val partial = dishes.count { it.status == "PARTIAL" }
        val status = when {
            calculated == 0 -> "UNKNOWN"
            partial > 0 || unknown > 0 -> "PARTIAL"
            else -> "ESTIMATED"
        }
        fun subtotal(nutrient: (RecipeNutritionView) -> BigDecimal?) = dishes.mapNotNull(nutrient).reduceOrNull(BigDecimal::add)
        return MenuNutritionView(status, dishes.size, calculated, partial, unknown,
            subtotal { it.kcal }, subtotal { it.proteinGrams }, subtotal { it.fatGrams }, subtotal { it.carbsGrams },
            dishes.flatMap { it.missingIngredients }.distinct(), dishes)
    }

    @Transactional(readOnly = true)
    fun meal(mealId: Long): MealNutritionView {
        val workspace = WorkspaceRequestContext.workspaceId()
        if (jdbc.queryForObject("SELECT COUNT(*) FROM meals WHERE id=? AND workspace_id=?", Int::class.java, mealId, workspace) != 1)
            throw NoSuchElementException("聚餐不存在")
        val menuRows = jdbc.query("""SELECT mi.recipe_id,mi.servings FROM menu_items mi JOIN recipes r ON r.id=mi.recipe_id
            WHERE mi.meal_id=? AND (r.workspace_id=? OR r.catalog_origin='BUILTIN') ORDER BY mi.id""",
            { row, _ -> row.getLong(1) to row.getBigDecimal(2) }, mealId, workspace)
        val menu = menuSummary(menuRows)
        data class Entry(val photoId: Long, val recipeId: Long, val servings: BigDecimal)
        val saved = jdbc.query("""SELECT e.photo_id,e.recipe_id,e.consumed_servings
            FROM photo_food_entries e JOIN meal_photos p ON p.id=e.photo_id AND p.meal_id=e.meal_id
            WHERE e.meal_id=? AND p.status='ACTIVE' ORDER BY e.photo_id""",
            { row, _ -> Entry(row.getLong(1), row.getLong(2), row.getBigDecimal(3)) }, mealId)
        val entries = saved.zip(recipes(saved.map { it.recipeId to it.servings })) { entry, estimate ->
            FoodEntryView(entry.photoId, entry.recipeId, entry.servings, estimate)
        }
        val calculated = entries.count { it.nutrition.kcal != null }
        val unknown = entries.size - calculated
        val partial = entries.count { it.nutrition.status == "PARTIAL" }
        val subtotal = entries.mapNotNull { it.nutrition.kcal }.fold(BigDecimal.ZERO, BigDecimal::add)
        return MealNutritionView(mealId, entries, subtotal, unknown, unknown == 0 && partial == 0 && entries.isNotEmpty(), calculated, partial, menu)
    }

    private fun estimateRecipes(requests: List<Pair<Long, BigDecimal?>>, servingLimit: BigDecimal?): List<RecipeNutritionView> {
        val workspaceId = WorkspaceRequestContext.workspaceId()
        val summaries = requests.map { it.first }.distinct().chunked(500)
            .flatMap { loadRecipeRows(it, workspaceId) }
            .groupBy { it.recipeId }
            .mapValues { (_, rows) -> summarize(rows) }
        return requests.map { (recipeId, consumedServings) ->
            val summary = summaries[recipeId] ?: throw NoSuchElementException("菜谱不存在")
            summary.estimate(recipeId, consumedServings, servingLimit)
        }
    }

    private fun loadRecipeRows(recipeIds: List<Long>, workspaceId: Long): List<RecipeRow> {
        val placeholders = recipeIds.joinToString(",") { "?" }
        return jdbc.query(
            """SELECT r.id AS recipe_id,r.name AS recipe_name,r.servings,ri.display_name,ri.quantity,ri.unit,
                n.reference_unit,n.grams_per_unit,n.kcal_per_100g,n.protein_per_100g,n.fat_per_100g,n.carbs_per_100g,
                CONCAT(n.source_system,':',n.source_food_id,'@',n.source_release) AS nutrient_source,n.approximate_match
                FROM recipes r
                LEFT JOIN recipe_ingredients ri ON ri.recipe_id=r.id AND ri.used_in_recipe=TRUE
                LEFT JOIN ingredient_nutrition n ON n.ingredient_id=ri.ingredient_id
                WHERE r.id IN ($placeholders) AND (r.workspace_id=? OR r.catalog_origin='BUILTIN')
                ORDER BY r.id,ri.id""",
            { rs, _ -> RecipeRow(rs.getLong("recipe_id"), rs.getString("recipe_name"), rs.getBigDecimal("servings"), ingredientEstimate(rs)) },
            *(recipeIds + workspaceId).toTypedArray(),
        )
    }

    private fun ingredientEstimate(rs: ResultSet): IngredientEstimate? {
        val name = rs.getString("display_name") ?: return null
        val unit = rs.getString("unit")
        val label = "$name（$unit）"
        val referenceUnit = rs.getString("reference_unit") ?: return IngredientEstimate(label)
        val amountsPer100g = NutrientAmounts(rs.getBigDecimal("kcal_per_100g"), rs.getBigDecimal("protein_per_100g"),
            rs.getBigDecimal("fat_per_100g"), rs.getBigDecimal("carbs_per_100g"))
        val amounts = if (amountsPer100g.isZero) amountsPer100g else {
            val grams = ingredientGrams(rs.getBigDecimal("quantity"), unit, referenceUnit, rs.getBigDecimal("grams_per_unit"))
                ?: return IngredientEstimate(label)
            amountsPer100g.map { it.multiply(grams.movePointLeft(2)) }
        }
        return IngredientEstimate(label, amounts, rs.getString("nutrient_source"), rs.getBoolean("approximate_match"))
    }

    private fun summarize(rows: List<RecipeRow>): RecipeSummary {
        val recipe = rows.first()
        val ingredients = rows.mapNotNull { it.ingredient }
        return RecipeSummary(
            recipe.name, recipe.servings,
            ingredients.mapNotNull { it.amounts }.reduceOrNull(NutrientAmounts::plus),
            if (ingredients.isEmpty()) listOf("菜谱没有食材") else ingredients.filter { it.amounts == null }.map { it.label },
            ingredients.mapNotNull { it.source }.distinct(),
            ingredients.any { it.approximate },
        )
    }
}

private data class RecipeRow(val recipeId: Long, val name: String, val servings: BigDecimal, val ingredient: IngredientEstimate?)

private data class IngredientEstimate(
    val label: String,
    val amounts: NutrientAmounts? = null,
    val source: String? = null,
    val approximate: Boolean = false,
)

private data class RecipeSummary(
    val name: String,
    val recipeServings: BigDecimal,
    val amounts: NutrientAmounts?,
    val missingIngredients: List<String>,
    val sources: List<String>,
    val approximate: Boolean,
) {
    fun estimate(recipeId: Long, consumedServings: BigDecimal?, servingLimit: BigDecimal?): RecipeNutritionView {
        val servings = consumedServings ?: recipeServings
        if (servingLimit == null && (servings.signum() <= 0 || recipeServings.signum() <= 0)) {
            return RecipeNutritionView(recipeId, name, servings, "UNKNOWN", null, null, null, null,
                listOf("$name（份量未记录）"), emptyList(), approximate)
        }
        require(servings > BigDecimal.ZERO && (servingLimit == null || servings <= servingLimit)) { "食用份数无效" }
        require(recipeServings > BigDecimal.ZERO) { "菜谱份数无效" }
        val totals = amounts?.map { it.multiply(servings).divide(recipeServings, 1, RoundingMode.HALF_UP) }
        val status = when {
            totals == null -> "UNKNOWN"
            missingIngredients.isNotEmpty() -> "PARTIAL"
            else -> "ESTIMATED"
        }
        return RecipeNutritionView(recipeId, name, servings, status, totals?.kcal, totals?.protein, totals?.fat, totals?.carbs,
            missingIngredients, sources, approximate,
            if (status == "PARTIAL") "仅汇总可估算的食材。$RECIPE_ESTIMATE_NOTE" else RECIPE_ESTIMATE_NOTE)
    }
}

private data class NutrientAmounts(val kcal: BigDecimal, val protein: BigDecimal, val fat: BigDecimal, val carbs: BigDecimal) {
    val isZero get() = kcal.signum() == 0 && protein.signum() == 0 && fat.signum() == 0 && carbs.signum() == 0

    operator fun plus(other: NutrientAmounts) = NutrientAmounts(
        kcal + other.kcal, protein + other.protein, fat + other.fat, carbs + other.carbs,
    )

    fun map(transform: (BigDecimal) -> BigDecimal) = NutrientAmounts(
        transform(kcal), transform(protein), transform(fat), transform(carbs),
    )
}

private val thousandUnits = BigDecimal(1000)
private val massUnits = mapOf("克" to BigDecimal.ONE, "g" to BigDecimal.ONE,
    "千克" to thousandUnits, "公斤" to thousandUnits, "kg" to thousandUnits)
private val volumeUnits = mapOf("毫升" to BigDecimal.ONE, "ml" to BigDecimal.ONE, "升" to thousandUnits, "l" to thousandUnits)
private val portionUnits = setOf("个", "瓣", "颗", "粒", "根", "片", "块", "朵", "条", "头", "只", "张", "支")

private fun normalizedNutritionUnit(unit: String): String = when (val normalized = unit.trim().lowercase()) {
    "枚" -> "个"
    else -> normalized
}

private fun ingredientGrams(quantity: BigDecimal, unit: String, referenceUnit: String, gramsPerUnit: BigDecimal): BigDecimal? {
    if (quantity <= BigDecimal.ZERO) return null
    val measured = normalizedNutritionUnit(unit)
    // Nutrient values are already per 100 g, so a weighed portion needs no density or count conversion.
    massUnits[measured]?.let { return quantity.multiply(it) }

    val reference = normalizedNutritionUnit(referenceUnit)
    val measuredVolume = volumeUnits[measured]
    val referenceVolume = volumeUnits[reference]
    if (measuredVolume != null && referenceVolume != null) {
        return quantity.multiply(measuredVolume).divide(referenceVolume).multiply(gramsPerUnit)
    }
    return if (measured == reference && measured in portionUnits) quantity.multiply(gramsPerUnit) else null
}
