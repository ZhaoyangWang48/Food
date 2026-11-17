package com.yanxu.api.foodcatalog

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FoodKnowledgeTest {
    private val knowledge = FoodKnowledge(
        listOf(FoodConceptFact(1, "虾", compositionRequired = false, conceptType = "CATEGORY"), FoodConceptFact(2, "虾仁", compositionRequired = false), FoodConceptFact(3, "甲壳类", compositionRequired = false, conceptType = "CATEGORY"),
            FoodConceptFact(4, "蟹", compositionRequired = false), FoodConceptFact(5, "酱料"), FoodConceptFact(6, "鸡蛋", setOf("蛋"), false),
            FoodConceptFact(7, "鸭蛋", setOf("蛋"), false), FoodConceptFact(8, "成分未知"), FoodConceptFact(9, "通用油")),
        listOf(FoodRelationFact(2, 1, "DERIVED_FROM"), FoodRelationFact(1, 3, "MEMBER_OF"),
            FoodRelationFact(4, 3, "MEMBER_OF"), FoodRelationFact(5, 2, "CONTAINS")),
        mapOf(5L to FoodCoverage.PARTIAL),
    )

    @Test fun exactAndAmbiguousAliasesRemainDistinct() {
        assertEquals(setOf(1L), knowledge.resolve("虾"))
        assertEquals(setOf(6L, 7L), knowledge.resolve("蛋"))
        assertEquals(emptySet<Long>(), knowledge.resolve("未知食材"))
    }

    @Test fun directedRelationsAndCompoundUncertaintyAreConservative() {
        assertEquals(FoodMatch.CONFLICT, knowledge.check(1, listOf(2)))
        assertEquals(FoodMatch.CONFLICT, knowledge.check(3, listOf(4)))
        assertEquals(FoodMatch.NO_KNOWN_CONFLICT, knowledge.check(1, listOf(4)))
        assertEquals(FoodMatch.CONFLICT, knowledge.check(1, listOf(5)))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(4, listOf(5)))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(1, listOf(null)))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(1, listOf(8)))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(1, emptyList()))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(99, listOf(2)))
    }

    @Test fun migrationPreservesUnknownAmbiguousAndContradictoryTerms() {
        val result = resolveLegacyRequirement(listOf("虾|鸡蛋|蛋", "无，私人限制"), knowledge)
        assertEquals("HAS_RECORDS", result.fieldState)
        assertEquals(listOf("虾", "鸡蛋", "蛋", "无", "私人限制"), result.tokens.map { it.original })
        assertEquals(listOf("PENDING", "CONFIRMED", "PENDING", "PENDING", "PENDING"), result.tokens.map { it.status })
        assertEquals("EXPLICIT_NONE", resolveLegacyRequirement(listOf("无"), knowledge).fieldState)
        assertEquals("UNSPECIFIED", resolveLegacyRequirement(emptyList(), knowledge).fieldState)
    }

    @Test fun mealLabelAppliesOnlyWhenAllUsesAndCompositionAreAccountedFor() {
        val completeEgg = FoodLabelEvidence(listOf(6), FoodCoverage.COMPLETE, true)
        assertEquals(FoodMatch.NO_KNOWN_CONFLICT, knowledge.check(1, listOf(9), mapOf(9L to completeEgg)))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(1, listOf(9), mapOf(9L to completeEgg.copy(allUsesSameProduct = false))))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(1, listOf(9), mapOf(9L to completeEgg.copy(coverage = FoodCoverage.PARTIAL))))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(1, listOf(9), mapOf(9L to completeEgg.copy(componentIds = emptyList()))))
        assertEquals(FoodMatch.UNKNOWN, knowledge.check(1, listOf(9), mapOf(9L to completeEgg.copy(componentIds = listOf(999)))))
        assertEquals(FoodMatch.CONFLICT, knowledge.check(1, listOf(9), mapOf(9L to completeEgg.copy(componentIds = listOf(2)))))
    }

    @Test fun conflictEvidenceKeepsDirectedRelationAndMealLabelSource() {
        val shrimp = knowledge.checkWithEvidence(1, listOf(2))
        assertEquals(FoodMatch.CONFLICT, shrimp.match)
        assertEquals(listOf("DERIVED_FROM"), shrimp.path.map { it.type })
        assertEquals(listOf("虾仁" to "虾"), shrimp.path.map { it.fromName to it.toName })
        val label = FoodLabelEvidence(listOf(2), FoodCoverage.COMPLETE, true, 77, "本餐包装配料表")
        val product = knowledge.checkWithEvidence(1, listOf(9), mapOf(9L to label))
        assertEquals(listOf("PRODUCT_COMPONENT", "DERIVED_FROM"), product.path.map { it.type })
        assertEquals(77L, product.path.first().labelId)
        assertEquals("本餐包装配料表", product.path.first().source)
        assertEquals(emptyList<FoodEvidenceStep>(), knowledge.checkWithEvidence(1, listOf(8)).path)
    }
}
