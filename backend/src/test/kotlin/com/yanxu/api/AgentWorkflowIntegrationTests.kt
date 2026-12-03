package com.yanxu.api

import com.yanxu.api.phasefour.AgentModel
import com.yanxu.api.phasefour.AgentRequest
import com.yanxu.api.phasefour.AgentUnavailable
import com.yanxu.api.phasefour.AgentWorkflows
import com.yanxu.api.phasefour.AiUsageService
import com.yanxu.api.phasefour.MenuConfirmation
import com.yanxu.api.phasefour.ScenarioConfirmation
import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasetwo.Conflict
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.RestrictionEvaluator
import com.yanxu.api.phasetwo.GuestInput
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
    private val accounts: OperationsAccounts,
    private val workspaces: PersonalWorkspaces,
    private val restrictions: RestrictionEvaluator,
    private val usage: AiUsageService,
) {
    private class FakeModel(var answer: String, var enabled: Boolean = true) : AgentModel {
        var calls = 0
        var lastUser = ""
        override fun available() = enabled
        override fun complete(system: String, user: String): String {
            calls++
            lastUser = user
            return answer
        }
    }

    private fun service(model: FakeModel) = AgentWorkflows(jdbc, meals, model, json, Executor { it.run() }, 20, 500, "test-model", restrictions)

    @Test
    fun acceptedDraftRunsOutsideTheRequestAndCanBePolled() {
        val meal = meals.createMeal(MealInput("异步 AI 测试", "家庭聚餐"))
        var pending: Runnable? = null
        val queued = Executor { pending = it }
        val fake = FakeModel("""{"occasion":"周末聚餐","serveAt":null,"budgetAmount":null,"requestedRecipeNames":[],"needsConfirmation":[]}""")
        val service = AgentWorkflows(jdbc, meals, fake, json, queued, 20, 500, "test-model", restrictions)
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
        val before = usage.usage()
        jdbc.update("""INSERT INTO ai_agent_drafts(request_id,meal_id,workflow,operation_key,meal_version,
                prompt_version,model_name,status,created_at,prompt_tokens,completion_tokens)
            VALUES(?,?,'MENU',?,?,'historical','prior-model','READY',CURRENT_TIMESTAMP - INTERVAL 3 DAY,9,4)""",
            UUID.randomUUID().toString(), meal.id, UUID.randomUUID().toString(), meal.version)
        val fake = FakeModel("""{"recommendations":[{"recipeId":99999999,"servings":2,"reason":"好吃"}],"needsConfirmation":[]}""")
        val service = service(fake)
        val draft = service.create(meal.id, "MENU", AgentRequest(UUID.randomUUID().toString()))
        assertEquals("FAILED", draft.status)
        assertEquals("INVALID_OUTPUT", draft.errorCode)
        assertEquals(2, fake.calls)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM menu_items WHERE meal_id=?", Int::class.java, meal.id))
        assertEquals("FAILED", jdbc.queryForObject("SELECT status FROM ai_agent_drafts WHERE id=?", String::class.java, draft.id))
        val report = usage.usage()
        // One older summary plus both current calls. The current draft also has a summary.
        assertEquals(3, report.recordedRequests - before.recordedRequests)
        assertEquals(2, report.today.recordedRequests - before.today.recordedRequests)
        assertEquals(9L, report.promptTokens - before.promptTokens)
        assertEquals(4L, report.completionTokens - before.completionTokens)
        assertEquals(2, report.unmeteredRequests - before.unmeteredRequests)
    }

    @Test
    fun menuProposalRequiresExplicitApplyAndUsesExistingMenuValidation() {
        val meal = meals.createMeal(MealInput("AI 推荐测试", "家庭聚餐", restrictionsConfirmed = true))
        val recipeId = jdbc.queryForObject("""SELECT id FROM recipes WHERE status='USABLE'
            AND catalog_origin<>'TEST_FIXTURE' ORDER BY id LIMIT 1""", Long::class.java)!!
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

    @Test fun oneShotMenuExcludesRecipesMatchingAnAllergenGroupBeforeContactingTheModel() {
        fun recipe(key: String) = jdbc.queryForObject("""SELECT id FROM recipes WHERE catalog_key=?
            AND status='USABLE' AND catalog_origin='BUILTIN' ORDER BY id DESC LIMIT 1""", Long::class.java, key)!!
        val egg = recipe("recipe.tomato_egg")
        val cucumber = recipe("recipe.cucumber_vinegar")
        jdbc.update("UPDATE recipes SET status='DRAFT' WHERE id NOT IN (?,?)", egg, cucumber)
        val meal = meals.createMeal(MealInput("朋友来吃饭", "周末聚餐", guests = listOf(GuestInput("家人", "成人", allergies = listOf("蛋类")))))
        val fake = FakeModel("""{"recommendations":[{"recipeId":$cucumber,"servings":1,"reason":"口味清爽"}],"needsConfirmation":[]}""")
        assertEquals("READY", service(fake).create(meal.id, "MENU", AgentRequest(UUID.randomUUID().toString())).status)
        val allowed = json.readTree(fake.lastUser).path("candidates").values().map { it.path("id").longValue() }
        assertEquals(listOf(cucumber), allowed)
    }

    @Test
    fun menuPromptIncludesOnlyPublicAndOwnedRecipes() {
        fun workspace() = workspaces.requireWorkspace(accounts.register(
            "agent-${UUID.randomUUID().toString().take(12)}", "agent-workspace-test",
        ).token)
        val owner = workspace()
        val other = workspace()
        fun privateRecipe(workspaceId: Long): String {
            val name = "个人菜谱 ${UUID.randomUUID()}"
            jdbc.update("""INSERT INTO recipes(name,category,cuisine,difficulty,servings,status,catalog_origin,workspace_id)
                VALUES(?,'热菜','家常','初级',2,'USABLE','USER',?)""", name, workspaceId)
            return name
        }
        val publicId = jdbc.queryForObject("""SELECT id FROM recipes WHERE catalog_key='recipe.tomato_egg'
            AND catalog_origin='BUILTIN' AND status='USABLE' ORDER BY id DESC LIMIT 1""", Long::class.java)!!
        jdbc.update("UPDATE recipes SET status='DRAFT' WHERE id<>?", publicId)
        val ownedName = privateRecipe(owner.workspaceId)
        val otherName = privateRecipe(other.workspaceId)
        val fake = FakeModel("""{"recommendations":[{"recipeId":$publicId,"servings":2,"reason":"家常搭配"}],"needsConfirmation":[]}""")
        WorkspaceRequestContext.install(owner)
        try {
            val meal = meals.createMeal(MealInput("个人工作区的晚餐", "家庭聚餐"))
            assertEquals("READY", service(fake).create(meal.id, "MENU", AgentRequest(UUID.randomUUID().toString())).status)
            org.junit.jupiter.api.Assertions.assertTrue(fake.lastUser.contains(ownedName))
            org.junit.jupiter.api.Assertions.assertFalse(fake.lastUser.contains(otherName))
        } finally {
            WorkspaceRequestContext.install(null)
        }
    }
}
