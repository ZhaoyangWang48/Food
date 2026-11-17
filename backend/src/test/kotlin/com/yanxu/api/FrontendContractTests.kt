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

/** These tests intentionally call proxied service transactions separately to verify rollback. */
@SpringBootTest
class FrontendContractTests @Autowired constructor(
    private val jdbc:JdbcTemplate,
    private val meals:MealService,
    private val cooking:CookingService,
) {
    @Test fun listSummariesMatchDetailWithoutReplacingSafetyChecks() {
        val (ingredient, recipe) = recipeFixture()
        val food = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, ingredient)!!
        val initial = meals.createMeal(MealInput("列表-${UUID.randomUUID()}", "家庭聚餐",
            guests = listOf(GuestInput("同名", "成人"), GuestInput("同名", "儿童"))))
        val menu = meals.saveMenu(initial.id, MenuInput(initial.version, listOf(MenuItemInput(recipe, BigDecimal.ONE))))
        val detail = meals.editMeal(menu.id, EditMealInput(menu.version, menu.title, menu.occasion,
            guests = listOf(GuestInput("同名", "成人", allergies = listOf(food)), GuestInput("同名", "儿童")), restrictionsConfirmed = true))
        val summary = meals.listMealSummaries().single { it.id == detail.id }
        assertEquals(detail.title, summary.title)
        assertEquals(detail.status, summary.status)
        assertEquals(detail.version, summary.version)
        assertEquals(detail.items, summary.items)
        assertEquals(detail.participants.map { it.participantKey }, summary.participants.map { it.participantKey })
        assertEquals(detail.participants.map { it.avatarKey }, summary.participants.map { it.avatarKey })
        assertTrue(detail.menuConflicts.isNotEmpty())
        assertFalse(meals.getMeal(detail.id).capabilities.canConfirmMenu)
    }

    @Test fun participantConfirmationAndEditingRejectStaleVersions() {
        val meal=meals.createMeal(MealInput("界面对接-${UUID.randomUUID()}","家庭聚餐",guests=listOf(GuestInput("朋友","成人"))))
        val confirmed=meals.confirmParticipants(meal.id,ConfirmParticipantsInput(meal.version))
        assertTrue(confirmed.restrictionsConfirmed)
        assertThrows(Conflict::class.java){meals.confirmParticipants(meal.id,ConfirmParticipantsInput(meal.version))}
        val edited=meals.editMeal(meal.id,EditMealInput(confirmed.version,"更新后的安排","朋友聚餐",guests=listOf(GuestInput("来宾","成人",listOf("花生"))),restrictionsConfirmed=true))
        assertEquals("更新后的安排",edited.title)
        assertEquals(listOf("花生"),edited.participants.single().allergies)
        assertThrows(Conflict::class.java){meals.editMeal(meal.id,EditMealInput(confirmed.version,"不能覆盖","家庭聚餐"))}
        assertEquals(edited,meals.getMeal(meal.id))
    }

    @Test fun realParticipantRestrictionsAreSavedAndConflictingMenuIsBlocked() {
        val (ingredient,recipe)=recipeFixture()
        val ingredientName=jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?",String::class.java,ingredient)!!
        val created=meals.createMeal(MealInput("真实限制-${UUID.randomUUID()}","家庭聚餐",guests=listOf(GuestInput("原参与者","成人")),restrictionsConfirmed=true))
        val original=meals.saveMenu(created.id,MenuInput(created.version,listOf(MenuItemInput(recipe,BigDecimal.ONE))))
        val saved=meals.editMeal(original.id,EditMealInput(original.version,"更新限制","家庭聚餐",guests=listOf(GuestInput("有禁忌的来宾","成人",listOf(ingredientName))),restrictionsConfirmed=true))
        assertEquals(listOf(ingredientName),saved.participants.single().allergies)
        assertEquals(recipe,saved.menuConflicts.single().recipeId)
        assertEquals(original.items,saved.items)
        assertFalse(saved.capabilities.canConfirmMenu)
        assertThrows(IllegalArgumentException::class.java){meals.confirmMenu(saved.id)}
        assertEquals(saved,meals.getMeal(saved.id))
    }

    @Test fun taskAvailabilityFollowsServerDependenciesAndSurvivesReplan() {
        val (ingredient,recipe)=recipeFixture()
        meals.adjustInventory(InventoryAdjustInput(ingredient,BigDecimal.TEN,"availability-${UUID.randomUUID()}","独立测试库存"))
        val created=meals.createMeal(MealInput("步骤可用性-${UUID.randomUUID()}","家庭聚餐",restrictionsConfirmed=true))
        val menu=meals.saveMenu(created.id,MenuInput(created.version,listOf(MenuItemInput(recipe,BigDecimal.ONE))))
        meals.confirmMenu(menu.id)
        val proposal=cooking.propose(menu.id,ProposeScheduleInput(meals.getMeal(menu.id).version,"SPEED"))
        val adopted=cooking.adopt(menu.id,proposal.planId!!,AdoptScheduleInput(proposal.mealVersion))
        assertTrue(adopted.tasks.none{it.canStart})
        meals.startCooking(menu.id,StartCookingInput("start-${UUID.randomUUID()}"))
        var tasks=cooking.active(menu.id).tasks.sortedBy{it.stepOrder}
        assertTrue(tasks[0].canStart)
        assertFalse(tasks[1].canStart)
        assertEquals(listOf(1),tasks[1].dependsOnOrders)
        assertTrue(tasks[1].blockedReason!!.contains("先完成"))
        cooking.startTask(menu.id,tasks[0].id,TaskActionInput(tasks[0].version))
        val running=cooking.active(menu.id).tasks.first{it.stepOrder==1}
        assertFalse(running.canStart)
        val replanned=cooking.propose(menu.id,ProposeScheduleInput(cooking.active(menu.id).mealVersion,"QUALITY"))
        cooking.adopt(menu.id,replanned.planId!!,AdoptScheduleInput(replanned.mealVersion))
        assertEquals(running.actualStartedAt,cooking.active(menu.id).tasks.first{it.id==running.id}.actualStartedAt)
        cooking.completeTask(menu.id,running.id,TaskActionInput(running.version))
        tasks=cooking.active(menu.id).tasks.sortedBy{it.stepOrder}
        assertEquals("COMPLETED",tasks[0].state)
        assertTrue(tasks[1].canStart)
        assertNull(tasks[1].blockedReason)
    }

    @Test fun partialPurchasesKeepEveryConfirmedLineWithoutRepeatingStockMovements() {
        val (ingredient,recipe)=recipeFixture()
        val (otherIngredient,otherRecipe)=recipeFixture()
        val created=meals.createMeal(MealInput("分批采购-${UUID.randomUUID()}","家庭聚餐",restrictionsConfirmed=true))
        meals.saveMenu(created.id,MenuInput(created.version,listOf(MenuItemInput(recipe,BigDecimal.ONE),MenuItemInput(otherRecipe,BigDecimal.ONE))))
        val first=meals.confirmMenu(created.id)
        val request=PurchaseCompleteInput(first.batchId!!,"partial-${UUID.randomUUID()}",first.lines.map{
            PurchaseLineInput(it.id,it.ingredientId==ingredient,if(it.ingredientId==ingredient)BigDecimal("0.4")else null)
        })
        val partial=meals.completePurchase(created.id,request)
        assertEquals("OPEN",partial.status)
        assertNotEquals(first.batchId,partial.batchId)
        assertEquals(2,partial.lines.size)
        assertEquals(1,partial.purchasedLines.size)
        assertEquals(ingredient,partial.purchasedLines.single().ingredientId)
        assertEquals(0,BigDecimal("0.4").compareTo(partial.purchasedLines.single().boughtQuantity))
        assertEquals(partial,meals.completePurchase(created.id,request))
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE operation_key=?",Int::class.java,request.operationKey))
        val secondRequest=PurchaseCompleteInput(partial.batchId!!,"remaining-${UUID.randomUUID()}",partial.lines.map{PurchaseLineInput(it.id,true,it.requestedQuantity)})
        val finished=meals.completePurchase(created.id,secondRequest)
        assertEquals("COMPLETED",finished.status)
        assertEquals(3,finished.purchasedLines.size)
        assertEquals(3,finished.purchasedLines.map{it.id}.distinct().size)
        assertEquals(setOf(ingredient,otherIngredient),finished.purchasedLines.map{it.ingredientId}.toSet())
        assertEquals(finished,meals.completePurchase(created.id,secondRequest))
        assertEquals(finished,meals.completePurchase(created.id,request))
        listOf(ingredient,otherIngredient).forEach{id->assertEquals(0,BigDecimal.ONE.compareTo(meals.inventory().first{it.ingredientId==id}.quantity))}
        val unrelated=meals.createMeal(MealInput("另一餐-${UUID.randomUUID()}","家庭聚餐"))
        assertTrue(meals.shopping(unrelated.id).purchasedLines.isEmpty())
    }

    @Test fun archivedParticipantCanBeRetainedOnlyInItsExistingMeal() {
        val name="归档参与者-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO person_profiles(display_name,age_group,allergies,dietary_restrictions) VALUES(?,?,?,?)",name,"成人","花生","虾")
        val profile=jdbc.queryForObject("SELECT id FROM person_profiles WHERE display_name=?",Long::class.java,name)!!
        val original=meals.createMeal(MealInput("保留记录-${UUID.randomUUID()}","家庭聚餐",profileIds=listOf(profile),guests=listOf(GuestInput("朋友","成人")),restrictionsConfirmed=true))
        jdbc.update("UPDATE person_profiles SET archived=TRUE WHERE id=?",profile)
        val edited=meals.editMeal(original.id,EditMealInput(original.version,"修改时间安排","家庭聚餐",profileIds=listOf(profile),guests=listOf(GuestInput("朋友","成人")),restrictionsConfirmed=true))
        assertEquals(original.participants,edited.participants)
        assertEquals(listOf("花生"),edited.participants.first().allergies)
        assertThrows(NoSuchElementException::class.java){meals.createMeal(MealInput("不可新增已归档人员","家庭聚餐",profileIds=listOf(profile)))}
        val another=meals.createMeal(MealInput("另一份安排-${UUID.randomUUID()}","家庭聚餐"))
        assertThrows(NoSuchElementException::class.java){meals.editMeal(another.id,EditMealInput(another.version,"不能加入","家庭聚餐",profileIds=listOf(profile)))}
        assertEquals(another,meals.getMeal(another.id))
    }

    private fun recipeFixture():Pair<Long,Long> {
        val suffix=UUID.randomUUID().toString()
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,?,?,?)","对接食材-$suffix","","蔬果","克")
        val ingredient=jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?",Long::class.java,"对接食材-$suffix")!!
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status) VALUES(?,?,?,?,?,?,?)","对接菜谱-$suffix","热菜","家常","","普通",BigDecimal.ONE,"USABLE")
        val recipe=jdbc.queryForObject("SELECT id FROM recipes WHERE name=?",Long::class.java,"对接菜谱-$suffix")!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,?,?,FALSE)",recipe,ingredient,"测试用料",BigDecimal.ONE,"克")
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,?,?,?,TRUE,?)",recipe,1,"准备测试步骤",60,"")
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,?,?,?,TRUE,?)",recipe,2,"依赖测试步骤",60,"1")
        return ingredient to recipe
    }
}
