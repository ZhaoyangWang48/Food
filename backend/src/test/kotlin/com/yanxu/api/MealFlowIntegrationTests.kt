package com.yanxu.api

import com.yanxu.api.phasetwo.InventoryAdjustInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import com.yanxu.api.phasetwo.PurchaseCompleteInput
import com.yanxu.api.phasetwo.PurchaseLineInput
import com.yanxu.api.phasetwo.StartCookingInput
import com.yanxu.api.phasetwo.ShoppingEstimateInput
import com.yanxu.api.phasethree.AdoptScheduleInput
import com.yanxu.api.phasethree.CookingService
import com.yanxu.api.phasethree.ProposeScheduleInput
import com.yanxu.api.phasethree.TaskActionInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.util.UUID

@SpringBootTest
@Transactional
class MealFlowIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val cooking: CookingService,
) {
    @Test
    fun purchaseAndStartDeductOnlyOnce() {
        val key = UUID.randomUUID().toString().replace("-", "")
        val ingredientName = "测试食材$key"
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,?,?,?)", ingredientName, "", "蔬果", "克")
        val ingredientId = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, ingredientName)!!
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status) VALUES(?,?,?,?,?,?,?)", "测试菜$key", "热菜", "家常菜", "", "初级", BigDecimal(2), "USABLE")
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, "测试菜$key")!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,?,?,FALSE)", recipeId, ingredientId, ingredientName, BigDecimal(600), "克")
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook) VALUES(?,?,?,?,TRUE)", recipeId, 1, "测试步骤", 60)

        meals.adjustInventory(InventoryAdjustInput(ingredientId, BigDecimal(200), "stock-$key", "测试期初库存"))
        val draft = meals.createMeal(MealInput("测试聚餐$key", "家庭聚餐", restrictionsConfirmed = true))
        val planned = meals.saveMenu(draft.id, MenuInput(draft.version, listOf(MenuItemInput(recipeId, BigDecimal(2)))))
        val shopping = meals.confirmMenu(planned.id)
        assertEquals(1, shopping.lines.size)
        assertEquals(0, shopping.lines.single().requestedQuantity.compareTo(BigDecimal(400)))
        assertEquals(1, shopping.unpricedCount)
        val priced = meals.updateEstimate(draft.id, shopping.lines.single().id, ShoppingEstimateInput(meals.getMeal(draft.id).version, BigDecimal("0.0200"), "测试参考单价"))
        assertNotNull(priced.lines.single().estimatedUnitPrice, "manual estimate should survive the shopping projection")
        assertEquals(0, priced.estimatedTotal!!.compareTo(BigDecimal("8.00")))

        val batchId = shopping.batchId!!
        val purchase = PurchaseCompleteInput(batchId, "purchase-$key", listOf(PurchaseLineInput(shopping.lines.single().id, true, BigDecimal(400), BigDecimal("0.0180"))))
        meals.completePurchase(draft.id, purchase)
        meals.completePurchase(draft.id, purchase)
        assertEquals(0, balance(ingredientId).compareTo(BigDecimal(600)))

        val ready = meals.getMeal(draft.id)
        val proposal = cooking.propose(draft.id, ProposeScheduleInput(ready.version, "SPEED"))
        assertEquals("OPTIMAL", proposal.solverStatus)
        cooking.adopt(draft.id, proposal.planId!!, AdoptScheduleInput(proposal.mealVersion))

        val start = StartCookingInput("start-$key")
        assertEquals("COOKING", meals.startCooking(draft.id, start).status)
        assertEquals("COOKING", meals.startCooking(draft.id, start).status)
        assertEquals(0, balance(ingredientId).compareTo(BigDecimal.ZERO))
        assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?", Int::class.java, ingredientId))

        val task = cooking.active(draft.id).tasks.single()
        cooking.startTask(draft.id, task.id, TaskActionInput(task.version))
        val running = cooking.active(draft.id).tasks.single()
        assertEquals("RUNNING", running.state)
        val replan = cooking.propose(draft.id, ProposeScheduleInput(cooking.active(draft.id).mealVersion, "QUALITY"))
        assertEquals("RUNNING", replan.tasks.single().state)
        assertEquals(0, replan.tasks.single().plannedStartSeconds)
        cooking.adopt(draft.id, replan.planId!!, AdoptScheduleInput(replan.mealVersion))
        assertEquals(running.actualStartedAt, cooking.active(draft.id).tasks.single().actualStartedAt)
        cooking.completeTask(draft.id, task.id, TaskActionInput(running.version))
        assertEquals("COMPLETED", meals.getMeal(draft.id).status)
    }

    @Test
    fun insufficientStockDoesNotCreateNegativeBalance() {
        val key = UUID.randomUUID().toString().replace("-", "")
        val ingredientName = "测试食材$key"
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,?,?,?)", ingredientName, "", "蔬果", "克")
        val ingredientId = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, ingredientName)!!
        assertThrows(IllegalArgumentException::class.java) {
            meals.adjustInventory(InventoryAdjustInput(ingredientId, BigDecimal(-1), "invalid-$key", "不足测试"))
        }
        assertEquals(0, balance(ingredientId).compareTo(BigDecimal.ZERO))
    }

    private fun balance(ingredientId: Long) = jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=?", BigDecimal::class.java, ingredientId)!!
}
