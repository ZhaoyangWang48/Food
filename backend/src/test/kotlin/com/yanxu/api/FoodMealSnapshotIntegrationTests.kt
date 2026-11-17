package com.yanxu.api

import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.foodcatalog.FoodRequirementSelection
import com.yanxu.api.phaseone.PhaseOneController
import com.yanxu.api.phaseone.ProfileRequest
import com.yanxu.api.phasetwo.EditMealInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.toParticipantInput
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@Transactional
class FoodMealSnapshotIntegrationTests @Autowired constructor(private val profiles: PhaseOneController,
    private val meals: MealService, private val catalog: FoodCatalogService, private val jdbc: JdbcTemplate) {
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
