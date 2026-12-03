package com.yanxu.android.ui.meal

import com.yanxu.android.data.CareIssue
import com.yanxu.android.data.CareEvidenceStep
import com.yanxu.android.data.CarePerson
import org.junit.Assert.*
import org.junit.Test

class CarePresentationTest {
    private fun issue(key: String, source: String = "ALLERGY", status: String = "UNRESOLVED", severity: String = "HARD", recipe: Long? = null) =
        CareIssue(recipe, key, "同名用餐者", source, source, severity, status, "旧记录", "花生")

    @Test fun reviewedRelationsAreExplainedInPlainLanguage() {
        val conflict = issue("a", status = "CONFLICT", recipe = 11).copy(evidencePath = listOf(
            CareEvidenceStep("虾仁", "虾", "DERIVED_FROM"), CareEvidenceStep("虾", "甲壳类", "MEMBER_OF")))
        assertEquals("虾仁来源于虾；虾属于甲壳类", careEvidenceText(conflict))
        assertEquals("本餐商品配料中有虾仁", careEvidenceText(conflict.copy(evidencePath = listOf(CareEvidenceStep("酱料", "虾仁", "PRODUCT_COMPONENT")))))
    }

    @Test fun incompleteRecordsNeverProduceAnAllClearSummary() {
        assertEquals("用餐信息还需核对", careOverviewTitle(listOf(issue("a"))))
        assertEquals("未发现已记录的饮食冲突", careOverviewTitle(listOf(issue("a", status = "MISSING"))))
        assertEquals("未发现已记录的饮食冲突", careOverviewTitle(emptyList()))
        assertEquals("未发现已记录的饮食冲突", careOverviewTitle(listOf(issue("a", source = "DISLIKE", status = "MISSING"))))
    }

    @Test fun sameNamePeopleRemainSeparateWhileRepeatedCausesAreConsolidated() {
        val a = issue("a")
        val missingDiet = a.copy(source = "DIETARY_RESTRICTION", status = "MISSING", severity = "INFO")
        val groups = careCheckGroups(listOf(a, a, missingDiet, missingDiet.copy(source = "DISLIKE"),
            issue("b"), missingDiet.copy(personKey = "only-empty")))
        assertEquals(listOf("a", "b"), groups.map { it.key })
        assertEquals(listOf(a, missingDiet), groups.first().issues)
        assertEquals("过敏待核对 · 禁食未填写", careCheckSummary(groups.first().issues))
        assertEquals("过敏待核对", careCheckSummary(groups.last().issues))
    }

    @Test fun dishCountsDistinguishHardRestrictionsFromOptionalTaste() {
        val hard = issue("a", status = "CONFLICT", recipe = 11)
        val soft = issue("b", source = "DISLIKE", status = "CONFLICT", severity = "SOFT", recipe = 12)
        assertEquals("1 道菜需要调整", careOverviewTitle(listOf(hard, hard.copy(personKey = "c"), soft)))
        assertEquals("1 道菜有口味提醒", careOverviewTitle(listOf(soft)))
        assertEquals("用餐信息还需核对", careOverviewTitle(listOf(soft, issue("c"))))
    }

    @Test fun duplicateSeatLabelsUseFullMealOrderAcrossPages() {
        val people = (1..9).map { CarePerson("person-$it", if (it in listOf(1,9)) "同名" else "用餐者$it", "", emptyList()) }
        assertEquals(mapOf("person-1" to 1, "person-9" to 9), careDuplicateSeats(people))
        assertTrue(careDuplicateSeats(people.drop(1).dropLast(1)).isEmpty())
    }
}
