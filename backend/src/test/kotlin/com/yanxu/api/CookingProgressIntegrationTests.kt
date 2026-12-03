package com.yanxu.api

import com.yanxu.api.phasethree.*
import com.yanxu.api.phasetwo.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Real proxied transactions; generated fixtures remain isolated in the dedicated integration database. */
@SpringBootTest
class CookingProgressIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val meals: MealService, private val cooking: CookingService,
    private val scheduler: CpSatScheduler, private val events: CookingEvents, private val json: JsonMapper,
    private val transactionManager: PlatformTransactionManager,
    private val ledger: InventoryLedger,
    private val historicalShoppingRepair: HistoricalShoppingRepair,
    private val accounts: com.yanxu.api.ops.OperationsAccounts,
    private val workspaces: com.yanxu.api.ops.PersonalWorkspaces,
) {
    private data class Step(val order: Int, val duration: Int = 60, val active: Boolean = true, val dependencies: String = "", val equipment: String? = null, val group: String? = null)
    private data class Fixture(val mealId: Long, val ingredient: Long, val recipeIds: List<Long>)
    private fun key() = UUID.randomUUID().toString()
    private fun fixture(vararg recipes: List<Step>): Fixture {
        val token = key()
        val ingredientName = "做饭专项食材 $token"
        jdbc.update("INSERT INTO ingredients(name,category,base_unit) VALUES(?,'蔬果','克')", ingredientName)
        val ingredient = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, ingredientName)!!
        val ids = recipes.mapIndexed { index, steps ->
            val name = "做饭专项菜 $index $token"
            jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin) VALUES(?,'热菜','家常','','初级',1,'USABLE','TEST_FIXTURE')", name)
            val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
            jdbc.update("UPDATE recipes SET workspace_id=? WHERE id=?", com.yanxu.api.ops.WorkspaceRequestContext.workspaceId(), id)
            jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,1,'克',FALSE)", id, ingredient, ingredientName)
            steps.forEach { step -> jdbc.update("""INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders,equipment_type,continuous_group,
                short_title,heat_level,technique,completion_criteria,troubleshooting,safety_note,min_duration_seconds,max_duration_seconds)
                VALUES(?,?,?,?,?,?,?,?,?,'小火','保持受热均匀','达到本菜明确完成标准','适量调整火力','注意蒸汽',?,?)""", id, step.order, "原版详细动作 ${step.order}", step.duration, step.active, step.dependencies, step.equipment, step.group, "原版短标题 ${step.order}", step.duration, step.duration + 30) }
            id
        }
        meals.adjustInventory(InventoryAdjustInput(ingredient, BigDecimal(ids.size), key(), "做饭专项期初库存"))
        val meal = meals.createMeal(MealInput("做饭专项 $token", "家庭聚餐", restrictionsConfirmed = true))
        meals.saveMenu(meal.id, MenuInput(meal.version, ids.map { MenuItemInput(it, BigDecimal.ONE) }))
        meals.confirmMenu(meal.id)
        val proposed = cooking.propose(meal.id, ProposeScheduleInput(meals.getMeal(meal.id).version, "SPEED"))
        assertTrue(proposed.solverStatus in setOf("OPTIMAL", "FEASIBLE"))
        cooking.adopt(meal.id, proposed.planId!!, AdoptScheduleInput(proposed.mealVersion))
        return Fixture(meal.id, ingredient, ids)
    }
    private fun start(f: Fixture): CookingOperationReceipt = cooking.startCooking(f.mealId, CookingStartInput(key(), meals.getMeal(f.mealId).version))
    private fun advance(mealId: Long, task: CookingTaskView, plan: ScheduleView = cooking.active(mealId), operationKey: String = key(), startNext: Boolean = true) =
        cooking.advance(mealId, CookingAdvanceInput(operationKey, plan.mealVersion, task.id, task.version, startNext))
    private fun balance(ingredient: Long) = jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=?", BigDecimal::class.java, ingredient)!!
    private fun count(table: String, mealId: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM $table WHERE meal_id=?", Int::class.java, mealId)!!
    private fun movements(ingredient: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?", Int::class.java, ingredient)!!

    @Test fun staleReadyMealReportsShortagesAndCanBeReconciledWithoutInventingStock() {
        val f = fixture(listOf(Step(1)))
        val before = meals.getMeal(f.mealId)
        // Historical writes changed the ledger before cross-meal reconciliation existed.
        TransactionTemplate(transactionManager).executeWithoutResult {
            ledger.consume(f.ingredient, BigDecimal.ONE, "克", "ADJUSTMENT", null, key(), "模拟历史出库")
        }
        val failure = assertThrows(Conflict::class.java) { start(f) }
        assertEquals("INSUFFICIENT_STOCK", failure.code)
        assertEquals(before.version, meals.getMeal(f.mealId).version)
        assertEquals(0, count("cooking_operations", f.mealId))

        historicalShoppingRepair.run(org.springframework.boot.DefaultApplicationArguments())
        val shopping = meals.shopping(f.mealId)
        assertEquals("SHOPPING", meals.getMeal(f.mealId).status)
        assertNull(cooking.active(f.mealId).planId)
        assertEquals(f.ingredient, shopping.lines.single().ingredientId)
        assertEquals(0, BigDecimal.ONE.compareTo(shopping.lines.single().requestedQuantity))
        assertEquals(shopping, meals.reconcileShoppingList(f.mealId))
        meals.adjustInventory(InventoryAdjustInput(f.ingredient, BigDecimal.ONE, key(), "补齐库存"))
        val plan = cooking.propose(f.mealId, ProposeScheduleInput(meals.getMeal(f.mealId).version, "SIMPLE"))
        cooking.adopt(f.mealId, plan.planId!!, AdoptScheduleInput(plan.mealVersion))
        val opened = start(f)
        advance(f.mealId, opened.schedule.currentAction!!.task)
        assertEquals("COMPLETED", meals.getMeal(f.mealId).status)
    }

    @Test fun personalKitchenIsUsedConsistentlyForPlanningAndStarting() {
        val session = accounts.register("kitchen-" + key().take(12), "kitchen-regression-password")
        val identity = workspaces.requireWorkspace(session.token)
        jdbc.update("INSERT INTO kitchen_configs(name,stove_burners,woks,steamers,rice_cookers,ovens,workspace_id) VALUES('个人厨房',1,1,0,0,0,?)", identity.workspaceId)
        com.yanxu.api.ops.WorkspaceRequestContext.install(identity)
        try {
            val f = fixture(listOf(Step(1, equipment = "WOK")))
            assertTrue(meals.getMeal(f.mealId).capabilities.canStartCooking)
            jdbc.update("UPDATE kitchen_configs SET stove_burners=2 WHERE workspace_id=?", identity.workspaceId)
            assertTrue(cooking.active(f.mealId).kitchenChanged)
            assertFalse(meals.getMeal(f.mealId).capabilities.canStartCooking)
            val replacement = cooking.propose(f.mealId, ProposeScheduleInput(meals.getMeal(f.mealId).version, "SIMPLE"))
            assertFalse(cooking.adopt(f.mealId, replacement.planId!!, AdoptScheduleInput(replacement.mealVersion)).kitchenChanged)
            val opened = start(f)
            assertEquals("START_MEAL", opened.action)
            assertEquals("COOKING", meals.getMeal(f.mealId).status)
        } finally {
            com.yanxu.api.ops.WorkspaceRequestContext.install(null)
        }
    }

    @Test fun openingAndAdvancingAreAtomicAndReplayTheOriginalReceiptAfterLaterProgress() {
        val f = fixture(listOf(Step(1), Step(2, dependencies = "1")))
        val open = CookingStartInput(key(), meals.getMeal(f.mealId).version)
        val first = cooking.startCooking(f.mealId, open)
        assertEquals("START_MEAL", first.action)
        assertEquals("RUNNING", first.schedule.currentAction!!.task.state)
        assertEquals(0, balance(f.ingredient).compareTo(BigDecimal.ZERO))
        assertEquals(2, movements(f.ingredient))
        assertEquals(first, cooking.startCooking(f.mealId, open))
        val running = first.schedule.currentAction!!.task
        val input = CookingAdvanceInput(key(), first.schedule.mealVersion, running.id, running.version)
        val next = cooking.advance(f.mealId, input)
        assertEquals(running.id, next.completedTaskId)
        assertNotNull(next.startedTaskId)
        assertEquals(1, next.schedule.completedTaskCount)
        assertEquals(1, next.schedule.tasks.count { it.state == "RUNNING" })
        val last = next.schedule.tasks.single { it.state == "RUNNING" }
        advance(f.mealId, last)
        assertEquals("COMPLETED", meals.getMeal(f.mealId).status)
        assertEquals(next, cooking.advance(f.mealId, input))
        assertEquals(next, cooking.operation(f.mealId, input.operationKey))
        assertEquals(first, cooking.startCooking(f.mealId, open))
        assertEquals(2, movements(f.ingredient))
        assertEquals(3, count("cooking_operations", f.mealId))
        assertThrows(Conflict::class.java) { cooking.advance(f.mealId, input.copy(startNext = false)) }
    }

    @Test fun staleProjectionDoesNotCompleteAnotherStepAndConcurrentDuplicateCommitsOnlyOnce() {
        val f = fixture(listOf(Step(1), Step(2, dependencies = "1"), Step(3, dependencies = "2")))
        val first = start(f)
        val task = first.schedule.tasks.single { it.state == "RUNNING" }
        val request = CookingAdvanceInput(key(), first.schedule.mealVersion, task.id, task.version)
        val executor = Executors.newFixedThreadPool(2)
        val gate = CountDownLatch(1)
        try {
            val futures = (1..2).map { executor.submit(Callable { gate.await(); cooking.advance(f.mealId, request) }) }
            gate.countDown()
            val receipts = futures.map { it.get(20, TimeUnit.SECONDS) }
            assertEquals(receipts[0], receipts[1])
            assertEquals(1, cooking.active(f.mealId).completedTaskCount)
            assertEquals(2, count("cooking_operations", f.mealId))
            assertThrows(Conflict::class.java) { cooking.advance(f.mealId, request.copy(operationKey = key())) }
            assertEquals(1, cooking.active(f.mealId).completedTaskCount)
        } finally { executor.shutdownNow() }
    }

    @Test fun simultaneousDifferentKeysCannotAdvanceTwiceFromTheSameSnapshot() {
        val f = fixture(listOf(Step(1), Step(2, dependencies = "1")))
        val started = start(f)
        val task = started.schedule.currentAction!!.task
        val executor = Executors.newFixedThreadPool(2)
        val gate = CountDownLatch(1)
        try {
            val futures = (1..2).map { executor.submit(Callable {
                gate.await()
                try { cooking.advance(f.mealId, CookingAdvanceInput(key(), started.schedule.mealVersion, task.id, task.version)); true } catch (_: Conflict) { false }
            }) }
            gate.countDown()
            assertEquals(1, futures.count { it.get(20, TimeUnit.SECONDS) })
            assertEquals(1, cooking.active(f.mealId).completedTaskCount)
            assertEquals(2, count("cooking_operations", f.mealId))
        } finally { executor.shutdownNow() }
    }

    @Test fun passiveWaitingAllowsIndependentDishButNeverStartsAStillDependentTask() {
        val f = fixture(listOf(Step(1, 10), Step(2, 300, false, "1"), Step(3, 10, true, "2")), listOf(Step(1, 30)))
        val first = start(f)
        assertTrue(first.schedule.currentAction!!.task.dishName.contains("专项菜 0"))
        val waitingStarted = advance(f.mealId, first.schedule.currentAction!!.task)
        val passive = waitingStarted.schedule.tasks.single { it.state == "RUNNING" && !it.activeCook }
        assertEquals("START", waitingStarted.schedule.currentAction!!.action)
        assertEquals(passive.id, waitingStarted.schedule.parallelWaiting.single().task.id)
        assertTrue(waitingStarted.schedule.parallelWaiting.single().canExecute)
        val independent = waitingStarted.schedule.currentAction!!.task
        val manualStart = TaskActionInput(independent.version, key(), waitingStarted.schedule.mealVersion)
        val working = cooking.startTask(f.mealId, independent.id, manualStart)
        assertEquals(working, cooking.startTask(f.mealId, independent.id, manualStart))
        assertEquals(working, cooking.operation(f.mealId, manualStart.operationKey!!).schedule)
        val onlyWait = advance(f.mealId, working.tasks.single { it.id == independent.id })
        assertNull(onlyWait.startedTaskId)
        assertEquals("WAIT", onlyWait.schedule.currentAction!!.action)
        assertNotNull(onlyWait.schedule.blockedReason)
        assertFalse(onlyWait.schedule.tasks.single { it.stepOrder == 3 }.canStart)
        val expired = Instant.now().minusSeconds(301).toEpochMilli()
        jdbc.update("UPDATE cooking_tasks SET actual_started_epoch_millis=? WHERE id=?", expired, passive.id)
        val due = cooking.active(f.mealId)
        assertEquals("RUNNING", due.currentAction!!.task.state)
        assertEquals(0, due.currentAction!!.task.remainingSeconds)
        assertEquals("CHECK", due.currentAction!!.action)
        assertThrows(Conflict::class.java) { cooking.propose(f.mealId, ProposeScheduleInput(due.mealVersion, "SPEED")) }
        val finish = advance(f.mealId, due.currentAction!!.task, due)
        assertEquals(3, finish.schedule.tasks.single { it.id == finish.startedTaskId }.stepOrder)
    }

    @Test fun manualCompletionBeforeEstimatedTimeIsAllowedAndOptionalKeyCanRecoverIt() {
        val f = fixture(listOf(Step(1, 600, false)))
        val opened = start(f)
        val task = opened.schedule.currentAction!!.task
        assertEquals("WAIT", opened.schedule.currentAction!!.action)
        assertTrue(opened.schedule.currentAction!!.canExecute)
        assertTrue(task.remainingSeconds > 0)
        val input = TaskActionInput(task.version, key(), opened.schedule.mealVersion)
        val complete = cooking.completeTask(f.mealId, task.id, input)
        assertEquals(1, complete.completedTaskCount)
        assertEquals(complete, cooking.completeTask(f.mealId, task.id, input))
        assertEquals(complete, cooking.operation(f.mealId, input.operationKey!!).schedule)
        assertEquals("COMPLETED", meals.getMeal(f.mealId).status)
    }

    @Test fun startFailureAfterInventoryWritesRollsBackBalancesAllocationsTasksAndReceipt() {
        val f = fixture(listOf(Step(1)))
        val before = meals.getMeal(f.mealId)
        val beforeMovements = movements(f.ingredient)
        val throwingEvents = mock(CookingEvents::class.java)
        doThrow(IllegalStateException("模拟提交前异常")).`when`(throwingEvents).publishAfterCommit(anyLong(), anyString())
        val failing = CookingService(jdbc, scheduler, throwingEvents, meals, json, Clock.systemUTC())
        assertThrows(IllegalStateException::class.java) {
            TransactionTemplate(transactionManager).execute { failing.startCooking(f.mealId, CookingStartInput(key(), before.version)) }
        }
        assertEquals("READY", meals.getMeal(f.mealId).status)
        assertEquals(before.version, meals.getMeal(f.mealId).version)
        assertEquals(0, balance(f.ingredient).compareTo(BigDecimal.ONE))
        assertEquals(beforeMovements, movements(f.ingredient))
        assertEquals(0, count("inventory_allocations", f.mealId))
        assertEquals(0, count("cooking_operations", f.mealId))
        assertTrue(cooking.active(f.mealId).tasks.all { it.state == "NOT_STARTED" })
    }

    @Test fun reentryAndReplanPreserveEpochAndDetailedRecipeSnapshot() {
        val f = fixture(listOf(Step(1, 600), Step(2, 60, dependencies = "1")))
        val opened = start(f)
        val original = opened.schedule.tasks.first()
        jdbc.update("UPDATE recipe_steps SET short_title='后改标题',instruction_text='后改动作' WHERE recipe_id=?", f.recipeIds.single())
        val startInstant = Instant.ofEpochMilli(original.actualStartedEpochMillis!!)
        jdbc.update("UPDATE cooking_tasks SET actual_started_at='1999-01-01 00:00:00' WHERE id=?", original.id)
        val fixed = CookingService(jdbc, scheduler, events, meals, json, Clock.fixed(startInstant.plusSeconds(37), ZoneOffset.UTC))
        val reopened = fixed.active(f.mealId)
        val same = reopened.tasks.single { it.id == original.id }
        assertEquals(563, same.remainingSeconds)
        assertEquals("EPOCH", same.timerSource)
        assertEquals(startInstant.plusSeconds(600).toEpochMilli(), same.dueAtEpochMillis)
        assertEquals(ZoneOffset.ofHours(8), reopened.serverNow!!.offset)
        assertEquals("原版短标题 1", same.shortTitle)
        assertEquals("原版详细动作 1", same.instruction)
        assertEquals("达到本菜明确完成标准", same.completionCriteria)
        val proposal = cooking.propose(f.mealId, ProposeScheduleInput(reopened.mealVersion, "SPEED"))
        val adopted = cooking.adopt(f.mealId, proposal.planId!!, AdoptScheduleInput(proposal.mealVersion))
        val after = adopted.tasks.single { it.id == original.id }
        assertEquals(original.actualStartedEpochMillis, after.actualStartedEpochMillis)
        assertEquals(original.version, after.version)
        assertEquals("RUNNING", after.state)
        assertEquals(0, after.plannedStartSeconds)
    }

    @Test fun legacyWallTimeIsExplicitlyLabelledAndDoesNotRewriteExecutionFacts() {
        val f = fixture(listOf(Step(1, 600, false)))
        val original = start(f).schedule.tasks.single()
        jdbc.update("UPDATE cooking_tasks SET actual_started_epoch_millis=NULL,actual_started_at=? WHERE id=?", LocalDateTime.parse("2026-10-05T18:00:00"), original.id)
        val fixed = CookingService(jdbc, scheduler, events, meals, json, Clock.fixed(Instant.parse("2026-10-05T10:00:37Z"), ZoneOffset.UTC))
        val read = fixed.active(f.mealId)
        assertEquals(563, read.tasks.single().remainingSeconds)
        assertEquals("LEGACY_LOCAL", read.tasks.single().timerSource)
        assertTrue(read.currentAction!!.reason!!.contains("历史记录"))
        assertEquals(original.version, read.tasks.single().version)
        assertNull(jdbc.queryForObject("SELECT actual_started_epoch_millis FROM cooking_tasks WHERE id=?", Long::class.javaObjectType, original.id))
    }
}

