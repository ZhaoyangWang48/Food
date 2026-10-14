package com.yanxu.api

import com.yanxu.api.phasefive.ConfirmFlavorInput
import com.yanxu.api.phasefive.CopyHistoryInput
import com.yanxu.api.phasefive.DishFeedbackInput
import com.yanxu.api.phasefive.FeedbackService
import com.yanxu.api.phasefive.LearningService
import com.yanxu.api.phasefive.PersonFeedbackInput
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
class LearningIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val feedback: FeedbackService,
    private val learning: LearningService,
) {
    @Test
    fun historyCopyRevalidatesRecipeAndRecordsSource() {
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE status='USABLE' ORDER BY id LIMIT 1", Long::class.java)!!
        val source = meals.createMeal(MealInput("旧聚餐", "家庭", restrictionsConfirmed = true))
        meals.saveMenu(source.id, MenuInput(source.version, listOf(MenuItemInput(recipeId, BigDecimal(2)))))
        jdbc.update("UPDATE meals SET status='COMPLETED' WHERE id=?", source.id)
        val target = meals.createMeal(MealInput("新聚餐", "家庭", restrictionsConfirmed = true))
        val copied = learning.copyMenu(target.id, source.id, CopyHistoryInput(target.version))
        assertEquals(source.id, copied.sourceMealId)
        assertEquals(listOf(recipeId), copied.meal.items.map { it.recipeId })
        assertEquals(source.id, jdbc.queryForObject("SELECT copied_from_meal_id FROM meals WHERE id=?", Long::class.java, target.id))

        val another = meals.createMeal(MealInput("归档重试", "家庭", restrictionsConfirmed = true))
        jdbc.update("UPDATE recipes SET status='ARCHIVED' WHERE id=?", recipeId)
        assertThrows(IllegalArgumentException::class.java) { learning.copyMenu(another.id, source.id, CopyHistoryInput(another.version)) }
        assertEquals(0, meals.getMeal(another.id).items.size)
    }

    @Test
    fun timeEstimateNeedsThreeCompletedSamplesAndPreferencesNeedExplicitConfirmation() {
        val recipeId = jdbc.queryForObject("SELECT id FROM recipes WHERE status='USABLE' AND flavor_tags<>'' ORDER BY id LIMIT 1", Long::class.java)!!
        val name = "学习档案-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO person_profiles(display_name,age_group) VALUES(?,'成人')", name)
        val profileId = jdbc.queryForObject("SELECT id FROM person_profiles WHERE display_name=?", Long::class.java, name)!!
        assertNull(learning.duration(recipeId).recommendedMinutes)
        listOf(40, 50, 60).forEach { minutes ->
            val meal = meals.createMeal(MealInput("时长样本-$minutes", "家庭", profileIds = listOf(profileId), restrictionsConfirmed = true))
            meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipeId, BigDecimal.ONE))))
            val itemId = jdbc.queryForObject("SELECT id FROM menu_items WHERE meal_id=?", Long::class.java, meal.id)!!
            val participantId = jdbc.queryForObject("SELECT id FROM meal_participants WHERE meal_id=?", Long::class.java, meal.id)!!
            jdbc.update("UPDATE meals SET status='COMPLETED' WHERE id=?", meal.id)
            feedback.saveDish(meal.id, itemId, DishFeedbackInput(actualMinutes = minutes))
            feedback.savePerson(meal.id, itemId, participantId, PersonFeedbackInput("LIKE"))
        }
        val duration = learning.duration(recipeId)
        assertEquals(3, duration.sampleCount)
        assertEquals(50, duration.historicalMedianMinutes)
        assertEquals(maxOf(duration.recipeStepMinutes, 50), duration.recommendedMinutes)
        val suggestion = learning.suggestions(profileId).first()
        assertEquals("LIKE", suggestion.sentiment)
        assertEquals("", jdbc.queryForObject("SELECT flavor_preferences FROM person_profiles WHERE id=?", String::class.java, profileId))
        val confirmed = learning.confirm(profileId, ConfirmFlavorInput(0, suggestion.flavor))
        assertEquals(listOf(suggestion.flavor), confirmed.flavorPreferences)
        assertThrows(RuntimeException::class.java) { learning.confirm(profileId, ConfirmFlavorInput(0, suggestion.flavor)) }
    }
}
