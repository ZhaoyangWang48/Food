package com.yanxu.api

import com.yanxu.api.menusession.*
import com.yanxu.api.phaseone.*
import com.yanxu.api.phasethree.*
import com.yanxu.api.phasetwo.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.util.UUID

/** The opt-in and fail-closed URL make the normal application datasource unavailable to this suite. */
@EnabledIfEnvironmentVariable(named = "YANXU_PERSON_VERIFY", matches = "true")
@SpringBootTest(properties = [
    "spring.datasource.url=\${YANXU_PERSON_TEST_URL:jdbc:mysql://127.0.0.1:1/not_authorized}",
    "spring.datasource.username=\${YANXU_PERSON_TEST_USERNAME:yanxu_person_verify}",
    "spring.datasource.password=\${YANXU_PERSON_TEST_PASSWORD:not_authorized}",
])
@Transactional
class ParticipantIdentityIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val meals: MealService, private val profiles: PhaseOneController,
    private val restrictions: RestrictionEvaluator, private val planning: MenuPlanningTools, private val cooking: CookingService,
) {
    private fun key() = UUID.randomUUID().toString()
    private fun ingredient(): Long {
        val name = "身份测试食材 ${key()}"
        jdbc.update("INSERT INTO ingredients(name,aliases,category,base_unit) VALUES(?,'','蔬果','克')", name)
        return jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, name)!!
    }
    private fun ingredientName(id: Long) = jdbc.queryForObject("SELECT name FROM ingredients WHERE id=?", String::class.java, id)!!
    private fun recipe(ingredient: Long): Long {
        val name = "身份测试菜 ${key()}"
        jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin) VALUES(?,'热菜','家常','','初级',1,'USABLE','USER')", name)
        val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
        jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,1,'克',FALSE)", id, ingredient, ingredientName(ingredient))
        jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook,depends_on_orders) VALUES(?,1,'检查并完成',30,TRUE,'')", id)
        return id
    }
    private fun meal(vararg people: GuestInput) = meals.createMeal(MealInput("人员身份 ${key()}", "家庭聚餐", participants = people.toList()))
    private fun edit(current: MealView, people: List<GuestInput>) = EditMealInput(current.version, current.title, current.occasion,
        current.serveAt, current.budgetAmount, targetDishCount = current.targetDishCount, participants = people)
    private fun identityRows(mealId: Long): Map<String, Long> = jdbc.query("SELECT participant_key,id FROM meal_participants WHERE meal_id=?", { r, _ -> r.getString(1) to r.getLong(2) }, mealId).toMap()
    private fun snapshotInput(p: ParticipantView) = GuestInput(p.displayName, p.ageGroup, p.allergies, p.dietaryRestrictions, p.notes,
        participantKey = p.participantKey, gender = p.gender, avatarMode = p.avatarMode, avatarKey = p.avatarKey,
        dislikedIngredientIds = p.dislikedIngredientIds, profileId = p.profileId, hometown = p.hometown,
        cuisinePreferences = p.cuisinePreferences, flavorPreferences = p.flavorPreferences)

    @Test fun profileOptionalFieldsSurviveOldUpdatesAndImportedMealSnapshotsDoNotRefreshAutomatically() {
        val disliked = ingredient()
        val made = profiles.createProfile(ProfileRequest("档案 ${key()}", "成人", hometown = "原家乡", cuisinePreferences = listOf("家常"),
            gender = Gender.FEMALE, avatarMode = AvatarMode.MANUAL, avatarKey = "avatar.elder.feminine", dislikedIngredientIds = listOf(disliked)))
        val imported = meals.createMeal(MealInput("档案快照 ${key()}", "家庭聚餐", profileIds = listOf(made.id)))
        val original = imported.participants.single()
        val rowIds = identityRows(imported.id)
        val oldUpdate = profiles.updateProfile(made.id, ProfileRequest(made.displayName, made.ageGroup, hometown = "新家乡", expectedVersion = made.version))
        assertEquals(Gender.FEMALE, oldUpdate.gender)
        assertEquals(AvatarMode.MANUAL, oldUpdate.avatarMode)
        assertEquals("avatar.elder.feminine", oldUpdate.avatarKey)
        assertEquals(listOf(disliked), oldUpdate.dislikedIngredientIds)
        assertEquals(ingredientName(disliked), oldUpdate.dislikedIngredients.single().name)
        profiles.updateProfile(made.id, ProfileRequest(made.displayName, made.ageGroup, hometown = "再次更新", expectedVersion = oldUpdate.version,
            gender = Gender.MALE, avatarMode = AvatarMode.AUTO, dislikedIngredientIds = emptyList()))
        val retained = meals.editMeal(imported.id, EditMealInput(imported.version, imported.title, imported.occasion, profileIds = listOf(made.id)))
        assertEquals(original, retained.participants.single())
        assertEquals(rowIds, identityRows(imported.id))
        val fresh = meals.createMeal(MealInput("再次导入 ${key()}", "家庭聚餐", profileIds = listOf(made.id))).participants.single()
        assertEquals(Gender.MALE, fresh.gender)
        assertEquals(AvatarMode.AUTO, fresh.avatarMode)
        assertEquals("avatar.adult.masculine", fresh.avatarKey)
        assertTrue(fresh.dislikedIngredientIds.isEmpty())
        assertEquals("原家乡", original.hometown)
        assertEquals(listOf(disliked), retained.participants.single().dislikedIngredientIds)
    }

    @Test fun omittedNewGuestFieldsPreserveExistingSnapshotAppearanceAndDislikes() {
        val disliked = ingredient()
        val made = meal(GuestInput("客人", "成人", notes = "原备注", gender = Gender.OTHER, avatarMode = AvatarMode.MANUAL,
            avatarKey = "avatar.child.neutral", dislikedIngredientIds = listOf(disliked), hometown = "老家", cuisinePreferences = listOf("粤菜"), flavorPreferences = listOf("清淡")))
        val original = made.participants.single()
        assertEquals(UUID.fromString(original.participantKey).toString(), original.participantKey)
        val oldShape = GuestInput(original.displayName, original.ageGroup, notes = "更新备注", participantKey = original.participantKey)
        val changed = meals.editMeal(made.id, edit(made, listOf(oldShape))).participants.single()
        assertEquals(original.participantKey, changed.participantKey)
        assertEquals(Gender.OTHER, changed.gender)
        assertEquals(AvatarMode.MANUAL, changed.avatarMode)
        assertEquals("avatar.child.neutral", changed.avatarKey)
        assertEquals(listOf(disliked), changed.dislikedIngredientIds)
        assertEquals(original.dislikedIngredients, changed.dislikedIngredients)
        assertEquals("老家", changed.hometown)
        assertEquals(listOf("粤菜"), changed.cuisinePreferences)
        assertEquals(listOf("清淡"), changed.flavorPreferences)
        assertEquals("更新备注", changed.notes)
    }

    @Test fun sameNameGuestsReorderByStableKeysWithoutReplacingDatabaseRows() {
        val made = meal(GuestInput("同名客人", "成人", notes = "第一位", gender = Gender.FEMALE),
            GuestInput("同名客人", "成人", notes = "第二位", gender = Gender.MALE))
        val first = made.participants[0]; val second = made.participants[1]
        assertNotEquals(first.participantKey, second.participantKey)
        listOf(first, second).forEach { assertDoesNotThrow { UUID.fromString(it.participantKey) } }
        val before = identityRows(made.id)
        val reordered = meals.editMeal(made.id, edit(made, listOf(snapshotInput(second), snapshotInput(first))))
        assertEquals(listOf(second.participantKey, first.participantKey), reordered.participants.map { it.participantKey })
        assertEquals(listOf("第二位", "第一位"), reordered.participants.map { it.notes })
        assertEquals(before, identityRows(made.id))
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM meal_participants WHERE meal_id=? AND active=TRUE", Int::class.java, made.id))
    }

    @Test fun ambiguousLegacyGuestEditWithoutKeysIsRejectedBeforeChangingRows() {
        val made = meal(GuestInput("同名客人", "成人", notes = "甲"), GuestInput("同名客人", "成人", notes = "乙"))
        val before = identityRows(made.id)
        val request = EditMealInput(made.version, made.title, made.occasion,
            guests = listOf(GuestInput("同名客人", "成人", notes = "改变甲"), GuestInput("同名客人", "成人", notes = "改变乙")))
        assertThrows(IllegalArgumentException::class.java) { meals.editMeal(made.id, request) }
        assertEquals(made, meals.getMeal(made.id))
        assertEquals(before, identityRows(made.id))
    }

    @Test fun swappingRestrictionsBetweenSameNamePeopleChangesSafetyIdentityButReorderingAloneDoesNot() {
        val ingredientA = ingredient(); val ingredientB = ingredient()
        val recipeA = recipe(ingredientA)
        val made = meal(GuestInput("同名来宾", "成人"), GuestInput("同名来宾", "成人"))
        val saved = meals.saveMenu(made.id, MenuInput(made.version, listOf(MenuItemInput(recipeA, BigDecimal.ONE))))
        val withRestrictions = meals.editMeal(saved.id, edit(saved, listOf(
            snapshotInput(saved.participants[0]).copy(allergies = listOf(ingredientName(ingredientA))),
            snapshotInput(saved.participants[1]).copy(allergies = listOf(ingredientName(ingredientB))),
        )))
        val first = withRestrictions.participants[0]; val second = withRestrictions.participants[1]
        assertNotEquals(first.participantKey, second.participantKey)
        val reordered = meals.previewEdit(withRestrictions.id, edit(withRestrictions,
            listOf(snapshotInput(second), snapshotInput(first))))
        assertFalse(reordered.scheduleInvalidated)
        assertEquals(first.participantKey, reordered.menuConflicts.single { it.recipeId == recipeA }.participantKey)
        val swapped = meals.previewEdit(withRestrictions.id, edit(withRestrictions, listOf(
            snapshotInput(first).copy(allergies = second.allergies),
            snapshotInput(second).copy(allergies = first.allergies),
        )))
        assertTrue(swapped.scheduleInvalidated)
        val conflict = swapped.menuConflicts.single { it.recipeId == recipeA }
        assertEquals(second.participantKey, conflict.participantKey)
        assertEquals("ALLERGY", conflict.source)
        assertEquals("HARD", conflict.severity)
        assertEquals(withRestrictions, meals.getMeal(withRestrictions.id))
    }

    @Test fun removingParticipantDeactivatesTheRowAndRetainsExistingFeedbackForeignKey() {
        val disliked = ingredient()
        val made = meal(GuestInput("保留客人", "成人"), GuestInput("移出客人", "成人", gender = Gender.FEMALE,
            avatarMode = AvatarMode.MANUAL, avatarKey = "avatar.elder.feminine", dislikedIngredientIds = listOf(disliked)))
        val recipe = recipe(disliked)
        val saved = meals.saveMenu(made.id, MenuInput(made.version, listOf(MenuItemInput(recipe, BigDecimal.ONE))))
        val removed = saved.participants[1]
        val rowId = identityRows(saved.id).getValue(requireNotNull(removed.participantKey))
        val menuItem = jdbc.queryForObject("SELECT id FROM menu_items WHERE meal_id=?", Long::class.java, saved.id)!!
        // A direct fixture exercises the FK without pretending feedback can be written through the API before completion.
        jdbc.update("INSERT INTO person_recipe_feedback(meal_id,menu_item_id,meal_participant_id,recipe_id,recipe_version,sentiment,reason) VALUES(?,?,?,?,1,'LIKE','保留历史引用')", saved.id, menuItem, rowId, recipe)
        val updated = meals.editMeal(saved.id, edit(saved, listOf(snapshotInput(saved.participants[0]))))
        assertEquals(listOf(saved.participants[0].participantKey), updated.participants.map { it.participantKey })
        assertEquals(false, jdbc.queryForObject("SELECT active FROM meal_participants WHERE id=?", Boolean::class.java, rowId))
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM meal_participants WHERE meal_id=?", Int::class.java, saved.id))
        assertEquals(rowId, jdbc.queryForObject("SELECT meal_participant_id FROM person_recipe_feedback WHERE meal_id=?", Long::class.java, saved.id))
        val restored = meals.editMeal(updated.id, edit(updated, updated.participants.map(::snapshotInput) +
            GuestInput(removed.displayName, removed.ageGroup, participantKey = removed.participantKey)))
        val returned = restored.participants.single { it.participantKey == removed.participantKey }
        assertEquals(rowId, identityRows(saved.id).getValue(requireNotNull(returned.participantKey)))
        assertEquals(true, jdbc.queryForObject("SELECT active FROM meal_participants WHERE id=?", Boolean::class.java, rowId))
        assertEquals(Gender.FEMALE, returned.gender)
        assertEquals(AvatarMode.MANUAL, returned.avatarMode)
        assertEquals("avatar.elder.feminine", returned.avatarKey)
        assertEquals(listOf(disliked), returned.dislikedIngredientIds)
        assertEquals(rowId, jdbc.queryForObject("SELECT meal_participant_id FROM person_recipe_feedback WHERE meal_id=?", Long::class.java, saved.id))
    }

    @Test fun appearanceOnlyEditPreservesReadyStatusPurchaseLedgerAndAdoptedSchedule() {
        val ingredient = ingredient(); val recipe = recipe(ingredient)
        val made = meal(GuestInput("外观测试来宾", "成人", gender = Gender.UNSPECIFIED))
        meals.saveMenu(made.id, MenuInput(made.version, listOf(MenuItemInput(recipe, BigDecimal.ONE))))
        var shopping = meals.confirmMenu(made.id)
        while (shopping.lines.isNotEmpty() && shopping.status == "OPEN") {
            val line = shopping.lines.first()
            shopping = meals.setPurchased(made.id, line.id, SetPurchasedInput(true, line.suggestedPurchaseQuantity, expectedVersion = line.version, operationKey = key()))
        }
        val proposed = cooking.propose(made.id, ProposeScheduleInput(meals.getMeal(made.id).version, "SPEED"))
        // A genuinely stale proposal must stay stale while the fresh proposal follows a visual edit.
        jdbc.update("INSERT INTO schedule_plans(meal_id,plan_version,based_on_meal_version,mode,solver_status,plan_state,estimated_finish_seconds,kitchen_snapshot,created_at) SELECT meal_id,plan_version+1,based_on_meal_version-1,mode,solver_status,'PROPOSED',estimated_finish_seconds,kitchen_snapshot,CURRENT_TIMESTAMP(3) FROM schedule_plans WHERE id=?", proposed.planId)
        val stalePlan = jdbc.queryForObject("SELECT MAX(id) FROM schedule_plans WHERE meal_id=?", Long::class.java, made.id)!!
        val beforeVisual = meals.getMeal(made.id)
        val visual = meals.editMeal(made.id, edit(beforeVisual, beforeVisual.participants.map { snapshotInput(it).copy(gender = Gender.OTHER) }))
        assertEquals(visual.version, jdbc.queryForObject("SELECT based_on_meal_version FROM schedule_plans WHERE id=?", Long::class.java, proposed.planId))
        assertEquals(proposed.mealVersion - 1, jdbc.queryForObject("SELECT based_on_meal_version FROM schedule_plans WHERE id=?", Long::class.java, stalePlan))
        assertThrows(Conflict::class.java) { cooking.adopt(made.id, proposed.planId!!, AdoptScheduleInput(proposed.mealVersion)) }
        assertThrows(Conflict::class.java) { cooking.adopt(made.id, stalePlan, AdoptScheduleInput(visual.version)) }
        val adopted = cooking.adopt(made.id, proposed.planId!!, AdoptScheduleInput(visual.version))
        val current = meals.getMeal(made.id)
        assertEquals("READY", current.status)
        val beforeRows = identityRows(made.id)
        val purchasedIds = meals.shopping(made.id).purchasedLines.map { it.id }
        val stock = jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=?", BigDecimal::class.java, ingredient)!!
        val movements = jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?", Int::class.java, ingredient)
        val input = edit(current, current.participants.map { snapshotInput(it).copy(gender = Gender.FEMALE, avatarMode = AvatarMode.MANUAL, avatarKey = "avatar.elder.feminine") })
        val preview = meals.previewEdit(current.id, input)
        assertFalse(preview.scheduleInvalidated)
        val changed = meals.editMeal(current.id, input)
        assertEquals("READY", changed.status)
        assertEquals(current.items, changed.items)
        assertEquals(beforeRows, identityRows(current.id))
        assertEquals(adopted.planId, cooking.active(current.id).planId)
        assertEquals(purchasedIds, meals.shopping(current.id).purchasedLines.map { it.id })
        assertEquals(0, stock.compareTo(jdbc.queryForObject("SELECT quantity FROM inventory_balances WHERE ingredient_id=?", BigDecimal::class.java, ingredient)!!))
        assertEquals(movements, jdbc.queryForObject("SELECT COUNT(*) FROM inventory_movements WHERE ingredient_id=?", Int::class.java, ingredient))
        assertEquals(Gender.FEMALE, changed.participants.single().gender)
        assertEquals("avatar.elder.feminine", changed.participants.single().avatarKey)
    }

    @Test fun allergyAndDietarySourcesStayHardWhileDislikesStaySoftAndRankLowerWithoutBlocking() {
        val disliked = ingredient(); val neutral = ingredient()
        val dislikedRecipe = recipe(disliked); val neutralRecipe = recipe(neutral)
        val name = ingredientName(disliked)
        val allergy = meal(GuestInput("过敏来宾", "成人", allergies = listOf(name)))
        val dietary = meal(GuestInput("禁食来宾", "成人", dietaryRestrictions = listOf(name)))
        val allergyConflict = restrictions.evaluate(listOf(dislikedRecipe), allergy.participants).conflicts.single()
        val dietaryConflict = restrictions.evaluate(listOf(dislikedRecipe), dietary.participants).conflicts.single()
        assertEquals("ALLERGY", allergyConflict.source); assertEquals("HARD", allergyConflict.severity)
        assertEquals("DIETARY_RESTRICTION", dietaryConflict.source); assertEquals("HARD", dietaryConflict.severity)
        assertEquals(allergy.participants.single().participantKey, allergyConflict.participantKey)
        assertThrows(IllegalArgumentException::class.java) { meals.saveMenu(allergy.id, MenuInput(allergy.version, listOf(MenuItemInput(dislikedRecipe, BigDecimal.ONE)))) }
        val soft = meal(GuestInput("偏好来宾", "成人", dislikedIngredientIds = listOf(disliked)))
        // Assert eligibility/ranking before the existing top-50 presentation cap.
        val candidates = planning.available(MenuSessionState(), soft).map { it.id }
        assertTrue(dislikedRecipe in candidates && neutralRecipe in candidates)
        assertTrue(candidates.indexOf(neutralRecipe) < candidates.indexOf(dislikedRecipe))
        val saved = meals.saveMenu(soft.id, MenuInput(soft.version, listOf(MenuItemInput(dislikedRecipe, BigDecimal.ONE))))
        assertTrue(saved.menuConflicts.isEmpty())
        val warning = saved.menuWarnings.single { it.recipeId == dislikedRecipe }
        assertEquals("DISLIKE", warning.source); assertEquals("SOFT", warning.severity)
        assertEquals(soft.participants.single().participantKey, warning.participantKey)
        assertTrue(saved.capabilities.canConfirmMenu)
        assertDoesNotThrow { meals.confirmMenu(saved.id) }
    }

    @Test fun legacyEmptyFieldsRemainEmptyAndUnknownRestrictionKeepsItsSourceAndUnknownStatus() {
        val legacy = meals.createMeal(MealInput("旧请求 ${key()}", "家庭聚餐", guests = listOf(GuestInput("旧来宾", "自由年龄"))))
        val person = legacy.participants.single()
        assertTrue(person.allergies.isEmpty()); assertTrue(person.dietaryRestrictions.isEmpty())
        assertTrue(person.dislikedIngredientIds.isEmpty()); assertTrue(person.dislikedIngredients.isEmpty())
        assertEquals(Gender.UNSPECIFIED, person.gender)
        assertEquals(AvatarMode.AUTO, person.avatarMode)
        assertEquals("avatar.unknown.neutral", person.avatarKey)
        assertTrue(legacy.unresolvedRestrictions.isEmpty()); assertTrue(legacy.unresolvedRestrictionDetails.isEmpty())
        val unknown = meal(GuestInput("未识别来宾", "成人", allergies = listOf("无法映射 ${key()}")))
        val detail = unknown.unresolvedRestrictionDetails.single()
        assertEquals("ALLERGY", detail.source); assertEquals("HARD", detail.severity); assertEquals("UNKNOWN", detail.status)
        assertEquals(unknown.participants.single().participantKey, detail.participantKey)
        assertTrue(unknown.participants.single().dietaryRestrictions.isEmpty())
    }

    @Test fun invalidIdentityAppearanceAndDislikeInputsAreRejectedWithoutChangingExistingMeals() {
        val ingredient = ingredient()
        val profileA = profiles.createProfile(ProfileRequest("身份档案甲 ${key()}", "成人"))
        val profileB = profiles.createProfile(ProfileRequest("身份档案乙 ${key()}", "成人"))
        val made = meal(GuestInput("身份客人", "成人", dislikedIngredientIds = listOf(ingredient)))
        val other = meal(GuestInput("另餐客人", "成人"))
        val imported = meals.createMeal(MealInput("身份档案餐 ${key()}", "家庭聚餐", profileIds = listOf(profileA.id)))
        val person = made.participants.single()
        val snapshot = snapshotInput(person)
        val originalRows = identityRows(made.id)
        val otherRows = identityRows(other.id)
        val profileRows = identityRows(imported.id)
        fun rejected(current: MealView, input: EditMealInput, rows: Map<String, Long>) {
            assertThrows(IllegalArgumentException::class.java) { meals.previewEdit(current.id, input) }
            assertEquals(current, meals.getMeal(current.id))
            assertEquals(rows, identityRows(current.id))
        }
        rejected(other, edit(other, listOf(snapshot)), otherRows) // A key belongs to one meal only.
        rejected(made, edit(made, listOf(snapshot, snapshot)), originalRows)
        rejected(imported, edit(imported, listOf(snapshotInput(imported.participants.single()).copy(profileId = profileB.id))), profileRows)
        rejected(imported, edit(imported, listOf(snapshotInput(imported.participants.single()).copy(participantKey = key()))), profileRows)
        rejected(imported, edit(imported, listOf(
            GuestInput("重复档案甲", "成人", profileId = profileA.id),
            GuestInput("重复档案乙", "成人", profileId = profileA.id),
        )), profileRows)
        rejected(made, edit(made, listOf(snapshot.copy(dislikedIngredientIds = listOf(Long.MAX_VALUE)))), originalRows)
        rejected(made, edit(made, listOf(snapshot.copy(dislikedIngredientIds = listOf(ingredient, ingredient)))), originalRows)
        rejected(made, edit(made, listOf(snapshot.copy(avatarMode = AvatarMode.MANUAL, avatarKey = "../dish.tomato_egg.png"))), originalRows)
        // Keep the failing transactional create last: no subsequent DB writes after catching its exception.
        assertThrows(IllegalArgumentException::class.java) {
            meals.createMeal(MealInput("不得复用旧key ${key()}", "家庭聚餐", participants = listOf(snapshot)))
        }
    }
}
