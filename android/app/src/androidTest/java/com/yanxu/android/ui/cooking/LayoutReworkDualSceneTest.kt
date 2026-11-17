package com.yanxu.android.ui.cooking

import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.FarmHeader
import com.yanxu.android.ui.components.FarmPage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Synthetic scene inputs verify rendering only; these screenshots are not two-device workflow evidence. */
class LayoutReworkDualSceneTest {
    @get:Rule val ui = createComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrumentation.targetContext.getExternalFilesDir(null), "layout-rework-stage3-dual").apply { mkdirs() }
    private fun member(id: Long, name: String, connected: Boolean) = JSONObject().put("id", id)
        .put("displayName", name).put("state", "ACTIVE").put("connected", connected)
        .put("avatarKey", if (id == 1L) "avatar.adult.masculine" else "avatar.adult.feminine")
    private fun task(id: Long, item: Long, name: String, state: String, active: Boolean) = JSONObject()
        .put("id", id).put("version", 1).put("menuItemId", item).put("dishName", name)
        .put("state", state).put("activeCook", active).put("shortTitle", if (active) "切配" else "等待检查")
        .put("equipmentType", if (active) JSONObject.NULL else "电饭煲")
    private fun screenshot(name: String) {
        ui.waitForIdle()
        Thread.sleep(250)
        val frame = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try { File(evidence, "scene-fixture-$name.png").outputStream().use { assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { frame.recycle() }
    }
    @Test fun continuousKitchenUsesOccupancyIdentityAndCompletion() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage3") == "true")
        val members = listOf(member(1, "阿禾", true), member(2, "小满", false))
        val tasks = mutableStateOf(listOf(task(1, 10, "同名菜", "RUNNING", false),
            task(2, 20, "同名菜", "COMPLETED", true), task(3, 10, "同名菜", "NOT_STARTED", true)))
        val room = mutableStateOf(JSONObject().put("sessionId", 99).put("state", "COOKING").put("myMemberId", 1)
            .put("equipment", JSONArray(listOf(
                JSONObject().put("resource", "BURNER").put("label", "灶眼").put("capacity", 2).put("inUse", 0),
                JSONObject().put("resource", "RICE_COOKER").put("label", "电饭煲").put("capacity", 1).put("inUse", 1)
                    .put("holders", JSONArray(listOf("同名菜"))).put("holderMenuItemIds", JSONArray(listOf(10)))))))
        ui.setContent {
            FarmhouseTheme { Surface { Column(Modifier.fillMaxSize()) {
                FarmHeader("共同厨房")
                FarmPage { KitchenScene(room.value, members, mapOf(1L to 2L, 2L to 1L, 3L to 2L), tasks.value,
                    startExpanded = true, showToggle = false) }
            } } }
        }
        ui.onNodeWithTag("dual-kitchen-board").assertIsDisplayed()
        ui.onNodeWithTag("dual-workbench-1").assertExists()
        ui.onNodeWithTag("dual-workbench-2").assertExists()
        ui.onNodeWithContentDescription("无火炉灶").assertExists()
        ui.onNodeWithTag("dual-served-20").assertExists()
        ui.onNodeWithTag("dual-served-10").assertDoesNotExist()
        ui.onNodeWithText("等待检查 · 同名菜 · 小满").assertExists()
        screenshot("working-offline-partner")
        ui.runOnIdle {
            tasks.value = tasks.value.map { JSONObject(it.toString()).put("state", "COMPLETED") }
            room.value = JSONObject(room.value.toString()).put("state", "COMPLETED")
        }
        ui.onNodeWithTag("dual-served-10").assertIsDisplayed()
        ui.onNodeWithTag("dual-served-20").assertIsDisplayed()
        ui.onNodeWithTag("dual-equipment").assertDoesNotExist()
        ui.onNodeWithText("上菜啦 · 2 道").assertExists()
        screenshot("completed-serving-first")
    }
    @Test fun connectionNoticeDistinguishesOwnRecoveryFromPartnerOffline() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage3") == "true")
        var retries = 0
        ui.setContent { FarmhouseTheme { Surface { Column(Modifier.fillMaxSize()) {
            FarmHeader("连接状态")
            FarmPage {
                DualConnectionNotice(mine = true, waiting = null, pending = true, retry = { retries++ }, enabled = true)
                DualConnectionNotice(mine = false, waiting = task(1, 10, "白米饭", "RUNNING", false),
                    pending = false, retry = null, enabled = true)
            }
        } } } }
        ui.onNodeWithText("上次操作待核对，请先恢复结果。").assertExists()
        ui.onNodeWithText("可继续自己的步骤；搭档的任务保持原负责人。").assertExists()
        ui.onNodeWithText("重新连接并核对").performClick()
        assertEquals(1, retries)
        screenshot("connection-copy")
    }
}
