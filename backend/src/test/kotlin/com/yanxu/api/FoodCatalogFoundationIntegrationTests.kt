package com.yanxu.api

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
class FoodCatalogFoundationIntegrationTests @Autowired constructor(private val jdbc: JdbcTemplate) {
    @Test fun existingIngredientIdsRemainAvailableWithoutInventingConfirmedRequirements() {
        val missing = jdbc.queryForObject("""SELECT COUNT(*) FROM ingredients i LEFT JOIN food_concepts c
            ON c.ingredient_id=i.id AND c.concept_type='INGREDIENT' WHERE c.id IS NULL""", Int::class.java)!!
        assertEquals(0, missing)
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM food_requirement_records WHERE source_type IN ('ALLERGY','DIETARY_RESTRICTION') AND resolution_status='CONFIRMED'", Int::class.java))
        val profiles = jdbc.queryForObject("SELECT COUNT(*) FROM person_profiles", Int::class.java)!!
        val participants = jdbc.queryForObject("SELECT COUNT(*) FROM meal_participants", Int::class.java)!!
        assertEquals(2 * (profiles + participants), jdbc.queryForObject("SELECT COUNT(*) FROM food_legacy_requirement_fields", Int::class.java))
        val altered = jdbc.queryForObject("""SELECT COUNT(*) FROM food_legacy_requirement_fields f
            LEFT JOIN person_profiles p ON p.id=f.profile_id LEFT JOIN meal_participants m ON m.id=f.participant_id
            WHERE BINARY f.original_text <> BINARY CASE WHEN f.profile_id IS NOT NULL AND f.source_type='ALLERGY' THEN p.allergies
                WHEN f.profile_id IS NOT NULL THEN p.dietary_restrictions
                WHEN f.source_type='ALLERGY' THEN m.allergies ELSE m.dietary_restrictions END""", Int::class.java)!!
        assertEquals(0, altered)
        val pending = jdbc.queryForObject("SELECT COUNT(*) FROM food_requirement_records WHERE source_type IN ('ALLERGY','DIETARY_RESTRICTION') AND resolution_status='PENDING'", Int::class.java)
        val populated = jdbc.queryForObject("SELECT COUNT(*) FROM food_requirement_field_states WHERE source_type IN ('ALLERGY','DIETARY_RESTRICTION') AND field_state='HAS_RECORDS'", Int::class.java)
        assertEquals(populated, pending)
        assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM person_profile_dislikes", Int::class.java), jdbc.queryForObject("SELECT COUNT(*) FROM food_requirement_records WHERE profile_id IS NOT NULL AND source_type='DISLIKE' AND resolution_status='CONFIRMED'", Int::class.java))
        assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM meal_participant_dislikes", Int::class.java), jdbc.queryForObject("SELECT COUNT(*) FROM food_requirement_records WHERE participant_id IS NOT NULL AND source_type='DISLIKE' AND resolution_status='CONFIRMED'", Int::class.java))
    }

    @Test fun constraintsSeparateFoodCategoriesFromPurchasableIngredients() {
        val name = "测试类别-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO food_concepts(concept_type,display_name,status) VALUES('CATEGORY',?,'DRAFT')", name)
        val categoryId = jdbc.queryForObject("SELECT id FROM food_concepts WHERE display_name=?", Long::class.java, name)!!
        assertThrows(DataAccessException::class.java) {
            jdbc.update("INSERT INTO food_concept_relations(from_concept_id,to_concept_id,relation_type) VALUES(?,?,'MEMBER_OF')", categoryId, categoryId)
        }
        assertThrows(DataAccessException::class.java) {
            jdbc.update("INSERT INTO food_concepts(concept_type,display_name) VALUES('INGREDIENT',?)", "无食材ID")
        }
        assertThrows(DataAccessException::class.java) {
            jdbc.update("INSERT INTO food_requirement_records(source_type,original_text) VALUES('ALLERGY','未知')")
        }
    }
}
