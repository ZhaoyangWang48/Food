package com.yanxu.android

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import com.yanxu.android.data.*
import com.yanxu.android.theme.Theme
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.ui.meal.MealList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** No backend writes: verifies a long list stays lazy and the last entry is selectable. */
class MealListPerformanceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()

    @Test fun longMealListComposesOnlyVisibleCardsAndCanReachTheEnd() {
        val rows = (1L..200L).map { id -> MealData(id, "测试聚餐 $id", "家常", "", null, "DRAFT", 1, true, emptyList(), emptyList()) }
        val repository = object : FoodRepository() {
            override suspend fun meals() = rows
        }
        lateinit var vm: FoodViewModel
        var selected = 0L
        ui.runOnUiThread {
            ui.activity.getSharedPreferences("food-ui", 0).edit().remove("current-meal").commit()
            vm = FoodViewModel(ui.activity.application, repository)
            store.put("meal-list-test", vm)
        }
        ui.waitUntil(10000) { !vm.state.loading }
        ui.setContent { Theme { MealList(vm, { selected = it }, {}, {}) } }
        ui.onNodeWithTag("meal-card-1").assertIsDisplayed()
        ui.onNodeWithTag("meal-card-200").assertDoesNotExist()
        ui.onNodeWithTag("meal-list").performScrollToIndex(200)
        ui.onNodeWithTag("meal-card-200").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(200L, selected) }
    }

    @After fun cleanup() { ui.runOnUiThread { store.clear() } }
}
