package com.yanxu.api

import com.yanxu.api.phasefive.DishFeedbackInput
import com.yanxu.api.phasefive.FeedbackService
import com.yanxu.api.phasefive.PersonFeedbackInput
import com.yanxu.api.phasetwo.GuestInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal

@SpringBootTest
@Transactional
class FeedbackIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val feedback: FeedbackService,
) {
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
