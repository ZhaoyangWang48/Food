package com.yanxu.android.ui.meal

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.FarmButton
import com.yanxu.android.ui.components.FarmPage
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MenuAiResultTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun aiReportsSuccessAndFallbackWithoutShowingOrdinaryRuleMessages() {
        ui.setContent {
            FarmhouseTheme {
                Column {
                    MenuAiResult("READY", "已保留番茄炒蛋")
                    MenuAiResult("UNAVAILABLE", "AI搭尚未开启，已为你配好本地菜单")
                    MenuAiResult("FAILED", "今日 Kimi 搭配额度已用完，已保留本地菜单")
                    MenuAiResult("IDLE", "普通搭配提示")
                }
            }
        }
        ui.onNodeWithText("已保留番茄炒蛋").assertIsDisplayed()
        ui.onNodeWithText("AI搭尚未开启，已为你配好本地菜单").assertIsDisplayed()
        ui.onNodeWithText("今日 AI搭额度已用完，已保留本地菜单").assertIsDisplayed()
        ui.onNodeWithText("普通搭配提示").assertDoesNotExist()
    }

    @Test fun sixDishesAreDirectlyAccessibleWithTheirPortionsAndFixedFooter() {
        val names = listOf("番茄炒蛋", "香菇青菜", "清蒸鲈鱼", "醋拌黄瓜片", "红烧豆腐", "紫菜蛋花汤")
        val dishes = names.mapIndexed { index, name -> JSONObject().put("recipeId", index + 1)
            .put("name", name).put("servings", 2).put("locked", index == 0) }
        var chosen = ""
        ui.setContent {
            FarmhouseTheme {
                FarmPage(footer = { FarmButton("就做这一桌", {}) }) {
                    MenuAiResult("READY", "冷热搭配，汤菜都有。")
                    MenuSelectionGrid(dishes, 105.dp, 112.dp) { chosen = it.getString("name") }
                }
            }
        }
        ui.onNodeWithText("冷热搭配，汤菜都有。").assertIsDisplayed()
        ui.onNodeWithText("2 份 · 已保留").assertIsDisplayed()
        val last = ui.onNodeWithContentDescription("紫菜蛋花汤，详情")
        last.performScrollTo().assertIsDisplayed().performClick()
        ui.runOnIdle { assertTrue(chosen == names.last()) }
        ui.onNodeWithText("就做这一桌").assertIsDisplayed()
    }

    @Test fun progressCanBeCanceledAndOnlyRetryableFailuresOfferAnotherRequest() {
        val status = mutableStateOf("RUNNING")
        var retried = false
        ui.setContent { FarmhouseTheme {
            MenuAiResult(status.value, if (status.value == "UNAVAILABLE") ""
                else "AI搭暂时没连上，已保留本地菜单",
                onCancel = { status.value = "UNAVAILABLE" }, onRetry = if (status.value in setOf("FAILED", "UNAVAILABLE")) ({ retried = true }) else null)
        } }
        ui.onNodeWithText("正在为你搭配这一桌…").assertIsDisplayed()
        ui.onNodeWithText("先用本地菜单").performClick()
        ui.onNodeWithText("AI搭尚未开启，可以继续手动选菜").assertIsDisplayed()
        ui.onNodeWithText("重试").performClick()
        ui.runOnIdle { assertTrue(retried); retried = false }
        ui.runOnIdle { status.value = "FAILED" }
        ui.onNodeWithText("重试").assertIsDisplayed().performClick()
        ui.runOnIdle { assertTrue(retried) }
    }
}
