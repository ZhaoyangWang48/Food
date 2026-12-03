package com.yanxu.android.ui.meal

import com.yanxu.android.data.CareIssue
import com.yanxu.android.data.CarePerson
import com.yanxu.android.data.careSourceLabel

internal fun careEvidenceText(issue: CareIssue): String = issue.evidencePath.mapNotNull { step ->
    when (step.type) {
        "MEMBER_OF" -> "${step.fromName}属于${step.toName}"
        "DERIVED_FROM" -> "${step.fromName}来源于${step.toName}"
        "CONTAINS" -> "${step.fromName}含${step.toName}"
        "PRODUCT_COMPONENT" -> "本餐商品配料中有${step.toName}"
        else -> null
    }
}.joinToString("；")

/** Presentation groups retain participant identity and never treat incomplete records as cleared. */
internal fun careRelevantIssues(issues: List<CareIssue>): List<CareIssue> =
    issues.filterNot { it.status == "MISSING" && it.source == "DISLIKE" }.distinct()

internal data class CareCheckGroup(val key: String, val name: String, val issues: List<CareIssue>)

internal fun careCheckGroups(issues: List<CareIssue>): List<CareCheckGroup> =
    careRelevantIssues(issues).filter { it.status != "CONFLICT" }
        .groupBy { it.personKey.ifBlank { "unidentified:${it.personName}" } }
        // A blank field is informational. Include it when this person already needs a review.
        .filterValues { entries -> entries.any { it.status != "MISSING" } }
        .map { (key, entries) -> CareCheckGroup(key, entries.first().personName.ifBlank { "未关联的用餐信息" }, entries) }

internal fun careCheckSummary(issues: List<CareIssue>): String = (issues
    .filter { it.recipeId == null }.groupBy { it.source }.map { (source, entries) ->
        careSourceLabel(source) + if (entries.all { it.status == "MISSING" }) "未填写" else "待核对"
    } + if (issues.any { it.recipeId != null }) listOf("菜品配料待核对") else emptyList()).joinToString(" · ")

internal fun careOverviewTitle(issues: List<CareIssue>): String {
    val relevant = careRelevantIssues(issues)
    val hard = relevant.filter { it.status == "CONFLICT" && it.severity == "HARD" }.mapNotNull { it.recipeId }.distinct().size
    val soft = relevant.filter { it.status == "CONFLICT" && it.severity != "HARD" }.mapNotNull { it.recipeId }.distinct().size
    return when {
        hard > 0 -> "$hard 道菜需要调整"
        careCheckGroups(relevant).isNotEmpty() -> "用餐信息还需核对"
        soft > 0 -> "$soft 道菜有口味提醒"
        else -> "未发现已记录的饮食冲突"
    }
}

/** Position is a visible tie-breaker only; selections and writes always use the original key. */
internal fun careDuplicateSeats(people: List<CarePerson>): Map<String, Int> {
    val duplicates = people.groupingBy { it.name }.eachCount().filterValues { it > 1 }.keys
    return people.mapIndexedNotNull { index, person ->
        if (person.name in duplicates) person.key to index + 1 else null
    }.toMap()
}
