package com.yanxu.api

import com.yanxu.api.menusession.*
import com.yanxu.api.phasetwo.*
import com.yanxu.api.phasethree.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Proxied, committed transactions exercise the same menu/purchase/cooking boundary as the app. */
@SpringBootTest
class PhaseFiveAcceptanceIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val meals: MealService,
    private val planning: MenuPlanningService, private val cooking: CookingService,
) {
    @BeforeEach fun isolatedDatabaseOnly() {
        val database = jdbc.queryForObject("SELECT DATABASE()", String::class.java)!!
        check(Regex(".*_test(?:_|$).*").matches(database)) { "P5 acceptance requires a dedicated test database; refusing $database" }
    }

    @Test fun everydayDinnerCompletesFromMenuDialogueWithoutRepeatedConfirmations() =
        exerciseScenario("日常晚餐", "省时家常", listOf(GuestInput("家人一", "成人"), GuestInput("家人二", "成人")), 2)

    @Test fun holidayVeganFamilyCompletesWithDietaryConstraintsAndParallelWaiting() =
        exerciseScenario("春节家宴", "丰盛家宴", listOf(
            GuestInput("素食家人", "成人", dietaryRestrictions = listOf("全素")),
            GuestInput("海鲜过敏来宾", "成人", allergies = listOf("甲壳类")),
            GuestInput("长辈", "老年"), GuestInput("家人", "成人"),
        ), 3)

    @Test fun gatheringWithChildrenCompletesAndReplanningPreservesExecutedFacts() =
        exerciseScenario("朋友聚餐", "清爽家常", listOf(
            GuestInput("花生过敏来宾", "成人", allergies = listOf("花生")),
            GuestInput("孩子", "儿童"), GuestInput("朋友", "成人"), GuestInput("长辈", "老年"),
        ), 3, replan = true)

    @Test fun fractionalAndTinyPortionsRoundOnceAtTheSharedInventoryPrecision() {
        data class Case(val ingredientQuantity: String, val baseServings: String, val portion: String, val dishes: Int, val expected: String)
        val cases = listOf(
            Case("1", "3", "1", 1, "0.334"),
            Case("0.001", "1", "0.3", 2, "0.001"),
            Case("0.001", "50", "0.01", 1, "0.001"),
        )
        cases.forEach { case ->
            val ingredient = ingredient()
            val recipes = (1..case.dishes).map { recipe(ingredient, "SIMPLE", BigDecimal(case.ingredientQuantity), BigDecimal(case.baseServings)) }
            val made = meals.createMeal(MealInput("P5份量精度-${key()}", "日常晚餐", guests = listOf(GuestInput("来宾", "成人")), restrictionsConfirmed = true))
            meals.saveMenu(made.id, MenuInput(made.version, recipes.map { MenuItemInput(it.recipeId, BigDecimal(case.portion)) }))
            val shopping = meals.confirmMenu(made.id)
            assertNumber(case.expected, shopping.lines.single().requestedQuantity)
            buyRemaining(made.id)
            adopt(made.id)
            val started = cooking.startCooking(made.id, CookingStartInput(key(), meals.getMeal(made.id).version))
            assertNotNull(started.startedTaskId)
            assertNumber("0", balance(ingredient))
            assertNumber(case.expected, jdbc.queryForObject("SELECT -SUM(delta_quantity) FROM inventory_movements WHERE ingredient_id=? AND source_type='COOKING'", BigDecimal::class.java, ingredient)!!)
            assertLedger(ingredient)
            finishMeal(made.id)
        }
    }

    @Test fun consumedPurchaseCannotBeUncheckedButUnusedRemainderCanBeCorrected() {
        val ingredient = ingredient()
        val source = menuFromDialogue("库存采购", "清爽家常", listOf(GuestInput("备餐者", "成人")), listOf(recipe(ingredient, "SIMPLE", BigDecimal.ONE)))
        val original = meals.shopping(source.id).lines.single()
        val purchase = SetPurchasedInput(true, original.suggestedPurchaseQuantity, expectedVersion = original.version, operationKey = key())
        meals.setPurchased(source.id, original.id, purchase)
        val consumer = menuFromDialogue("另一餐", "省时家常", listOf(GuestInput("另一位家人", "成人")), listOf(recipe(ingredient, "SIMPLE", BigDecimal("0.4"))))
        assertTrue(meals.shopping(consumer.id).lines.isEmpty())
        adopt(consumer.id)
        val command = CookingStartInput(key(), meals.getMeal(consumer.id).version)
        val start = cooking.startCooking(consumer.id, command)
        assertEquals(start.startedTaskId, cooking.startCooking(consumer.id, command).startedTaskId)
        var bought = meals.shopping(source.id).purchasedLines.single()
        assertNumber("0.4", bought.consumedQuantity!!)
        assertNumber("0.6", bought.reversibleQuantity)
        assertEquals(consumer.id, bought.consumptionRecords.single().mealId)
        assertFalse(bought.canUndo)
        val undo = SetPurchasedInput(false, expectedVersion = bought.version, operationKey = key())
        val rejection = assertThrows(Conflict::class.java) { meals.setPurchased(source.id, bought.id, undo) }
        assertEquals("PURCHASE_ALREADY_CONSUMED", rejection.code)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM purchase_operations WHERE operation_key=?", Int::class.java, undo.operationKey))
        assertNumber("0.6", balance(ingredient))
        val correction = SetPurchasedInput(true, BigDecimal("0.4"), expectedVersion = bought.version, operationKey = key())
        meals.setPurchased(source.id, bought.id, correction)
        bought = meals.shopping(source.id).purchasedLines.single()
        assertNumber("0.4", bought.boughtQuantity!!)
        assertNumber("0", bought.reversibleQuantity)
        assertNumber("0.4", bought.consumedQuantity!!)
        val count = movements(ingredient)
        meals.setPurchased(source.id, original.id, purchase) // Old success is replayed, never applied again.
        meals.setPurchased(source.id, original.id, correction)
        assertEquals(count, movements(ingredient))
        assertNumber("0", balance(ingredient))
        assertNumber("0.4", meals.shopping(source.id).purchasedLines.single().boughtQuantity!!)
        finishMeal(consumer.id)
        assertLedger(ingredient)
    }

    @Test fun purchaseUndoAndAtomicMealStartHaveExactlyOneWinner() {
        val dish = recipe(ingredient(), "SIMPLE")
        val meal = menuFromDialogue("并发验收", "省时家常", listOf(GuestInput("来宾", "成人")), listOf(dish))
        buyRemaining(meal.id)
        adopt(meal.id)
        val line = meals.shopping(meal.id).purchasedLines.single()
        val start = CookingStartInput(key(), meals.getMeal(meal.id).version)
        val undo = SetPurchasedInput(false, expectedVersion = line.version, operationKey = key())
        val gate = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val a = executor.submit(Callable { gate.await(); succeeds { cooking.startCooking(meal.id, start) } })
            val b = executor.submit(Callable { gate.await(); succeeds { meals.setPurchased(meal.id, line.id, undo) } })
            gate.countDown()
            assertEquals(1, listOf(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS)).count { it })
            val latest = meals.getMeal(meal.id)
            assertNumber("0", balance(dish.ingredientId))
            assertEquals(2, movements(dish.ingredientId))
            if (latest.status == "COOKING") {
                assertEquals(1, cooking.active(meal.id).tasks.count { it.state == "RUNNING" })
                assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM cooking_operations WHERE meal_id=?", Int::class.java, meal.id))
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM purchase_operations WHERE operation_key=?", Int::class.java, undo.operationKey))
            } else {
                assertEquals("SHOPPING", latest.status)
                assertTrue(cooking.active(meal.id).tasks.isEmpty())
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM cooking_operations WHERE meal_id=?", Int::class.java, meal.id))
            }
            assertLedger(dish.ingredientId)
        } finally { executor.shutdownNow() }
    }

    @Test fun invalidPriceNeverBecomesAnUnknownCommittedPurchase() {
        val dish = recipe(ingredient(), "SIMPLE")
        val meal = menuFromDialogue("价格校验", "省时家常", listOf(GuestInput("来宾", "成人")), listOf(dish))
        val line = meals.shopping(meal.id).lines.single()
        listOf(BigDecimal("100000000"), BigDecimal("0.00001"), BigDecimal("-1")).forEach { price ->
            val input = SetPurchasedInput(true, line.suggestedPurchaseQuantity, price, line.version, key())
            assertThrows(IllegalArgumentException::class.java) { meals.setPurchased(meal.id, line.id, input) }
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM purchase_operations WHERE operation_key=?", Int::class.java, input.operationKey))
            assertEquals(line.version, meals.shopping(meal.id).lines.single().version)
            assertNumber("0", balance(dish.ingredientId))
        }
        val input = SetPurchasedInput(true, line.suggestedPurchaseQuantity, BigDecimal("0.0123"), line.version, key())
        meals.setPurchased(meal.id, line.id, input)
        assertNumber("0.0123", meals.shopping(meal.id).purchasedLines.single().actualUnitPrice!!)
        assertEquals(1, movements(dish.ingredientId))
        assertLedger(dish.ingredientId)
    }

    private fun exerciseScenario(occasion: String, style: String, guests: List<GuestInput>, dishes: Int, replan: Boolean = false) {
        val recipes = listOf(recipe(ingredient(), "VEGETABLE"), recipe(ingredient("谷物"), "RICE")) +
            if (dishes == 3) listOf(recipe(ingredient(), "SOUP")) else emptyList()
        val meal = menuFromDialogue(occasion, style, guests, recipes)
        val first = meals.shopping(meal.id).lines.first()
        val buy = SetPurchasedInput(true, first.suggestedPurchaseQuantity, expectedVersion = first.version, operationKey = key())
        meals.setPurchased(meal.id, first.id, buy)
        val bought = meals.shopping(meal.id).purchasedLines.single()
        assertTrue(bought.canUndo)
        assertNumber(buy.quantity!!.toPlainString(), balance(first.ingredientId))
        val undo = SetPurchasedInput(false, expectedVersion = bought.version, operationKey = key())
        meals.setPurchased(meal.id, first.id, undo)
        meals.setPurchased(meal.id, first.id, undo)
        assertNumber("0", balance(first.ingredientId))
        val movementCount = movements(first.ingredientId)
        val oldReceipt = meals.purchaseOperation(meal.id, buy.operationKey)
        assertTrue(oldReceipt.purchasedLines.any { it.id == first.id })
        meals.setPurchased(meal.id, first.id, buy)
        assertEquals(movementCount, movements(first.ingredientId))
        assertTrue(meals.shopping(meal.id).purchasedLines.none { it.id == first.id })
        assertEquals(first.id, meals.shopping(meal.id).lines.first { it.ingredientId == first.ingredientId }.id)
        buyRemaining(meal.id)
        assertEquals("READY", meals.getMeal(meal.id).status)
        adopt(meal.id)
        val input = CookingStartInput(key(), meals.getMeal(meal.id).version)
        val start = cooking.startCooking(meal.id, input)
        assertNotNull(start.startedTaskId)
        val version = meals.getMeal(meal.id).version
        val repeated = cooking.startCooking(meal.id, input)
        assertEquals(start.startedTaskId, repeated.startedTaskId)
        assertEquals(start.schedule.mealVersion, repeated.schedule.mealVersion)
        assertEquals(start.startedTaskId, cooking.operation(meal.id, input.operationKey).startedTaskId)
        assertEquals(version, meals.getMeal(meal.id).version)
        assertEquals(1, cooking.active(meal.id).tasks.count { it.state == "RUNNING" })
        assertThrows(Conflict::class.java) { cooking.startCooking(meal.id, input.copy(expectedMealVersion = version)) }
        recipes.forEach { assertNumber("0", balance(it.ingredientId)); assertLedger(it.ingredientId) }
        val completed = finishMeal(meal.id, replan)
        assertTrue(completed.tasks.all { it.state == "COMPLETED" && it.version == 2L })
        assertTrue(completed.tasks.all { it.actualStartedEpochMillis != null && it.actualCompletedEpochMillis != null && it.timerSource == "EPOCH" })
        assertTrue(completed.tasks.all { !it.shortTitle.isNullOrBlank() && !it.completionCriteria.isNullOrBlank() })
        assertEquals(completed.totalTaskCount, completed.completedTaskCount)
        assertNull(completed.currentAction)
        assertTrue(completed.parallelWaiting.isEmpty())
        val finalMeal = meals.getMeal(meal.id)
        val historical = completed.tasks.associate { it.id to fact(it) }
        assertEquals("COMPLETED", finalMeal.status)
        assertFalse(finalMeal.capabilities.canEditArrangement)
        assertThrows(IllegalArgumentException::class.java) { meals.editMeal(meal.id, EditMealInput(finalMeal.version, "不能覆盖历史", occasion, guests = guests, restrictionsConfirmed = true)) }
        assertThrows(IllegalArgumentException::class.java) { cooking.propose(meal.id, ProposeScheduleInput(finalMeal.version, "SPEED")) }
        assertEquals(historical, cooking.active(meal.id).tasks.associate { it.id to fact(it) })
        recipes.forEach { assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=? AND source_type='COOKING'", Int::class.java, it.ingredientId)); assertLedger(it.ingredientId) }
    }

    private fun menuFromDialogue(occasion: String, style: String, guests: List<GuestInput>, recipes: List<Dish>): MealView {
        val made = meals.createMeal(MealInput("P5-$occasion-${key()}", occasion, guests = guests, restrictionsConfirmed = true))
        var view = planning.create(made.id, CreateMenuSessionInput(key(), made.version))
        fun turn(action: String = "ANSWER", answer: MenuAnswersInput? = null, recipeId: Long? = null) {
            view = planning.turn(made.id, view.id, MenuTurnInput(key(), view.version, action, answer, recipeId = recipeId))
        }
        assertEquals("SCENE", view.stage)
        turn(answer = MenuAnswersInput(occasion = occasion, style = style, regionCode = "110000", channel = "FARMERS_RETAIL"))
        turn(answer = MenuAnswersInput(availableMinutes = 120))
        recipes.forEach { turn("SELECT_ANCHOR", recipeId = it.recipeId) }
        turn()
        view.items.filter { it.recipeId !in recipes.map(Dish::recipeId) }.forEach { turn("REMOVE", recipeId = it.recipeId) }
        turn("REVIEW")
        assertEquals("RULES", view.mode)
        assertTrue(view.review.canApply, view.review.blockers.joinToString(";"))
        assertEquals(recipes.map(Dish::recipeId).toSet(), view.items.map { it.recipeId }.toSet())
        assertTrue(meals.getMeal(made.id).items.isEmpty())
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM cooking_tasks WHERE meal_id=?", Int::class.java, made.id))
        val input = ApplyMenuSessionInput(key(), view.version, view.mealVersion)
        val applied = planning.apply(made.id, view.id, input)
        assertEquals(applied.version, planning.apply(made.id, view.id, input).version)
        assertEquals("APPLIED", applied.stage)
        return meals.getMeal(made.id)
    }

    private fun finishMeal(mealId: Long, replan: Boolean = false): ScheduleView {
        var observedPassive = false
        var replanned = false
        repeat(100) { index ->
            val current = cooking.active(mealId)
            assertResources(current)
            if (current.tasks.all { it.state == "COMPLETED" }) {
                if (current.tasks.any { !it.activeCook }) assertTrue(observedPassive)
                return current
            }
            observedPassive = observedPassive || current.tasks.any { it.state == "RUNNING" && !it.activeCook }
            if (replan && index > 1 && !replanned) {
                val history = current.tasks.filter { it.state != "NOT_STARTED" }.associate { it.id to fact(it) }
                val proposal = cooking.propose(mealId, ProposeScheduleInput(current.mealVersion, "SPEED"))
                assertTrue(proposal.solverStatus in setOf("OPTIMAL", "FEASIBLE"))
                cooking.adopt(mealId, proposal.planId!!, AdoptScheduleInput(proposal.mealVersion))
                val after = cooking.active(mealId).tasks.associateBy { it.id }
                history.forEach { (id, expected) -> assertEquals(expected, fact(after.getValue(id))) }
                replanned = true
                return@repeat
            }
            val action = current.currentAction ?: throw AssertionError("No executable or checkable action: ${current.blockedReason}")
            assertTrue(action.canExecute)
            if (action.action == "START") {
                assertTrue(action.task.canStart)
                val input = TaskActionInput(action.task.version, key(), current.mealVersion)
                val next = cooking.startTask(mealId, action.task.id, input)
                assertEquals(current.tasks.count { it.state == "NOT_STARTED" } - 1, next.tasks.count { it.state == "NOT_STARTED" })
            } else {
                // Represents an explicit user check, including early completion of a passive step.
                assertTrue(action.action in setOf("COMPLETE", "WAIT", "CHECK"))
                val input = CookingAdvanceInput(key(), current.mealVersion, action.task.id, action.task.version)
                val receipt = cooking.advance(mealId, input)
                assertEquals(action.task.id, receipt.completedTaskId)
                assertEquals(current.completedTaskCount + 1, receipt.schedule.completedTaskCount)
                assertTrue(receipt.schedule.tasks.count { it.state == "NOT_STARTED" } >= current.tasks.count { it.state == "NOT_STARTED" } - 1)
                val repeated = cooking.advance(mealId, input)
                assertEquals(receipt.completedTaskId, repeated.completedTaskId)
                assertEquals(receipt.startedTaskId, repeated.startedTaskId)
                assertEquals(receipt.schedule.mealVersion, repeated.schedule.mealVersion)
                assertEquals(receipt.schedule.mealVersion, cooking.active(mealId).mealVersion)
                assertEquals(receipt.completedTaskId, cooking.operation(mealId, input.operationKey).completedTaskId)
            }
        }
        throw AssertionError("Meal did not complete in a bounded number of user actions")
    }

    private fun buyRemaining(mealId: Long) {
        repeat(30) {
            val line = meals.shopping(mealId).lines.firstOrNull() ?: return
            assertTrue(line.canPurchase, line.purchaseReason)
            meals.setPurchased(mealId, line.id, SetPurchasedInput(true, line.suggestedPurchaseQuantity, expectedVersion = line.version, operationKey = key()))
        }
        throw AssertionError("Shopping did not converge")
    }
    private fun adopt(mealId: Long): ScheduleView {
        val proposal = cooking.propose(mealId, ProposeScheduleInput(meals.getMeal(mealId).version, "SPEED"))
        assertTrue(proposal.solverStatus in setOf("OPTIMAL", "FEASIBLE"))
        return cooking.adopt(mealId, proposal.planId!!, AdoptScheduleInput(proposal.mealVersion))
    }
    private data class Dish(val ingredientId: Long, val recipeId: Long)
    private data class Step(val title: String, val active: Boolean, val equipment: String? = null, val group: String? = null, val seconds: Int = 30)
    private fun ingredient(category: String = "蔬果"): Long {
        val name = "P5验收食材-${key()}"
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,'',?,'克')", name, category)
        return jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, name)!!
    }
    private fun recipe(ingredient: Long, kind: String, quantity: BigDecimal = BigDecimal.ONE, baseServings: BigDecimal = BigDecimal.ONE): Dish {
        val steps = when (kind) {
            "RICE" -> listOf(Step("淘洗与加水", true), Step("煮饭等待", false, "电饭煲", "rice", 60), Step("检查米饭", true, "电饭煲", "rice"))
            "SOUP" -> listOf(Step("准备汤料", true), Step("加热煮开", true, "蒸锅", "soup"), Step("小火等待", false, "蒸锅", "soup", 60), Step("检查汤汁", true, "蒸锅", "soup"))
            "VEGETABLE" -> listOf(Step("清洗切配", true), Step("热锅下料", true, "炒锅", "wok"), Step("翻炒蔬菜", true, "炒锅", "wok"), Step("检查出锅", true, "炒锅", "wok"))
            else -> listOf(Step("核对并完成", true))
        }
        val name = "P5验收-$kind-${key()}"
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin) VALUES(?,?,'家常','清淡','普通',?,'USABLE','USER')", name, if (kind == "RICE") "主食" else if (kind == "SOUP") "汤品" else "热菜", baseServings)
        val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        val ingredientName = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, ingredient)!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,?,'克',FALSE)", id, ingredient, ingredientName, quantity)
        steps.forEachIndexed { index, step ->
            jdbc.update("""INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,equipment_type,continuous_group,depends_on_orders,short_title,heat_level,technique,completion_criteria,troubleshooting,safety_note,min_duration_seconds,max_duration_seconds)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""", id, index + 1, "P5验收：${step.title}，按指定方法操作并检查完成标准。", step.seconds, step.active, step.equipment, step.group, if (index == 0) "" else index.toString(), step.title, "按步骤调整", "检查均匀程度后继续", "实际检查通过后确认完成", "未完成则继续观察", "接触热锅时使用隔热防护", step.seconds, step.seconds + 30)
        }
        return Dish(ingredient, id)
    }
    private data class Fact(val state: String, val version: Long, val started: Long?, val completed: Long?, val instruction: String, val criteria: String?)
    private fun fact(task: CookingTaskView) = Fact(task.state, task.version, task.actualStartedEpochMillis, task.actualCompletedEpochMillis, task.instruction, task.completionCriteria)
    private fun assertResources(view: ScheduleView) {
        val running = view.tasks.filter { it.state == "RUNNING" }
        assertTrue(running.count { it.activeCook } <= 1, "Only one active cook can run at a time")
        val capacities = jdbc.queryForMap("SELECT stove_burners,woks,steamers,rice_cookers,ovens FROM kitchen_configs ORDER BY id LIMIT 1")
        fun cap(name: String) = (capacities.getValue(name) as Number).toInt()
        assertTrue(running.count { it.equipmentType in setOf("炒锅", "WOK") } <= cap("woks"))
        assertTrue(running.count { it.equipmentType in setOf("蒸锅", "STEAMER") } <= cap("steamers"))
        assertTrue(running.count { it.equipmentType in setOf("炒锅", "WOK", "蒸锅", "STEAMER", "灶台", "炉灶", "BURNER") } <= cap("stove_burners"))
        assertTrue(running.count { it.equipmentType in setOf("电饭煲", "RICE_COOKER") } <= cap("rice_cookers"))
        assertNotNull(view.serverNowEpochMillis)
        assertEquals(8 * 3600, view.serverNow!!.offset.totalSeconds)
    }
    private fun assertLedger(ingredient: Long) {
        val remaining = jdbc.queryForObject("SELECT COALESCE(SUM(remaining_quantity),0) FROM inventory_lots WHERE ingredient_id=?", BigDecimal::class.java, ingredient)!!
        assertEquals(0, balance(ingredient).compareTo(remaining))
        assertTrue(remaining >= BigDecimal.ZERO)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_lots l WHERE ingredient_id=? AND initial_quantity<>remaining_quantity+(SELECT COALESCE(SUM(quantity),0) FROM inventory_allocations a WHERE a.lot_id=l.id)", Int::class.java, ingredient))
    }
    private fun movements(ingredient: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?", Int::class.java, ingredient)!!
    private fun balance(ingredient: Long) = jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=?", BigDecimal::class.java, ingredient) ?: BigDecimal.ZERO
    private fun assertNumber(expected: String, actual: BigDecimal) = assertEquals(0, BigDecimal(expected).compareTo(actual), "Expected $expected, actual $actual")
    private fun key() = UUID.randomUUID().toString()
    private fun succeeds(action: () -> Unit): Boolean = try { action(); true } catch (_: Conflict) { false } catch (_: IllegalArgumentException) { false }
}
