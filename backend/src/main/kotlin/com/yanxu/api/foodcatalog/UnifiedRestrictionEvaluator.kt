package com.yanxu.api.foodcatalog

import com.yanxu.api.phasetwo.ParticipantView
import com.yanxu.api.phasetwo.RestrictionEvaluator
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

internal data class FoodRiskIssue(val participantKey: String?, val participantName: String, val profileId: Long?,
    val source: String, val restriction: String, val status: String, val severity: String,
    val recipeId: Long? = null, val recipeName: String? = null, val ingredient: String? = null, val ingredientId: Long? = null, val issueType: String? = null,
    val evidencePath: List<FoodEvidenceStep> = emptyList())
internal data class FoodRiskEvaluation(val issues: List<FoodRiskIssue>)

/** Shared evaluator; incomplete identities and requirements remain explicitly unresolved. */
@Service
class UnifiedRestrictionEvaluator(private val jdbc: JdbcTemplate, private val catalog: FoodCatalogService, private val labels: FoodLabelService) {
    private data class RecipeRow(val recipeId: Long, val recipeName: String, val ingredientId: Long?, val displayName: String)

    @Transactional(readOnly = true)
    internal fun evaluate(recipeIds: List<Long>, participants: List<ParticipantView>, mealId: Long? = null): FoodRiskEvaluation {
        val snapshot = catalog.evaluationSnapshot()
        val evidence = mealId?.let { labels.evidence(it, snapshot) }.orEmpty()
        val uniqueRecipes = recipeIds.distinct()
        val rows = if (uniqueRecipes.isEmpty()) emptyList() else jdbc.query("""SELECT r.id,r.name,ri.ingredient_id,ri.display_name
            FROM recipes r JOIN recipe_ingredients ri ON ri.recipe_id=r.id AND ri.used_in_recipe=TRUE WHERE r.id IN (${uniqueRecipes.joinToString(",") { "?" }})""", { rs, _ ->
            RecipeRow(rs.getLong(1), rs.getString(2), rs.getLong(3).takeUnless { rs.wasNull() }, rs.getString(4))
        }, *uniqueRecipes.toTypedArray())
        val byRecipe = rows.groupBy { it.recipeId }
        val issues = mutableListOf<FoodRiskIssue>()
        participants.forEach { person ->
            fun issue(source: String, restriction: String, status: String, row: RecipeRow? = null, recipeId: Long? = row?.recipeId, issueType: String? = null, evidencePath: List<FoodEvidenceStep> = emptyList()) {
                issues += FoodRiskIssue(person.participantKey, person.displayName, person.profileId, source, restriction,
                    status, if (source == "DISLIKE") "SOFT" else "HARD", recipeId, row?.recipeName, row?.displayName, row?.ingredientId, issueType, evidencePath)
            }
            // Even when this person explicitly reports no restrictions, missing or contradictory
            // recipe identities are not sufficient evidence for a fully reviewed menu.
            uniqueRecipes.forEach { recipeId ->
                val ingredients = byRecipe[recipeId].orEmpty()
                if (ingredients.isEmpty()) issue("RECIPE", "菜谱食材", "UNKNOWN", recipeId = recipeId, issueType = "RECIPE_DATA")
                ingredients.forEach { row ->
                    val item = row.ingredientId?.let(snapshot.ingredientConcepts::get)?.let(snapshot.byId::get)
                    if (item == null || !(item.name.equals(row.displayName.trim(), true) || item.aliases.any { it.equals(row.displayName.trim(), true) }))
                        issue("RECIPE", "菜谱食材", "UNKNOWN", row, issueType = "IDENTITY")
                }
            }
            listOf(Triple("ALLERGY", person.allergies, person.allergySelection),
                Triple("DIETARY_RESTRICTION", person.dietaryRestrictions, person.dietarySelection)).forEach { (source, raw, selection) ->
                val resolved = if (selection == null) catalog.prepareLegacy(raw) else null
                val state = selection?.state ?: requireNotNull(resolved).state
                val confirmed = selection?.conceptIds ?: resolved!!.records.filter { it.status == "CONFIRMED" }.mapNotNull { it.conceptId }
                val pending = selection?.pendingText ?: resolved!!.records.filter { it.status == "PENDING" }.map { it.original }
                val rawTokens = RestrictionEvaluator.restrictionTokens(raw.flatMap { it.split('|') })
                val pendingTokens = RestrictionEvaluator.restrictionTokens(pending.flatMap { it.split('|') })
                val mismatch = selection != null && when (state) {
                    "UNSPECIFIED" -> rawTokens.isNotEmpty() || confirmed.isNotEmpty() || pending.isNotEmpty()
                    "EXPLICIT_NONE" -> rawTokens.isEmpty() || rawTokens.any { !RestrictionEvaluator.isExplicitNone(it) } || confirmed.isNotEmpty() || pending.isNotEmpty()
                    "HAS_RECORDS" -> rawTokens.any { token -> token !in pendingTokens && snapshot.knowledge.resolve(token).intersect(confirmed.toSet()).isEmpty() } ||
                        pendingTokens.any { it !in rawTokens } || confirmed.any { id -> rawTokens.none { id in snapshot.knowledge.resolve(it) } }
                    else -> true
                }
                if (mismatch) issue(source, "记录相互矛盾", "UNKNOWN")
                else if (state == "EXPLICIT_NONE" && (confirmed.isNotEmpty() || pending.isNotEmpty())) issue(source, "记录相互矛盾", "UNKNOWN")
                else if (state == "UNSPECIFIED") issue(source, "", "MISSING")
                else if (state == "HAS_RECORDS") {
                    if (confirmed.isEmpty() && pending.isEmpty()) issue(source, "", "UNKNOWN")
                    pending.forEach { issue(source, it, "UNKNOWN") }
                    confirmed.distinct().forEach { requirement ->
                        val name = snapshot.byId[requirement]?.name
                        if (name == null) issue(source, "已选食材 #$requirement", "UNKNOWN")
                        else uniqueRecipes.forEach { recipeId ->
                            val ingredients = byRecipe[recipeId].orEmpty()
                            if (ingredients.isEmpty()) issue(source, name, "UNKNOWN", recipeId = recipeId, issueType = "RECIPE_DATA")
                            else ingredients.forEach { row ->
                                val food = row.ingredientId?.let(snapshot.ingredientConcepts::get)
                                val item = food?.let(snapshot.byId::get)
                                val nameMatches = item != null && (item.name.equals(row.displayName.trim(), true) || item.aliases.any { it.equals(row.displayName.trim(), true) })
                                val check = snapshot.knowledge.checkWithEvidence(requirement, listOf(food), evidence)
                                when (check.match) {
                                    FoodMatch.CONFLICT -> issue(source, name, "CONFLICT", row, evidencePath = check.path)
                                    FoodMatch.UNKNOWN -> issue(source, name, "UNKNOWN", row, issueType = if (nameMatches) "COMPOSITION" else "IDENTITY")
                                    FoodMatch.NO_KNOWN_CONFLICT -> if (!nameMatches) issue(source, name, "UNKNOWN", row, issueType = "IDENTITY")
                                }
                            }
                        }
                    }
                } else if (state != "EXPLICIT_NONE") issue(source, "", "UNKNOWN")
            }
            rows.filter { it.ingredientId in person.dislikedIngredientIds }.forEach { row -> issue("DISLIKE", "不喜欢", "CONFLICT", row) }
        }
        return FoodRiskEvaluation(issues.distinct())
    }
}
