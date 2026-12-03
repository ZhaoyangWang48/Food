package com.yanxu.android.ui.meal

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.viewModelScope
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.main.FoodViewModel
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ShoppingHouseholdStockTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun usingTheMissingAmountMovesItToHouseholdStockAndEnablesScheduling() {
        val app = ui.activity.application
        ApiEndpoint.initialize(app)
        val prefs = app.getSharedPreferences(ApiEndpoint.scopedName("food-ui"), 0)
        val selectedKey = ApiEndpoint.scopedName("current-meal")
        val previous = prefs.getLong(selectedKey, -1)
        val tomato = ShoppingLine(17, 6, "番茄", "蔬果", "60", "克", "0.02", "", "", false, null, null,
            version = 3, canPurchase = true, requiredQuantity = "100", coveredByStockQuantity = "40")
        val initialMeal = MealData(82143, "番茄小炒", "家常便饭", "", null, "SHOPPING", 5, true, emptyList(), emptyList())
        val initial = ShoppingData(3, "OPEN", listOf(tomato), "1.20", 0, false, mealVersion = 5)
        val stock = InStockLine(6, "番茄", "蔬果", "克", "100", "100")
        var recorded = false
        var scheduled = false
        val repository = object : FoodRepository() {
            override suspend fun meals() = listOf(meal(initialMeal.id))
            override suspend fun meal(id: Long) = if (recorded) initialMeal.copy(status = "READY", version = 6) else initialMeal
            override suspend fun shopping(id: Long) = if (recorded) initial.copy(status = "COMPLETED",
                lines = emptyList(), total = null, mealVersion = 6, inStockLines = listOf(stock)) else initial
            override suspend fun reconcileShopping(id: Long) = shopping(id)
            override suspend fun shoppingIngredientAssets() = mapOf(6L to "ingredient.tomato")
            override suspend fun schedule(id: Long) = ScheduleData(id, meal(id).version, null, null, "", "", "NONE", null, "", "", null, emptyList())
            override suspend fun useHouseholdStock(line: ShoppingLine, operationKey: String) {
                assertEquals("60", line.quantity)
                assertEquals(3L, line.version)
                recorded = true
            }
        }
        lateinit var vm: FoodViewModel
        ui.runOnUiThread { vm = FoodViewModel(app, repository) }
        try {
            ui.waitUntil(5000) { !vm.state.loading }
            ui.setContent { FarmhouseTheme { ShoppingScreen(vm) { scheduled = true } } }
            ui.onNodeWithText("库存已有 40 克 · 还需买 60 克").assertIsDisplayed()
            ui.onNodeWithText("¥1.2").assertIsDisplayed()
            ui.onNodeWithTag("shopping-edit-17").performClick()
            ui.onNodeWithText("家里已有").performScrollTo().performClick()
            ui.waitUntil(5000) { ui.onAllNodesWithTag("shopping-plan").fetchSemanticsNodes().isNotEmpty() }
            ui.onNodeWithText("库存已备齐，无需采购").assertIsDisplayed()
            ui.onNodeWithText("待买预计").assertDoesNotExist()
            ui.onNodeWithText("已买实付").assertDoesNotExist()
            ui.onNodeWithText("0/0 项已购买").assertDoesNotExist()
            ui.onNodeWithText("库存已有 · 1 项（免买）").performClick()
            ui.onNodeWithText("100 克").assertIsDisplayed()
            ui.onNodeWithTag("shopping-tab-purchased").performClick()
            ui.onNodeWithText("还没有买到的食材").assertExists()
            ui.onNodeWithTag("shopping-plan").assertIsEnabled().performClick()
            ui.runOnIdle { assertTrue(scheduled) }
        } finally {
            ui.runOnUiThread {
                vm.viewModelScope.cancel()
                prefs.edit().apply { if (previous < 0) remove(selectedKey) else putLong(selectedKey, previous) }.commit()
            }
        }
    }
}
