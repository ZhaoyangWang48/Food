package com.yanxu.api.foodcatalog

/** Published facts only. A directed edge points from a food to what it belongs to or contains. */
internal data class FoodConceptFact(val id: Long, val name: String, val aliases: Set<String> = emptySet(), val compositionRequired: Boolean = true,
    val conceptType: String = "INGREDIENT")
internal data class FoodRelationFact(val from: Long, val to: Long, val type: String, val source: String? = null)
internal enum class FoodCoverage { COMPLETE, PARTIAL, UNKNOWN }
internal enum class FoodMatch { CONFLICT, UNKNOWN, NO_KNOWN_CONFLICT }
internal data class FoodLabelEvidence(val componentIds: List<Long>, val coverage: FoodCoverage, val allUsesSameProduct: Boolean,
    val labelId: Long? = null, val source: String? = null)
data class FoodEvidenceStep(val fromId: Long, val fromName: String, val toId: Long, val toName: String,
    val type: String, val source: String? = null, val labelId: Long? = null)
internal data class FoodCheckResult(val match: FoodMatch, val path: List<FoodEvidenceStep> = emptyList())

/** Pure matching core; callers must supply the published, version-consistent catalog snapshot. */
internal class FoodKnowledge(
    concepts: List<FoodConceptFact>,
    relations: List<FoodRelationFact>,
    private val compoundCoverage: Map<Long, FoodCoverage>,
) {
    private val conceptsById = concepts.associateBy { it.id }
    private val outgoing = relations.filter { it.type in setOf("MEMBER_OF", "DERIVED_FROM", "CONTAINS") }
        .groupBy { it.from }

    /** Return all exact candidates; ambiguity requires confirmation, never a guessed choice. */
    fun resolve(text: String): Set<Long> {
        val name = text.trim()
        if (name.isEmpty()) return emptySet()
        return conceptsById.values.filter { concept ->
            concept.name.equals(name, ignoreCase = true) || concept.aliases.any { it.equals(name, ignoreCase = true) }
        }.mapTo(mutableSetOf()) { it.id }
    }

    /** A category may have broader meaning than old free text and requires user confirmation. */
    fun canMigrateAutomatically(id: Long): Boolean = conceptsById[id]?.conceptType == "INGREDIENT"

    fun check(requirementId: Long, recipeFoodIds: List<Long?>, labels: Map<Long, FoodLabelEvidence> = emptyMap()): FoodMatch =
        checkWithEvidence(requirementId, recipeFoodIds, labels).match

    fun checkWithEvidence(requirementId: Long, recipeFoodIds: List<Long?>, labels: Map<Long, FoodLabelEvidence> = emptyMap()): FoodCheckResult {
        if (requirementId !in conceptsById || recipeFoodIds.isEmpty()) return FoodCheckResult(FoodMatch.UNKNOWN)
        var incomplete = false
        val visited = mutableSetOf<Pair<Long, Boolean>>()
        fun visit(id: Long, topLevel: Boolean): List<FoodEvidenceStep>? {
            if (!visited.add(id to topLevel)) return null
            val current = conceptsById[id] ?: run { incomplete = true; return null }
            if (id == requirementId) return emptyList()
            val label = labels[id]?.takeIf { topLevel }
            if (label != null) {
                if (!label.allUsesSameProduct || label.coverage != FoodCoverage.COMPLETE || label.componentIds.isEmpty()) incomplete = true
            } else if ((conceptsById.getValue(id).compositionRequired && compoundCoverage[id] != FoodCoverage.COMPLETE) ||
                compoundCoverage[id]?.let { it != FoodCoverage.COMPLETE } == true) incomplete = true
            for (edge in outgoing[id].orEmpty()) {
                val next = conceptsById[edge.to]
                if (next == null) { incomplete = true; continue }
                val rest = visit(edge.to, false)
                if (rest != null) return listOf(FoodEvidenceStep(id, current.name, edge.to, next.name, edge.type, edge.source)) + rest
            }
            for (component in label?.componentIds.orEmpty()) {
                val next = conceptsById[component]
                if (next == null) { incomplete = true; continue }
                val rest = visit(component, false)
                if (rest != null) return listOf(FoodEvidenceStep(id, current.name, component, next.name, "PRODUCT_COMPONENT", label?.source, label?.labelId)) + rest
            }
            return null
        }
        for (food in recipeFoodIds) {
            if (food == null) incomplete = true
            else {
                val path = visit(food, true)
                if (path != null) {
                    val named = conceptsById.getValue(food).name
                    return FoodCheckResult(FoodMatch.CONFLICT, path.ifEmpty { listOf(FoodEvidenceStep(food, named, food, named, "SAME")) })
                }
            }
        }
        return FoodCheckResult(if (incomplete) FoodMatch.UNKNOWN else FoodMatch.NO_KNOWN_CONFLICT)
    }
}
