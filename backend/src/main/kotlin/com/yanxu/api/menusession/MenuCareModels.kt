package com.yanxu.api.menusession

import com.yanxu.api.phaseone.RecipeScope
import com.yanxu.api.phasetwo.*
import com.yanxu.api.foodcatalog.FoodEvidenceStep

data class CareInformation(val source: String, val status: String, val values: List<String>)
data class CareParticipant(val participantKey: String, val displayName: String, val avatarKey: String,
    val information: List<CareInformation>)
data class CareIssue(val recipeId: Long?, val participantKey: String, val participantName: String,
    val source: String, val category: String, val severity: String, val status: String,
    val restriction: String? = null, val matchedIngredient: String? = null, val ingredientId: Long? = null, val issueType: String? = null,
    val evidencePath: List<FoodEvidenceStep> = emptyList())
data class CareDish(val card: MenuRecipeCard, val issues: List<CareIssue>)
data class CarePreview(val sessionId: Long, val mealId: Long, val sessionVersion: Long, val mealVersion: Long,
    val currentMealVersion: Long, val stale: Boolean, val recipeScope: RecipeScope,
    val participants: List<CareParticipant>, val items: List<CareDish>, val issues: List<CareIssue>,
    val candidates: List<CareDish>, val canUndo: Boolean, val blockedReasons: List<String>,
    val candidateBlockedReasons: List<String>)

internal data class CareContent(val participants: List<CareParticipant>, val items: List<CareDish>,
    val issues: List<CareIssue>, val candidates: List<CareDish>, val candidateBlockedReasons: List<String>)

/** Presentation projection only: ingredient matching remains exclusively in RestrictionEvaluator. */
internal object MenuCareProjection {
    fun identified(meal: MealView) = meal.participants.mapIndexed { index, person ->
        person.copy(participantKey = person.participantKey ?: "legacy:${meal.id}:$index")
    }

    fun participants(people: List<ParticipantView>, evaluation: RestrictionEvaluation): List<CareParticipant> = people.map { p ->
        fun field(source: String, values: List<String>): CareInformation {
            val tokens = RestrictionEvaluator.restrictionTokens(values)
            val status = when {
                tokens.isEmpty() -> "MISSING"
                evaluation.unresolvedDetails.any { it.participantKey == p.participantKey && it.source == source && it.recipeId == null && it.status != "MISSING" } -> "UNRESOLVED"
                tokens.all { RestrictionEvaluator.isExplicitNone(it) } -> "EXPLICIT_NONE"
                else -> "RECORDED"
            }
            return CareInformation(source, status, values)
        }
        CareParticipant(requireNotNull(p.participantKey), p.displayName, p.avatarKey, listOf(
            field("ALLERGY", p.allergies), field("DIETARY_RESTRICTION", p.dietaryRestrictions),
            CareInformation("DISLIKE", if (p.dislikedIngredientIds.isEmpty()) "MISSING" else "RECORDED",
                p.dislikedIngredients.map { it.name }.ifEmpty { p.dislikedIngredientIds.map { "标准食材 #$it" } })))
    }

    fun issues(people: List<CareParticipant>, evaluation: RestrictionEvaluation): List<CareIssue> {
        val conflicts = (evaluation.conflicts + evaluation.warnings).map { c -> CareIssue(c.recipeId,
            requireNotNull(c.participantKey), c.participantName, c.source, c.source, c.severity, "CONFLICT", c.restriction, c.matchedIngredient, evidencePath = c.evidencePath) }
        val unknown = evaluation.unresolvedDetails.map { c -> CareIssue(c.recipeId, requireNotNull(c.participantKey),
            c.participantName, c.source, "VERIFY", c.severity, if (c.status == "MISSING") "MISSING" else "UNRESOLVED", c.restriction, c.matchedIngredient, c.ingredientId, c.issueType) }
        val missing = people.flatMap { p -> p.information.filter { field -> field.status == "MISSING" && unknown.none { it.participantKey == p.participantKey && it.source == field.source && it.status == "MISSING" } }.map {
            CareIssue(null, p.participantKey, p.displayName, it.source, "VERIFY", "INFO", "MISSING") } }
        return (conflicts + unknown + missing).distinct()
    }
}
