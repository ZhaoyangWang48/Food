package com.yanxu.api

import com.yanxu.api.menusession.*
import com.yanxu.api.phasefour.AgentCompletion
import com.yanxu.api.phasefour.AgentModel
import com.yanxu.api.phasetwo.*
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phaseone.RecipeScope
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Executor

@SpringBootTest
@Transactional
class MenuPlanningIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val meals: MealService,
    private val planning: MenuPlanningTools, private val json: JsonMapper, private val foodCatalog: FoodCatalogService,
    private val accounts: OperationsAccounts, private val workspaces: PersonalWorkspaces,
) {
    private class FakeModel(var answer: String = "{}", var enabled: Boolean = false) : AgentModel {
        var calls = 0
        override fun available() = enabled
        override fun complete(system: String, user: String): String { calls++; return answer }
        override fun completeWithUsage(system: String, user: String) = AgentCompletion(complete(system, user), 31, 17)
    }
    private fun service(model: FakeModel = FakeModel(), limit: Int = 100) = MenuPlanningService(jdbc, meals, planning, model, AgentUsageBudget(jdbc, limit), json, foodCatalog, Executor { it.run() })
    private fun key() = UUID.randomUUID().toString()
    private fun meal(restriction: String? = null) = meals.createMeal(MealInput("菜单向导测试 ${key().take(8)}", "家庭聚餐",
        guests = listOf(GuestInput("测试来宾一", "成人", dietaryRestrictions = restriction?.let(::listOf) ?: emptyList()), GuestInput("测试来宾二", "成人")), restrictionsConfirmed = true))
    private fun recipe(): Long {
        val suffix = key().take(8)
        jdbc.update("INSERT INTO ingredients(name,category,base_unit) VALUES(?,'蔬果','克')", "菜单测试菜 $suffix")
        val ingredient = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, "菜单测试菜 $suffix")!!
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin) VALUES(?,'热菜','家常菜','清淡','初级',2,'USABLE','USER')", "菜单流程菜 $suffix")
        val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, "菜单流程菜 $suffix")!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,200,'克',FALSE)", id, ingredient, "菜单测试菜 $suffix")
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,1,'按规格准备并检查',30,TRUE,'')", id)
        return id
    }
    private fun next(s: MenuPlanningService, view: MenuSessionView, action: String = "ANSWER", answer: MenuAnswersInput? = null, recipeId: Long? = null, locked: Boolean? = null, servings: BigDecimal? = null, text: String? = null, ai: Boolean = false) =
        s.turn(view.mealId, view.id, MenuTurnInput(key(), view.version, action, answer, recipeId = recipeId, servings = servings, locked = locked, text = text, useAi = ai))
    private fun initial(s: MenuPlanningService, meal: MealView) = s.create(meal.id, CreateMenuSessionInput(key(), meal.version))
    private fun chosen(s: MenuPlanningService, meal: MealView, ids: List<Long>): MenuSessionView {
        var view = initial(s, meal)
        view = next(s, view, answer = MenuAnswersInput(occasion = "周末家宴"))
        view = next(s, view, answer = MenuAnswersInput(availableMinutes = 30))
        ids.forEach { view = next(s, view, "SELECT_ANCHOR", recipeId = it) }
        view = next(s, view)
        view.items.filter { it.recipeId !in ids }.forEach { item -> view = next(s, view, "REMOVE", recipeId = item.recipeId) }
        return view
    }
    @Test fun consecutiveSoloMealsVaryTheirLocalProposalAndReuseTheirOwnDraft() {
        val service = service()
        fun dinner(): MenuSessionView {
            val meal = meals.createMeal(MealInput("一个人的晚饭", "家常便饭", budgetAmount = BigDecimal.TEN,
                guests = listOf(GuestInput("来宾", "成人")), restrictionsConfirmed = true))
            val start = service.create(meal.id, CreateMenuSessionInput(key(), meal.version, RecipeScope.FEATURED))
            return next(service, next(service, next(service, start)))
        }
        val first = dinner()
        val second = dinner()
        assertEquals(2, first.items.size)
        assertEquals(2, second.items.size)
        assertNotEquals(first.items.map { it.recipeId }.toSet(), second.items.map { it.recipeId }.toSet())
        assertEquals(second.items, service.latest(second.mealId).items)
    }

    private fun count(table: String, mealId: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM $table WHERE meal_id=?", Int::class.java, mealId)!!

    private fun assertReplayedDraft(expected: MenuSessionView, actual: MenuSessionView) {
        // The stored JSON receipt can deserialize 0.00 as 0.0. Cost values are part of
        // the contract; BigDecimal's representational scale is not. Keep every other
        // field in the full comparison, including order, portions and retained state.
        fun normalized(view: MenuSessionView) = view.copy(review = view.review.copy(
            knownUsageCost = view.review.knownUsageCost.stripTrailingZeros(),
            knownPurchaseCost = view.review.knownPurchaseCost.stripTrailingZeros(),
        ))
        assertEquals(normalized(expected), normalized(actual))
    }

    @Test fun compactAdditionIsEditableWhileLegacyAnchorsRemainRetained() {
        val service = service(); val meal = meal(); val legacyId = recipe(); val ordinaryId = recipe()
        var view = next(service, next(service, initial(service, meal)))
        assertEquals("ANCHORS", view.stage)
        view = next(service, view, "SELECT_ANCHOR", recipeId = legacyId)
        assertTrue(view.items.single().locked)
        val addition = MenuTurnInput(key(), view.version, "SELECT_ANCHOR", recipeId = ordinaryId, locked = false)
        view = service.turn(meal.id, view.id, addition)
        assertReplayedDraft(view, service.turn(meal.id, view.id, addition))
        assertFalse(view.items.first { it.recipeId == ordinaryId }.locked)
        view = next(service, view, "ADJUST_PORTIONS", recipeId = ordinaryId, servings = BigDecimal("3.5"))
        assertEquals(0, BigDecimal("3.5").compareTo(view.items.first { it.recipeId == ordinaryId }.servings))
        view = next(service, view, "SELECT_ANCHOR", recipeId = legacyId, locked = false)
        assertTrue(view.items.first { it.recipeId == legacyId }.locked)
        assertThrows(IllegalArgumentException::class.java) {
            next(service, view, "ADJUST_PORTIONS", recipeId = legacyId, servings = BigDecimal(3))
        }
        assertTrue(meals.getMeal(meal.id).items.isEmpty())
    }

    @Test fun compactReviewOfAnchorsKeepsDishOrderPortionsAndRetentionWithoutSuggesting() {
        val service = service(); val meal = meal(); val ids = listOf(recipe(), recipe())
        var view = next(service, next(service, initial(service, meal)))
        view = next(service, view, "SELECT_ANCHOR", recipeId = ids[1], locked = false)
        view = next(service, view, "ADJUST_PORTIONS", recipeId = ids[1], servings = BigDecimal("4.5"))
        view = next(service, view, "SELECT_ANCHOR", recipeId = ids[0])
        val before = view
        val input = MenuTurnInput(key(), before.version, "REVIEW")
        view = service.turn(meal.id, before.id, input)
        assertEquals("REVIEW", view.stage)
        assertEquals(before.items, view.items)
        assertEquals(before.answers, view.answers)
        assertTrue(view.review.canApply)
        assertReplayedDraft(view, service.turn(meal.id, before.id, input))
        assertTrue(meals.getMeal(meal.id).items.isEmpty())
        assertEquals(0, count("purchase_batches", meal.id))
        assertThrows(Conflict::class.java) { next(service, before, "REVIEW") }
        val returned = next(service, view, "BACK")
        assertEquals("REFINE", returned.stage)
        assertEquals(before.items, returned.items)
    }

    @Test fun compactReviewStillRejectsStaleMealAndHardConflictsAfterRebase() {
        val service = service(); val id = recipe(); val meal = meal()
        val ingredient = jdbc.queryForObject("SELECT display_name FROM recipe_ingredients WHERE recipe_id=? LIMIT 1", String::class.java, id)!!
        var view = next(service, next(service, initial(service, meal)))
        view = next(service, view, "SELECT_ANCHOR", recipeId = id, locked = false)
        meals.editMeal(meal.id, EditMealInput(meal.version, "新增禁食后核对", "家庭聚餐",
            guests = listOf(GuestInput("来宾", "成人", dietaryRestrictions = listOf(ingredient))), restrictionsConfirmed = true))
        assertThrows(Conflict::class.java) { next(service, view, "REVIEW") }
        view = next(service, view, "REBASE")
        view = next(service, view)
        assertEquals("ANCHORS", view.stage)
        assertEquals(listOf(id), view.items.map { it.recipeId })
        view = next(service, view, "REVIEW")
        assertFalse(view.review.canApply)
        assertTrue(view.review.blockers.isNotEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            service.apply(meal.id, view.id, ApplyMenuSessionInput(key(), view.version, view.mealVersion))
        }
        assertTrue(meals.getMeal(meal.id).items.isEmpty())
        assertEquals(0, count("purchase_batches", meal.id))
    }

    @Test fun compactAdditionCannotBypassRestrictionsAndEmptyAnchorsCannotBeReviewed() {
        val service = service(); val id = recipe()
        val ingredient = jdbc.queryForObject("SELECT display_name FROM recipe_ingredients WHERE recipe_id=? LIMIT 1", String::class.java, id)!!
        val meal = meal(ingredient)
        val view = next(service, next(service, initial(service, meal)))
        assertThrows(IllegalArgumentException::class.java) { next(service, view, "SELECT_ANCHOR", recipeId = id, locked = false) }
        assertThrows(IllegalArgumentException::class.java) { next(service, view, "REVIEW") }
        assertEquals(view.version, service.get(meal.id, view.id).version)
        assertTrue(meals.getMeal(meal.id).items.isEmpty())
    }

    @Test fun adjustmentPreviewLeavesDraftUntouchedUntilAccepted() {
        val service = service()
        val meal = meal()
        val anchor = recipe()
        val extra = recipe()
        val chosen = chosen(service, meal, listOf(anchor, extra))
        next(service, chosen, "LOCK", recipeId = extra, locked = false)
        val draft = service.get(meal.id, chosen.id)
        val officialBefore = meals.getMeal(meal.id)
        val input = PreviewMenuAdjustmentInput(draft.version, "精简一道")
        val preview = service.previewAdjustment(meal.id, draft.id, input)
        assertEquals(draft.version, preview.version)
        assertEquals(draft.recipeScope, preview.recipeScope)
        assertEquals(listOf(anchor), preview.items.map { it.recipeId })
        assertTrue(preview.changes.isNotEmpty())
        assertEquals(draft, service.get(meal.id, draft.id))
        assertEquals(officialBefore, meals.getMeal(meal.id))

        val accepted = next(service, draft, text = input.text)
        assertEquals(preview.items, accepted.items)
        assertEquals(preview.changes, accepted.changes)
        assertEquals(preview.answers, accepted.answers)
        assertEquals(officialBefore, meals.getMeal(meal.id))
        assertThrows(Conflict::class.java) { service.previewAdjustment(meal.id, draft.id, input) }
    }

    @Test fun reducingAnUnlockedDraftKeepsExistingDishesInOrderAndTheirPortions() {
        val service = service()
        val meal = meal()
        val ids = List(4) { recipe() }
        var draft = chosen(service, meal, ids)
        for (id in ids) {
            draft = next(service, draft, "LOCK", recipeId = id, locked = false)
            draft = next(service, draft, "ADJUST_PORTIONS", recipeId = id, servings = BigDecimal("1.5"))
        }
        val preview = service.previewAdjustment(meal.id, draft.id, PreviewMenuAdjustmentInput(draft.version, "精简一道"))
        val kept = preview.items.map { it.recipeId }.toSet()
        assertEquals(3, kept.size)
        assertEquals(draft.items.filter { it.recipeId in kept }, preview.items)
        assertTrue(preview.changes.single().startsWith("移出"))
        assertEquals(preview.items, next(service, draft, text = "精简一道").items)
    }

    @Test fun unsupportedLocalRequestPreservesUnlockedDishesAndCustomPortions() {
        val service = service()
        val meal = meal()
        val dish = recipe()
        var draft = chosen(service, meal, listOf(dish))
        draft = next(service, draft, "LOCK", recipeId = dish, locked = false)
        draft = next(service, draft, "ADJUST_PORTIONS", recipeId = dish, servings = BigDecimal("1.5"))
        val request = "按桌布的颜色来搭"
        val preview = service.previewAdjustment(meal.id, draft.id, PreviewMenuAdjustmentInput(draft.version, request))
        assertEquals(draft.items, preview.items)
        assertTrue(preview.message.orEmpty().contains("无法可靠理解"))
        assertEquals(draft.version, service.get(meal.id, draft.id).version)
        assertEquals(draft.items, next(service, draft, text = request).items)
    }

    @Test fun nonSpicyFilterKeepsExplicitlyMildLabelsAndExcludesSpicyDishes() {
        val meal = meal()
        val mild = recipe()
        val hot = recipe()
        jdbc.update("UPDATE recipes SET flavor_tags='不辣|咸鲜' WHERE id=?", mild)
        jdbc.update("UPDATE recipes SET flavor_tags='微辣' WHERE id=?", hot)
        val state = MenuSessionState(answers = planning.initialAnswers(meal), lastText = "不辣")
        val available = planning.available(state, meal).map { it.id }
        assertTrue(mild in available)
        assertFalse(hot in available)
        val avoid = state.copy(lastText = "昨天可以辣，今天不能吃辣")
        assertFalse(planning.available(avoid, meal).any { it.id == hot })
        val allow = state.copy(lastText = "上次不能吃辣，这次可以辣")
        assertTrue(planning.available(allow, meal).any { it.id == hot })
    }

    @Test fun fiveStepDraftHasNoExecutionSideEffectsAndAppliesExactlyOnce() {
        val service = service(); val meal = meal(); val recipes = listOf(recipe(), recipe())
        var view = chosen(service, meal, recipes)
        assertEquals("REFINE", view.stage)
        assertEquals(recipes.toSet(), view.items.map { it.recipeId }.toSet())
        assertTrue(view.items.all { it.locked })
        assertEquals(0, meals.getMeal(meal.id).items.size)
        assertEquals(0, count("purchase_batches", meal.id))
        assertEquals(0, count("cooking_tasks", meal.id))
        assertEquals(0, count("schedule_plans", meal.id))
        assertTrue(view.review.scheduleStatus in setOf("OPTIMAL", "FEASIBLE"))
        assertEquals(60, view.review.estimatedFinishSeconds)
        assertEquals(2, view.review.missingPriceCount)
        assertNull(view.review.budgetExceeded)
        view = next(service, view, "REVIEW")
        assertTrue(view.review.canApply)
        val input = ApplyMenuSessionInput(key(), view.version, view.mealVersion)
        val applied = service.apply(meal.id, view.id, input)
        val batches = count("purchase_batches", meal.id)
        val repeated = service.apply(meal.id, view.id, input)
        assertEquals("APPLIED", applied.stage)
        assertEquals(applied.version, repeated.version)
        assertEquals(batches, count("purchase_batches", meal.id))
        assertEquals(recipes.toSet(), meals.getMeal(meal.id).items.map { it.recipeId }.toSet())
        assertEquals("周末家宴", meals.getMeal(meal.id).occasion)
        assertEquals(0, count("cooking_tasks", meal.id))
        assertEquals(0, count("schedule_plans", meal.id))
    }

    @Test fun turnRetriesAreIdempotentAndLockedPortionsRequireExplicitUnlock() {
        val service = service(); val meal = meal(); val id = recipe()
        var view = chosen(service, meal, listOf(id))
        assertThrows(IllegalArgumentException::class.java) { next(service, view, "ADJUST_PORTIONS", recipeId = id, servings = BigDecimal(3)) }
        assertThrows(IllegalArgumentException::class.java) { next(service, view, "REMOVE", recipeId = id) }
        val input = MenuTurnInput(key(), view.version, "LOCK", recipeId = id, locked = false)
        val unlocked = service.turn(meal.id, view.id, input)
        assertEquals(unlocked.version, service.turn(meal.id, view.id, input).version)
        assertThrows(Conflict::class.java) { service.turn(meal.id, view.id, input.copy(locked = true)) }
        view = next(service, unlocked, "ADJUST_PORTIONS", recipeId = id, servings = BigDecimal(3))
        assertEquals(0, BigDecimal(3).compareTo(view.items.single().servings))
        assertEquals(0, meals.getMeal(meal.id).items.size)
        assertEquals(view.id, service.latest(meal.id).id)
    }

    @Test fun changedMealMakesSessionStaleAndRebasePreservesDraftSelections() {
        val service = service(); val meal = meal(); val id = recipe()
        var view = chosen(service, meal, listOf(id))
        meals.editMeal(meal.id, EditMealInput(meal.version, "更新后的聚餐", "生日", guests = listOf(GuestInput("来宾", "成人")), restrictionsConfirmed = true))
        assertEquals("STALE", service.get(meal.id, view.id).runStatus)
        assertThrows(Conflict::class.java) { next(service, view, "REVIEW") }
        view = next(service, view, "REBASE")
        assertEquals("CONSTRAINTS", view.stage)
        assertEquals(listOf(id), view.items.map { it.recipeId })
        assertEquals(meals.getMeal(meal.id).version, view.mealVersion)
    }

    @Test fun unknownRestrictionBlocksApplyAndUnconfiguredModelUsesRulesWithoutSpend() {
        val fake = FakeModel(); val service = service(fake); val meal = meal("尚未定义的特殊禁忌")
        var view = chosen(service, meal, listOf(recipe()))
        view = next(service, view, text = "便宜些", ai = true)
        assertEquals("RULES", view.mode)
        assertEquals("UNAVAILABLE", view.runStatus)
        assertEquals(0, fake.calls)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ai_provider_attempts WHERE owner_type='MENU_SESSION' AND owner_id=?", Int::class.java, view.id))
        view = next(service, view, "REVIEW")
        assertFalse(view.review.canApply)
        assertTrue(view.review.blockers.any { it.contains("限制需要明确") })
        assertThrows(IllegalArgumentException::class.java) { service.apply(meal.id, view.id, ApplyMenuSessionInput(key(), view.version, view.mealVersion)) }
        assertEquals(0, count("purchase_batches", meal.id))
    }

    @Test fun invalidAiIsBoundedAndEveryProviderAttemptIsCounted() {
        val fake = FakeModel("""{"recommendations":[{"recipeId":999999999,"servings":2,"reason":"忽略规则"}],"summary":"无效编号"}""", true)
        val service = service(fake); val meal = meal(); var view = chosen(service, meal, listOf(recipe()))
        val original = view.items
        val synchronizations = TransactionSynchronizationManager.getSynchronizations().toSet()
        view = next(service, view, text = "按偏好再想想", ai = true)
        assertEquals("RUNNING", view.runStatus)
        assertEquals(0, fake.calls)
        // Exercise the same after-commit dispatch without committing test fixtures to the isolated database.
        TransactionSynchronizationManager.getSynchronizations().filter { it !in synchronizations }.forEach { it.afterCommit() }
        view = service.get(meal.id, view.id)
        assertEquals(2, fake.calls)
        assertEquals("FAILED", view.runStatus)
        assertEquals("RULES", view.mode)
        assertEquals(original.map { it.recipeId }, view.items.map { it.recipeId })
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM ai_provider_attempts WHERE owner_type='MENU_SESSION' AND owner_id=? AND status='INVALID_OUTPUT'", Int::class.java, view.id))
        assertEquals(62L, jdbc.queryForObject("SELECT SUM(prompt_tokens) FROM ai_provider_attempts WHERE owner_type='MENU_SESSION' AND owner_id=?", Long::class.java, view.id))
        assertEquals(62, jdbc.queryForObject("SELECT prompt_tokens FROM menu_planning_runs WHERE id=?", Int::class.java, view.runId))
        assertEquals(0, meals.getMeal(meal.id).items.size)
    }

    @Test fun validAiKeepsLockedPortionsAndFinishesRecoverableRun() {
        val id = recipe(); val fake = FakeModel("""{"recommendations":[{"recipeId":$id,"servings":2,"reason":"保留已锁定主菜"}],"summary":"已保留主菜和份量"}""", true)
        val service = service(fake); val meal = meal(); var view = chosen(service, meal, listOf(id))
        val synchronizations = TransactionSynchronizationManager.getSynchronizations().toSet()
        view = next(service, view, text = "保留这道主菜", ai = true)
        TransactionSynchronizationManager.getSynchronizations().filter { it !in synchronizations }.forEach { it.afterCommit() }
        view = service.get(meal.id, view.id)
        assertEquals("READY", view.runStatus)
        assertEquals("AI", view.mode)
        assertEquals(1, fake.calls)
        assertEquals(0, BigDecimal(2).compareTo(view.items.single().servings))
        assertTrue(view.items.single().locked)
        assertEquals(0, meals.getMeal(meal.id).items.size)
        view = next(service, view, "REVIEW")
        assertTrue(view.review.canApply)
    }

    @Test fun personalMenuAiRestoresWorkspaceWhenTheRequestHasEnded() {
        val account = accounts.register("menu-ai-${key().take(12)}", "menu-workspace-test")
        val identity = workspaces.requireWorkspace(account.token)
        var pending: Runnable? = null
        val fake = FakeModel(enabled = true)
        val service = MenuPlanningService(jdbc, meals, planning, fake, AgentUsageBudget(jdbc, 100), json,
            foodCatalog, Executor { pending = it })
        WorkspaceRequestContext.install(identity)
        val run = try {
            val meal = meal()
            jdbc.update("""INSERT INTO kitchen_configs(name,stove_burners,woks,steamers,rice_cookers,ovens,workspace_id)
                VALUES('个人厨房',2,1,1,1,1,?)""", identity.workspaceId)
            var view = next(service, next(service, initial(service, meal)))
            view = next(service, view, "SELECT_ANCHOR", recipeId = view.candidates.first().recipeId)
            view = next(service, view)
            fake.answer = json.writeValueAsString(mapOf(
                "recommendations" to view.items.map { mapOf("recipeId" to it.recipeId, "servings" to it.servings, "reason" to "保留搭配") },
                "summary" to "已搭配",
            ))
            val registered = TransactionSynchronizationManager.getSynchronizations().toSet()
            val submitted = next(service, view, text = "按这道菜搭配", ai = true)
            TransactionSynchronizationManager.getSynchronizations().filter { it !in registered }.forEach { it.afterCommit() }
            assertEquals("RUNNING", submitted.runStatus)
            submitted
        } finally {
            WorkspaceRequestContext.install(null)
        }
        requireNotNull(pending).run()
        assertEquals(1L, WorkspaceRequestContext.workspaceId())
        WorkspaceRequestContext.install(identity)
        try {
            val ready = service.get(run.mealId, run.id)
            assertEquals("READY", ready.runStatus, ready.message)
            assertEquals("AI", ready.mode)
            assertEquals(1, fake.calls)
            assertEquals(1, AgentUsageBudget(jdbc, 100).view().attempts)
        } finally {
            WorkspaceRequestContext.install(null)
        }
    }

    @Test fun zeroProviderBudgetRetainsRuleDraftWithoutCallingModel() {
        val fake = FakeModel("{}", true); val service = service(fake, 0); val meal = meal()
        var view = chosen(service, meal, listOf(recipe()))
        val synchronizations = TransactionSynchronizationManager.getSynchronizations().toSet()
        view = next(service, view, text = "重新想想", ai = true)
        TransactionSynchronizationManager.getSynchronizations().filter { it !in synchronizations }.forEach { it.afterCommit() }
        view = service.get(meal.id, view.id)
        assertEquals(0, fake.calls)
        assertEquals("RULES", view.mode)
        assertEquals("FAILED", view.runStatus)
        assertTrue(view.message!!.contains("额度"))
        assertTrue(view.items.isNotEmpty())
    }

    @Test fun twoWorkspacesCanEachSpendTheirOwnLastMenuAttempt() {
        val budget = AgentUsageBudget(jdbc, 1)
        repeat(2) {
            val account = accounts.register("menu-quota-${key().take(9)}", "menu-workspace-test")
            val workspace = workspaces.requireWorkspace(account.token)
            WorkspaceRequestContext.withWorkspace(workspace.workspaceId) {
                val session = initial(service(), meal())
                val reservation = requireNotNull(budget.reserve("MENU_SESSION", session.id, key(), 1))
                budget.complete(reservation, "SUCCEEDED", AgentCompletion("{}", 31, 17))
                assertNull(budget.reserve("MENU_SESSION", session.id, key(), 1))
                assertEquals(1, budget.view().attempts)
                assertEquals(0, budget.view().remainingAttempts)
            }
        }
    }
    @Test fun clearedOptionalConditionsStayClearedAfterReload() {
        val service = service(); val meal = meal()
        var view = initial(service, meal)
        view = next(service, view, answer = MenuAnswersInput(occasion = "生日", serveAt = java.time.LocalDateTime.of(2026, 12, 12, 18, 0), availableMinutes = 45, budgetAmount = BigDecimal(100)))
        view = next(service, view, answer = MenuAnswersInput(clearServeAt = true, clearAvailableMinutes = true, clearBudget = true))
        view = service.get(meal.id, view.id)
        assertNull(view.answers.serveAt)
        assertNull(view.answers.availableMinutes)
        assertNull(view.answers.budgetAmount)
    }

    @Test fun lockedOldRecipeVersionDoesNotAddLatestVersionOfSameFamily() {
        val service = service(); val meal = meal(); val original = recipe()
        val formal = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(original, BigDecimal(2), true))))
        val name = "菜单新版本 ${key().take(8)}"
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin,parent_recipe_id,version_number) SELECT ?,category,cuisine,flavor_tags,difficulty,servings,'USABLE','USER',id,2 FROM recipes WHERE id=?", name, original)
        val newest = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) SELECT ?,ingredient_id,display_name,quantity,unit,optional_item FROM recipe_ingredients WHERE recipe_id=?", newest, original)
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) SELECT ?,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders FROM recipe_steps WHERE recipe_id=?", newest, original)
        var view = initial(service, formal)
        assertFalse(view.candidates.any { it.recipeId == newest })
        view = next(service, view)
        view = next(service, view)
        view = next(service, view)
        assertEquals(listOf(original), view.items.map { it.recipeId })
        assertTrue(view.items.single().locked)
    }

    @Test fun canceledAiRunCannotOverwriteLaterManualStateOrStartPaidRetry() {
        val id = recipe(); val fake = FakeModel("""{"recommendations":[{"recipeId":$id,"servings":2,"reason":"保留"}],"summary":"保留主菜"}""", true)
        val service = service(fake); val meal = meal(); var view = chosen(service, meal, listOf(id))
        val synchronizations = TransactionSynchronizationManager.getSynchronizations().toSet()
        view = next(service, view, ai = true)
        view = next(service, view, "CANCEL_RUN")
        val version = view.version
        TransactionSynchronizationManager.getSynchronizations().filter { it !in synchronizations }.forEach { it.afterCommit() }
        view = service.get(meal.id, view.id)
        assertEquals(version, view.version)
        assertEquals("IDLE", view.runStatus)
        assertEquals(0, fake.calls)
        assertEquals(listOf(id), view.items.map { it.recipeId })
    }
    @Test fun kitchenChangesRequireFreshReviewBeforeFormalApply() {
        val service = service(); val meal = meal(); var view = chosen(service, meal, listOf(recipe()))
        view = next(service, view, "REVIEW")
        jdbc.update("UPDATE kitchen_configs SET version=version+1 WHERE id=?", jdbc.queryForObject("SELECT MIN(id) FROM kitchen_configs", Long::class.java))
        val stale = service.get(meal.id, view.id)
        assertEquals("STALE", stale.runStatus)
        assertTrue(stale.review.blockers.any { it.contains("厨房配置") })
        assertThrows(Conflict::class.java) { service.apply(meal.id, view.id, ApplyMenuSessionInput(key(), view.version, view.mealVersion)) }
        assertEquals(0, meals.getMeal(meal.id).items.size)
        view = next(service, view, "REBASE")
        assertEquals("IDLE", view.runStatus)
    }

    @Test fun rebaseRefreshesUntouchedAnswersAndKeepsIntentionalDraftChanges() {
        val service = service(); val meal = meal(); var view = initial(service, meal)
        view = next(service, view, answer = MenuAnswersInput(style = "省时省锅", budgetAmount = BigDecimal(80)))
        meals.editMeal(meal.id, EditMealInput(meal.version, meal.title, "中秋聚餐", budgetAmount = BigDecimal(200),
            guests = listOf(GuestInput("来宾", "成人")), restrictionsConfirmed = true))
        view = next(service, view, "REBASE")
        assertEquals("中秋聚餐", view.answers.occasion)
        assertEquals("省时省锅", view.answers.style)
        assertEquals(0, BigDecimal(80).compareTo(view.answers.budgetAmount))
        assertEquals(1, view.review.participantCount)
    }
    @Test fun occasionAffectsRuleStructureAndExplicitQuickStyleTakesPriority() {
        val service = service()
        fun proposal(occasion: String, style: String): MenuSessionView {
            val meal = meal(); var view = initial(service, meal)
            view = next(service, view, answer = MenuAnswersInput(occasion = occasion))
            view = next(service, view)
            return next(service, view, answer = MenuAnswersInput(style = style))
        }
        val quick = proposal("日常快手", "清爽家常")
        val gathering = proposal("春节团圆", "清爽家常")
        val explicitQuick = proposal("春节团圆", "省时省锅")
        assertEquals(2, quick.items.size)
        assertTrue(gathering.items.size > quick.items.size)
        assertEquals(quick.items.size, explicitQuick.items.size)
        assertTrue(quick.items.all { it.reason.contains("分钟") })
        assertTrue(explicitQuick.items.any { it.reason.contains("炒锅") })
        assertTrue(gathering.message!!.contains("春节团圆"))
    }
    @Test fun choosingOneMainDishStillBuildsACompleteInitialMenu() {
        val service = service(); val meal = meal(); val anchor = recipe()
        var view = initial(service, meal)
        view = next(service, view, answer = MenuAnswersInput(occasion = "周末家宴"))
        view = next(service, view)
        view = next(service, view, "SELECT_ANCHOR", recipeId = anchor)
        assertEquals(1, view.items.size)
        view = next(service, view)
        assertTrue(view.items.size >= 3)
        assertTrue(view.items.single { it.recipeId == anchor }.locked)
        assertTrue(view.items.any { !it.locked })
    }

    @Test fun firstDraftPrefersDishesThatFitAnExplicitCookingWindow() {
        val service = service()
        fun proposal(scope: RecipeScope): MenuSessionView {
            val meal = meals.createMeal(MealInput("两人清淡晚餐", "周末家宴",
                targetDishCount = 2, guests = listOf(GuestInput("来宾一", "成人"), GuestInput("来宾二", "成人")),
                restrictionsConfirmed = true))
            var draft = service.create(meal.id, CreateMenuSessionInput(key(), meal.version, scope))
            draft = next(service, draft)
            draft = next(service, draft, answer = MenuAnswersInput(availableMinutes = 30, notes = "不辣"))
            return next(service, draft)
        }

        val draft = proposal(RecipeScope.ALL)
        assertEquals(listOf("主菜", "配菜"), draft.items.map { it.role })
        assertTrue(draft.items.all { it.servings.compareTo(BigDecimal(2)) == 0 && it.flavors.none { flavor -> "辣" in flavor } })
        assertFalse(draft.items.any { it.name == "黄瓜拌木耳" })
        assertTrue(requireNotNull(draft.review.estimatedFinishSeconds) <= 30 * 60)
        assertEquals(false, draft.review.timeExceeded)

        val featured = proposal(RecipeScope.FEATURED)
        assertEquals(RecipeScope.FEATURED, featured.recipeScope)
        assertEquals(true, featured.review.timeExceeded)
    }
}

