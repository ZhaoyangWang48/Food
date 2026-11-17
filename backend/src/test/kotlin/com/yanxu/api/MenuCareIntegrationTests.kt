package com.yanxu.api

import com.yanxu.api.menusession.*
import com.yanxu.api.phasefour.AgentModel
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
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Executor

/** Explicit isolated datasource only; fixtures and operations roll back. No external AI. */
@EnabledIfEnvironmentVariable(named = "YANXU_CARE_VERIFY", matches = "true")
@SpringBootTest(properties = [
    "spring.datasource.url=\${YANXU_CARE_TEST_URL:jdbc:mysql://127.0.0.1:1/not_authorized}",
    "spring.datasource.username=\${YANXU_CARE_TEST_USERNAME:yanxu_s6_test}",
    "spring.datasource.password=\${YANXU_CARE_TEST_PASSWORD:not_authorized}",
])
@Transactional
class MenuCareIntegrationTests @Autowired constructor(private val jdbc: JdbcTemplate, private val meals: MealService,
    private val planning: MenuPlanningTools, private val json: JsonMapper, private val foodCatalog: FoodCatalogService) {
    private val model = object : AgentModel {
        override fun available() = false
        override fun complete(system: String, user: String): String = error("Care must never call AI")
    }
    private fun service() = MenuPlanningService(jdbc, meals, planning, model, AgentUsageBudget(jdbc, 0), json, foodCatalog, Executor { it.run() })
    private fun key() = UUID.randomUUID().toString()
    private fun meal(people: List<GuestInput> = listOf(GuestInput("客人", "成人", listOf("无"), listOf("无")))) =
        meals.createMeal(MealInput("照顾测试 ${key()}", "周末家宴", guests = people, restrictionsConfirmed = true))
    private fun recipe(ingredient: Long? = null, family: Long? = null, category: String = "热菜"): Long {
        val name = "care-${key()}"
        val ing = ingredient ?: run {
            jdbc.update("INSERT INTO ingredients(name,category,base_unit) VALUES(?,'蔬果','克')", name)
            jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, name)!!
        }
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin,parent_recipe_id) VALUES(?,?,'家常菜','清淡','初级',1,'USABLE','USER',?)", name, category, family)
        val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        val ingName = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, ing)!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,1,'克',FALSE)", id, ing, ingName)
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,1,'测试制作',30,TRUE,'')", id)
        return id
    }
    private fun ingredient(name: String) = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=? LIMIT 1", Long::class.java, name)!!
    private fun draft(s: MenuPlanningService, meal: MealView, items: List<MenuDraftItem>, scope: RecipeScope = RecipeScope.ALL): MenuSessionView {
        val view = s.create(meal.id, CreateMenuSessionInput(key(), meal.version, scope))
        val state = json.readValue(jdbc.queryForObject("SELECT state_json FROM menu_planning_sessions WHERE id=?", String::class.java, view.id), MenuSessionState::class.java)
        val updated = planning.recompute(state.copy(items = items, hasProposal = true, proposalTargetCount = items.size), meal)
        jdbc.update("UPDATE menu_planning_sessions SET state_json=?,stage='REFINE' WHERE id=?", json.writeValueAsString(updated), view.id)
        return s.get(meal.id, view.id)
    }
    private fun turn(s: MenuPlanningService, v: MenuSessionView, action: String, id: Long? = null, replacement: Long? = null,
        scope: RecipeScope? = null, locked: Boolean? = null) = s.turn(v.mealId, v.id, MenuTurnInput(key(), v.version, action,
            recipeId = id, replacementRecipeId = replacement, recipeScope = scope, locked = locked))

    @Test fun previewReadsDraftNotFormalAndClassifiesWholeTableWithoutMutations() {
        val bad = recipe(ingredient("花生")); val other = recipe(ingredient("猪肉片")); val soft = recipe(ingredient("鸡蛋"))
        val m = meal(listOf(GuestInput("同名", "成人", listOf("花生"), listOf("无")),
            GuestInput("同名", "成人", listOf("无"), listOf("猪肉"), dislikedIngredientIds = listOf(ingredient("鸡蛋")))))
        val s = service(); val v = draft(s, m, listOf(MenuDraftItem(bad, BigDecimal("4.5")), MenuDraftItem(other, BigDecimal.ONE), MenuDraftItem(soft, BigDecimal.ONE)))
        val before = jdbc.queryForObject("SELECT state_json FROM menu_planning_sessions WHERE id=?", String::class.java, v.id)
        val care = s.care(m.id, v.id, bad)
        assertTrue(meals.getMeal(m.id).items.isEmpty())
        assertEquals(listOf(bad, other, soft), care.items.map { it.card.recipeId })
        assertEquals(setOf("ALLERGY", "DIETARY_RESTRICTION", "DISLIKE"), care.issues.filter { it.recipeId != null }.map { it.category }.toSet())
        assertEquals(2, care.participants.map { it.participantKey }.distinct().size)
        assertTrue(care.candidates.size <= 3)
        assertTrue(care.candidates.all { c -> c.issues.none { it.recipeId == c.card.recipeId && it.severity == "HARD" } })
        assertEquals(before, jdbc.queryForObject("SELECT state_json FROM menu_planning_sessions WHERE id=?", String::class.java, v.id))
        assertFalse(care.canUndo)
    }

    @Test fun undoRestoresConflictingOriginalExactlyAndIdempotencyDoesNotRunItTwice() {
        val original = recipe(ingredient("花生")); val replacement = recipe(); val untouched = recipe()
        val m = meal(listOf(GuestInput("过敏客人", "成人", listOf("花生"), listOf("无"))))
        val s = service(); val old = MenuDraftItem(original, BigDecimal("3.25"), false, "原始说明")
        var v = draft(s, m, listOf(MenuDraftItem(untouched, BigDecimal.ONE, true), old))
        val request = MenuTurnInput(key(), v.version, "REPLACE", recipeId = original, replacementRecipeId = replacement)
        v = s.turn(m.id, v.id, request)
        assertEquals(v.version, s.turn(m.id, v.id, request).version)
        assertTrue(s.care(m.id, v.id).canUndo)
        assertEquals(BigDecimal("3.25"), v.items[1].servings)
        assertTrue(v.items[0].locked)
        val undoRequest = MenuTurnInput(key(), v.version, "UNDO_REPLACE")
        v = s.turn(m.id, v.id, undoRequest)
        assertEquals(v.version, s.turn(m.id, v.id, undoRequest).version)
        assertEquals(listOf(untouched, original), v.items.map { it.recipeId })
        assertEquals("原始说明", v.items[1].reason)
        assertFalse(s.care(m.id, v.id).canUndo)
        assertTrue(s.care(m.id, v.id).issues.any { it.recipeId == original && it.category == "ALLERGY" })
        v = turn(s, v, "REVIEW")
        assertThrows(IllegalArgumentException::class.java) { s.apply(m.id, v.id, ApplyMenuSessionInput(key(), v.version, m.version)) }
        assertTrue(meals.getMeal(m.id).items.isEmpty())
    }

    @Test fun laterChangeInvalidatesUndoAndOldVersionsCannotOverwriteNewDraft() {
        val a = recipe(); val b = recipe(); val m = meal(); val s = service()
        var v = draft(s, m, listOf(MenuDraftItem(a, BigDecimal.ONE)))
        v = turn(s, v, "REPLACE", a, b)
        val previous = v
        v = turn(s, v, "LOCK", b, locked = true)
        assertFalse(s.care(m.id, v.id).canUndo)
        assertThrows(Conflict::class.java) { turn(s, previous, "UNDO_REPLACE") }
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "UNDO_REPLACE") }
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "REPLACE", b, a) }
        assertTrue(s.get(m.id, v.id).items.single().locked)
    }

    @Test fun unknownHardRestrictionsAndMissingKitchenDoNotProduceReliableRecommendations() {
        val a = recipe(); val b = recipe(); val s = service()
        val m = meal(listOf(GuestInput("待核对客人", "成人", listOf("未知食材 ${key()}"), emptyList())))
        val v = draft(s, m, listOf(MenuDraftItem(a, BigDecimal.ONE)))
        val care = s.care(m.id, v.id, a)
        assertTrue(care.candidates.isEmpty())
        assertTrue(care.issues.any { it.status == "UNRESOLVED" })
        assertTrue(care.issues.any { it.status == "MISSING" && it.source == "DIETARY_RESTRICTION" })
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "REPLACE", a, b) }
        jdbc.update("DELETE FROM kitchen_configs")
        assertTrue(s.care(m.id, v.id, a).candidateBlockedReasons.any { it.contains("厨房") })
    }

    @Test fun scopeAndFamilyBoundariesAreExplicitAndRebaseInvalidatesUndo() {
        val a = recipe(); val b = recipe(); val version = recipe(family = a); val s = service(); val m = meal()
        var v = draft(s, m, listOf(MenuDraftItem(a, BigDecimal.ONE)))
        assertFalse(s.care(m.id, v.id, a).candidates.any { it.card.recipeId in setOf(a, version) })
        v = turn(s, v, "SET_RECIPE_SCOPE", scope = RecipeScope.FEATURED)
        assertEquals(listOf(a), v.items.map { it.recipeId })
        assertFalse(s.care(m.id, v.id, a).candidates.any { it.card.recipeId == b })
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "REPLACE", a, b) }
        v = turn(s, v, "SET_RECIPE_SCOPE", scope = RecipeScope.ALL)
        v = turn(s, v, "REPLACE", a, b)
        v = turn(s, v, "REBASE")
        assertFalse(s.care(m.id, v.id).canUndo)
    }

    @Test fun softAffectedPeoplePrecedeRoleAndStableRankingDoesNotInventCandidates() {
        val a = recipe(); val sameRoleClean = recipe(); val otherRoleClean = recipe(category = "主食")
        val softSameRole = recipe()
        val disliked = jdbc.queryForObject("SELECT ingredient_id FROM recipe_ingredients WHERE recipe_id=? LIMIT 1", Long::class.java, softSameRole)!!
        // Restrict the catalog inside this rollback-only test to make the priority assertion exact.
        jdbc.update("UPDATE recipes SET status='ARCHIVED' WHERE id NOT IN (?,?,?,?)", a, sameRoleClean, otherRoleClean, softSameRole)
        val m = meal(listOf(GuestInput("同名", "成人", listOf("无"), listOf("无"), dislikedIngredientIds = listOf(disliked)),
            GuestInput("同名", "成人", listOf("无"), listOf("无"))))
        val s = service(); var v = draft(s, m, listOf(MenuDraftItem(a, BigDecimal.ONE)))
        val expected = listOf(sameRoleClean, otherRoleClean, softSameRole)
        assertEquals(expected, s.care(m.id, v.id, a).candidates.map { it.card.recipeId })
        assertEquals(expected, s.care(m.id, v.id, a).candidates.map { it.card.recipeId })
        assertTrue(s.care(m.id, v.id, a).candidates.last().issues.any { it.source == "DISLIKE" && it.severity == "SOFT" })
        v = turn(s, v, "SET_RECIPE_SCOPE", scope = RecipeScope.FEATURED)
        assertEquals(RecipeScope.FEATURED, s.care(m.id, v.id, a).recipeScope)
        assertTrue(s.care(m.id, v.id, a).candidates.isEmpty())
        assertTrue(s.care(m.id, v.id, a).candidateBlockedReasons.any { it.contains("当前范围") })
        assertEquals(listOf(a), v.items.map { it.recipeId })
        v = turn(s, v, "SET_RECIPE_SCOPE", scope = RecipeScope.ALL)
        assertEquals(expected, s.care(m.id, v.id, a).candidates.map { it.card.recipeId })
        jdbc.update("UPDATE recipes SET status='ARCHIVED' WHERE id=?", softSameRole)
        v = draft(s, m, listOf(MenuDraftItem(a, BigDecimal.ONE)))
        assertEquals(2, s.care(m.id, v.id, a).candidates.size)
    }

    @Test fun kitchenCatalogAndMealChangesInvalidateUndoBeforeAnyWrite() {
        val a = recipe(); val b = recipe(); val s = service(); val m = meal()
        fun replaced() = turn(s, draft(s, meals.getMeal(m.id), listOf(MenuDraftItem(a, BigDecimal.ONE))), "REPLACE", a, b)
        var v = replaced()
        jdbc.update("UPDATE kitchen_configs SET version=version+1")
        assertTrue(s.care(m.id, v.id).stale)
        assertFalse(s.care(m.id, v.id).canUndo)
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "UNDO_REPLACE") }
        v = replaced()
        jdbc.update("UPDATE recipes SET record_version=record_version+1 WHERE id=?", b)
        assertFalse(s.care(m.id, v.id).canUndo)
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "UNDO_REPLACE") }
        v = replaced()
        jdbc.update("UPDATE meals SET version=version+1 WHERE id=?", m.id)
        assertFalse(s.care(m.id, v.id).canUndo)
        assertThrows(Conflict::class.java) { turn(s, v, "UNDO_REPLACE") }
    }

    @Test fun successfulApplyInvalidatesUndoAndStillRequiresReview() {
        val a = recipe(); val b = recipe(); val s = service(); val m = meal()
        var v = draft(s, m, listOf(MenuDraftItem(a, BigDecimal.ONE)))
        v = turn(s, v, "REPLACE", a, b)
        assertThrows(IllegalArgumentException::class.java) { s.apply(m.id, v.id, ApplyMenuSessionInput(key(), v.version, m.version)) }
        v = turn(s, v, "REVIEW")
        assertTrue(s.care(m.id, v.id).canUndo)
        v = turn(s, v, "BACK")
        assertEquals("REFINE", v.stage)
        assertTrue(s.care(m.id, v.id).canUndo)
        v = turn(s, v, "REVIEW")
        val reviewed = v
        v = turn(s, v, "UNDO_REPLACE")
        assertEquals(a, v.items.single().recipeId)
        assertThrows(Conflict::class.java) { turn(s, reviewed, "UNDO_REPLACE") }
        // Replacing from REVIEW preserves that stage, allowing a valid latest undo token at apply.
        v = turn(s, v, "REPLACE", a, b)
        assertTrue(s.care(m.id, v.id).canUndo)
        assertTrue(v.review.canApply)
        v = s.apply(m.id, v.id, ApplyMenuSessionInput(key(), v.version, m.version))
        assertEquals("APPLIED", v.stage)
        assertFalse(s.care(m.id, v.id).canUndo)
        assertEquals(listOf(b), meals.getMeal(m.id).items.map { it.recipeId })
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "UNDO_REPLACE") }
    }

    @Test fun allergyAtTheNinthSeatStillBlocksCandidatesAndOneDishKeepsAllCauses() {
        val peanut = ingredient("花生"); val bad = recipe(peanut); val original = recipe()
        val guests = (0..8).map { index -> GuestInput("同名", "成人", if (index == 8) listOf("花生") else listOf("无"),
            if (index == 8) listOf("花生") else listOf("无"), dislikedIngredientIds = if (index == 8) listOf(peanut) else emptyList()) }
        val m = meal(guests); val s = service(); val v = draft(s, m, listOf(MenuDraftItem(original, BigDecimal.ONE), MenuDraftItem(bad, BigDecimal.ONE)))
        val care = s.care(m.id, v.id, original)
        val last = care.participants.last().participantKey
        val issues = care.issues.filter { it.recipeId == bad }
        assertEquals(setOf("ALLERGY", "DIETARY_RESTRICTION", "DISLIKE"), issues.map { it.source }.toSet())
        assertTrue(issues.all { it.participantKey == last })
        assertThrows(IllegalArgumentException::class.java) { turn(s, v, "REPLACE", original, bad) }
        assertTrue(care.candidates.all { c -> c.issues.none { it.recipeId == c.card.recipeId && it.severity == "HARD" } })
    }

    @Test fun corruptedExternalDraftNeverDropsAnUnavailableDishSlot() {
        val m = meal(); val s = service()
        val v = draft(s, m, listOf(MenuDraftItem(Long.MAX_VALUE, BigDecimal("2.5"))))
        val item = s.care(m.id, v.id).items.single().card
        assertEquals(Long.MAX_VALUE, item.recipeId)
        assertEquals(BigDecimal("2.5"), item.servings)
        assertTrue(item.name.contains("已不可用"))
        assertTrue(item.reason.contains("不能核对"))
        assertFalse(v.review.canApply)
    }
}
