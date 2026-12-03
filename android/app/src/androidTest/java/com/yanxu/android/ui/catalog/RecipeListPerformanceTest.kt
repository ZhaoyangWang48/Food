package com.yanxu.android.ui.catalog

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.main.FoodViewModel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class RecipeListPerformanceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()

    @Test fun longRecipeListLoadsVisibleRowsAndCanOpenTheLastRecipe() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedCatalogBackend") == "true")
        val recipes = runBlocking { LocalApi.arrayRequest("/recipes?scope=ALL").objects().filter { it.str("status") == "USABLE" } }
        check(recipes.size > 10)
        val first = recipes.first().getLong("id")
        val last = recipes.last().getLong("id")
        val repository = object : FoodRepository() { override suspend fun meals() = emptyList<MealData>() }
        lateinit var vm: FoodViewModel
        ui.runOnUiThread { vm = FoodViewModel(ui.activity.application, repository); store.put("recipe-list-test", vm) }
        ui.setContent { FarmhouseTheme { RecipeLibrary(vm, onManage = {}) } }
        ui.onNodeWithText("全部").performClick()
        ui.waitUntil(20000) { ui.onAllNodesWithTag("recipe-card-$first").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("recipe-card-$last").assertDoesNotExist()
        ui.onNodeWithTag("recipe-library-list").performScrollToNode(hasTestTag("recipe-card-$last"))
        ui.onNodeWithText("管理菜谱").assertIsDisplayed()
        ui.onNodeWithTag("recipe-card-$last").assertIsDisplayed().performClick()
        ui.waitUntil(20000) { ui.onAllNodesWithText("加入本餐").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("加入本餐").assertIsDisplayed()
    }

    @After fun cleanup() { ui.runOnUiThread { store.clear() } }
}
