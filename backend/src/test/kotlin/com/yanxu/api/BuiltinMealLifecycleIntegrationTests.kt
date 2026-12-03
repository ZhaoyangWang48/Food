package com.yanxu.api

import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasefive.MealJournalService
import com.yanxu.api.phasefive.MealTicketService
import com.yanxu.api.phasefive.TicketInput
import com.yanxu.api.phasefive.TicketOptions
import com.yanxu.api.phasefour.NutritionService
import com.yanxu.api.phaseone.KitchenRequest
import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phaseone.RecipeResponse
import com.yanxu.api.phasethree.*
import com.yanxu.api.phasetwo.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@Transactional
class BuiltinMealLifecycleIntegrationTests @Autowired constructor(
    private val catalog: PhaseOneController, private val meals: MealService, private val cooking: CookingService,
    private val rehearsal: RehearsalService, private val nutrition: NutritionService, private val journals: MealJournalService,
    private val tickets: MealTicketService, private val accounts: OperationsAccounts, private val workspaces: PersonalWorkspaces,
    private val jdbc: JdbcTemplate, private val json: JsonMapper,
) {
    private fun key() = UUID.randomUUID().toString()
    private val root = Path.of("..").toAbsolutePath().normalize()
    private val assets by lazy { json.readTree(root.resolve("shared/pixel-assets-v1.json").toFile()).path("assets").toList() }
    private val artworkPaths by lazy { assets.associate { asset ->
        val key = asset.path("assetKey").asString()
        key to root.resolve("android/app/src/main/assets").resolve(asset.get("androidPath")?.asString() ?: "pixel_v1/$key.png")
    } }

    @Test
    fun publishedFoodBindingsIncludeArtNutritionAndBudgetUnitsForEveryStandardIngredient() {
        val published = jdbc.queryForList("""SELECT i.name,i.asset_key FROM ingredients i
            JOIN food_concepts f ON f.ingredient_id=i.id AND f.concept_type='INGREDIENT' AND f.status='PUBLISHED'
            JOIN ingredient_nutrition n ON n.ingredient_id=i.id
            JOIN ingredient_budget_prices p ON p.ingredient_id=i.id AND p.base_unit=i.base_unit AND p.unit_price>0""")
            .associate { it["name"] to it["asset_key"] }
        for (asset in assets.filter { it.path("binding").has("standardIngredientName") }) {
            val name = asset.path("binding").path("standardIngredientName").asString()
            val key = asset.path("assetKey").asString()
            assertEquals(key, published[name], name)
            assertTrue(Files.size(artworkPaths.getValue(key)) > 0, name)
        }
        val invalidExamples = jdbc.queryForList("""SELECT e.id FROM profile_catalog_examples e
            LEFT JOIN profile_catalog_example_foods f ON f.example_id=e.id
            LEFT JOIN food_concepts c ON c.id=f.concept_id
            GROUP BY e.id HAVING COUNT(c.id)=0 OR COUNT(c.id)<>COUNT(CASE WHEN c.status='PUBLISHED' THEN 1 END)""", String::class.java)
        assertTrue(invalidExamples.isEmpty(), invalidExamples.toString())
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM profile_catalog_examples", Int::class.java)!! >= 6)
    }

    @Test
    fun eachPublishedBuiltinCanBePurchasedRehearsedCookedAndExported() {
        val account = accounts.register("catalog-" + key().take(12), "catalog-test-meal")
        WorkspaceRequestContext.install(workspaces.requireWorkspace(account.token))
        try {
            catalog.createKitchen(KitchenRequest("家常厨房", 2, 2, 1, 1, 1))
            val recipes = catalog.listRecipes().filter { it.catalogOrigin == "BUILTIN" }
            val dishKeys = assets.mapNotNull { it.path("binding").get("catalogKey")?.asString() }.toSet()
            assertTrue(dishKeys.isNotEmpty())
            assertEquals(dishKeys, recipes.map { it.catalogKey }.toSet())
            recipes.forEach(::verifyMeal)
        } finally {
            WorkspaceRequestContext.install(null)
        }
    }

    private fun verifyMeal(recipe: RecipeResponse) {
        val name = recipe.name
        assertTrue(Files.size(artworkPaths.getValue(requireNotNull(recipe.assetKey))) > 0, name)
        assertTrue(recipe.ingredients.isNotEmpty() && recipe.ingredients.all { it.ingredientId != null }, name)
        val none = FoodRequirementSelection("EXPLICIT_NONE")
        val guest = GuestInput("家人", "成人", allergySelection = none, dietarySelection = none)
        val meal = meals.createMeal(MealInput(name, "家常便饭", guests = listOf(guest)))
        val menu = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipe.id, recipe.servings))))
        assertTrue(menu.menuConflicts.isEmpty() && menu.unresolvedRestrictions.isEmpty(), name)
        val shopping = meals.confirmMenu(meal.id)
        assertEquals(0, shopping.unpricedCount, name)
        for (line in shopping.lines) {
            assertNotNull(line.estimatedUnitPrice, line.ingredientName)
            meals.setPurchased(meal.id, line.id, SetPurchasedInput(true, line.suggestedPurchaseQuantity,
                expectedVersion = line.version, operationKey = key()))
        }

        val ready = meals.getMeal(meal.id)
        assertEquals("READY", ready.status, name)
        val plan = cooking.propose(meal.id, ProposeScheduleInput(ready.version, "SIMPLE"))
        val planId = requireNotNull(plan.planId) { name }
        val adopted = cooking.adopt(meal.id, planId, AdoptScheduleInput(plan.mealVersion))
        val snapshot = rehearsal.snapshot(meal.id, planId)
        assertEquals(recipe.steps.size, snapshot.tasks.size, name)
        assertEquals(recipe.id, snapshot.dishes.single().recipeId, name)
        var progress = cooking.startCooking(meal.id, CookingStartInput(key(), adopted.mealVersion)).schedule
        var actions = 0
        while (progress.completedTaskCount < snapshot.tasks.size) {
            assertTrue(++actions <= snapshot.tasks.size * 2, name)
            val next = requireNotNull(progress.currentAction) { name }
            assertTrue(next.canExecute, "$name · ${progress.blockedReason}")
            val task = next.task
            progress = if (task.state == "RUNNING") {
                cooking.advance(meal.id, CookingAdvanceInput(key(), progress.mealVersion, task.id, task.version)).schedule
            } else cooking.startTask(meal.id, task.id, TaskActionInput(task.version, key(), progress.mealVersion))
        }
        assertEquals("COMPLETED", meals.getMeal(meal.id).status, name)
        assertEquals("ESTIMATED", nutrition.recipe(recipe.id).status, name)
        val journal = journals.get(meal.id)
        assertEquals(recipe.assetKey, journal.dishes.single().assetKey, name)
        assertFalse(journal.nutrition.partial, name)
        assertNotNull(journal.nutrition.kcal, name)
        val source = tickets.source(meal.id)
        assertEquals(recipe.assetKey, source.dishes.single().assetKey, name)
        val options = TicketOptions(source.people.map { it.key }, emptyList(), source.dishes.map { it.id },
            LocalDate.now().toString(), stamp = "家常好味")
        assertEquals(options, tickets.save(meal.id, TicketInput(0, key(), options)).document.options)
    }
}
