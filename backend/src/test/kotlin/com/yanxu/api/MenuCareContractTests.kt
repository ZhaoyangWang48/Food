package com.yanxu.api

import com.yanxu.api.menusession.*
import com.yanxu.api.phasetwo.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class MenuCareContractTests {
    private fun meal(people: List<ParticipantView>) = MealView(8, "测试", "家宴", null, null, "DRAFT", 1, false, people, emptyList())

    @Test fun missingExplicitNoneAndUnresolvedAreDifferentEvenWithNoConflicts() {
        val people = MenuCareProjection.identified(meal(listOf(
            ParticipantView("同名", "成人", emptyList(), listOf("无"), participantKey = "a"),
            ParticipantView("同名", "成人", listOf("无法识别"), listOf("猪肉"), participantKey = "b"))))
        val evaluation = RestrictionEvaluation(emptyList(), listOf("无法识别"), unresolvedDetails = listOf(
            UnresolvedRestrictionView("无法识别", "同名", "ALLERGY", "b")))
        val result = MenuCareProjection.participants(people, evaluation)
        assertEquals("MISSING", result[0].information[0].status)
        assertEquals("EXPLICIT_NONE", result[0].information[1].status)
        assertEquals("UNRESOLVED", result[1].information[0].status)
        assertEquals("RECORDED", result[1].information[1].status)
        val issues = MenuCareProjection.issues(result, evaluation)
        assertEquals(listOf("b"), issues.filter { it.status == "UNRESOLVED" }.map { it.participantKey })
        assertTrue(issues.all { it.recipeId == null })
    }

    @Test fun oneDishKeepsAllSourcesAndSameNamePeopleRemainDistinct() {
        val people = MenuCareProjection.identified(meal(listOf(
            ParticipantView("同名", "成人", listOf("花生"), listOf("无"), participantKey = "a"),
            ParticipantView("同名", "成人", listOf("无"), listOf("猪肉"), participantKey = "b"))))
        val hard = listOf(MenuConflictView(7, "菜", "花生", "同名", "花生油", "ALLERGY", "HARD", "a"),
            MenuConflictView(7, "菜", "猪肉", "同名", "猪肉", "DIETARY_RESTRICTION", "HARD", "b"))
        val soft = MenuConflictView(7, "菜", "不喜欢", "同名", "葱", "DISLIKE", "SOFT", "a")
        val evaluation = RestrictionEvaluation(hard, emptyList(), listOf(soft))
        val issues = MenuCareProjection.issues(MenuCareProjection.participants(people, evaluation), evaluation).filter { it.recipeId != null }
        assertEquals(3, issues.size)
        assertEquals(setOf("ALLERGY", "DIETARY_RESTRICTION", "DISLIKE"), issues.map { it.category }.toSet())
        assertEquals(setOf("a", "b"), issues.map { it.participantKey }.toSet())
    }

    @Test fun legacyIdentityNeverUsesTheDisplayNameAndEmptyDislikesNeverMeanExplicitNone() {
        val people = MenuCareProjection.identified(meal(List(2) { ParticipantView("客人", "", emptyList(), emptyList()) }))
        assertEquals(listOf("legacy:8:0", "legacy:8:1"), people.map { it.participantKey })
        assertTrue(MenuCareProjection.participants(people, RestrictionEvaluation(emptyList(), emptyList())).all {
            it.information.single { f -> f.source == "DISLIKE" }.status == "MISSING"
        })
        assertEquals(listOf("无", "猪肉"), RestrictionEvaluator.restrictionTokens(listOf(" 无，猪肉； 无 ")))
        assertTrue(RestrictionEvaluator.isExplicitNone("无"))
        assertFalse(RestrictionEvaluator.isExplicitNone("未知"))
    }
}
