package com.yanxu.api.foodcatalog

import com.yanxu.api.phasetwo.ParticipantView
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional

@SpringBootTest
@Transactional
internal class UnifiedRestrictionEvaluatorIntegrationTests @Autowired constructor(private val evaluator: UnifiedRestrictionEvaluator,
    private val catalog: FoodCatalogService, private val jdbc: JdbcTemplate) {
    @Test fun knownConflictAndUnknownCompoundAreBothPreserved() {
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val selected = FoodRequirementSelection("HAS_RECORDS", listOf(shrimp.id))
        val person = ParticipantView("甲", "成人", listOf("虾"), listOf("无"), participantKey = "p1",
            allergySelection = selected, dietarySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        val recipe = jdbc.queryForObject("SELECT id FROM recipes WHERE name='虾仁滑蛋' ORDER BY id LIMIT 1", Long::class.java)!!
        val issues = evaluator.evaluate(listOf(recipe), listOf(person)).issues
        assertTrue(issues.any { it.status == "CONFLICT" && it.ingredient == "虾仁" && it.participantKey == "p1" })
        val path = issues.single { it.status == "CONFLICT" && it.ingredient == "虾仁" }.evidencePath
        assertEquals(listOf("DERIVED_FROM"), path.map { it.type })
        assertEquals("虾", path.single().toName)
        assertFalse(path.single().source.isNullOrBlank())
        assertTrue(issues.any { it.status == "UNKNOWN" && it.ingredient == "食用油" })
        assertFalse(issues.any { it.status == "MISSING" })
    }

    @Test fun missingContradictoryAndUnmatchedInformationAreNeverCleared() {
        val person = ParticipantView("乙", "成人", emptyList(), listOf("私人限制"), participantKey = "p2")
        val issues = evaluator.evaluate(emptyList(), listOf(person)).issues
        assertTrue(issues.any { it.source == "ALLERGY" && it.status == "MISSING" })
        assertTrue(issues.any { it.source == "DIETARY_RESTRICTION" && it.status == "UNKNOWN" && it.restriction == "私人限制" })
        val bad = person.copy(allergySelection = FoodRequirementSelection("EXPLICIT_NONE", listOf(999)))
        assertTrue(evaluator.evaluate(emptyList(), listOf(bad)).issues.any { it.source == "ALLERGY" && it.status == "UNKNOWN" })
        val contradictory = person.copy(allergies = listOf("虾"), allergySelection = FoodRequirementSelection("EXPLICIT_NONE"))
        assertTrue(evaluator.evaluate(emptyList(), listOf(contradictory)).issues.any { it.source == "ALLERGY" && it.status == "UNKNOWN" })
    }
}
