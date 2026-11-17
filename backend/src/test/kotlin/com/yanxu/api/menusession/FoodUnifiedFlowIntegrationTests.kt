package com.yanxu.api.menusession

import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodCatalogCuration
import com.yanxu.api.foodcatalog.FoodLabelInput
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.phasetwo.*
import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phasethree.CookingService
import com.yanxu.api.phasethree.ProposeScheduleInput
import com.yanxu.api.phasethree.AdoptScheduleInput
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(properties = ["yanxu.food-catalog.enforce=true"])
@Transactional
class FoodUnifiedFlowIntegrationTests @Autowired constructor(private val jdbc: JdbcTemplate, private val meals: MealService,
    private val catalog: FoodCatalogService, private val restrictions: RestrictionEvaluator, private val planning: MenuPlanningTools,
    private val recipesApi: PhaseOneController, private val curation: FoodCatalogCuration, private val cooking: CookingService,
    private val transactions: PlatformTransactionManager) {
    private fun recipe(ingredientIds: List<Long>): Long {
        val name = "核对流程-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin) VALUES(?,'热菜','家常菜','','初级',2,'USABLE','USER')", name)
        val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        ingredientIds.forEach { ingredient ->
            val label = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, ingredient)!!
            val unit = jdbc.queryForObject("SELECT base_unit FROM ingredients WHERE id=?", String::class.java, ingredient)!!
            jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,1,?,FALSE)", id, ingredient, label, unit)
        }
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,1,'准备食材',60,TRUE,'')", id)
        return id
    }

    @Test fun missingRestrictionsRemainUnknownButDoNotBlockConfirmation() {
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val dish = recipe(listOf(requireNotNull(tomato.ingredientId)))
        val meal = meals.createMeal(MealInput("未填写测试-${UUID.randomUUID()}", "家常便饭", guests = listOf(GuestInput("测试", "成人"))))
        val selected = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(dish, BigDecimal.ONE))))
        assertTrue(selected.unresolvedRestrictions.isEmpty())
        assertEquals("UNSPECIFIED", selected.participants.single().allergySelection?.state)
        assertEquals("UNSPECIFIED", selected.participants.single().dietarySelection?.state)
        assertTrue(selected.capabilities.canConfirmMenu)
        assertDoesNotThrow { meals.confirmMenu(meal.id) }
    }

    @Test fun unknownProductBlocksOnlyAffectedRecipeAndCanBeResolvedForThisMeal() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val oil = catalog.search("食用油", "INGREDIENT", 0, 30).items.single { it.name == "食用油" }
        val soy = catalog.search("生抽", "INGREDIENT", 0, 30).items.single { it.name == "生抽" }
        val shrimpFood = catalog.search("虾仁", "INGREDIENT", 0, 30).items.single { it.name == "虾仁" }
        val safeCandidate = recipe(listOf(requireNotNull(tomato.ingredientId), requireNotNull(oil.ingredientId)))
        val unknownCandidate = recipe(listOf(requireNotNull(soy.ingredientId)))
        val conflictCandidate = recipe(listOf(requireNotNull(shrimpFood.ingredientId)))
        val person = GuestInput("测试客人", "成人", allergies = listOf("虾"), dietaryRestrictions = listOf("无"),
            allergySelection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id)), dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        val meal = meals.createMeal(MealInput("核对测试-${UUID.randomUUID()}", "家常便饭", guests = listOf(person)))
        val evaluation = restrictions.evaluate(listOf(safeCandidate, unknownCandidate, conflictCandidate), meal.participants, meal.id)
        assertTrue(evaluation.conflicts.any { it.recipeId == conflictCandidate && it.matchedIngredient == "虾仁" })
        val conflictPath = evaluation.conflicts.single { it.recipeId == conflictCandidate }.evidencePath
        assertEquals(listOf("DERIVED_FROM"), conflictPath.map { it.type })
        val conflictCare = planning.care(MenuSessionState(items = listOf(MenuDraftItem(conflictCandidate, BigDecimal.ONE))), meal, null)
        assertEquals(conflictPath, conflictCare.issues.single { it.recipeId == conflictCandidate && it.status == "CONFLICT" }.evidencePath)
        assertTrue(evaluation.unresolvedDetails.any { it.recipeId == safeCandidate && it.matchedIngredient == "食用油" && it.ingredientId == oil.ingredientId })
        val care = planning.care(MenuSessionState(items = listOf(MenuDraftItem(safeCandidate, BigDecimal.ONE))), meal, null)
        assertTrue(care.issues.any { it.recipeId == safeCandidate && it.ingredientId == oil.ingredientId && it.status == "UNRESOLVED" })
        val selected = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(safeCandidate, BigDecimal.ONE))))
        assertFalse(selected.capabilities.canConfirmMenu)
        assertThrows(IllegalArgumentException::class.java) { meals.confirmMenu(meal.id) }
        val label = FoodLabelInput(requireNotNull(oil.ingredientId), "测试商品", "实物标签", "番茄", "COMPLETE", true, listOf(tomato.id))
        val saved = meals.saveFoodLabel(meal.id, SaveMealFoodLabelInput(selected.version, UUID.randomUUID().toString(), label))
        val updated = meals.getMeal(meal.id)
        assertEquals(saved.mealVersion, updated.version)
        assertTrue(updated.capabilities.canConfirmMenu)
        val state = planning.recompute(MenuSessionState(items = listOf(MenuDraftItem(safeCandidate, BigDecimal.ONE))), updated)
        assertTrue(state.review.blockers.none { it.contains("生抽") }, "其他候选菜的未知成分不能阻断当前菜单")
        assertTrue(planning.context(state, updated).unknownIds.contains(unknownCandidate))
        assertDoesNotThrow { meals.confirmMenu(meal.id) }
    }

    @Test fun emptyRosterCannotConfirmAndRemovedOldDishDoesNotBlockNewDraft() {
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val soy = catalog.search("生抽", "INGREDIENT", 0, 30).items.single { it.name == "生抽" }
        val clean = recipe(listOf(requireNotNull(tomato.ingredientId)))
        val unknown = recipe(listOf(requireNotNull(soy.ingredientId)))
        val noPeople = meals.createMeal(MealInput("空人员-${UUID.randomUUID()}", "家常便饭"))
        meals.saveMenu(noPeople.id, MenuInput(noPeople.version, listOf(MenuItemInput(clean, BigDecimal.ONE))))
        assertFalse(meals.getMeal(noPeople.id).capabilities.canConfirmMenu)
        assertThrows(IllegalArgumentException::class.java) { meals.confirmMenu(noPeople.id) }

        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val person = GuestInput("测试", "成人", listOf("虾"), listOf("无"),
            allergySelection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id)), dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        val meal = meals.createMeal(MealInput("更换测试-${UUID.randomUUID()}", "家常便饭", guests = listOf(person)))
        val withOldDish = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(unknown, BigDecimal.ONE))))
        assertTrue(withOldDish.unresolvedRestrictionDetails.any { it.recipeId == unknown })
        val newDraft = planning.recompute(MenuSessionState(items = listOf(MenuDraftItem(clean, BigDecimal.ONE))), withOldDish)
        assertTrue(newDraft.review.blockers.none { it.contains("生抽") })
    }

    @Test fun mismatchedRecipeIdentityCannotBecomeAClearResultOrBePublished() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val dish = recipe(listOf(requireNotNull(tomato.ingredientId)))
        jdbc.update("UPDATE recipe_ingredients SET display_name='虾仁' WHERE recipe_id=?", dish)
        val person = ParticipantView("测试", "成人", listOf("虾"), listOf("无"), participantKey = UUID.randomUUID().toString(),
            allergySelection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id)), dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        val result = restrictions.evaluate(listOf(dish), listOf(person))
        assertTrue(result.unresolvedDetails.any { it.recipeId == dish && it.issueType == "IDENTITY" })
        val noRestrictions = ParticipantView("测试", "成人", listOf("无"), listOf("无"),
            allergySelection = FoodRequirementSelection("EXPLICIT_NONE"), dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        assertTrue(restrictions.evaluate(listOf(dish), listOf(noRestrictions)).unresolvedDetails.any { it.issueType == "IDENTITY" })
        val emptyDish = recipe(emptyList())
        assertTrue(restrictions.evaluate(listOf(emptyDish), listOf(noRestrictions)).unresolvedDetails.any { it.issueType == "RECIPE_DATA" })
        jdbc.update("UPDATE recipes SET status='DRAFT' WHERE id=?", dish)
        assertThrows(IllegalArgumentException::class.java) { recipesApi.publishRecipe(dish) }
    }

    @Test fun explicitlyUnusedOptionalIngredientIsExcludedFromReviewAndShopping() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val shrimpMeat = catalog.search("虾仁", "INGREDIENT", 0, 30).items.single { it.name == "虾仁" }
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val dish = recipe(listOf(requireNotNull(tomato.ingredientId), requireNotNull(shrimpMeat.ingredientId)))
        jdbc.update("UPDATE recipe_ingredients SET optional_item=TRUE,used_in_recipe=FALSE WHERE recipe_id=? AND ingredient_id=?", dish, shrimpMeat.ingredientId)
        val person = GuestInput("测试", "成人", listOf("虾"), listOf("无"),
            allergySelection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id)), dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        val meal = meals.createMeal(MealInput("可选食材-${UUID.randomUUID()}", "家常便饭", guests = listOf(person)))
        val saved = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(dish, BigDecimal.ONE))))
        assertTrue(saved.menuConflicts.isEmpty())
        val shopping = meals.confirmMenu(meal.id)
        assertTrue(shopping.lines.none { it.ingredientId == shrimpMeat.ingredientId })
        val next = recipesApi.newVersion(dish)
        assertFalse(next.ingredients.single { it.ingredientId == shrimpMeat.ingredientId }.usedInRecipe)
        assertTrue(next.ingredients.single { it.ingredientId == tomato.ingredientId }.usedInRecipe)
    }

    @Test fun batchPurchaseRechecksChangedCatalogBeforeWritingInventory() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val dish = recipe(listOf(requireNotNull(tomato.ingredientId)))
        val person = GuestInput("测试", "成人", listOf("虾"), listOf("无"),
            allergySelection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id)), dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        val meal = meals.createMeal(MealInput("批量采购-${UUID.randomUUID()}", "家常便饭", guests = listOf(person)))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(dish, BigDecimal.ONE))))
        val shopping = meals.confirmMenu(meal.id)
        assertNotNull(shopping.batchId)
        curation.reviewComposition(tomato.id, "UNKNOWN", "UNKNOWN", "测试目录变化", "测试审核人")
        val request = PurchaseCompleteInput(shopping.batchId!!, UUID.randomUUID().toString(), shopping.lines.map { PurchaseLineInput(it.id, true, it.requestedQuantity) })
        assertThrows(IllegalArgumentException::class.java) { meals.completePurchase(meal.id, request) }
        assertEquals("OPEN", jdbc.queryForObject("SELECT status FROM purchase_batches WHERE id=?", String::class.java, shopping.batchId))
    }

    @Test fun cookingPreservesReviewEvidenceAndOldHistoryIsNotReinterpreted() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val dish = recipe(listOf(requireNotNull(tomato.ingredientId)))
        val person = GuestInput("测试", "成人", listOf("虾"), listOf("无"),
            allergySelection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id)), dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        val meal = meals.createMeal(MealInput("历史核对-${UUID.randomUUID()}", "家常便饭", guests = listOf(person)))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(dish, BigDecimal.ONE))))
        val shopping = meals.confirmMenu(meal.id)
        meals.completePurchase(meal.id, PurchaseCompleteInput(shopping.batchId!!, UUID.randomUUID().toString(), shopping.lines.map { PurchaseLineInput(it.id, true, it.requestedQuantity) }))
        val ready = meals.getMeal(meal.id)
        val plan = cooking.propose(meal.id, ProposeScheduleInput(ready.version, "SPEED"))
        cooking.adopt(meal.id, plan.planId!!, AdoptScheduleInput(plan.mealVersion))
        assertEquals("COOKING", meals.startCooking(meal.id, StartCookingInput(UUID.randomUUID().toString())).status)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM meal_food_review_snapshots WHERE meal_id=?", Int::class.java, meal.id))
        curation.reviewComposition(tomato.id, "UNKNOWN", "UNKNOWN", "测试事后更改", "测试审核人")
        assertTrue(meals.getMeal(meal.id).unresolvedRestrictions.isEmpty())
        jdbc.update("UPDATE meals SET status='COMPLETED' WHERE id=?", meal.id)
        assertTrue(meals.getMeal(meal.id).unresolvedRestrictions.isEmpty())
        val old = meals.createMeal(MealInput("旧历史-${UUID.randomUUID()}", "家常便饭", guests = listOf(person)))
        jdbc.update("UPDATE meals SET status='COMPLETED' WHERE id=?", old.id)
        assertEquals(listOf("历史核对依据未记录"), meals.getMeal(old.id).unresolvedRestrictions)
    }

    @Test fun catalogCannotChangeWhileAReviewTransactionHoldsItsVersion() {
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val locked = CountDownLatch(1); val release = CountDownLatch(1); val attempting = CountDownLatch(1); val finished = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val reviewer = pool.submit {
                TransactionTemplate(transactions).executeWithoutResult {
                    catalog.lockRelease(); locked.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
            assertTrue(locked.await(10, TimeUnit.SECONDS))
            val editor = pool.submit {
                TransactionTemplate(transactions).executeWithoutResult { status ->
                    attempting.countDown()
                    curation.reviewComposition(tomato.id, "UNKNOWN", "UNKNOWN", "并发测试", "测试审核人")
                    status.setRollbackOnly()
                }
                finished.countDown()
            }
            assertTrue(attempting.await(10, TimeUnit.SECONDS))
            assertFalse(finished.await(500, TimeUnit.MILLISECONDS), "核对事务期间目录审核必须等待")
            release.countDown()
            reviewer.get(10, TimeUnit.SECONDS); editor.get(10, TimeUnit.SECONDS)
            assertEquals(0L, finished.count)
        } finally { release.countDown(); pool.shutdownNow() }
    }
}
