package com.yanxu.api

import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasefive.DishFeedbackInput
import com.yanxu.api.phasefive.FeedbackService
import com.yanxu.api.phasefive.MealTicketService
import com.yanxu.api.phasefive.PersonFeedbackInput
import com.yanxu.api.phasefive.TicketInput
import com.yanxu.api.phasefive.TicketOptions
import com.yanxu.api.phasetwo.GuestInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
class FeedbackIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val feedback: FeedbackService,
    private val tickets: MealTicketService,
    private val accounts: OperationsAccounts,
    private val workspaces: PersonalWorkspaces,
) {
    @Test
    fun ticketReadsAndWritesStayInTheOwnedWorkspaceAndKeepBuiltInDishArt() {
        val account = accounts.register("ticket-${UUID.randomUUID().toString().take(12)}", "ticket-verification-password")
        val owner = workspaces.requireWorkspace(account.token).workspaceId
        val (id, input) = WorkspaceRequestContext.withWorkspace(owner) {
            val meal = meals.createMeal(MealInput("饭票验收", "家庭聚餐", guests = listOf(GuestInput("家人", "成人")), restrictionsConfirmed = true))
            val recipe = jdbc.queryForObject("SELECT id FROM recipes WHERE asset_key='dish.ginger_pumpkin' AND catalog_origin='BUILTIN' LIMIT 1", Long::class.java)!!
            meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipe, BigDecimal.ONE))))
            jdbc.update("UPDATE meals SET status='COMPLETED' WHERE id=?", meal.id)
            val dish = tickets.source(meal.id).dishes.single()
            assertEquals("dish.ginger_pumpkin", dish.assetKey)
            val options = TicketOptions(emptyList(), emptyList(), listOf(dish.id), "2026-11-30", stamp = "家常好味")
            val edit = TicketInput(0, UUID.randomUUID().toString(), options)
            assertEquals(1L, tickets.save(meal.id, edit).revision)
            meal.id to edit
        }
        assertNull(tickets.get(id))
        assertThrows(NoSuchElementException::class.java) { tickets.source(id) }
        assertThrows(NoSuchElementException::class.java) { tickets.save(id, input) }
        assertEquals(1L, WorkspaceRequestContext.withWorkspace(owner) { tickets.get(id)?.revision })
    }

    @Test
    fun feedbackIsRecordedOnlyForCompletedMealsAndUnratedPeopleStayAbsent() {
        val meal = meals.createMeal(MealInput("反馈测试", "家庭聚餐", guests = listOf(GuestInput("甲", "成人"), GuestInput("乙", "成人")), restrictionsConfirmed = true))
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE status='USABLE' ORDER BY id LIMIT 1", Long::class.java)!!
        meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipeId, BigDecimal(2)))))
        val itemId = jdbc.queryForObject("SELECT id FROM menu_items WHERE meal_id=?", Long::class.java, meal.id)!!
        val participants = jdbc.query("SELECT id FROM meal_participants WHERE meal_id=? ORDER BY id", { rs, _ -> rs.getLong(1) }, meal.id)
        assertThrows(IllegalArgumentException::class.java) { feedback.saveDish(meal.id, itemId, DishFeedbackInput(satisfaction = 5)) }

        jdbc.update("UPDATE meals SET status='COMPLETED' WHERE id=?", meal.id)
        assertEquals(0, feedback.detail(meal.id).personFeedback.size)
        feedback.saveDish(meal.id, itemId, DishFeedbackInput(4, "火候难把握", 45, "下次少盐"))
        feedback.savePerson(meal.id, itemId, participants.first(), PersonFeedbackInput("LIKE", "喜欢清淡版"))
        val record = feedback.detail(meal.id)
        val summary = feedback.summaries().single { it.meal.id == meal.id }
        assertEquals(record.meal.title, summary.meal.title)
        assertEquals(record.menu.size, summary.menuCount)
        assertEquals(record.meal.items, summary.meal.items)
        assertEquals(record.cooking.mapNotNull { it.completedAt }.maxOrNull(), summary.completedAt)
        assertEquals(2, record.participants.size)
        assertEquals(itemId, record.menu.single().id)
        assertEquals(4, record.dishFeedback.single().satisfaction)
        assertEquals("LIKE", record.personFeedback.single().sentiment)
        assertEquals(participants.first(), record.personFeedback.single().participantId)
        assertEquals(listOf(meal.id), feedback.history().map { it.meal.id }.filter { it == meal.id })
        assertThrows(NoSuchElementException::class.java) { feedback.savePerson(meal.id, itemId, Long.MAX_VALUE, PersonFeedbackInput("LIKE")) }
        assertThrows(IllegalArgumentException::class.java) { feedback.savePerson(meal.id, itemId, participants.last(), PersonFeedbackInput("UNKNOWN")) }
    }
}
