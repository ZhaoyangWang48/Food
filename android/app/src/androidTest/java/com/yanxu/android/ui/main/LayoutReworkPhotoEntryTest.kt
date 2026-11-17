package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.MainActivity
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Retained photo capability: real completed-meal route and the configured unavailable service. */
class LayoutReworkPhotoEntryTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(inst.targetContext.getExternalFilesDir(null), "layout-rework-stage3-photo").apply { mkdirs() }
    private fun node(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(matcher).onLast()
    }
    private fun click(matcher: SemanticsMatcher) {
        val target = node(matcher and hasClickAction() and isEnabled())
        if (!target.isDisplayed()) target.performScrollTo()
        target.performClick()
    }
    private fun click(text: String) = click(hasText(text))
    private fun shot(name: String) {
        ui.waitForIdle(); inst.waitForIdleSync(); Thread.sleep(400)
        val image = checkNotNull(inst.uiAutomation.takeScreenshot())
        try { File(evidence, "$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) } }
        finally { image.recycle() }
    }
    @Test fun completedMealPhotosAndNutritionReturnToTheSameHistory() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage3") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        val id = checkNotNull(InstrumentationRegistry.getArguments().getString("mealId")).toLong()
        val record = runBlocking { LocalApi.objectRequest("GET", "/history/$id") }
        assertEquals("COMPLETED", record.getJSONObject("meal").str("status"))
        val context = inst.targetContext
        context.getSharedPreferences("food-ui", 0).edit().putLong(ApiEndpoint.scopedName("current-meal"), id).commit()
        ui.activityRule.scenario.recreate()
        click("查看餐后记录")
        node(hasTestTag("history-meal-$id")).assertExists()
        click("照片与营养")
        node(hasText("当前连接未启用照片服务。")).assertExists()
        val upload = node(hasText("选择照片上传") and hasClickAction())
        upload.assertIsNotEnabled()
        ui.onAllNodes(hasText("还没有照片，可记录本餐成菜。")).assertCountEquals(0)
        shot("01-photo-service-unavailable")
        click("营养参考")
        node(hasText("当前连接未启用照片服务。")).assertExists()
        shot("02-nutrition-service-unavailable")
        click(hasContentDescription("返回"))
        node(hasTestTag("history-meal-$id")).assertExists()
        shot("03-returned-to-same-history")
        File(evidence, "receipt.json").writeText(JSONObject().put("mealId", id)
            .put("photoServiceEnabled", false).put("uploadDisabled", true)
            .put("returnedToSameHistory", true).put("externalModelInvoked", false).toString(2))
    }
}
