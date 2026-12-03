package com.yanxu.android.ui.catalog

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelStore
import com.yanxu.android.data.FoodRepository
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.main.FoodViewModel
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** A long profile list is composed on demand, without losing access to later entries. */
class ProfileListPerformanceTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()

    @Test fun lastProfileRemainsReachableWithoutComposingEveryCard() {
        val rows = (1L..200L).map { id -> JSONObject().put("id", id).put("displayName", "测试人员 $id")
            .put("ageGroup", "成人").put("gender", "UNSPECIFIED").put("avatarMode", "AUTO") }
        val repository = object : FoodRepository() {
            override suspend fun meals() = emptyList<com.yanxu.android.data.MealData>()
            override suspend fun profiles() = rows
        }
        lateinit var vm: FoodViewModel
        ui.runOnUiThread {
            vm = FoodViewModel(ui.activity.application, repository)
            store.put("profile-list-test", vm)
        }
        ui.setContent { FarmhouseTheme { ProfileScreen(vm) } }
        ui.waitUntil(10000) { ui.onAllNodesWithTag("profile-1").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("profile-200").assertDoesNotExist()
        ui.onNodeWithText("使用示例人物").assertIsDisplayed()
        ui.onNodeWithTag("profile-list").performScrollToKey(rows.chunked(2).last().first().getLong("id"))
        ui.onNodeWithText("使用示例人物").assertIsDisplayed()
        ui.onNodeWithTag("profile-200").assertIsDisplayed().performClick()
        ui.onNodeWithText("编辑档案").assertIsDisplayed()
    }

    @After fun cleanup() { ui.runOnUiThread { store.clear() } }
}
