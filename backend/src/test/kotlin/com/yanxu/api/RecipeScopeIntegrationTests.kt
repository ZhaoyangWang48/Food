package com.yanxu.api

import com.yanxu.api.menusession.*
import com.yanxu.api.phasefour.AgentCompletion
import com.yanxu.api.phasefour.AgentModel
import com.yanxu.api.phaseone.FeaturedRecipes
import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phaseone.RecipeScope
import com.yanxu.api.phasetwo.*
import com.yanxu.api.foodcatalog.FoodCatalogService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executor

/** Run only with an explicitly isolated datasource; all fixtures roll back with each test. */
@EnabledIfEnvironmentVariable(named = "YANXU_SCOPE_VERIFY", matches = "true")
@SpringBootTest(properties = [
    "spring.datasource.url=\${YANXU_SCOPE_TEST_URL:jdbc:mysql://127.0.0.1:1/not_authorized}",
    "spring.datasource.username=\${YANXU_SCOPE_TEST_USERNAME:yanxu_scope_verify}",
    "spring.datasource.password=\${YANXU_SCOPE_TEST_PASSWORD:not_authorized}",
])
@Transactional
class RecipeScopeIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val meals: MealService, private val planning: MenuPlanningTools,
    private val catalog: PhaseOneController, private val json: JsonMapper, private val foodCatalog: FoodCatalogService,
) {
    private class FakeModel(var answer: String = "{}", private val enabled: Boolean = false) : AgentModel {
        var calls = 0
        override fun available() = enabled
        override fun complete(system: String, user: String): String { calls++; return answer }
        override fun completeWithUsage(system: String, user: String) = AgentCompletion(complete(system, user), 12, 9)
    }
    private fun service(model: FakeModel = FakeModel()) = MenuPlanningService(jdbc, meals, planning, model, AgentUsageBudget(jdbc, 100), json, foodCatalog, Executor { it.run() })
    private fun key() = UUID.randomUUID().toString()
    private fun meal() = meals.createMeal(MealInput("范围验收 ${key().take(8)}", "周末家宴",
        guests = listOf(GuestInput("范围测试来宾", "成人")), restrictionsConfirmed = true))
    private fun recipe(): Long {
        val name = "范围外自建菜 ${key()}"
        jdbc.update("INSERT INTO ingredients(name,category,base_unit) VALUES(?,'蔬果','克')", name)
        val ingredient = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, name)!!
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin) VALUES(?,'热菜','家常菜','清淡','初级',1,'USABLE','USER')", name)
        val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,1,'克',FALSE)", id, ingredient, name)
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,1,'核对食材并完成',30,TRUE,'')", id)
        return id
    }
    private fun next(s: MenuPlanningService, v: MenuSessionView, action: String = "ANSWER", answer: MenuAnswersInput? = null,
                     recipe: Long? = null, replacement: Long? = null, scope: RecipeScope? = null, ai: Boolean = false) =
        s.turn(v.mealId, v.id, MenuTurnInput(key(), v.version, action, answer, recipeId = recipe, replacementRecipeId = replacement, useAi = ai, recipeScope = scope))
    private fun anchors(s: MenuPlanningService, start: MenuSessionView): MenuSessionView = next(s, next(s, start))
    private fun catalogKey(id: Long): String? = jdbc.queryForObject("SELECT catalog_key FROM recipes WHERE id=?", String::class.java, id)
    private fun assertFeaturedCandidates(v: MenuSessionView) {
        assertEquals(RecipeScope.FEATURED, v.recipeScope)
        assertTrue(v.candidates.all { FeaturedRecipes.includes(RecipeScope.FEATURED, catalogKey(it.recipeId)) })
    }
    private fun signature(v: MenuSessionView) = v.items.associate { it.recipeId to (it.servings.stripTrailingZeros() to it.locked) }
    private fun dispatch(block: () -> Unit) {
        val previous = TransactionSynchronizationManager.getSynchronizations().toSet()
        block()
        TransactionSynchronizationManager.getSynchronizations().filter { it !in previous }.forEach { it.afterCommit() }
    }
    private fun sha(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private data class LegacyCreate(val operationKey: String, val expectedMealVersion: Long)
    private data class LegacyTurn(val operationKey: String, val expectedSessionVersion: Long, val action: String,
        val answer: MenuAnswersInput? = null, val recipeId: Long? = null, val replacementRecipeId: Long? = null,
        val servings: BigDecimal? = null, val locked: Boolean? = null, val text: String? = null, val useAi: Boolean = false)

    @Test fun omittedScopeAndLegacyJsonAndHistoricalIdempotencyHashesRemainAllCompatible() {
        val service = service(); val meal = meal()
        val create = json.readValue("""{"operationKey":"${key()}","expectedMealVersion":${meal.version}}""", CreateMenuSessionInput::class.java)
        assertEquals(RecipeScope.ALL, create.recipeScope)
        var view = service.create(meal.id, create)
        assertEquals(RecipeScope.ALL, view.recipeScope)
        assertEquals("ALL", jdbc.queryForObject("SELECT recipe_scope FROM menu_planning_sessions WHERE id=?", String::class.java, view.id))
        assertEquals("""{"operationKey":"${create.operationKey}","expectedMealVersion":${create.expectedMealVersion}}""",
            json.writeValueAsString(LegacyCreate(create.operationKey, create.expectedMealVersion)))
        jdbc.update("UPDATE menu_planning_sessions SET create_input_hash=?,state_json=JSON_REMOVE(state_json,'$.recipeScope') WHERE id=?",
            sha(json.writeValueAsString(LegacyCreate(create.operationKey, create.expectedMealVersion))), view.id)
        assertEquals(0, jdbc.queryForObject("SELECT JSON_CONTAINS_PATH(state_json,'one','$.recipeScope') FROM menu_planning_sessions WHERE id=?", Int::class.java, view.id))
        assertEquals(view.id, service.create(meal.id, create.copy(recipeScope = RecipeScope.ALL)).id)
        assertThrows(Conflict::class.java) { service.create(meal.id, create.copy(recipeScope = RecipeScope.FEATURED)) }
        val input = MenuTurnInput(key(), view.version, "ANSWER")
        view = service.turn(meal.id, view.id, input)
        assertEquals("""{"operationKey":"${input.operationKey}","expectedSessionVersion":${input.expectedSessionVersion},"action":"ANSWER","answer":null,"recipeId":null,"replacementRecipeId":null,"servings":null,"locked":null,"text":null,"useAi":false}""",
            json.writeValueAsString(LegacyTurn(input.operationKey, input.expectedSessionVersion, input.action)))
        jdbc.update("UPDATE menu_planning_operations SET input_hash=?,response_json=JSON_REMOVE(response_json,'$.recipeScope') WHERE session_id=? AND operation_key=?",
            sha("TURN:" + json.writeValueAsString(LegacyTurn(input.operationKey, input.expectedSessionVersion, input.action))), view.id, input.operationKey)
        val replayed = service.turn(meal.id, view.id, input)
        assertEquals(view.version, replayed.version)
        assertEquals(RecipeScope.ALL, replayed.recipeScope)
        assertEquals(RecipeScope.ALL, service.get(meal.id, view.id).recipeScope)
    }

    @Test fun switchingScopeKeepsLockedAndUnlockedHistoricalSelectionsAndRejectsNewOutsideCandidates() {
        val service = service(); val locked = recipe(); val unlocked = recipe(); val outside = recipe()
        val made = meal()
        val formal = meals.saveMenu(made.id, MenuInput(made.version, listOf(MenuItemInput(locked, BigDecimal("3.5"), true), MenuItemInput(unlocked, BigDecimal("1.25"), false))))
        var view = anchors(service, service.create(formal.id, CreateMenuSessionInput(key(), formal.version)))
        val before = signature(view)
        val switch = MenuTurnInput(key(), view.version, "SET_RECIPE_SCOPE", recipeScope = RecipeScope.FEATURED)
        view = service.turn(formal.id, view.id, switch)
        assertEquals(before, signature(view)); assertFeaturedCandidates(view)
        assertEquals("FEATURED", jdbc.queryForObject("SELECT recipe_scope FROM menu_planning_sessions WHERE id=?", String::class.java, view.id))
        assertEquals(view.version, service.turn(formal.id, view.id, switch).version)
        assertThrows(Conflict::class.java) { service.turn(formal.id, view.id, switch.copy(recipeScope = RecipeScope.ALL)) }
        assertThrows(IllegalArgumentException::class.java) { next(service, view, "SELECT_ANCHOR", recipe = outside) }
        assertThrows(IllegalArgumentException::class.java) { next(service, view, "REPLACE", recipe = unlocked, replacement = outside) }
        view = next(service, view)
        before.forEach { (id, saved) -> assertEquals(saved, signature(view).getValue(id)) }
        val currentMeal = meals.getMeal(formal.id)
        meals.editMeal(formal.id, EditMealInput(currentMeal.version, currentMeal.title, "生日", guests = listOf(GuestInput("新参与者", "成人")), restrictionsConfirmed = true))
        view = next(service, view, "REBASE")
        assertFeaturedCandidates(view)
        before.forEach { (id, saved) -> assertEquals(saved, signature(view).getValue(id)) }
        assertEquals(RecipeScope.FEATURED, service.latest(formal.id).recipeScope)
        assertEquals(formal.items.map { it.recipeId }, meals.getMeal(formal.id).items.map { it.recipeId })
    }

    @Test fun featuredRulesExplainShortageWithoutExpandingScopeAndRespectMissingOven() {
        jdbc.update("UPDATE kitchen_configs SET ovens=0,version=version+1")
        val service = service(); val meal = meal(); val outside = recipe()
        var view = anchors(service, service.create(meal.id, CreateMenuSessionInput(key(), meal.version, RecipeScope.FEATURED)))
        view = next(service, view, answer = MenuAnswersInput(targetDishCount = 12))
        assertFeaturedCandidates(view)
        assertTrue(view.items.isNotEmpty()); assertTrue(view.items.size < 12)
        assertFalse(view.items.any { it.recipeId == outside })
        assertTrue(view.items.all { FeaturedRecipes.includes(RecipeScope.FEATURED, catalogKey(it.recipeId)) })
        assertFalse(view.candidates.any { catalogKey(it.recipeId) == "recipe.roasted_pumpkin" })
        assertFalse(view.items.any { catalogKey(it.recipeId) == "recipe.roasted_pumpkin" })
        val explanation = (listOfNotNull(view.message) + view.review.warnings).joinToString("；")
        assertTrue(explanation.contains("精选"), explanation)
        assertTrue(explanation.contains("不足") || explanation.contains("仅") || explanation.contains("扩"), explanation)
    }

    @Test fun renamedNewVersionOfFeaturedFamilyRemainsCandidateAndSameNameCustomDoesNot() {
        val root = jdbc.queryForObject("SELECT id FROM recipes WHERE catalog_key='recipe.tomato_egg' AND parent_recipe_id IS NULL", Long::class.java)!!
        val name = "改名后的精选 ${key()}"
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin,parent_recipe_id,version_number,catalog_key,asset_key) SELECT ?,category,cuisine,flavor_tags,difficulty,servings,'USABLE',catalog_origin,id,version_number+1,catalog_key,asset_key FROM recipes WHERE id=?", name, root)
        val latest = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) SELECT ?,ingredient_id,display_name,quantity,unit,optional_item FROM recipe_ingredients WHERE recipe_id=?", latest, root)
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders) SELECT ?,step_order,instruction_text,duration_seconds,active_cook,equipment_type,depends_on_orders FROM recipe_steps WHERE recipe_id=?", latest, root)
        val custom = recipe(); jdbc.update("UPDATE recipes SET name='番茄炒蛋' WHERE id=?", custom)
        assertTrue(catalog.listRecipes(RecipeScope.FEATURED).any { it.id == latest })
        assertFalse(catalog.listRecipes(RecipeScope.FEATURED).any { it.id == root || it.id == custom })
        assertTrue(catalog.listRecipes().any { it.id == custom })
        val meal = meal(); val service = service()
        val view = service.create(meal.id, CreateMenuSessionInput(key(), meal.version, RecipeScope.FEATURED))
        assertTrue(view.candidates.any { it.recipeId == latest })
        assertFalse(view.candidates.any { it.recipeId == root || it.recipeId == custom })
        assertFeaturedCandidates(view)
    }

    @Test fun aiCannotIntroduceNewOutsideRecipeButCanKeepExistingOutsideRecipeWithoutChangingItsLock() {
        val outside = recipe(); val injected = recipe(); val meal = meal()
        val formal = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(outside, BigDecimal("1.25"), false))))
        val fake = FakeModel(enabled = true); val service = service(fake)
        var view = service.create(formal.id, CreateMenuSessionInput(key(), formal.version, RecipeScope.FEATURED))
        view = next(service, anchors(service, view))
        val before = signature(view)
        fake.answer = """{"recommendations":[{"recipeId":$injected,"servings":2,"reason":"范围外新菜"}],"summary":"不可采用"}"""
        dispatch { view = next(service, view, ai = true) }
        view = service.get(formal.id, view.id)
        assertEquals("FAILED", view.runStatus); assertEquals(2, fake.calls)
        assertEquals(before, signature(view))
        fake.answer = """{"recommendations":[{"recipeId":$outside,"servings":1.25,"reason":"保留历史自建菜"}],"summary":"保持已有范围外菜品"}"""
        dispatch { view = next(service, view, ai = true) }
        view = service.get(formal.id, view.id)
        assertEquals("READY", view.runStatus); assertEquals(3, fake.calls)
        assertEquals(BigDecimal("1.25"), view.items.single().servings)
        assertFalse(view.items.single().locked)
        assertFeaturedCandidates(view)
    }

    @Test fun scopeCanOnlyChangeThroughAnExplicitTurn() {
        val meal = meal(); val service = service(); val view = service.create(meal.id, CreateMenuSessionInput(key(), meal.version))
        assertThrows(IllegalArgumentException::class.java) { next(service, view, "SET_RECIPE_SCOPE") }
        assertThrows(IllegalArgumentException::class.java) { next(service, view, scope = RecipeScope.FEATURED) }
        assertEquals(view.version, service.get(meal.id, view.id).version)
        assertEquals(RecipeScope.ALL, service.get(meal.id, view.id).recipeScope)
    }

    @Test fun archivedHistoricalSelectionRemainsVisibleWithItsLockAndPortionButCannotBeApplied() {
        val historical = recipe(); val made = meal(); val service = service()
        val formal = meals.saveMenu(made.id, MenuInput(made.version, listOf(MenuItemInput(historical, BigDecimal("2.75"), true))))
        var view = service.create(formal.id, CreateMenuSessionInput(key(), formal.version))
        val original = signature(view)
        jdbc.update("UPDATE recipes SET status='ARCHIVED',record_version=record_version+1 WHERE id=?", historical)
        view = next(service, view, "SET_RECIPE_SCOPE", scope = RecipeScope.FEATURED)
        assertEquals(original, signature(view))
        assertTrue(view.items.any { it.recipeId == historical })
        assertFalse(view.candidates.any { it.recipeId == historical })
        assertFalse(view.review.canApply)
        assertTrue(view.review.blockers.any { it.contains("归档") || it.contains("未发布") }, view.review.blockers.toString())
        view = next(service, view, "REBASE")
        assertEquals(original, signature(view))
        assertTrue(view.items.single().locked)
        assertEquals(0, BigDecimal("2.75").compareTo(view.items.single().servings))
        assertFalse(view.candidates.any { it.recipeId == historical })
        assertTrue(view.review.blockers.any { it.contains("归档") || it.contains("未发布") }, view.review.blockers.toString())
        view = next(service, view) // CONSTRAINTS -> ANCHORS
        view = next(service, view) // Build the rule proposal while retaining the historical selection.
        view = next(service, view, "REVIEW")
        assertFalse(view.review.canApply)
        assertTrue(view.items.any { it.recipeId == historical && it.locked && it.servings.compareTo(BigDecimal("2.75")) == 0 })
        assertThrows(IllegalArgumentException::class.java) {
            service.apply(formal.id, view.id, ApplyMenuSessionInput(key(), view.version, view.mealVersion))
        }
        assertEquals(listOf(historical), meals.getMeal(formal.id).items.map { it.recipeId })
    }
}
