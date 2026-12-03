package com.yanxu.api

import com.yanxu.api.ops.WorkspaceIdentity
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasefour.NutrientInput
import com.yanxu.api.phasefour.NutritionService
import com.yanxu.api.phaseone.IngredientRequest
import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phaseone.RecipeIngredientRequest
import com.yanxu.api.phaseone.RecipeRequest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

@SpringBootTest
@Transactional
class NutritionEstimationIntegrationTests @Autowired constructor(
    private val nutrition: NutritionService,
    private val kitchen: PhaseOneController,
) {
    @Test
    fun everyBuiltInRecipeHasAnEstimateFromTheSeededCatalog() {
        val recipes = kitchen.listRecipes().filter { it.catalogOrigin == "BUILTIN" }
        assertTrue(recipes.map { it.name }.containsAll(listOf("番茄炒蛋", "白米饭", "清蒸鲈鱼")),
            "Expected the built-in staples in the recipe catalog")
        val estimates = nutrition.recipes(recipes.map { it.id to null })
        assertEquals(emptyList<String>(), estimates.filter { it.status != "ESTIMATED" }.map {
            "${it.recipeName}: ${it.missingIngredients.joinToString()}"
        })
        assertTrue(estimates.all { it.kcal != null && it.proteinGrams != null && it.fatGrams != null && it.carbsGrams != null })
    }

    @Test
    fun scalesMetricWeightsAndVolumesBeforeRoundingForConsumedServings() {
        val grain = ingredient("营养测试谷物", "克", "900001", "1", "40", "2", "3", "4")
        val oil = ingredient("营养测试油", "毫升", "900002", "0.8", "100", "0", "5", "0")
        val recipe = recipe(
            line(grain, "谷物", "0.25", "kg"),
            line(grain, "谷物", "50", "克"),
            line(oil, "油", "0.25", "L"),
            line(oil, "油", "10", "mL"),
        )

        val estimate = nutrition.recipe(recipe, BigDecimal("0.5"))

        assertEquals("ESTIMATED", estimate.status)
        assertEquals(BigDecimal("82.0"), estimate.kcal)
        assertEquals(BigDecimal("1.5"), estimate.proteinGrams)
        assertEquals(BigDecimal("4.9"), estimate.fatGrams)
        assertEquals(BigDecimal("3.0"), estimate.carbsGrams)
        assertEquals(emptyList<String>(), estimate.missingIngredients)
        assertEquals(listOf("USDA_FDC:900001@fixture", "USDA_FDC:900002@fixture"), estimate.sources)
    }

    @Test
    fun returnsASubtotalWithCoverageWhenSomeUsedIngredientsCannotBeEstimated() {
        val grain = ingredient("营养测试谷物", "克", "900001", "1", "40", "2", "3", "4")
        val dryHerb = ingredient("营养测试香料", "克", "900002", "1", "100", "0", "0", "5")
        val custom = kitchen.createIngredient(IngredientRequest("未录入营养的自定义食材", category = "测试", baseUnit = "克"))
        val recipe = recipe(
            line(grain, "谷物", "100", "g"),
            line(dryHerb, "香料", "5", "ml"),
            line(custom.id, custom.name, "100", "克"),
            line(null, "谷物", "100", "克"),
            line(null, "没用的可选食材", "1", "克").copy(optionalItem = true, usedInRecipe = false),
        )

        val estimate = nutrition.recipe(recipe)

        assertEquals("PARTIAL", estimate.status)
        assertEquals(BigDecimal("40.0"), estimate.kcal)
        assertEquals(BigDecimal("2.0"), estimate.proteinGrams)
        assertEquals(BigDecimal("3.0"), estimate.fatGrams)
        assertEquals(BigDecimal("4.0"), estimate.carbsGrams)
        assertEquals(listOf("香料（ml）", "${custom.name}（克）", "谷物（克）"), estimate.missingIngredients)
        assertEquals(listOf("USDA_FDC:900001@fixture"), estimate.sources)
    }

    @Test
    fun aPinchOfSaltAndUnmeasuredWaterHaveKnownZeroMacronutrients() {
        val salt = kitchen.listIngredients().single { it.name == "食盐" }.id
        val water = kitchen.listIngredients().single { it.name == "水" }.id
        val lines = arrayOf(line(salt, "食盐", "1", "撮"), line(water, "水", "1", "少许"), line(water, "水", "1", "适量"))
        val estimate = nutrition.recipe(recipe(*lines))

        assertEquals("ESTIMATED", estimate.status)
        assertTrue(estimate.missingIngredients.isEmpty())
        assertEquals(setOf("173468", "173647"), estimate.sources.map { it.substringAfter(':').substringBefore('@') }.toSet())
        assertEquals(List(4) { BigDecimal("0.0") }, listOf(estimate.kcal, estimate.proteinGrams, estimate.fatGrams, estimate.carbsGrams))

        val oil = kitchen.listIngredients().single { it.name == "食用油" }.id
        val partial = nutrition.recipe(recipe(*lines, line(oil, "食用油", "1", "适量")))
        assertEquals("PARTIAL", partial.status)
        assertEquals(listOf("食用油（适量）"), partial.missingIngredients)
    }

    @Test
    fun returnsNullValuesWhenNoUsedIngredientCanBeEstimated() {
        val dryHerb = ingredient("营养测试香料", "克", "900002", "1", "100", "0", "0", "5")
        val unmeasured = recipe(line(dryHerb, "香料", "1", "少许"))

        val estimate = nutrition.recipe(unmeasured)

        assertEquals("UNKNOWN", estimate.status)
        assertNull(estimate.kcal)
        assertNull(estimate.proteinGrams)
        assertNull(estimate.fatGrams)
        assertNull(estimate.carbsGrams)
        assertEquals(listOf("香料（少许）"), estimate.missingIngredients)
        assertEquals(emptyList<String>(), estimate.sources)
        assertEquals("UNKNOWN", nutrition.recipe(recipe()).status)
    }

    @Test
    fun estimatesBothDocumentedNaturalPortionsAndDirectWeights() {
        val egg = ingredient("营养测试鸡蛋", "个", "900003", "50", "100", "12", "9", "1", approximate = true)
        val garlic = ingredient("营养测试蒜瓣", "瓣", "900004", "3", "100", "6", "0", "5")
        val recipe = recipe(line(egg, "鸡蛋", "2", "枚"), line(egg, "鸡蛋", "50", "克"), line(garlic, "大蒜", "2", "瓣"))

        val estimate = nutrition.recipe(recipe)

        assertEquals("ESTIMATED", estimate.status)
        assertEquals(BigDecimal("156.0"), estimate.kcal)
        assertTrue(estimate.approximate)
    }

    @Test
    fun doesNotGuessTheMassOfUndocumentedNaturalPortions() {
        val egg = ingredient("营养测试鸡蛋", "个", "900003", "50", "100", "12", "9", "1")
        val dryHerb = ingredient("营养测试香料", "克", "900002", "1", "100", "0", "0", "5")
        val qualitative = ingredient("营养测试模糊份量", "适量", "900005", "10", "100", "1", "2", "3")
        val recipe = recipe(line(egg, "鸡蛋", "1", "小勺"), line(dryHerb, "香料", "1", "撮"), line(qualitative, "调料", "1", "适量"))

        val estimate = nutrition.recipe(recipe)

        assertEquals("UNKNOWN", estimate.status)
        assertNull(estimate.kcal)
        assertEquals(listOf("鸡蛋（小勺）", "香料（撮）", "调料（适量）"), estimate.missingIngredients)
    }

    @Test
    fun batchReturnsAnEstimatePerRequestInOrderEvenForRepeatedRecipes() {
        val grain = ingredient("营养测试谷物", "克", "900001", "1", "40", "2", "3", "4")
        val withIngredients = recipe(line(grain, "谷物", "100", "克"))
        val empty = recipe()

        val estimates = nutrition.recipes(listOf(withIngredients to BigDecimal.ONE, empty to null, withIngredients to BigDecimal("0.25")))

        assertEquals(listOf(withIngredients, empty, withIngredients), estimates.map { it.recipeId })
        assertEquals(listOf("ESTIMATED", "UNKNOWN", "ESTIMATED"), estimates.map { it.status })
        assertEquals(listOf(BigDecimal("20.0"), null, BigDecimal("5.0")), estimates.map { it.kcal })
        assertTrue(nutrition.recipes(emptyList()).isEmpty())
    }

    @Test
    fun onlyEstimatesRecipesVisibleInTheCurrentWorkspace() {
        val recipe = recipe()
        WorkspaceRequestContext.install(WorkspaceIdentity(999999L, 999999L))
        try {
            assertThrows(NoSuchElementException::class.java) { nutrition.recipe(recipe) }
        } finally {
            WorkspaceRequestContext.install(null)
        }
    }

    private fun recipe(vararg lines: RecipeIngredientRequest) = kitchen.createRecipe(
        RecipeRequest(name = "营养估算测试菜谱", servings = BigDecimal(2), ingredients = lines.toList()),
    ).id

    private fun line(ingredientId: Long?, name: String, quantity: String, unit: String) =
        RecipeIngredientRequest(ingredientId, name, BigDecimal(quantity), unit)

    private fun ingredient(
        name: String,
        unit: String,
        fdcId: String,
        gramsPerUnit: String,
        kcal: String,
        protein: String,
        fat: String,
        carbs: String,
        approximate: Boolean = false,
    ): Long {
        val id = kitchen.createIngredient(IngredientRequest(name, category = "测试", baseUnit = unit)).id
        nutrition.save(id, NutrientInput("USDA_FDC", fdcId, "fixture", name, unit, BigDecimal(gramsPerUnit),
            BigDecimal(kcal), BigDecimal(protein), BigDecimal(fat), BigDecimal(carbs), approximate))
        return id
    }
}
