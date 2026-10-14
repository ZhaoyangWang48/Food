package com.yanxu.api

import com.yanxu.api.phasetwo.*
import com.yanxu.api.phasethree.*
import org.junit.jupiter.api.Assertions.*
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

/** Separate proxied transactions verify rollback, FIFO allocation and retry/concurrency behaviour. */
@SpringBootTest
class MealInteractionIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val cooking: CookingService,
    private val restrictions: RestrictionEvaluator,
) {
    @Test fun readyMealCanEditTitleWithoutDiscardingScheduleAndCanSaveRealRestrictions() {
        val f = fixture()
        buyAll(f.mealId)
        val plan = adopt(f.mealId)
        val current = meals.getMeal(f.mealId)
        assertTrue(current.capabilities.canEditArrangement)
        assertTrue(current.capabilities.canStartCooking)
        val titleInput = editInput(current, title = "仅改名称-${key()}")
        val preview = meals.previewEdit(current.id, titleInput)
        assertEquals(listOf("title"), preview.changedFields)
        assertFalse(preview.scheduleInvalidated)
        assertEquals(current, meals.getMeal(current.id))
        val renamed = meals.editMeal(current.id, titleInput)
        assertEquals(plan.planId, cooking.active(current.id).planId)
        assertEquals("READY", renamed.status)
        val ingredientName = ingredientName(f.ingredient)
        val changedInput = editInput(renamed, guests = listOf(GuestInput("有过敏的来宾", "成人", listOf(ingredientName))))
        val impact = meals.previewEdit(current.id, changedInput)
        assertTrue(impact.participantsChanged)
        assertTrue(impact.scheduleInvalidated)
        assertEquals(f.recipe, impact.menuConflicts.single().recipeId)
        val saved = meals.editMeal(current.id, changedInput)
        assertEquals("DRAFT", saved.status)
        assertEquals(listOf(ingredientName), saved.participants.single().allergies)
        assertFalse(saved.capabilities.canConfirmMenu)
        assertFalse(saved.capabilities.canStartCooking)
        assertThrows(IllegalArgumentException::class.java) { meals.confirmMenu(saved.id) }
        assertThrows(IllegalArgumentException::class.java) { meals.startCooking(saved.id, StartCookingInput(key())) }
        assertEquals(1, meals.shopping(saved.id).purchasedLines.size)
        assertNumber("1", balance(f.ingredient))
        assertLedger(f.ingredient)
    }

    @Test fun participantCountPreviewSuggestsButDoesNotApplyServingsOrStockChanges() {
        val f = fixture()
        val current = meals.getMeal(f.mealId)
        val input = editInput(current, guests = listOf(GuestInput("来宾一", "成人"), GuestInput("来宾二", "成人")))
        val preview = meals.previewEdit(f.mealId, input)
        assertNumber("2", preview.servingSuggestions.single().suggestedServings)
        assertNumber("2", preview.shoppingChanges.single().suggestedRequestedQuantity)
        assertEquals(current, meals.getMeal(f.mealId))
        val changed = meals.editMeal(f.mealId, input)
        assertNumber("1", changed.items.single().servings)
        assertThrows(Conflict::class.java) { meals.editMeal(f.mealId, input) }
        assertNumber("0", balance(f.ingredient))
    }

    @Test fun singleLinePurchaseRetriesAndPriceChangesNeverRepeatStockMovements() {
        val f = fixture()
        val line = meals.shopping(f.mealId).lines.single()
        val request = SetPurchasedInput(true, BigDecimal.ONE, null, line.version, key())
        val first = meals.setPurchased(f.mealId, line.id, request)
        assertShoppingEquivalent(first, meals.setPurchased(f.mealId, line.id, request))
        assertShoppingEquivalent(first, meals.purchaseOperation(f.mealId, request.operationKey))
        assertNumber("1", balance(f.ingredient))
        assertEquals(1, movementCount(f.ingredient))
        val purchased = first.purchasedLines.single()
        assertTrue(purchased.canUndo)
        assertNumber("1", purchased.reversibleQuantity)
        val priced = meals.setPurchased(f.mealId, line.id, SetPurchasedInput(true, BigDecimal.ONE, BigDecimal("0.0199"), purchased.version, key()))
        assertNumber("0.0199", priced.purchasedLines.single().actualUnitPrice!!)
        assertEquals(1, movementCount(f.ingredient))
        assertThrows(Conflict::class.java) { meals.setPurchased(f.mealId, line.id, request.copy(quantity = BigDecimal.TEN)) }
        assertLedger(f.ingredient)
    }

    @Test fun partialPurchaseAndCancellationKeepStableIdsAndEveryReceipt() {
        val f = fixture()
        val original = meals.shopping(f.mealId).lines.single()
        val partial = meals.setPurchased(f.mealId, original.id, SetPurchasedInput(true, BigDecimal("0.4"), expectedVersion = original.version, operationKey = key()))
        assertEquals(original.id, partial.lines.single().id)
        assertEquals(original.id, partial.purchasedLines.single().id)
        assertNumber("0.6", partial.lines.single().requestedQuantity)
        assertNumber("1", partial.lines.single().suggestedPurchaseQuantity)
        val ready = meals.setPurchased(f.mealId, original.id, SetPurchasedInput(true, partial.lines.single().suggestedPurchaseQuantity, expectedVersion = partial.lines.single().version, operationKey = key()))
        assertTrue(ready.lines.isEmpty())
        val purchased = ready.purchasedLines.single()
        val undo = SetPurchasedInput(false, expectedVersion = purchased.version, operationKey = key())
        val cancelled = meals.setPurchased(f.mealId, purchased.id, undo)
        assertEquals(original.id, cancelled.lines.single().id)
        assertTrue(cancelled.purchasedLines.isEmpty())
        assertShoppingEquivalent(cancelled, meals.setPurchased(f.mealId, purchased.id, undo))
        assertNumber("0", balance(f.ingredient))
        assertEquals(3, movementCount(f.ingredient))
        val again = meals.setPurchased(f.mealId, original.id, SetPurchasedInput(true, BigDecimal.ONE, expectedVersion = cancelled.lines.single().version, operationKey = key()))
        assertTrue(again.purchasedLines.single().canUndo)
        assertNumber("1", balance(f.ingredient))
        assertEquals(4, movementCount(f.ingredient))
        assertLedger(f.ingredient)
    }

    @Test fun anotherMealsConsumptionPreventsFullUndoButAllowsUnconsumedCorrection() {
        val f = fixture()
        buyAll(f.mealId)
        val consumer = mealForRecipe(recipe(f.ingredient, BigDecimal("0.4")))
        meals.confirmMenu(consumer)
        adopt(consumer)
        meals.startCooking(consumer, StartCookingInput(key()))
        var purchased = meals.shopping(f.mealId).purchasedLines.single()
        assertFalse(purchased.canUndo)
        assertNumber("0.6", purchased.reversibleQuantity)
        assertNumber("0.4", purchased.consumedQuantity!!)
        assertEquals(consumer, purchased.consumptionRecords.single().mealId)
        val error = assertThrows(Conflict::class.java) { meals.setPurchased(f.mealId, purchased.id, SetPurchasedInput(false, expectedVersion = purchased.version, operationKey = key())) }
        assertEquals("PURCHASE_ALREADY_CONSUMED", error.code)
        assertNumber("0.6", balance(f.ingredient))
        val corrected = meals.setPurchased(f.mealId, purchased.id, SetPurchasedInput(true, BigDecimal("0.4"), expectedVersion = purchased.version, operationKey = key()))
        purchased = corrected.purchasedLines.single()
        assertNumber("0.4", purchased.boughtQuantity!!)
        assertNumber("0", purchased.reversibleQuantity)
        assertNumber("0.4", purchased.consumedQuantity!!)
        assertNumber("0", balance(f.ingredient))
        assertEquals("COOKING", meals.getMeal(consumer).status)
        assertLedger(f.ingredient)
    }

    @Test fun adjustmentsAndCookingUseFifoWithoutAssigningOldOpeningStockToPurchase() {
        val ingredient = ingredient()
        meals.adjustInventory(InventoryAdjustInput(ingredient, BigDecimal("0.4"), key(), "期初补货"))
        val ownMeal = mealForRecipe(recipe(ingredient, BigDecimal.ONE))
        meals.confirmMenu(ownMeal)
        buyAll(ownMeal)
        val consumer = mealForRecipe(recipe(ingredient, BigDecimal("0.5")))
        meals.confirmMenu(consumer)
        adopt(consumer)
        meals.startCooking(consumer, StartCookingInput(key()))
        var purchased = meals.shopping(ownMeal).purchasedLines.single()
        assertNumber("0.1", purchased.consumedQuantity!!)
        assertNumber("0.5", purchased.reversibleQuantity)
        meals.adjustInventory(InventoryAdjustInput(ingredient, BigDecimal("-0.2"), key(), "库存盘点更正"))
        purchased = meals.shopping(ownMeal).purchasedLines.single()
        assertNumber("0.3", purchased.consumedQuantity!!)
        assertEquals(setOf("COOKING", "ADJUSTMENT"), purchased.consumptionRecords.map { it.sourceType }.toSet())
        assertNumber("0.3", balance(ingredient))
        assertLedger(ingredient)
    }

    @Test fun oldPurchaseWithoutLotEvidenceCannotBeReversed() {
        val f = fixture()
        val line = meals.shopping(f.mealId).lines.single()
        // Represents a migrated historical purchase. Its balance belongs to an opening/adjustment lot.
        meals.adjustInventory(InventoryAdjustInput(f.ingredient, BigDecimal.ONE, key(), "旧库存期初记录"))
        jdbc.update("UPDATE purchase_lines SET checked_item=TRUE,bought_quantity=1 WHERE id=?", line.id)
        val history = meals.shopping(f.mealId).purchasedLines.single()
        assertFalse(history.canUndo)
        assertNull(history.consumedQuantity)
        val error = assertThrows(Conflict::class.java) { meals.setPurchased(f.mealId, line.id, SetPurchasedInput(false, expectedVersion = history.version, operationKey = key())) }
        assertEquals("PURCHASE_UNTRACKED", error.code)
        val appendError = assertThrows(Conflict::class.java) { meals.setPurchased(f.mealId, line.id, SetPurchasedInput(true, BigDecimal("2"), expectedVersion = history.version, operationKey = key())) }
        assertEquals("PURCHASE_UNTRACKED", appendError.code)
        val priceOnly = meals.setPurchased(f.mealId, line.id, SetPurchasedInput(true, BigDecimal.ONE, BigDecimal("0.02"), history.version, key()))
        assertNumber("0.02", priceOnly.purchasedLines.single().actualUnitPrice!!)
        assertNull(priceOnly.purchasedLines.single().consumedQuantity)
        assertFalse(priceOnly.purchasedLines.single().canUndo)
        assertNumber("1", balance(f.ingredient))
        assertLedger(f.ingredient)
    }

    @Test fun simultaneousDuplicatePurchasesCommitOneReceipt() {
        val f = fixture()
        val line = meals.shopping(f.mealId).lines.single()
        val request = SetPurchasedInput(true, BigDecimal.ONE, expectedVersion = line.version, operationKey = key())
        val executor = Executors.newFixedThreadPool(2)
        val gate = CountDownLatch(1)
        try {
            val futures = (1..2).map { executor.submit(Callable { gate.await(); meals.setPurchased(f.mealId, line.id, request) }) }
            gate.countDown()
            val results = futures.map { it.get(15, TimeUnit.SECONDS) }
            assertShoppingEquivalent(results[0], results[1])
            assertEquals(1, movementCount(f.ingredient))
            assertNumber("1", balance(f.ingredient))
            assertLedger(f.ingredient)
        } finally { executor.shutdownNow() }
    }

    @Test fun startingCookingAndReversingPurchaseCannotBothConsumeTheSameStock() {
        val f = fixture()
        buyAll(f.mealId)
        adopt(f.mealId)
        val line = meals.shopping(f.mealId).purchasedLines.single()
        val executor = Executors.newFixedThreadPool(2)
        val gate = CountDownLatch(1)
        try {
            val undo = executor.submit(Callable { gate.await(); succeeds { meals.setPurchased(f.mealId, line.id, SetPurchasedInput(false, expectedVersion = line.version, operationKey = key())) } })
            val start = executor.submit(Callable { gate.await(); succeeds { meals.startCooking(f.mealId, StartCookingInput(key())) } })
            gate.countDown()
            assertEquals(1, listOf(undo.get(15, TimeUnit.SECONDS), start.get(15, TimeUnit.SECONDS)).count { it })
            assertNumber("0", balance(f.ingredient))
            assertEquals(2, movementCount(f.ingredient))
            assertLedger(f.ingredient)
        } finally { executor.shutdownNow() }
    }

    @Test fun menuChangesKeepPurchaseHistoryAndUnaffectedPendingIds() {
        val f = fixture()
        buyAll(f.mealId)
        val other = ingredient()
        val otherRecipe = recipe(other, BigDecimal.ONE)
        val before = meals.getMeal(f.mealId)
        meals.saveMenu(f.mealId, MenuInput(before.version, listOf(MenuItemInput(f.recipe, BigDecimal.ONE), MenuItemInput(otherRecipe, BigDecimal.ONE))))
        val changed = meals.confirmMenu(f.mealId)
        assertEquals(f.ingredient, changed.purchasedLines.single().ingredientId)
        assertEquals(other, changed.lines.single().ingredientId)
        val lineId = changed.lines.single().id
        val reconfirmed = meals.confirmMenu(f.mealId)
        assertEquals(lineId, reconfirmed.lines.single().id)
        assertNumber("1", balance(f.ingredient))
        assertLedger(f.ingredient)
    }

    @Test fun stockConsumedByAnotherMealCreatesReadOnlyReplenishmentUsingPrebuiltStableLine() {
        val ingredient = ingredient()
        meals.adjustInventory(InventoryAdjustInput(ingredient, BigDecimal("2"), key(), "已有共享库存"))
        val ownMeal = mealForRecipe(recipe(ingredient, BigDecimal.ONE))
        val first = meals.confirmMenu(ownMeal)
        assertTrue(first.lines.isEmpty())
        assertNotNull(first.batchId)
        val stableLine = jdbc.queryForObject("SELECT id FROM purchase_lines WHERE batch_id=? AND ingredient_id=?", Long::class.java, first.batchId, ingredient)!!
        val otherMeal = mealForRecipe(recipe(ingredient, BigDecimal("2")))
        meals.confirmMenu(otherMeal)
        adopt(otherMeal)
        meals.startCooking(otherMeal, StartCookingInput(key()))
        val beforeVersion = meals.getMeal(ownMeal).version
        val pending = meals.shopping(ownMeal)
        assertEquals("OPEN", pending.status)
        assertEquals(stableLine, pending.lines.single().id)
        assertNumber("1", pending.lines.single().requestedQuantity)
        assertEquals(beforeVersion, meals.getMeal(ownMeal).version)
        assertFalse(meals.getMeal(ownMeal).capabilities.canStartCooking)
        val line = pending.lines.single()
        val refilled = meals.setPurchased(ownMeal, line.id, SetPurchasedInput(true, line.suggestedPurchaseQuantity, expectedVersion = line.version, operationKey = key()))
        assertTrue(refilled.lines.isEmpty())
        assertNumber("1", balance(ingredient))
        assertLedger(ingredient)
    }

    @Test fun restrictionsResolveKnownGroupsAndKeepUnknownTextExplicitlyUnresolved() {
        val shellfish = ingredient("虾仁")
        val r = recipe(shellfish, BigDecimal.ONE)
        val seafood = restrictions.evaluate(listOf(r), listOf(ParticipantView("来宾", "成人", listOf("甲壳类"), emptyList())))
        assertEquals(r, seafood.conflicts.single().recipeId)
        val vegan = restrictions.evaluate(listOf(r), listOf(ParticipantView("素食来宾", "成人", emptyList(), listOf("全素"))))
        assertEquals(r, vegan.conflicts.single().recipeId)
        val unknown = restrictions.evaluate(listOf(r), listOf(ParticipantView("来宾", "成人", emptyList(), listOf("按未提供的私人食谱"))))
        assertTrue(unknown.unresolvedRestrictions.isNotEmpty())
        assertTrue(unknown.conflicts.isEmpty())
    }

    private data class Fixture(val ingredient: Long, val recipe: Long, val mealId: Long)
    private fun fixture(): Fixture {
        val ingredient = ingredient()
        val recipe = recipe(ingredient, BigDecimal.ONE)
        val meal = mealForRecipe(recipe)
        meals.confirmMenu(meal)
        return Fixture(ingredient, recipe, meal)
    }
    private fun ingredient(prefix: String = "专项食材"): Long {
        val name = "$prefix-${key()}"
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,?,?,?)", name, "", "蔬果", "克")
        return jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, name)!!
    }
    private fun ingredientName(id: Long) = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, id)!!
    private fun recipe(ingredient: Long, quantity: BigDecimal): Long {
        val name = "专项菜谱-${key()}"
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status) VALUES(?,?,?,?,?,?,?)", name,"热菜","家常","","普通",BigDecimal.ONE,"USABLE")
        val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,?,?,FALSE)", id, ingredient, ingredientName(ingredient), quantity, "克")
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook) VALUES(?,1,'专项测试步骤',60,TRUE)", id)
        return id
    }
    private fun mealForRecipe(recipe: Long): Long {
        val created = meals.createMeal(MealInput("专项聚餐-${key()}", "家庭聚餐", guests = listOf(GuestInput("来宾", "成人")), restrictionsConfirmed = true))
        return meals.saveMenu(created.id, MenuInput(created.version, listOf(MenuItemInput(recipe, BigDecimal.ONE)))).id
    }
    private fun buyAll(meal: Long): ShoppingView {
        var shopping = meals.shopping(meal)
        while (shopping.lines.isNotEmpty() && shopping.status == "OPEN") {
            val line = shopping.lines.first()
            shopping = meals.setPurchased(meal, line.id, SetPurchasedInput(true, line.suggestedPurchaseQuantity, expectedVersion = line.version, operationKey = key()))
        }
        return shopping
    }
    private fun adopt(meal: Long): ScheduleView {
        val proposal = cooking.propose(meal, ProposeScheduleInput(meals.getMeal(meal).version, "SPEED"))
        return cooking.adopt(meal, proposal.planId!!, AdoptScheduleInput(proposal.mealVersion))
    }
    private fun editInput(meal: MealView, title: String = meal.title, guests: List<GuestInput> = meal.participants.filter { it.profileId == null }.map { GuestInput(it.displayName,it.ageGroup,it.allergies,it.dietaryRestrictions) }) =
        EditMealInput(meal.version,title,meal.occasion,meal.serveAt,meal.budgetAmount,meal.participants.mapNotNull { it.profileId },guests,meal.restrictionsConfirmed)
    private fun key() = UUID.randomUUID().toString()
    private fun balance(ingredient: Long): BigDecimal = jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=?", BigDecimal::class.java, ingredient) ?: BigDecimal.ZERO
    private fun movementCount(ingredient: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?", Int::class.java, ingredient)!!
    // MySQL JSON normalizes numeric scales (1.000 -> 1.0). Compare the receipt contract
    // numerically while still checking every identifier, version, status and capability exactly.
    private fun assertShoppingEquivalent(expected: ShoppingView, actual: ShoppingView) {
        fun line(value: ShoppingLineView) = value.copy(
            requestedQuantity = value.requestedQuantity.stripTrailingZeros(), estimatedUnitPrice = value.estimatedUnitPrice?.stripTrailingZeros(),
            boughtQuantity = value.boughtQuantity?.stripTrailingZeros(), actualUnitPrice = value.actualUnitPrice?.stripTrailingZeros(),
            reversibleQuantity = value.reversibleQuantity.stripTrailingZeros(), consumedQuantity = value.consumedQuantity?.stripTrailingZeros(),
            suggestedPurchaseQuantity = value.suggestedPurchaseQuantity.stripTrailingZeros(),
            consumptionRecords = value.consumptionRecords.map { it.copy(quantity = it.quantity.stripTrailingZeros()) },
        )
        fun normalize(value: ShoppingView) = value.copy(lines = value.lines.map(::line), purchasedLines = value.purchasedLines.map(::line), estimatedTotal = value.estimatedTotal?.stripTrailingZeros(), budgetAmount = value.budgetAmount?.stripTrailingZeros())
        assertEquals(normalize(expected), normalize(actual))
    }
    private fun assertNumber(expected: String, actual: BigDecimal) = assertEquals(0, BigDecimal(expected).compareTo(actual), "expected $expected, actual $actual")
    private fun assertLedger(ingredient: Long) {
        val remaining = jdbc.queryForObject("SELECT COALESCE(SUM(remaining_quantity),0) FROM inventory_lots WHERE ingredient_id=?", BigDecimal::class.java, ingredient)!!
        assertEquals(0, balance(ingredient).compareTo(remaining))
        assertTrue(remaining >= BigDecimal.ZERO)
        val invalid = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_lots l WHERE l.ingredient_id=? AND l.initial_quantity<>l.remaining_quantity+(SELECT COALESCE(SUM(a.quantity),0) FROM inventory_allocations a WHERE a.lot_id=l.id)", Int::class.java, ingredient)!!
        assertEquals(0, invalid)
    }
    private fun succeeds(block: () -> Unit): Boolean = try { block(); true } catch (_: Conflict) { false } catch (_: IllegalArgumentException) { false }
}
