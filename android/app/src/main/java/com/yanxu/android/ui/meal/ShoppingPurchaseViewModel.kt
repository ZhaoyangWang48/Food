package com.yanxu.android.ui.meal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yanxu.android.data.*

class ShoppingPurchaseViewModel(mealId:Long,repository:FoodRepository,journal:ShoppingPurchaseJournal,onConfirmed:()->Unit):ViewModel() {
    val purchases=ShoppingPurchaseCoordinator(mealId,repository,viewModelScope,journal,onConfirmed)
}
