package com.yanxu.api.menusession

import java.math.BigDecimal
import java.time.LocalDateTime
import com.yanxu.api.phaseone.RecipeScope

// Answers are a draft. Only apply writes them to the formal meal.
data class MenuAnswers(
    val occasion: String = "", val style: String = "清爽家常",
    val serveAt: LocalDateTime? = null, val budgetAmount: BigDecimal? = null,
    val availableMinutes: Int? = null, val regionCode: String = "110000",
    val channel: String = "FARMERS_RETAIL", val notes: String = "", val targetDishCount: Int? = null,
)
data class MenuAnswersInput(
    val occasion: String? = null, val style: String? = null,
    val serveAt: LocalDateTime? = null, val budgetAmount: BigDecimal? = null,
    val clearBudget: Boolean = false, val clearServeAt: Boolean = false, val clearAvailableMinutes: Boolean = false,
    val availableMinutes: Int? = null,
    val regionCode: String? = null, val channel: String? = null, val notes: String? = null, val targetDishCount: Int? = null,
)
data class CreateMenuSessionInput(val operationKey: String, val expectedMealVersion: Long, val recipeScope: RecipeScope = RecipeScope.ALL)
data class MenuTurnInput(
    val operationKey: String, val expectedSessionVersion: Long, val action: String,
    val answer: MenuAnswersInput? = null, val recipeId: Long? = null,
    val replacementRecipeId: Long? = null, val servings: BigDecimal? = null,
    val locked: Boolean? = null, val text: String? = null, val useAi: Boolean = false,
    val recipeScope: RecipeScope? = null,
)
data class ApplyMenuSessionInput(val operationKey: String, val expectedSessionVersion: Long, val expectedMealVersion: Long)
data class PreviewMenuAdjustmentInput(val expectedSessionVersion: Long, val text: String)
data class MenuChoice(val value: String, val label: String)
data class MenuDraftItem(val recipeId: Long, val servings: BigDecimal, val locked: Boolean = false, val reason: String = "")
data class MenuRecipeCard(
    val recipeId: Long, val name: String, val role: String, val servings: BigDecimal,
    val locked: Boolean, val reason: String, val category: String, val flavors: List<String>,
    val difficulty: String, val mainIngredients: List<String>, val totalSeconds: Int, val activeSeconds: Int, val assetKey: String? = null,
    val warnings: List<com.yanxu.api.phasetwo.MenuConflictView> = emptyList(),
)
data class MenuReview(
    val canApply: Boolean = false, val blockers: List<String> = emptyList(), val warnings: List<String> = emptyList(),
    val knownUsageCost: BigDecimal = BigDecimal.ZERO, val knownPurchaseCost: BigDecimal = BigDecimal.ZERO,
    val missingPriceCount: Int = 0, val priceBasis: List<String> = emptyList(),
    val budgetAmount: BigDecimal? = null, val budgetExceeded: Boolean? = null,
    val scheduleStatus: String = "NOT_EVALUATED", val estimatedFinishSeconds: Int? = null,
    val activeCookSeconds: Int = 0, val participantCount: Int = 0,
    val availableMinutes: Int? = null, val timeExceeded: Boolean? = null, val missingPurchasePriceCount: Int = 0,
    val quotedPurchasePriceCount: Int? = null,
)
data class MenuContextSnapshot(
    val kitchenVersion: Long? = null, val catalogSignature: String = "",
    val priceBasis: List<String> = emptyList(),
    val foodCatalogVersion: Long? = null,
)
data class MenuSessionState(
    val answers: MenuAnswers = MenuAnswers(), val items: List<MenuDraftItem> = emptyList(),
    val cards: List<MenuRecipeCard> = emptyList(), val candidates: List<MenuRecipeCard> = emptyList(),
    val review: MenuReview = MenuReview(), val changes: List<String> = emptyList(),
    val context: MenuContextSnapshot = MenuContextSnapshot(), val allowUnlock: Boolean = false,
    val lastText: String = "", val mealBaseline: MenuAnswers? = null, val hasProposal: Boolean = false,
    val recipeScope: RecipeScope = RecipeScope.ALL,
    val proposalTargetCount: Int? = null,
    val lastReplacement: MenuReplacementUndo? = null,
)

/** Server-owned, one-step undo. Never accepted from a request body. */
data class MenuReplacementUndo(val original: MenuDraftItem, val index: Int, val replacementRecipeId: Long,
    val sessionVersion: Long, val mealVersion: Long)
data class MenuSessionView(
    val id: Long, val mealId: Long, val version: Long, val mealVersion: Long,
    val currentMealVersion: Long, val stage: String, val mode: String, val runStatus: String,
    val runId: String?, val message: String?, val question: String, val choices: List<MenuChoice>,
    val answers: MenuAnswers, val items: List<MenuRecipeCard>, val candidates: List<MenuRecipeCard>,
    val review: MenuReview, val changes: List<String>, val context: MenuContextSnapshot,
    val recipeScope: RecipeScope = RecipeScope.ALL,
    val aiRetryable: Boolean = false,
)




