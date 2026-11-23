package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.yanxu.android.data.*
import com.yanxu.android.theme.Theme
import com.yanxu.android.ui.meal.MealOverview
import com.yanxu.android.ui.settings.SettingsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class KitchenNavigationLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()

    private fun model(): FoodViewModel {
        val meal = MealData(17, "周末家宴", "家宴", "", null, "READY", 1, true, emptyList(), emptyList(),
            MealCapabilities(false, "", false, "", true, "", false, "请先生成并采用排程"))
        val repo = object : FoodRepository() {
            override suspend fun meals() = listOf(meal)
            override suspend fun meal(id: Long) = meal
            override suspend fun shopping(id: Long) = ShoppingData(null, "OPEN", emptyList(), null, 0, false)
            override suspend fun schedule(id: Long) = ScheduleData(id, 1, null, null, "", "", "NONE", null, "", "", null, emptyList())
        }
        lateinit var vm: FoodViewModel
        ui.runOnUiThread {
            vm = FoodViewModel(ui.activity.application as Application, repo)
            store.put("kitchen-nav", vm)
        }
        ui.waitUntil(5000) { vm.state.meal?.id == 17L }
        return vm
    }

    @After fun dispose() { ui.runOnUiThread { store.clear() } }

    @Test fun readyMealActionsStayVisibleOnAShortPhone() {
        val vm = model()
        var destination = ""
        ui.setContent { Theme { Box(Modifier.size(320.dp, 390.dp)) { MealOverview(vm) { destination = it.page } } } }
        ui.onNodeWithText("安排做饭").assertIsDisplayed()
        ui.onNodeWithText("邀请搭档做饭").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals("dual", destination) }
        ui.onNodeWithText("更多本餐操作").assertIsDisplayed().performClick()
        ui.onNodeWithText("本餐操作").assertIsDisplayed()
        ui.onNodeWithText("新建聚餐").performClick()
        ui.runOnIdle { assertEquals("create", destination) }
    }

    @Test fun kitchenAndAccountSettingsAreReachableFromFixedTabs() {
        val vm = model()
        var destination = ""
        ui.setContent { Theme { Box(Modifier.size(320.dp, 420.dp)) {
            SettingsScreen(vm, onNavigate = { destination = it })
        } } }
        ui.onNodeWithText("我的厨房").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals("kitchen", destination) }
        ui.onNodeWithText("账号").performClick()
        ui.onNodeWithText("退出登录").assertIsDisplayed()
    }
}
