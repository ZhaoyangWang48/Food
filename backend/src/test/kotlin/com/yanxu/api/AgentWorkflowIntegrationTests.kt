package com.yanxu.api

import com.yanxu.api.phasefour.AgentModel
import com.yanxu.api.phasefour.AgentRequest
import com.yanxu.api.phasefour.AgentUnavailable
import com.yanxu.api.phasefour.AgentWorkflows
import com.yanxu.api.phasefour.MenuConfirmation
import com.yanxu.api.phasefour.ScenarioConfirmation
import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Executor

@SpringBootTest
@Transactional
class AgentWorkflowIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val json: JsonMapper,
) {
    private class FakeModel(var answer: String, var enabled: Boolean = true) : AgentModel {
        var calls = 0
        override fun available() = enabled
        override fun complete(system: String, user: String): String { calls++; return answer }
    }

    private fun service(model: FakeModel) = AgentWorkflows(jdbc, meals, model, json, Executor { it.run() }, 20, 500, "test-model")

    @Test
    fun acceptedDraftRunsOutsideTheRequestAndCanBePolled() {
        val meal = meals.createMeal(MealInput("异步 AI 测试", "家庭聚餐"))
        var pending: Runnable? = null
        val queued = Executor { pending = it }
        val fake = FakeModel("""{"occasion":"周末聚餐","serveAt":null,"budgetAmount":null,"requestedRecipeNames":[],"needsConfirmation":[]}""")
        val service = AgentWorkflows(jdbc, meals, fake, json, queued, 20, 500, "test-model")
        val draft = service.create(meal.id, "SCENARIO", AgentRequest(UUID.randomUUID().toString(), "周末聚餐"))
        assertEquals("RUNNING", draft.status)
        assertEquals(0, fake.calls)
        requireNotNull(pending).run()
        assertEquals("READY", service.get(meal.id, draft.id).status)
        assertEquals(1, fake.calls)
    }

    @Test
    fun scenarioIsDraftUntilExplicitConfirmationAndRetryIsIdempotent() {
        val meal = meals.createMeal(MealInput("AI 场景测试", "家庭聚餐"))
        val fake = FakeModel("""{"occasion":"周末聚餐","serveAt":null,"budgetAmount":120,"requestedRecipeNames":[],"needsConfirmation":[]}""")
        val service = service(fake)
        val key = UUID.randomUUID().toString()
        val draft = service.create(meal.id, "SCENARIO", AgentRequest(key, "周末聚餐，预算120元"))
        assertEquals("READY", draft.status)
        assertEquals("家庭聚餐", meals.getMeal(meal.id).occasion)
        assertEquals(draft.id, service.create(meal.id, "SCENARIO", AgentRequest(key, "周末聚餐，预算120元")).id)
        assertEquals(1, fake.calls)
        assertThrows(Conflict::class.java) { service.create(meal.id, "SCENARIO", AgentRequest(key, "换一个预算")) }

        val updated = service.applyScenario(meal.id, draft.id, ScenarioConfirmation(meal.version, "周末聚餐", budgetAmount = BigDecimal(120)))
        assertEquals("周末聚餐", updated.occasion)
        assertEquals("APPLIED", service.get(meal.id, draft.id).status)
        assertThrows(IllegalArgumentException::class.java) { service.applyScenario(meal.id, draft.id, ScenarioConfirmation(meal.version, "再次应用")) }
    }

    @Test
    fun invalidRecipeIdIsRejectedWithoutWritingMenu() {
        val meal = meals.createMeal(MealInput("AI 菜单测试", "家庭聚餐", restrictionsConfirmed = true))
        val fake = FakeModel("""{"recommendations":[{"recipeId":99999999,"servings":2,"reason":"好吃"}],"needsConfirmation":[]}""")
        val service = service(fake)
        val draft = service.create(meal.id, "MENU", AgentRequest(UUID.randomUUID().toString()))
        assertEquals("FAILED", draft.status)
        assertEquals("INVALID_OUTPUT", draft.errorCode)
        assertEquals(2, fake.calls)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM menu_items WHERE meal_id=?", Int::class.java, meal.id))
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM ai_agent_drafts WHERE meal_id=?", String::class.java, meal.id))
    }

    @Test
    fun menuProposalRequiresExplicitApplyAndUsesExistingMenuValidation() {
        val meal = meals.createMeal(MealInput("AI 推荐测试", "家庭聚餐", restrictionsConfirmed = true))
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE status='USABLE' ORDER BY id LIMIT 1", Long::class.java)!!
        val fake = FakeModel("""{"recommendations":[{"recipeId":$recipeId,"servings":2,"reason":"适合聚餐"}],"needsConfirmation":[]}""")
        val service = service(fake)
        val draft = service.create(meal.id, "MENU", AgentRequest(UUID.randomUUID().toString()))
        assertEquals("READY", draft.status)
        assertEquals(0, meals.getMeal(meal.id).items.size)
        val updated = service.applyMenu(meal.id, draft.id, MenuConfirmation(meal.version))
        assertEquals(listOf(recipeId), updated.items.map { it.recipeId })
        assertEquals("APPLIED", service.get(meal.id, draft.id).status)
        assertThrows(IllegalArgumentException::class.java) { service.applyMenu(meal.id, draft.id, MenuConfirmation(meal.version)) }
    }

    @Test
    fun unavailableProviderDoesNotConsumeBudgetOrChangeMeal() {
        val meal = meals.createMeal(MealInput("AI 不可用测试", "家庭聚餐"))
        val service = service(FakeModel("", enabled = false))
        assertThrows(AgentUnavailable::class.java) {
            service.create(meal.id, "SCENARIO", AgentRequest(UUID.randomUUID().toString(), "家庭聚餐"))
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_agent_drafts WHERE meal_id=?", Int::class.java, meal.id))
        assertEquals("DRAFT", meals.getMeal(meal.id).status)
    }
}
