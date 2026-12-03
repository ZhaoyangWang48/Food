package com.yanxu.android.ui.account

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelFileDescriptor
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.MainActivity
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.LocalApi
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ReleaseAccountExperienceTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test fun connectionSettingsAndNativeRegistrationOpenTheNewHome() {
        assumeTrue(BuildConfig.APPLICATION_ID.endsWith(".review") && BuildConfig.API_BASE_URL == "http://127.0.0.1:8089/api/v1")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 37) {
            val permission = "android.permission.ACCESS_LOCAL_NETWORK"
            val command = instrumentation.uiAutomation.executeShellCommand("pm grant ${context.packageName} $permission")
            ParcelFileDescriptor.AutoCloseInputStream(command).use { it.readBytes() }
            assertEquals(PackageManager.PERMISSION_GRANTED, context.checkSelfPermission(permission))
            ui.activityRule.scenario.recreate()
        }
        ui.waitUntil(20_000) { ui.onAllNodesWithText("登录宴序").fetchSemanticsNodes().isNotEmpty() }
        acceptanceEvidence("release-01-login")
        ui.onNodeWithText("连接设置").performScrollTo().performClick()
        ui.onNodeWithText("宴序地址").assertIsDisplayed()
        ui.onNodeWithText("保存").performClick()
        ui.onNodeWithText("宴序地址").assertDoesNotExist()
        assertEquals(BuildConfig.API_BASE_URL, context.getSharedPreferences("server-connection", 0).getString("base-url", null))

        ui.onNodeWithTag("account-mode-toggle").performScrollTo().performClick()
        ui.onNodeWithTag("account-password-confirm").assertExists()
        acceptanceEvidence("release-02-register")
        val username = "review-${UUID.randomUUID().toString().take(12)}"
        ui.onNodeWithTag("account-username").performScrollTo().performTextInput(username)
        ui.onNodeWithTag("account-password").performTextInput("review-kitchen-password")
        ui.onNodeWithTag("account-password-confirm").performScrollTo().performTextInput("review-kitchen-password")
        ui.onNodeWithTag("account-submit").performScrollTo().performClick()
        ui.waitUntil(20_000) { ui.onAllNodesWithText("逛逛菜谱").fetchSemanticsNodes().isNotEmpty() }
        acceptanceEvidence("release-03-empty-home")

        runBlocking {
            LocalApi.objectRequest("POST", "/kitchens", JSONObject().put("name", "验收厨房").put("stoveBurners", 2)
                .put("woks", 1).put("steamers", 1).put("riceCookers", 1).put("ovens", 0))
            LocalApi.objectRequest("POST", "/meals", JSONObject()
                .put("title", "周五朋友来吃饭")
                .put("occasion", "朋友来访")
                .put("serveAt", "2026-12-04T18:30:00")
                .put("budgetAmount", 100)
                .put("guests", JSONArray().put(JSONObject().put("displayName", "小林").put("ageGroup", "成人"))))
        }
        ui.activityRule.scenario.recreate()
        ui.waitUntil(20_000) { ui.onAllNodesWithText("本餐一览").fetchSemanticsNodes().isNotEmpty() }
        listOf("选人", "定菜", "采购", "排程", "开做").forEach { ui.onNodeWithText(it).assertIsDisplayed() }
        ui.onNodeWithText("开饭 · ", substring = true).assertIsDisplayed()
        ui.onNodeWithText("本餐一览").assertIsDisplayed()
        ui.onNodeWithText("¥100").assertIsDisplayed()
        acceptanceEvidence("release-07-meal-overview")
        ui.onNodeWithText("继续定菜单").performClick()
        ui.waitUntil(30_000) { ui.onAllNodesWithText("本餐核对").fetchSemanticsNodes().size == 1 }
        ui.onNodeWithText("就做这一桌").assertIsDisplayed()
        val soloMeal = runBlocking { LocalApi.arrayRequest("/meals").getJSONObject(0).getLong("id") }
        val draft = runBlocking { LocalApi.objectRequest("GET", "/meals/$soloMeal/menu-sessions/latest") }
        assertEquals("ALL", draft.getString("recipeScope"))
        acceptanceEvidence("release-solo-menu")
        repeat(2) {
            ui.onNodeWithText("本餐核对").performClick()
            ui.onNodeWithText("核对商品配料").assertIsDisplayed()
            ui.onNodeWithText("完成").performClick()
            ui.onNodeWithText("核对商品配料").assertDoesNotExist()
        }
        ui.onNodeWithContentDescription("返回").performClick()

        ui.onNodeWithText("我的").performClick()
        ui.onNodeWithText("厨房与资料").assertIsDisplayed()
        ui.onNodeWithText("我的厨房").assertIsDisplayed()
        acceptanceEvidence("release-04-workbench")
        ui.onNodeWithText("菜谱").performClick()
        ui.waitUntil(20_000) { ui.onAllNodesWithText("精选").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("全部").performClick()
        ui.waitUntil(20_000) {
            ui.onAllNodes(hasTestTag("recipe-library-list") and hasAnyDescendant(hasText("番茄炒蛋")))
                .fetchSemanticsNodes().isNotEmpty() ||
                ui.onAllNodesWithText("管理菜谱").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("管理菜谱").assertIsDisplayed()
        acceptanceEvidence("release-05-catalog")
        ui.onNodeWithText("我的").performClick()
        ui.onNodeWithText("标准食材").performScrollTo().performClick()
        val catalogSearch = hasContentDescription("搜索名称或别名") and hasSetTextAction()
        ui.waitUntil(20_000) { ui.onAllNodes(catalogSearch).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(catalogSearch).performTextReplacement("西兰花")
        val broccoli = hasText("西兰花") and hasClickAction() and !hasSetTextAction()
        ui.waitUntil(20_000) { ui.onAllNodes(broccoli).fetchSemanticsNodes().isNotEmpty() }
        ui.runOnUiThread {
            val input = ui.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            input.hideSoftInputFromWindow(ui.activity.window.decorView.windowToken, 0)
        }
        acceptanceEvidence("release-08-ingredients")
        ui.onNode(broccoli).performClick()
        ui.waitUntil(10_000) { ui.onAllNodesWithContentDescription("西兰花").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("西兰花").assertIsDisplayed()
        ui.onAllNodesWithContentDescription("返回").onLast().performClick()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("食材行情").performScrollTo().performClick()
        ui.onNodeWithText("食材行情").assertIsDisplayed()
        val search = hasContentDescription("搜索食材") and hasSetTextAction()
        ui.waitUntil(20_000) { ui.onAllNodes(search).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(search).performTextReplacement("西兰花")
        ui.onNode(search).performImeAction()
        ui.waitUntil(20_000) { ui.onAllNodes(broccoli).fetchSemanticsNodes().isNotEmpty() }
        ui.onNode(broccoli).assertIsDisplayed()
        acceptanceEvidence("release-06-market")

        // Revoke only this isolated test account's current session while the app stays in the foreground.
        runBlocking {
            val token = checkNotNull(LocalApi.accountTokenForSocket())
            com.yanxu.android.data.AccountApi().logout(token)
            val rejected = runCatching { LocalApi.objectRequest("GET", "/meals/$soloMeal/menu-sessions/latest") }.exceptionOrNull()
            assertEquals(401, (rejected as com.yanxu.android.data.ApiException).status)
        }
        ui.waitUntil(15_000) { ui.onAllNodesWithText("登录已失效，请重新登录").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithTag("account-username").performTextReplacement(username)
        ui.onNodeWithTag("account-password").performTextReplacement("review-kitchen-password")
        ui.onNodeWithTag("account-submit").performScrollTo().performClick()
        ui.waitUntil(20_000) { ui.onAllNodesWithText("继续定菜单").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("继续定菜单").performClick()
        ui.waitUntil(20_000) { ui.onAllNodesWithText("本餐核对").fetchSemanticsNodes().isNotEmpty() }
        val restored = runBlocking { LocalApi.objectRequest("GET", "/meals/$soloMeal/menu-sessions/latest") }
        assertEquals(draft.getLong("id"), restored.getLong("id"))
        assertEquals(draft.getJSONArray("items").toString(), restored.getJSONArray("items").toString())
    }
}
