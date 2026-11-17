package com.yanxu.android

import androidx.activity.ComponentActivity
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.meal.FoodLabelEditor
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso
import java.io.File

/** Offline component test; submitted evidence is captured in memory only. */
class FoodLabelEditorComponentTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun completeLabelRequiresExplicitReviewAndPreservesMealScope() {
        var submitted: JSONObject? = null
        var saved = false
        ui.setContent { FarmhouseTheme {
            FoodLabelEditor(17, 4, 3, "食用油", onClose = {}, onSaved = { saved = true }, onRefresh = {},
                loadCatalog = { listOf(JSONObject().put("id", 21).put("type", "INGREDIENT").put("name", "番茄")) }, loadExisting = { emptyList() },
                submitLabel = { path, body -> assertEquals("/meals/17/food-labels", path); submitted = JSONObject(body.toString()); JSONObject() })
        } }
        ui.waitUntil(15_000) { ui.onAllNodes(hasText("番茄") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("商品名称").performScrollTo().performTextInput("测试商品")
        ui.onNodeWithContentDescription("包装配料表原文").performScrollTo().performTextInput("番茄")
        ui.onNode(hasText("本餐此食材全部使用同一商品") and hasClickAction()).performScrollTo().performClick()
        ui.onNode(hasText("番茄") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).performScrollTo().performClick()
        ui.onNode(hasText("已逐项选择完整配料") and hasClickAction()).performScrollTo().performClick()
        Espresso.closeSoftKeyboard()
        ui.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val directory = File(instrumentation.targetContext.getExternalFilesDir(null), "food-catalog-acceptance").apply { mkdirs() }
        File(directory, "product-label.png").outputStream().use { assertTrue(instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        ui.onNodeWithText("保存配料依据").performClick()
        ui.onNodeWithText("确认逐项核对？").assertExists()
        ui.onNodeWithText("已核对，保存").performClick()
        ui.waitUntil(10_000) { saved }
        val body = requireNotNull(submitted)
        assertEquals(4L, body.getLong("expectedMealVersion"))
        assertTrue(body.getString("operationKey").isNotBlank())
        val label = body.getJSONObject("label")
        assertEquals(3L, label.getLong("ingredientId"))
        assertEquals("COMPLETE", label.getString("completeness"))
        assertTrue(label.getBoolean("allUsesSameProduct"))
        assertEquals(21L, label.getJSONArray("componentIds").getLong(0))
        assertEquals(0, label.getJSONArray("unresolvedComponents").length())
    }
}
