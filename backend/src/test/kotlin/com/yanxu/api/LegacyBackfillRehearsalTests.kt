package com.yanxu.api

import com.yanxu.api.foodcatalog.LegacyRequirementBackfill
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.annotation.DirtiesContext
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ContextConfiguration

/** Backfills a verified restore clone or this run's synthetic V26 snapshot. */
@SpringBootTest
@ContextConfiguration(initializers = [LegacyCatalogDatabase::class])
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@EnabledIfEnvironmentVariable(named = "YANXU_CATALOG_REHEARSAL", matches = "true")
class LegacyBackfillRehearsalTests @Autowired constructor(private val jdbc: JdbcTemplate, private val backfill: LegacyRequirementBackfill) {
    @Test fun upgradedCatalogResolvesHistoricalDishArtAndWaterWithoutRelabelingUserRecipes() {
        val art = jdbc.queryForList("""SELECT DISTINCT asset_key FROM recipes
            WHERE name='蒸蛋羹' AND catalog_origin='BUILTIN'""", String::class.java)
        assertEquals(listOf("dish.steamed_egg"), art)
        assertEquals(1, jdbc.queryForObject("""SELECT COUNT(*) FROM ingredients i
            JOIN ingredient_budget_prices p ON p.ingredient_id=i.id AND p.base_unit=i.base_unit
            JOIN ingredient_nutrition n ON n.ingredient_id=i.id AND n.kcal_per_100g=0
            WHERE i.name='水' AND i.asset_key='ingredient.water' AND p.unit_price>0""", Int::class.java))
        if (HistoricalTestDatabase.localRun) {
            assertEquals(1, jdbc.queryForObject("""SELECT COUNT(*) FROM recipes WHERE name='蒸蛋羹'
                AND catalog_origin='USER' AND catalog_key IS NULL AND asset_key IS NULL""", Int::class.java))
        }
    }

    @Test fun allLegacyFieldsAreMappedWithoutOverwritingOriginals() {
        val total = jdbc.queryForObject("SELECT COUNT(*) FROM food_legacy_requirement_fields WHERE migration_status='PENDING'", Int::class.java)!!
        if (HistoricalTestDatabase.localRun) assertEquals(10, total)
        var processed = 0; var stale = 0; var confirmed = 0; var unresolved = 0
        repeat((total + 499) / 500 + 1) {
            val part = backfill.process(500)
            processed += part.processed; stale += part.staleFields; confirmed += part.confirmedTokens; unresolved += part.pendingTokens
        }
        assertEquals(total, processed + stale)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM food_legacy_requirement_fields WHERE migration_status='PENDING'", Int::class.java))
        assertEquals(0, stale, "静态恢复副本不应出现并发变更")
        val altered = jdbc.queryForObject("""SELECT COUNT(*) FROM food_legacy_requirement_fields f
            LEFT JOIN person_profiles p ON p.id=f.profile_id LEFT JOIN meal_participants m ON m.id=f.participant_id
            WHERE BINARY f.original_text <> BINARY CASE WHEN f.profile_id IS NOT NULL AND f.source_type='ALLERGY' THEN p.allergies
            WHEN f.profile_id IS NOT NULL THEN p.dietary_restrictions WHEN f.source_type='ALLERGY' THEN m.allergies ELSE m.dietary_restrictions END""", Int::class.java)
        assertEquals(0, altered)
        assertEquals(0, backfill.process(500).processed, "重复运行不得重复写入")
        if (HistoricalTestDatabase.localRun) {
            assertEquals(2, confirmed)
            assertEquals(2, unresolved)
            val tokens = jdbc.query("""SELECT r.original_text,r.resolution_status,c.display_name
                FROM food_requirement_records r LEFT JOIN food_concepts c ON c.id=r.concept_id
                ORDER BY r.original_text""", { row, _ -> Triple(row.getString(1),row.getString(2),row.getString(3)) })
            assertEquals(setOf(Triple("西红柿","CONFIRMED","番茄"), Triple("鸡蛋","CONFIRMED","鸡蛋"),
                Triple("自家香料","PENDING",null), Triple("私房香料","PENDING",null)), tokens.toSet())
            assertEquals("鸡蛋", jdbc.queryForObject("""SELECT p.allergies FROM meal_participants p JOIN meals m ON m.id=p.meal_id
                WHERE m.title='历史鸡蛋过敏' AND p.profile_id IS NOT NULL""", String::class.java))
        }
        println("Legacy rehearsal fields=$processed confirmedTokens=$confirmed pendingTokens=$unresolved stale=$stale")
    }
}
