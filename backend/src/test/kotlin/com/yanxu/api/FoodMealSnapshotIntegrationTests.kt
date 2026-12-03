package com.yanxu.api

import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phaseone.ProfileRequest
import com.yanxu.api.phaseone.RecipeIngredientRequest
import com.yanxu.api.phaseone.RecipeRequest
import com.yanxu.api.phaseone.RecipeStepRequest
import com.yanxu.api.phasetwo.EditMealInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import com.yanxu.api.phasetwo.toParticipantInput
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.util.UUID

@SpringBootTest
@Transactional
class FoodMealSnapshotIntegrationTests @Autowired constructor(private val profiles: PhaseOneController,
    private val meals: MealService, private val catalog: FoodCatalogService, private val jdbc: JdbcTemplate) {
    @Test fun publishedCatalogSelectionBlocksRelatedIngredientInDefaultMode() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val ingredient = catalog.search("虾仁", "INGREDIENT", 0, 30).items.single { it.name == "虾仁" }
        val ingredientId = requireNotNull(ingredient.ingredientId)
        val unit = jdbc.queryForObject("SELECT base_unit FROM ingredients WHERE id=?", String::class.java, ingredientId)!!
        val profile = profiles.createProfile(ProfileRequest("阿禾", "成人",
            allergySelection = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id))))
        val meal = meals.createMeal(MealInput("家常晚餐", "家常便饭", profileIds = listOf(profile.id)))
        val recipe = profiles.createRecipe(RecipeRequest("清炒虾仁",
            ingredients = listOf(RecipeIngredientRequest(ingredientId, ingredient.name, BigDecimal.ONE, unit)),
            steps = listOf(RecipeStepRequest(1, "用炒锅炒熟", 30, true))))
        profiles.publishRecipe(recipe.id)

        val failure = assertThrows(IllegalArgumentException::class.java) {
            meals.saveMenu(meal.id, MenuInput(meal.version, listOf(MenuItemInput(recipe.id, BigDecimal.ONE))))
        }
        assertTrue(failure.message.orEmpty().contains("虾仁"))
        assertTrue(meals.getMeal(meal.id).items.isEmpty())
    }

    @Test fun mealKeepsIndependentProfileSnapshotAndVersionedSelection() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val initial = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id), listOf("待核对原文"))
        val name = "快照测试-${UUID.randomUUID()}"
        val person = profiles.createProfile(ProfileRequest(name, "成人", allergySelection = initial))
        val meal = meals.createMeal(MealInput("聚餐快照-$name", "家常便饭", profileIds = listOf(person.id)))
        assertEquals(initial, meal.participants.single().allergySelection)
        val changedProfile = profiles.updateProfile(person.id, ProfileRequest(name, "成人", expectedVersion = person.version,
            allergySelection = FoodRequirementSelection("EXPLICIT_NONE")))
        assertEquals("EXPLICIT_NONE", changedProfile.allergySelection?.state)
        assertEquals(initial, meals.getMeal(meal.id).participants.single().allergySelection)

        // A legacy client sends only text; unchanged text keeps the meal's snapshot IDs.
        val oldPerson = meal.participants.single().toParticipantInput().copy(allergySelection = null, dietarySelection = null)
        val legacyEdit = meals.editMeal(meal.id, EditMealInput(meal.version, meal.title, meal.occasion,
            participants = listOf(oldPerson.copy(notes = "更新备注"))))
        assertEquals(initial, legacyEdit.participants.single().allergySelection)

        jdbc.update("INSERT INTO food_concepts(concept_type,display_name,composition_kind,status) VALUES('CATEGORY','虾','ATOMIC','PUBLISHED')")
        val other = jdbc.queryForObject("SELECT MAX(id) FROM food_concepts WHERE concept_type='CATEGORY' AND display_name='虾'", Long::class.java)!!
        val changed = FoodRequirementSelection("HAS_RECORDS", listOf(other), listOf("待核对原文"))
        val changedInput = legacyEdit.participants.single().toParticipantInput().copy(allergySelection = changed)
        val preview = meals.previewEdit(meal.id, EditMealInput(legacyEdit.version, legacyEdit.title, legacyEdit.occasion, participants = listOf(changedInput)))
        assertTrue(preview.participantsChanged)
        assertTrue(preview.scheduleInvalidated)
        val saved = meals.editMeal(meal.id, EditMealInput(legacyEdit.version, legacyEdit.title, legacyEdit.occasion, participants = listOf(changedInput)))
        assertEquals(changed, saved.participants.single().allergySelection)
        assertTrue(saved.version > legacyEdit.version)
    }
}
