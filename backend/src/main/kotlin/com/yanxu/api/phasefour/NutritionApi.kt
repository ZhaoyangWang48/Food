package com.yanxu.api.phasefour

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.RoundingMode
import com.yanxu.api.ops.WorkspaceRequestContext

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
    val note: String = "仅按菜谱原料和确认份量估算；烹饪损耗、额外调料及实际食用量可能不同，不能用于医疗判断")

@RestController
@RequestMapping("/api/v1/nutrition")
class NutritionController(private val nutrition: NutritionService) {
    @GetMapping("/ingredients") fun ingredients() = nutrition.catalog()
    @PutMapping("/ingredients/{ingredientId}") fun ingredient(@PathVariable ingredientId: Long, @RequestBody input: NutrientInput) = nutrition.save(ingredientId, input)
    @GetMapping("/recipes/{recipeId}") fun recipe(@PathVariable recipeId: Long) = nutrition.recipe(recipeId)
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
    fun recipe(recipeId: Long, consumedServings: BigDecimal? = null): RecipeNutritionView {
        val recipe = jdbc.query("SELECT name,servings FROM recipes WHERE id=? AND (workspace_id=? OR catalog_origin='BUILTIN')", { rs, _ -> rs.getString(1) to rs.getBigDecimal(2) }, recipeId, WorkspaceRequestContext.workspaceId())
            .firstOrNull() ?: throw NoSuchElementException("菜谱不存在")
        val servings = consumedServings ?: recipe.second
        require(servings > BigDecimal.ZERO && servings <= BigDecimal(1000)) { "食用份数无效" }
        data class Row(val name: String, val quantity: BigDecimal, val unit: String, val referenceUnit: String?, val gramsPerUnit: BigDecimal?,
            val kcal: BigDecimal?, val protein: BigDecimal?, val fat: BigDecimal?, val carbs: BigDecimal?, val source: String?, val approximate: Boolean)
        val ingredients = jdbc.query("""SELECT ri.display_name,ri.quantity,ri.unit,n.reference_unit,n.grams_per_unit,
            n.kcal_per_100g,n.protein_per_100g,n.fat_per_100g,n.carbs_per_100g,
            CONCAT(n.source_system,':',n.source_food_id,'@',n.source_release),n.approximate_match
            FROM recipe_ingredients ri LEFT JOIN ingredient_nutrition n ON n.ingredient_id=ri.ingredient_id
            WHERE ri.recipe_id=? AND ri.used_in_recipe=TRUE ORDER BY ri.id""", { rs, _ ->
            Row(rs.getString(1), rs.getBigDecimal(2), rs.getString(3), rs.getString(4), rs.getBigDecimal(5),
                rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getString(10), rs.getBoolean(11))
        }, recipeId)
        val missing = ingredients.filter { it.kcal == null || it.protein == null || it.fat == null || it.carbs == null || it.gramsPerUnit == null || it.unit != it.referenceUnit }
            .map { "${it.name}（${it.unit}）" }
        if (ingredients.isEmpty() || missing.isNotEmpty()) return RecipeNutritionView(recipeId, recipe.first, servings, "UNKNOWN", null, null, null, null,
            if (ingredients.isEmpty()) listOf("菜谱没有食材") else missing, ingredients.mapNotNull { it.source }.distinct(), ingredients.any { it.approximate })
        val factor = servings.divide(recipe.second, 8, RoundingMode.HALF_UP).divide(BigDecimal(100), 8, RoundingMode.HALF_UP)
        fun sum(value: (Row) -> BigDecimal?) = ingredients.fold(BigDecimal.ZERO) { total, row ->
            total + row.quantity.multiply(requireNotNull(row.gramsPerUnit)).multiply(requireNotNull(value(row))).multiply(factor)
        }.setScale(1, RoundingMode.HALF_UP)
        return RecipeNutritionView(recipeId, recipe.first, servings, "ESTIMATED", sum { it.kcal }, sum { it.protein }, sum { it.fat }, sum { it.carbs },
            emptyList(), ingredients.mapNotNull { it.source }.distinct(), ingredients.any { it.approximate })
    }
}
