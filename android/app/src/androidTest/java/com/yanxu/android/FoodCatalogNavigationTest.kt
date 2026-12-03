package com.yanxu.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/** Real app navigation, with a separate application ID and a disposable backend. */
class FoodCatalogNavigationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    private fun node(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(matcher).onLast()
    }
    private fun click(text: String) {
        val item = node(hasText(text) and hasClickAction() and isEnabled())
        if (!item.isDisplayed()) item.performScrollTo()
        item.performClick()
    }
    private fun fill(label: String, text: String) {
        val item = node(hasContentDescription(label) and hasSetTextAction())
        if (!item.isDisplayed()) item.performScrollTo()
        item.performTextReplacement(text)
        ui.runOnUiThread {
            val input = ui.activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            input.hideSoftInputFromWindow(ui.activity.window.decorView.windowToken, 0)
        }
    }

    @Test fun createMealAndConfirmMenuThroughRealScreens() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("isolatedCatalogBackend") == "true")
        assertEquals("com.yanxu.android.catalogtest", BuildConfig.APPLICATION_ID)
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        val foods = runBlocking { loadPublishedFoodCatalog() }
        val shrimp = foods.single { it.str("type") == "CATEGORY" && it.str("name") == "虾" }
        val tomato = foods.single { it.str("type") == "INGREDIENT" && it.str("name") == "番茄" }
        val oil = foods.single { it.str("type") == "INGREDIENT" && it.str("name") == "食用油" }
        val suffix = UUID.randomUUID().toString().take(8)
        val title = "隔离导航餐-$suffix"
        val recipeName = "隔离导航菜-$suffix"
        val allergy = JSONObject().put("state", "HAS_RECORDS").put("conceptIds", JSONArray().put(shrimp.getLong("id"))).put("pendingText", JSONArray())
        val none = JSONObject().put("state", "EXPLICIT_NONE").put("conceptIds", JSONArray()).put("pendingText", JSONArray())
        val profile = runBlocking { LocalApi.objectRequest("POST", "/profiles", JSONObject().put("displayName", "导航人员-$suffix").put("ageGroup", "成人")
            .put("allergySelection", allergy).put("dietarySelection", none)) }
        fun ingredient(item: JSONObject) = JSONObject().put("ingredientId", item.getLong("ingredientId"))
            .put("displayName", item.str("name")).put("quantity", 1).put("unit", item.str("baseUnit"))
        val recipe = runBlocking {
            val step = JSONObject().put("stepOrder", 1).put("instructionText", "准备").put("durationSeconds", 60).put("activeCook", true)
            val draft = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", recipeName)
                .put("ingredients", JSONArray().put(ingredient(tomato)).put(ingredient(oil))).put("steps", JSONArray().put(step)))
            LocalApi.objectRequest("POST", "/recipes/${draft.getLong("id")}/publish", JSONObject())
        }
        click("新建聚餐")
        click("时间、预算与菜数")
        fill("聚餐名称（可选）", title)
        click("应用安排")
        val people = node(hasTestTag("meal-people-picker") and hasClickAction())
        if (!people.isDisplayed()) people.performScrollTo()
        people.performClick()
        val tag = "people-profile-${profile.getLong("id")}"
        ui.onNodeWithTag("meal-people-grid").performScrollToNode(hasTestTag(tag))
        node(hasTestTag(tag) and hasClickAction()).performClick()
        node(hasTestTag("people-confirm") and hasClickAction()).performClick()
        node(hasTestTag("meal-submit") and hasClickAction() and isEnabled()).performClick()
        click("本餐核对")
        node(hasText("核对商品配料") and hasClickAction()).assertExists()
        val meal = runBlocking { LocalApi.arrayRequest("/meals").objects().single { it.str("title") == title } }
        val id = meal.getLong("id")
        assertEquals(profile.getLong("id"), meal.list("participants").single().getLong("profileId"))
        click("核对商品配料")
        fill("搜索食材", "食用油")
        click("食用油")
        fill("商品名称", "隔离测试商品")
        fill("包装配料表原文", "番茄")
        click("本餐此食材全部使用同一商品")
        val tomatoChoice = node(hasText("番茄") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Checkbox))
        if (!tomatoChoice.isDisplayed()) tomatoChoice.performScrollTo()
        tomatoChoice.performClick()
        click("已逐项选择完整配料")
        click("保存配料依据")
        click("已核对，保存")
        click("同步本餐最新条件")
        click("加一道菜")
        click("全部")
        fill("搜索菜名", recipeName)
        node(hasContentDescription("$recipeName，加入") and hasClickAction() and isEnabled()).performClick()
        click("就做这一桌")
        click("确认菜单，去采购")
        ui.waitUntil(30_000) { runBlocking { LocalApi.objectRequest("GET", "/meals/$id").list("items").any { it.optLong("recipeId") == recipe.getLong("id") } } }
        assertEquals("SHOPPING", runBlocking { LocalApi.objectRequest("GET", "/meals/$id").str("status") })
    }
}
