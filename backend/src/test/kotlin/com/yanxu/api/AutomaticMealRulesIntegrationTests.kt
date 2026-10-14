package com.yanxu.api

import com.yanxu.api.phasetwo.*
import com.yanxu.api.phasethree.*
import com.yanxu.api.menusession.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import java.math.BigDecimal
import java.util.UUID

@SpringBootTest
class AutomaticMealRulesIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val meals: MealService,
    private val cooking: CookingService, private val menus: MenuPlanningService,
) {
    private fun key() = UUID.randomUUID().toString()

    @Test fun importedRestrictionsBlockConflictsWithoutManualConfirmationAndGenericGuestsCount() {
        val (food, seasoning, recipe) = fixture()
        val name = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, seasoning)!!
        jdbc.update("INSERT INTO person_profiles(display_name,age_group,allergies,dietary_restrictions) VALUES(?,?,?,?)", "限制-${key()}", "成人", name, "")
        val profile = jdbc.queryForObject("SELECT MAX(id) FROM person_profiles", Long::class.java)!!
        val meal = meals.createMeal(MealInput("自动检查-${key()}", "家庭聚餐", profileIds=listOf(profile), guests=listOf(GuestInput("任意人员 1", "未指定")), targetDishCount=4))
        assertTrue(meal.restrictionsConfirmed)
        assertEquals(2, meal.participants.size)
        assertTrue(meal.participants.last().allergies.isEmpty())
        assertEquals(4, meal.targetDishCount)
        assertThrows(IllegalArgumentException::class.java) { meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipe, BigDecimal.ONE)))) }
        assertTrue(meals.getMeal(meal.id).items.isEmpty())
    }

    @Test fun seasoningNeverCreatesShortageOrBlocksCookingButRecipeStillContainsIt() {
        val (food, seasoning, recipe) = fixture()
        val meal = meals.createMeal(MealInput("常备调味-${key()}", "家庭聚餐", guests=listOf(GuestInput("任意人员", "未指定"))))
        val menu = meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipe, BigDecimal.ONE))))
        val shopping = meals.confirmMenu(menu.id)
        assertEquals(listOf(food), shopping.lines.map { it.ingredientId })
        assertEquals(1, shopping.unpricedCount)
        meals.completePurchase(menu.id, PurchaseCompleteInput(shopping.batchId!!, key(), shopping.lines.map { PurchaseLineInput(it.id, true, it.requestedQuantity) }))
        val ready = meals.getMeal(menu.id)
        assertEquals("READY", ready.status)
        val plan = cooking.propose(menu.id, ProposeScheduleInput(ready.version, "SPEED"))
        cooking.adopt(menu.id, plan.planId!!, AdoptScheduleInput(plan.mealVersion))
        meals.startCooking(menu.id, StartCookingInput(key()))
        assertEquals(0, BigDecimal.ZERO.compareTo(meals.inventory().first { it.ingredientId==seasoning }.quantity))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?", Int::class.java, seasoning))
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM recipe_ingredients WHERE recipe_id=?", Int::class.java, recipe))
    }

    @Test fun legacyPendingSeasoningIsIgnoredAndCannotBePurchased() {
        val (food, seasoning, recipe) = fixture()
        val meal = meals.createMeal(MealInput("旧采购-${key()}", "家庭聚餐"))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipe, BigDecimal.ONE))))
        val shopping = meals.confirmMenu(meal.id)
        jdbc.update("INSERT INTO purchase_lines(batch_id,ingredient_id,requested_quantity,unit) VALUES(?,?,?,?)", shopping.batchId, seasoning, BigDecimal.ONE, "克")
        val line = jdbc.queryForObject("SELECT id FROM purchase_lines WHERE batch_id=? AND ingredient_id=?", Long::class.java, shopping.batchId, seasoning)!!
        assertEquals(listOf(food), meals.shopping(meal.id).lines.map { it.ingredientId })
        assertThrows(IllegalArgumentException::class.java) { meals.setPurchased(meal.id, line, SetPurchasedInput(true, BigDecimal.ONE, expectedVersion=0, operationKey=key())) }
        val done = meals.completePurchase(meal.id, PurchaseCompleteInput(shopping.batchId!!, key(), shopping.lines.map { PurchaseLineInput(it.id, true, it.requestedQuantity) }))
        assertEquals("COMPLETED", done.status)
        assertEquals("READY", meals.getMeal(meal.id).status)
    }

    @Test fun initialDishTargetPersistsAcrossLegacyEditsAndControlsMenuSuggestion() {
        val meal = meals.createMeal(MealInput("菜品目标-${key()}", "家庭聚餐", guests=listOf(GuestInput("任意人员", "未指定")), targetDishCount=3))
        val changed = meals.editMeal(meal.id, EditMealInput(meal.version, "只改标题", meal.occasion, guests=listOf(GuestInput("任意人员", "未指定"))))
        assertEquals(3, changed.targetDishCount)
        assertTrue(changed.restrictionsConfirmed)
        var session = menus.create(meal.id, CreateMenuSessionInput(key(), changed.version))
        repeat(2) { session = menus.turn(meal.id, session.id, MenuTurnInput(key(), session.version, "ANSWER")) }
        session = menus.turn(meal.id, session.id, MenuTurnInput(key(), session.version, "ANSWER"))
        assertEquals(3, session.items.size)
        session = menus.turn(meal.id, session.id, MenuTurnInput(key(), session.version, "SET_DISH_COUNT", answer=MenuAnswersInput(targetDishCount=5)))
        assertEquals(5, session.items.size)
        assertEquals(5, session.answers.targetDishCount)
        assertThrows(IllegalArgumentException::class.java) { meals.createMeal(MealInput("错误数量", "家庭", targetDishCount=13)) }
    }

    @Test fun participantDetailsAreSnapshotsAndGuestNotesRoundTripWithoutRestrictionGuessing() {
        val name="快照-${key()}"
        jdbc.update("INSERT INTO person_profiles(display_name,age_group,hometown,cuisine_preferences,flavor_preferences,notes) VALUES(?,?,?,?,?,?)", name,"成人","北京","川菜","清淡","原备注")
        val id=jdbc.queryForObject("SELECT id FROM person_profiles WHERE display_name=?",Long::class.java,name)!!
        val meal=meals.createMeal(MealInput("详情快照", "家庭", profileIds=listOf(id), guests=listOf(GuestInput("任意人员","未指定", notes="坐靠窗"))))
        jdbc.update("UPDATE person_profiles SET hometown='上海',notes='后来修改',cuisine_preferences='粤菜' WHERE id=?",id)
        val loaded=meals.getMeal(meal.id)
        assertEquals("北京",loaded.participants.first().hometown)
        assertEquals(listOf("川菜"),loaded.participants.first().cuisinePreferences)
        assertEquals("原备注",loaded.participants.first().notes)
        assertEquals("坐靠窗",loaded.participants.last().notes)
        val updated=meals.updateScenario(meal.id,ScenarioUpdateInput(loaded.version,"朋友聚会"))
        assertEquals(loaded.participants,updated.participants)
        val edit=EditMealInput(updated.version,updated.title,updated.occasion,profileIds=listOf(id),guests=listOf(GuestInput("任意人员","未指定",notes="坐中间")))
        val preview=meals.previewEdit(meal.id,edit)
        assertFalse(preview.scheduleInvalidated)
        val saved=meals.editMeal(meal.id,edit)
        assertEquals("坐中间",saved.participants.last().notes)
        assertTrue(saved.participants.last().allergies.isEmpty())
    }

    @Test fun oldPurchasedSeasoningReceiptRemainsTraceableAndUndoable() {
        val (food, seasoning, recipe) = fixture()
        jdbc.update("UPDATE ingredients SET category='蔬果' WHERE id=?", seasoning)
        val meal=meals.createMeal(MealInput("旧调味收据-${key()}", "家庭"))
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipe,BigDecimal.ONE))))
        val shopping=meals.confirmMenu(meal.id)
        val line=shopping.lines.first { it.ingredientId==seasoning }
        meals.setPurchased(meal.id,line.id,SetPurchasedInput(true,BigDecimal.ONE,expectedVersion=line.version,operationKey=key()))
        jdbc.update("UPDATE ingredients SET category='调味料' WHERE id=?", seasoning)
        val projection=meals.shopping(meal.id)
        assertEquals(listOf(food),projection.lines.map { it.ingredientId })
        val receipt=projection.purchasedLines.single()
        assertFalse(receipt.canPurchase)
        assertTrue(receipt.canUndo)
        val undone=meals.setPurchased(meal.id,line.id,SetPurchasedInput(false,expectedVersion=receipt.version,operationKey=key()))
        assertTrue(undone.purchasedLines.isEmpty())
        assertEquals(0,BigDecimal.ZERO.compareTo(meals.inventory().first { it.ingredientId==seasoning }.quantity))
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?",Int::class.java,seasoning))
    }

    private fun fixture(): Triple<Long,Long,Long> {
        val suffix=key()
        fun ingredient(label: String, category: String): Long {
            jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,?,?,?)", "$label-$suffix", "", category, "克")
            return jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, "$label-$suffix")!!
        }
        val food=ingredient("主料", "蔬果"); val seasoning=ingredient("调味", "调味料")
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status) VALUES(?,?,?,?,?,?,?)", "自动规则-$suffix", "热菜", "家常", "", "普通", BigDecimal.ONE, "USABLE")
        val recipe=jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, "自动规则-$suffix")!!
        listOf(food,seasoning).forEach { jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,?,?,FALSE)", recipe,it,"用料",BigDecimal.ONE,"克") }
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,?,?,?,TRUE,?)", recipe,1,"准备",60,"")
        return Triple(food,seasoning,recipe)
    }
}
