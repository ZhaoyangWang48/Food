package com.yanxu.android.data

/** The absent field belongs to an older session, whose catalog was unrestricted. */
enum class RecipeScope(val label: String) {
    FEATURED("精选"), ALL("全部");

    val catalogPath: String get() = "/recipes?scope=$name"

    companion object {
        fun fromSession(value: String?): RecipeScope =
            if (value.isNullOrBlank()) ALL else valueOf(value)
    }
}

fun newMenuSessionFields(operationKey: String, mealVersion: Long): Map<String, Any> = mapOf(
    "operationKey" to operationKey, "expectedMealVersion" to mealVersion,
    "recipeScope" to RecipeScope.FEATURED.name,
)

fun recipeScopeTurnFields(operationKey: String, sessionVersion: Long, scope: RecipeScope): Map<String, Any> = mapOf(
    "operationKey" to operationKey, "expectedSessionVersion" to sessionVersion,
    "action" to "SET_RECIPE_SCOPE", "recipeScope" to scope.name,
)

/** A completed, running or stale session cannot authorize adding any new candidates. */
fun canUseSessionCandidates(stage: String, runStatus: String, mealVersion: Long,
                            currentMealVersion: Long, expectedMealVersion: Long): Boolean =
    stage != "APPLIED" && runStatus !in setOf("RUNNING", "STALE") &&
        mealVersion == currentMealVersion && mealVersion == expectedMealVersion
