package com.yanxu.api.foodcatalog

import com.yanxu.api.phasetwo.GuestInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.SaveMealFoodLabelInput
import com.yanxu.api.phasetwo.Conflict
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataAccessException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@Transactional
internal class FoodLabelIntegrationTests @Autowired constructor(private val labels: FoodLabelService,
    private val catalog: FoodCatalogService, private val meals: MealService, private val jdbc: JdbcTemplate) {
    @Test fun labelIsScopedToOneMealAndUnresolvedComponentsAreNeverComplete() {
        val meal = meals.createMeal(MealInput("标签测试-${UUID.randomUUID()}", "家常便饭", guests = listOf(GuestInput("客人", "成人"))))
        val otherMeal = meals.createMeal(MealInput("另餐-${UUID.randomUUID()}", "家常便饭", guests = listOf(GuestInput("客人", "成人"))))
        val oil = catalog.search("食用油", "INGREDIENT", 0, 30).items.single { it.name == "食用油" }
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val ingredientId = requireNotNull(oil.ingredientId)
        val input = FoodLabelInput(ingredientId, "测试商品", "包装配料表", "番茄", "COMPLETE", true, listOf(tomato.id))
        val saved = labels.saveForMeal(meal.id, meal.version, input)
        assertEquals(listOf(saved), labels.list(meal.id))
        assertTrue(labels.list(otherMeal.id).isEmpty())
        val snapshot = catalog.evaluationSnapshot()
        assertEquals(FoodMatch.NO_KNOWN_CONFLICT, snapshot.knowledge.check(shrimp.id, listOf(oil.id), labels.evidence(meal.id, snapshot)))
        assertEquals(FoodMatch.UNKNOWN, snapshot.knowledge.check(shrimp.id, listOf(oil.id), labels.evidence(otherMeal.id, snapshot)))
        assertThrows(IllegalArgumentException::class.java) { labels.saveForMeal(meal.id, meal.version, input.copy(unresolvedComponents = listOf("未知配料"))) }
        assertEquals(saved, labels.list(meal.id).single())
        assertThrows(DataAccessException::class.java) {
            jdbc.update("INSERT INTO meal_food_label_choices(meal_id,ingredient_id,label_id) VALUES(?,?,?)", otherMeal.id, ingredientId, saved.id)
        }
        val partial = labels.saveForMeal(meal.id, meal.version, input.copy(completeness = "PARTIAL", unresolvedComponents = listOf("未知配料")))
        assertEquals(FoodMatch.UNKNOWN, snapshot.knowledge.check(shrimp.id, listOf(oil.id), labels.evidence(meal.id, snapshot)))
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM meal_food_label_history WHERE meal_id=? AND ingredient_id=?", Int::class.java, meal.id, ingredientId))
        assertNotEquals(saved.id, partial.id)
    }

    @Test fun mealLabelSaveIsVersionedAndIdempotent() {
        val meal = meals.createMeal(MealInput("配料保存-${UUID.randomUUID()}", "家常便饭", guests = listOf(GuestInput("客人", "成人"))))
        val oil = catalog.search("食用油", "INGREDIENT", 0, 30).items.single { it.name == "食用油" }
        val tomato = catalog.search("番茄", "INGREDIENT", 0, 30).items.single { it.name == "番茄" }
        val label = FoodLabelInput(requireNotNull(oil.ingredientId), "一瓶油", "实物配料表", "番茄", "COMPLETE", true, listOf(tomato.id))
        val input = SaveMealFoodLabelInput(meal.version, UUID.randomUUID().toString(), label)
        val saved = meals.saveFoodLabel(meal.id, input)
        assertEquals(meal.version + 1, saved.mealVersion)
        assertEquals(saved, meals.saveFoodLabel(meal.id, input))
        assertEquals(1, meals.foodLabels(meal.id).size)
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM meal_food_label_history WHERE meal_id=?", Int::class.java, meal.id))
        assertThrows(Conflict::class.java) { meals.saveFoodLabel(meal.id, input.copy(label = label.copy(productName = "另一个商品"))) }
        assertThrows(Conflict::class.java) { meals.saveFoodLabel(meal.id, input.copy(operationKey = UUID.randomUUID().toString())) }
    }
}
