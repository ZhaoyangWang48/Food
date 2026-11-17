package com.yanxu.android

import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.ui.meal.MenuCareScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Before
import org.junit.Test
import java.io.File

/** Render the production screen with explicit controlled reads; real mutations are checked separately. */
class MenuCareClarityTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    @Before fun matchTheRealActivityWindow() {
        ui.activityRule.scenario.onActivity {
            val bars = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            it.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        }
    }
    private fun problem(person: Int, source: String, status: String, recipe: Long? = null, soft: Boolean = false) = JSONObject()
        .put("participantKey", "p$person").put("participantName", "同名用餐者").put("recipeId", recipe ?: JSONObject.NULL)
        .put("source", source).put("category", if (status == "CONFLICT") source else "VERIFY")
        .put("status", status).put("severity", if (soft) "SOFT" else "HARD")
        .put("restriction", if (status == "MISSING") "" else if (person == 1) "自定义旧食材" else "虾")
        .put("matchedIngredient", if (status == "CONFLICT") "黄瓜" else "")
    private fun response(people: Int = 2, dishes: Int = 2, tasteOnly: Boolean = false): JSONObject {
        val problems = if (tasteOnly) listOf(problem(1, "DISLIKE", "CONFLICT", 11, true))
            else listOf(problem(1, "ALLERGY", "UNRESOLVED"), problem(2, "ALLERGY", "UNRESOLVED"),
                problem(2, "DIETARY_RESTRICTION", "MISSING"))
        val participants = (1..people).map { index -> JSONObject().put("participantKey", "p$index")
            .put("displayName", if (people > 2) "这是需要保留完整姓名的用餐者$index" else "同名用餐者")
            .put("avatarKey", if (index % 2 == 0) "avatar.adult.feminine" else "avatar.adult.masculine")
            .put("information", JSONArray(listOf(JSONObject().put("source", "ALLERGY")
                .put("status", if (tasteOnly || index > 2) "EXPLICIT_NONE" else "UNRESOLVED")
                .put("values", JSONArray(listOf(if (tasteOnly || index > 2) "无" else if (index == 1) "自定义旧食材" else "虾")))))) }
        val names = listOf("番茄炒蛋", "白米饭", "清蒸鲈鱼", "烤南瓜", "黄瓜拌木耳", "冬瓜排骨汤", "宫保鸡丁")
        val assets = listOf("dish.tomato_egg", "dish.white_rice", "dish.steamed_bass", "dish.roasted_pumpkin", "dish.cucumber_wood_ear", "dish.wintermelon_rib_soup", "dish.kung_pao_chicken")
        return JSONObject().put("sessionId", 9).put("mealId", 3).put("sessionVersion", 1).put("mealVersion", 2)
            .put("currentMealVersion", 2).put("stale", false).put("recipeScope", "FEATURED")
            .put("participants", JSONArray(participants)).put("issues", JSONArray(problems))
            .put("items", JSONArray((0 until dishes).map { index -> JSONObject().put("card", JSONObject()
                .put("recipeId", 11 + index).put("name", names[index]).put("assetKey", assets[index])
                .put("servings", "2").put("locked", false).put("role", ""))
                .put("issues", JSONArray(problems.filter { it.optLong("recipeId") == 11L + index })) }))
            .put("candidates", JSONArray()).put("canUndo", false).put("blockedReasons", JSONArray()).put("candidateBlockedReasons", JSONArray())
    }
    private fun ready(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(15000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        val node = ui.onAllNodes(matcher).onFirst()
        if (!node.isDisplayed()) node.performScrollTo()
        return node
    }
    private fun click(text: String) = ready(hasText(text) and hasClickAction()).performClick()
    private fun shot(name: String) {
        ui.waitForIdle()
        Thread.sleep(350) // Allow the emulator compositor to publish the settled Compose frame.
        val folder = File(inst.targetContext.getExternalFilesDir(null), "care-clarity-20261116").apply { mkdirs() }
        val bitmap = inst.uiAutomation.takeScreenshot() ?: error("No device screenshot")
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
    }
    @Test fun incompleteRecordsAreGroupedAndSameNamesRemainDistinct() {
        var edits = 0
        var writes = 0
        ui.setContent { FarmhouseTheme { CompositionLocalProvider(LocalReduceMotion provides true) {
            MenuCareScreen("周末家宴 · 信息核对组件验收", 3, 9, 1, 2, true, false, false, null,
                onTurn = { _, _, _ -> writes++ }, onRetryPending = {}, onRefresh = {}, onBack = {},
                onEditPeople = { edits++ }, onEditMenu = {}, loadPreview = { response() })
        } } }
        ready(hasTestTag("care-overview-summary"))
        ui.onNodeWithText("用餐信息还需核对").assertExists()
        ui.onAllNodes(hasText("按已记录条件未发现冲突")).assertCountEquals(0)
        ui.onNodeWithTag("care-check-group-p1").assertDoesNotExist()
        ui.onNodeWithTag("care-check-group-p2").assertDoesNotExist()
        val lowerPerson = ui.onNodeWithTag("care-person-p2").fetchSemanticsNode().boundsInRoot
        val primaryAction = ui.onNodeWithTag("care-check-people").fetchSemanticsNode().boundsInRoot
        assertTrue("The lower person must fit above the fixed actions", lowerPerson.bottom <= primaryAction.top)
        shot("01-incomplete-overview")
        ready(hasTestTag("care-person-p2")).performClick()
        ready(hasText("本餐座位 2")).assertExists()
        click("1 位用餐者的资料待核对")
        ready(hasTestTag("care-check-group-p2")).assertExists()
        ui.onNodeWithTag("care-check-group-p1").assertDoesNotExist()
        ready(hasText("过敏待核对 · 禁食未填写")).assertExists()
        shot("02-person-check-details")
        ready(hasContentDescription("返回") and hasClickAction()).performClick()
        click("2 位用餐者的资料待核对")
        ready(hasTestTag("care-check-group-p1")).assertExists()
        ready(hasTestTag("care-check-group-p2")).assertExists()
        shot("03-grouped-records")
        ready(hasTestTag("care-check-people")).performClick()
        ui.runOnIdle { assertEquals(1, edits); assertEquals(0, writes) }
    }
    @Test fun longNamesAndMultiplePagesRetainPeopleAndDishes() {
        ui.setContent { FarmhouseTheme { CompositionLocalProvider(LocalReduceMotion provides true) {
            MenuCareScreen("朋友来访 · 多人多菜组件验收", 3, 9, 1, 2, true, false, false, null,
                onTurn = { _, _, _ -> fail("Read-only page navigation must not write") }, onRetryPending = {}, onRefresh = {},
                onBack = {}, onEditPeople = {}, onEditMenu = {}, loadPreview = { response(9, 7) })
        } } }
        ready(hasTestTag("care-table-scene"))
        shot("04-nine-people-seven-dishes")
        ready(hasTestTag("care-table-pages-next")).performClick()
        ready(hasTestTag("care-person-p9")).performClick()
        ready(hasText("这是需要保留完整姓名的用餐者9")).assertExists()
        ready(hasTestTag("care-dish-pages-next")).performClick()
        ready(hasTestTag("care-dish-17")).assertExists()
        ui.onNodeWithTag("care-dish-11").assertDoesNotExist()
        shot("05-later-people-and-dishes")
    }
    @Test fun optionalTasteIsNotShownAsAForbiddenIngredient() {
        ui.setContent { FarmhouseTheme { CompositionLocalProvider(LocalReduceMotion provides true) {
            MenuCareScreen("两人晚餐 · 口味组件验收", 3, 9, 1, 2, true, false, false, null,
                onTurn = { _, _, _ -> }, onRetryPending = {}, onRefresh = {}, onBack = {}, onEditPeople = {},
                onEditMenu = {}, loadPreview = { response(tasteOnly = true) })
        } } }
        ready(hasText("1 道菜有口味提醒")).assertExists()
        ready(hasText("口味提醒")).assertExists()
        ui.onAllNodes(hasText("涉及禁食")).assertCountEquals(0)
        ready(hasText("查看口味提醒") and hasClickAction()).assertIsEnabled()
        shot("06-optional-taste")
    }
    @Test fun emptyPeopleAndDishesOfferRecoveryInsteadOfAnAllClearClaim() {
        var edits = 0
        ui.setContent { FarmhouseTheme { CompositionLocalProvider(LocalReduceMotion provides true) {
            MenuCareScreen("空草稿 · 组件验收", 3, 9, 1, 2, true, false, false, null,
                onTurn = { _, _, _ -> fail("Empty-state recovery must not mutate a menu") }, onRetryPending = {},
                onRefresh = {}, onBack = {}, onEditPeople = { edits++ }, onEditMenu = {},
                loadPreview = { response(0, 0).put("issues", JSONArray()) })
        } } }
        ready(hasText("安排用餐人员") and hasClickAction()).assertIsEnabled()
        ui.onNodeWithTag("care-overview-summary").assertDoesNotExist()
        ready(hasText("草稿还没有菜品")).assertExists()
        click("安排用餐人员")
        ui.runOnIdle { assertEquals(1, edits) }
        shot("07-empty-recovery")
    }
}
