package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import org.junit.*
import java.io.IOException

/** Home must fit the viewport without scrolling, including a meal and a failed read. */
class HomeFixedLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()
    private var previousMeal = -1L
    @Volatile private var failReads = false
    private lateinit var activeViewModel: FoodViewModel
    private fun launch(active: Boolean = false, offline: Boolean = false, heightDp: Int = 600, fontScale: Float = 1f) {
        val app = ui.activity.application as Application
        val prefs = app.getSharedPreferences("food-ui", 0)
        previousMeal = prefs.getLong("current-meal", -1)
        val meal = MealData(987654, "周末家宴", "家宴", "", null, "DRAFT", 1, true,
            emptyList(), listOf(MenuItem(1, "家常豆腐", "2", false)))
        val repository = object : FoodRepository() {
            override suspend fun meals(): List<MealData> {
                if (offline || failReads) throw IOException("unexpected end of stream on http://127.0.0.1:8080/...")
                return if (active) listOf(meal) else emptyList()
            }
            override suspend fun meal(id: Long) = meal
            override suspend fun shopping(id: Long) = ShoppingData(null, "OPEN", emptyList(), null, 0, false)
            override suspend fun schedule(id: Long) = ScheduleData(meal.id, 1, null, null, "SPEED", "", "EMPTY", null, "", "", null, emptyList())
        }
        lateinit var vm: FoodViewModel
        ui.runOnUiThread { vm = FoodViewModel(app, repository); store.put("home-fixed", vm); activeViewModel = vm }
        ui.waitUntil(5000) { !vm.state.loading }
        ui.setContent {
            val density = ui.activity.resources.displayMetrics.widthPixels / 320f
            FarmhouseTheme { CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
                Box(Modifier.size(320.dp, heightDp.dp)) { MainScreen(vm = vm) }
            } }
        }
        ui.waitForIdle()
    }
    @After fun cleanup() {
        ui.runOnUiThread {
            store.clear()
            val prefs = ui.activity.getSharedPreferences("food-ui", 0)
            prefs.edit().apply { if (previousMeal > 0) putLong("current-meal", previousMeal) else remove("current-meal") }.commit()
        }
    }
    private fun assertFixedHome() {
        ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).assertCountEquals(0)
        ui.onNodeWithText("当前聚餐").assertIsDisplayed()
        ui.onNodeWithText("菜谱与食材").assertIsDisplayed()
        ui.onNodeWithText("人员与厨房").assertIsDisplayed()
        ui.onNodeWithText("全部聚餐").assertIsDisplayed()
        ui.onNodeWithContentDescription("主导航").assertIsDisplayed()
    }
    @Test fun emptyHomeFitsWithoutScrolling() { launch(); assertFixedHome(); ui.onNodeWithText("开始准备一餐").assertIsDisplayed() }
    @Test fun activeMealFitsWithoutScrolling() { launch(active = true); assertFixedHome(); ui.onNodeWithText("本餐人员").assertIsDisplayed(); ui.onNodeWithText("本餐菜单").assertIsDisplayed(); ui.onNodeWithText("周末家宴").assertIsDisplayed(); ui.onNodeWithText("完善人员").assertIsDisplayed(); Assert.assertTrue("Primary action must not overlap shortcuts", ui.onNodeWithText("完善人员").fetchSemanticsNode().boundsInRoot.bottom <= ui.onNodeWithText("本餐人员").fetchSemanticsNode().boundsInRoot.top) }
    @Test fun offlineHomeStillFitsWithoutScrolling() { launch(offline = true); assertFixedHome(); ui.onNodeWithText("重新连接").assertIsDisplayed() }
    @Test fun shortViewportKeepsMealAndPrimaryActionAccessible() {
        launch(active=true, heightDp=340)
        ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).assertCountEquals(0)
        ui.onNodeWithText("周末家宴").assertIsDisplayed()
        ui.onNodeWithContentDescription("完善人员").assertIsDisplayed()
        ui.onNodeWithContentDescription("首页快捷入口").performClick()
        ui.onNodeWithText("本餐菜单").assertIsDisplayed()
    }
    @Test fun largeFontsKeepSecondaryActionsAccessible() {
        launch(active=true, fontScale=2f)
        ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).assertCountEquals(0)
        ui.onNodeWithText("周末家宴").assertIsDisplayed()
        ui.onNodeWithContentDescription("完善人员").assertIsDisplayed()
        ui.onNodeWithContentDescription("首页快捷入口").performClick()
        ui.onNodeWithText("本餐记录").performScrollTo().assertIsDisplayed()
    }    @Test fun intermediateFontsKeepPrimaryActionAccessible() {
        launch(active=true, fontScale=1.5f)
        ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).assertCountEquals(0)
        ui.onNodeWithText("周末家宴").assertIsDisplayed()
        ui.onNodeWithContentDescription("完善人员").assertIsDisplayed()
        ui.onNodeWithContentDescription("首页快捷入口").performClick()
        ui.onNodeWithText("全部聚餐").assertIsDisplayed()
    }
    @Test fun shortOfflineHomeShowsConnectionExplanation() {
        launch(offline=true, heightDp=340)
        ui.onNodeWithText("服务连接已中断，请重新连接").assertIsDisplayed()
        ui.onNodeWithContentDescription("重新连接").assertIsDisplayed()
        ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).assertCountEquals(0)
    }    @Test fun cachedMealAndRefreshErrorKeepPrimaryActionVisible() {
        launch(active=true)
        ui.runOnUiThread { failReads=true; activeViewModel.refresh() }
        ui.waitUntil(5000) { activeViewModel.state.error!=null }
        ui.onNodeWithText("周末家宴").assertIsDisplayed()
        ui.onNodeWithText("服务连接已中断，请重新连接").assertIsDisplayed()
        ui.onNodeWithContentDescription("完善人员").assertIsDisplayed()
        ui.onNodeWithContentDescription("重新连接").assertIsDisplayed()
        ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).assertCountEquals(0)
    }}