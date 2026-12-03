package com.yanxu.api.phasetwo

import java.math.BigDecimal

data class MealCapabilities(
    val canEditArrangement: Boolean = false, val editArrangementReason: String? = null,
    val canPurchase: Boolean = false, val purchaseReason: String? = null,
    val canUndoPurchase: Boolean = false, val undoPurchaseReason: String? = null,
    val canConfirmMenu: Boolean = false, val confirmMenuReason: String? = null,
    val canPlan: Boolean = false, val planReason: String? = null,
    val canStartCooking: Boolean = false, val startCookingReason: String? = null,
    val stockShortage: Boolean = false,
)
data class ServingSuggestion(val recipeId: Long, val recipeName: String, val currentServings: BigDecimal, val suggestedServings: BigDecimal)
data class ShoppingChange(val ingredientId: Long, val ingredientName: String, val unit: String, val currentRequestedQuantity: BigDecimal, val suggestedRequestedQuantity: BigDecimal)
data class MealEditPreview(
    val expectedVersion: Long, val changedFields: List<String>, val participantsChanged: Boolean,
    val scheduleInvalidated: Boolean, val scheduleInvalidationReason: String?,
    val menuConflicts: List<MenuConflictView>, val unresolvedRestrictions: List<String>,
    val oldParticipantCount: Int, val newParticipantCount: Int,
    val servingSuggestions: List<ServingSuggestion>, val shoppingChanges: List<ShoppingChange>, val messages: List<String>,
    val menuWarnings: List<MenuConflictView> = emptyList(), val unresolvedRestrictionDetails: List<UnresolvedRestrictionView> = emptyList(),
)
data class SetPurchasedInput(val desiredState: Boolean, val quantity: BigDecimal? = null, val actualUnitPrice: BigDecimal? = null, val expectedVersion: Long, val operationKey: String)
