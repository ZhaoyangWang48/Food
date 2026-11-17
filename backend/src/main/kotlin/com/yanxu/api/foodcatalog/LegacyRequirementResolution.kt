package com.yanxu.api.foodcatalog

import com.yanxu.api.phasetwo.RestrictionEvaluator

internal data class RequirementToken(val original: String, val conceptId: Long?, val status: String)
internal data class RequirementFieldResolution(val fieldState: String, val tokens: List<RequirementToken>)

/** Lossless migration candidate mapping; ambiguous terms and contradictory fields stay pending. */
internal fun resolveLegacyRequirement(values: List<String>, knowledge: FoodKnowledge): RequirementFieldResolution {
    val tokens = RestrictionEvaluator.restrictionTokens(values.flatMap { it.split('|') })
    if (tokens.isEmpty()) return RequirementFieldResolution("UNSPECIFIED", emptyList())
    val none = tokens.filter(RestrictionEvaluator::isExplicitNone)
    if (none.size == tokens.size) return RequirementFieldResolution("EXPLICIT_NONE", emptyList())
    return RequirementFieldResolution("HAS_RECORDS", tokens.map { token ->
        if (RestrictionEvaluator.isExplicitNone(token)) RequirementToken(token, null, "PENDING")
        else {
            val candidates = knowledge.resolve(token)
            if (candidates.size == 1 && knowledge.canMigrateAutomatically(candidates.single())) RequirementToken(token, candidates.single(), "CONFIRMED")
            else RequirementToken(token, null, "PENDING")
        }
    })
}
