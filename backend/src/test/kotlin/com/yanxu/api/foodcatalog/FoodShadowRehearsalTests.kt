package com.yanxu.api.foodcatalog

import com.yanxu.api.HistoricalTestDatabase
import com.yanxu.api.ShadowCatalogDatabase
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.RestrictionEvaluator
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.transaction.BeforeTransaction
import org.springframework.transaction.annotation.Transactional

/** The comparison is read-only. A local run prepares and backfills its own V26 menus first. */
@SpringBootTest
@ContextConfiguration(initializers = [ShadowCatalogDatabase::class])
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "YANXU_CATALOG_SHADOW", matches = "true")
@Transactional(readOnly = true)
internal class FoodShadowRehearsalTests @Autowired constructor(private val jdbc: JdbcTemplate,
    private val meals: MealService, private val legacy: RestrictionEvaluator,
    private val shadow: UnifiedRestrictionEvaluator, private val backfill: LegacyRequirementBackfill) {
    @BeforeTransaction
    fun prepareSyntheticSnapshot() {
        if (HistoricalTestDatabase.localRun) {
            val summary = backfill.process(500)
            assertEquals(10, summary.processed)
            assertEquals(0, summary.staleFields)
        }
    }

    @Test fun compareExistingMenusWithoutChangingThem() {
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM food_legacy_requirement_fields WHERE migration_status='PENDING'", Int::class.java))
        var checked = 0; var oldAllowed = 0; var newlyFlagged = 0; var newConflict = 0; var newUnknown = 0; var newMissing = 0
        for (meal in meals.listMeals().filter { it.items.isNotEmpty() }) {
            checked++
            val recipes = meal.items.map { it.recipeId }
            val originalPeople = meal.participants.map { it.copy(allergySelection = null, dietarySelection = null) }
            val old = legacy.evaluate(recipes, originalPeople, meal.id)
            val oldOkay = old.conflicts.isEmpty() && old.unresolvedRestrictions.isEmpty()
            if (oldOkay) oldAllowed++
            val issues = shadow.evaluate(recipes, meal.participants, meal.id).issues
                .filter { it.severity == "HARD" }
            if (oldOkay && issues.isNotEmpty()) newlyFlagged++
            if (issues.any { it.status == "CONFLICT" }) newConflict++
            if (issues.any { it.status == "UNKNOWN" }) newUnknown++
            if (issues.any { it.status == "MISSING" }) newMissing++
            if (HistoricalTestDatabase.localRun) when (meal.title) {
                "历史无忌口" -> { assertTrue(oldOkay); assertTrue(issues.isEmpty()) }
                "历史鸡蛋过敏" -> { assertFalse(oldOkay); assertTrue(issues.any { it.status == "CONFLICT" && it.ingredient == "鸡蛋" }) }
                "历史民间别称" -> assertTrue(issues.any { it.status == "UNKNOWN" && it.restriction == "私房香料" })
                "历史未填写" -> { assertTrue(oldOkay); assertTrue(issues.any { it.status == "MISSING" && it.source == "ALLERGY" }) }
                else -> throw AssertionError("合成隔离库出现意外菜单")
            }
        }
        println("Food shadow menus=$checked oldAllowed=$oldAllowed newlyFlagged=$newlyFlagged conflict=$newConflict unknown=$newUnknown missing=$newMissing")
        assertTrue(checked > 0, "对照演练至少需要一份真实菜单或合成历史菜单")
        if (HistoricalTestDatabase.localRun) {
            assertEquals(4, checked)
            assertTrue(newlyFlagged > 0 && newConflict > 0 && newUnknown > 0 && newMissing > 0)
        }
    }
}
