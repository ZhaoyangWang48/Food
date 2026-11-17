package com.yanxu.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.PersonRestrictionsPicker
import com.yanxu.android.ui.meal.FoodLabelEditor
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/** Only run with the emulator routed to a disposable test backend, never the user's server. */
class FoodCatalogLiveFlowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test fun personRecipeAndProductLabelReachTheSameLiveReview() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedCatalogBackend") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        val all = runBlocking { loadPublishedFoodCatalog() }
        val shrimp = all.single { it.str("name") == "虾" && it.str("type") == "CATEGORY" }
        val shrimpMeat = all.single { it.str("name") == "虾仁" && it.str("type") == "INGREDIENT" }
        val tomato = all.single { it.str("name") == "番茄" && it.str("type") == "INGREDIENT" }
        val oil = all.single { it.str("name") == "食用油" && it.str("type") == "INGREDIENT" }
        val display = "隔离验收-${UUID.randomUUID()}"
        val person = newGuestPerson(display, "成人")
        var selected: JSONObject? = null
        var mealId = 0L
        var mealVersion = 0L
        var saved = false
        val editLabel = mutableStateOf(false)
        ui.setContent { FarmhouseTheme {
            if (!editLabel.value) PersonRestrictionsPicker(person, null, onClose = {}, onSave = { selected = JSONObject(it.toString()) })
            else FoodLabelEditor(mealId, mealVersion, oil.getLong("ingredientId"), "食用油", onClose = {}, onSaved = { saved = true }, onRefresh = {})
        } }
        ui.onNodeWithText("过敏").performClick()
        ui.onNodeWithContentDescription("搜索食材").performTextInput("虾")
        ui.waitUntil(20_000) { runCatching {
            ui.onNodeWithTag("restriction-catalog").performScrollToNode(hasTestTag("restriction-ingredient-${shrimp.getLong("id")}")); true
        }.getOrDefault(false) }
        ui.onNodeWithTag("restriction-ingredient-${shrimp.getLong("id")}").performClick()
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText("明确禁食").performClick()
        ui.onNodeWithText("没有明确禁食").performClick()
        ui.onNodeWithText("确认").performClick()
        ui.onNodeWithText("完成").performClick()
        ui.onNodeWithText("保存饮食要求").performClick()
        val choice = requireNotNull(selected)
        val profile = JSONObject().put("displayName", display).put("ageGroup", "成人")
            .put("allergies", choice.getJSONArray("allergies")).put("dietaryRestrictions", choice.getJSONArray("dietaryRestrictions"))
            .put("allergySelection", choice.getJSONObject("allergySelection")).put("dietarySelection", choice.getJSONObject("dietarySelection"))
        val created = runBlocking { LocalApi.objectRequest("POST", "/profiles", profile) }
        assertEquals(shrimp.getLong("id"), created.getJSONObject("allergySelection").getJSONArray("conceptIds").getLong(0))

        fun ingredient(item: JSONObject) = JSONObject().put("ingredientId", item.getLong("ingredientId"))
            .put("displayName", item.str("name")).put("quantity", 1).put("unit", item.str("baseUnit"))
        fun recipe(vararg items: JSONObject): Long = runBlocking {
            val step = JSONObject().put("stepOrder", 1).put("instructionText", "准备食材").put("durationSeconds", 60).put("activeCook", true)
            val draft = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", display + UUID.randomUUID())
                .put("ingredients", JSONArray(items.map(::ingredient))).put("steps", JSONArray().put(step)))
            LocalApi.objectRequest("POST", "/recipes/${draft.getLong("id")}/publish", JSONObject()).getLong("id")
        }
        val risky = recipe(shrimpMeat)
        val needsLabel = recipe(tomato, oil)
        val meal = runBlocking { LocalApi.objectRequest("POST", "/meals", JSONObject().put("title", display).put("occasion", "家常便饭")
            .put("profileIds", JSONArray().put(created.getLong("id")))) }
        mealId = meal.getLong("id")
        fun menu(recipeId: Long, version: Long) = JSONObject().put("expectedVersion", version)
            .put("items", JSONArray().put(JSONObject().put("recipeId", recipeId).put("servings", 1)))
        val blocked = runCatching { runBlocking { LocalApi.objectRequest("PUT", "/meals/$mealId/menu", menu(risky, meal.getLong("version"))) } }
        val rejection = blocked.exceptionOrNull() as? ApiException
        assertEquals("虾仁菜应因虾过敏被服务端拒绝", 400, rejection?.status)
        assertTrue(rejection?.message.orEmpty().contains("虾"))
        val draft = runBlocking { LocalApi.objectRequest("PUT", "/meals/$mealId/menu", menu(needsLabel, meal.getLong("version"))) }
        assertFalse(draft.getJSONObject("capabilities").getBoolean("canConfirmMenu"))
        mealVersion = draft.getLong("version")
        ui.runOnIdle { editLabel.value = true }
        ui.waitUntil(20_000) { ui.onAllNodes(hasText("番茄") and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("商品名称").performScrollTo().performTextInput("隔离测试商品")
        ui.onNodeWithContentDescription("包装配料表原文").performScrollTo().performTextInput("番茄")
        ui.onNode(hasText("本餐此食材全部使用同一商品") and hasClickAction()).performScrollTo().performClick()
        ui.onNode(hasText("番茄") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox)).performScrollTo().performClick()
        ui.onNode(hasText("已逐项选择完整配料") and hasClickAction()).performScrollTo().performClick()
        ui.onNodeWithText("保存配料依据").performClick()
        ui.onNodeWithText("已核对，保存").performClick()
        ui.waitUntil(20_000) { saved }
        val updated = runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId") }
        assertTrue(updated.getJSONObject("capabilities").getBoolean("canConfirmMenu"))
        runBlocking { LocalApi.objectRequest("POST", "/meals/$mealId/confirm", JSONObject()) }
    }
}
