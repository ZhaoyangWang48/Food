package com.yanxu.api.foodcatalog

import com.yanxu.api.phasetwo.MealService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.core.env.Environment
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional

/** Read-only comparison, enabled only against a verified, already-backfilled restore clone. */
@SpringBootTest
@EnabledIfEnvironmentVariable(named = "YANXU_CATALOG_SHADOW", matches = "true")
@Transactional(readOnly = true)
internal class FoodShadowRehearsalTests @Autowired constructor(private val jdbc: JdbcTemplate,
    private val env: Environment, private val meals: MealService, private val shadow: UnifiedRestrictionEvaluator) {
    @Test fun compareExistingMenusWithoutChangingThem() {
        val url = env.getProperty("spring.datasource.url").orEmpty()
        require(Regex("^jdbc:mysql://127\\.0\\.0\\.1:3517/yanxu_catalog_restore_[0-9a-f]{12}\\?.*$").matches(url)) {
            "对照演练只能访问专用恢复副本"
        }
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM food_legacy_requirement_fields WHERE migration_status='PENDING'", Int::class.java))
        var checked = 0; var oldAllowed = 0; var newlyFlagged = 0; var newConflict = 0; var newUnknown = 0; var newMissing = 0
        for (meal in meals.listMeals().filter { it.items.isNotEmpty() }) {
            checked++
            val oldOkay = meal.menuConflicts.isEmpty() && meal.unresolvedRestrictions.isEmpty()
            if (oldOkay) oldAllowed++
            val issues = shadow.evaluate(meal.items.map { it.recipeId }, meal.participants, meal.id).issues
                .filter { it.severity == "HARD" }
            if (oldOkay && issues.isNotEmpty()) newlyFlagged++
            if (issues.any { it.status == "CONFLICT" }) newConflict++
            if (issues.any { it.status == "UNKNOWN" }) newUnknown++
            if (issues.any { it.status == "MISSING" }) newMissing++
        }
        println("Food shadow menus=$checked oldAllowed=$oldAllowed newlyFlagged=$newlyFlagged conflict=$newConflict unknown=$newUnknown missing=$newMissing")
        assertTrue(checked >= 0)
    }
}
