package com.yanxu.android.ui.meal

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.test.espresso.Espresso
import com.yanxu.android.data.FoodRepository
import com.yanxu.android.data.MealData
import com.yanxu.android.data.OrderedPeopleDraft
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.main.FoodViewModel
import org.json.JSONObject
import org.junit.After
import org.junit.Rule
import org.junit.Test

class MealArrangementControlsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()

    @After fun dispose() { ui.runOnUiThread { store.clear() } }

    @Test fun shortCreatePageKeepsItsActionsFixedAndOnlyAppliesConfirmedChanges() {
        val repository = object : FoodRepository() {
            override suspend fun meals() = emptyList<MealData>()
            override suspend fun profiles() = emptyList<JSONObject>()
        }
        lateinit var vm: FoodViewModel
        ui.runOnUiThread {
            vm = FoodViewModel(ui.activity.application, repository)
            store.put("meal-arrangements", vm)
        }
        ui.setContent {
            FarmhouseTheme {
                Box(Modifier.size(320.dp, 454.dp)) {
                    CreateMealScreen(vm, onCreatedWithAi = {}) {}
                }
            }
        }
        val arrangement = ui.onNodeWithTag("meal-more-arrangements")
        arrangement.assertIsDisplayed()
        ui.onNodeWithText("自己搭").assertIsDisplayed()
        ui.onNodeWithText("AI搭").assertIsDisplayed()
        ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).assertCountEquals(0)
        arrangement.performClick()
        ui.onNodeWithTag("meal-arrangements-dialog").assertIsDisplayed()
        ui.onNodeWithTag("meal-day-tomorrow").performClick()
        val budget = ui.onNodeWithContentDescription("预算（元，可不填）")
        budget.performTextReplacement("88.50")
        Espresso.closeSoftKeyboard()
        ui.onNodeWithTag("meal-dishes-increase").performClick()
        ui.onNodeWithText("取消").performClick()
        ui.onNodeWithTag("meal-arrangements-dialog").assertDoesNotExist()
        arrangement.assertTextContains("预算未设", substring = true)

        arrangement.performClick()
        budget.performTextReplacement("88.501")
        Espresso.closeSoftKeyboard()
        ui.onNodeWithText("应用安排").performClick()
        ui.onNodeWithText("最多填写两位小数", substring = true).assertIsDisplayed()
        budget.performScrollTo().performTextReplacement("88.50")
        Espresso.closeSoftKeyboard()
        ui.onNodeWithTag("meal-dishes-increase").performClick()
        ui.onNodeWithText("应用安排").performClick()
        arrangement.assertTextContains("¥88.5", substring = true)
        arrangement.assertTextContains("1 道", substring = true)
        arrangement.performClick()
        ui.onNodeWithContentDescription("恢复自动菜数").performClick()
        ui.onNodeWithText("应用安排").performClick()
        arrangement.assertTextContains("自动配菜数", substring = true)
        ui.onNodeWithText("自己搭").assertIsDisplayed()
    }

    @Test fun compactRosterCanStillOpenAnExistingPersonsEditor() {
        val person = JSONObject().put("displayName", "小迟").put("ageGroup", "成人")
        ui.setContent {
            FarmhouseTheme {
                Box(Modifier.size(320.dp, 96.dp)) {
                    PeopleEditor(OrderedPeopleDraft(listOf(personDraftFromJson(person))), {}, emptyList(),
                        ingredients = emptyList(), fitSceneToSpace = true)
                }
            }
        }
        ui.onNodeWithContentDescription("查看本餐座位").assertIsDisplayed().performClick()
        ui.onNodeWithText("小迟").performClick()
        ui.onNodeWithText("编辑本餐人员").assertIsDisplayed()
    }
}
