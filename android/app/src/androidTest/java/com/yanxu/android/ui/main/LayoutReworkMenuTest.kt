package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.MainActivity
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** Real isolated API checks; screenshots supplement rather than replace draft/apply assertions. */
@RunWith(AndroidJUnit4::class)
class LayoutReworkMenuTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrument.targetContext.getExternalFilesDir(null), "layout-rework-menu").apply { mkdirs() }

    @Test fun twoDishesRestorePortionsAndApplyOnlyAfterFinalConfirmation() {
        isolate()
        val id = createMeal(2)
        openMeal(id)
        await { draft(id).str("stage") == "REFINE" }
        val initial = draft(id)
        assertEquals(2, initial.list("items").size)
        assertTrue(meal(id).list("items").isEmpty())
        ui.onAllNodes(hasText("菜单向导", substring = true)).assertCountEquals(0)
        screenshot("01-two-dishes-draft")

        val first = initial.list("items").first()
        click(hasContentDescription("${first.str("name")}，详情"))
        val initialPortions = first.str("servings").toBigDecimal().intValueExact()
        repeat(kotlin.math.abs(3 - initialPortions)) {
            click(hasContentDescription(if (initialPortions < 3) "增加份量" else "减少份量"))
        }
        screenshot("01b-portions-single-control")
        click("保存份量")
        await { draft(id).list("items").first { it.optLong("recipeId") == first.optLong("recipeId") }.str("servings").toBigDecimal().compareTo("3".toBigDecimal()) == 0 }

        val existingIds = draft(id).list("items").map { it.optLong("recipeId") }.toSet()
        val addition = draft(id).list("candidates").first { it.optLong("recipeId") !in existingIds }
        click("加一道菜")
        click(hasContentDescription("${addition.str("name")}，加入"))
        await { draft(id).list("items").size == 3 }
        assertFalse(draft(id).list("items").first { it.optLong("recipeId") == addition.optLong("recipeId") }.optBoolean("locked"))
        click(hasContentDescription("${addition.str("name")}，详情"))
        available(hasContentDescription("增加份量"))
        click("更多操作")
        click("移出菜单")
        await { draft(id).list("items").size == 2 }
        val changed = draft(id)
        assertTrue(meal(id).list("items").isEmpty())

        click(hasContentDescription("返回"))
        click("继续定菜单")
        available(hasText("就做这一桌") and isEnabled())
        assertEquals(changed.getLong("id"), draft(id).getLong("id"))
        assertEquals(changed.getLong("version"), draft(id).getLong("version"))
        ui.activityRule.scenario.recreate()
        available(hasText("就做这一桌") and isEnabled())
        assertEquals(changed.getLong("version"), draft(id).getLong("version"))
        screenshot("02-two-dishes-restored")

        click("就做这一桌")
        await { draft(id).str("stage") == "REVIEW" }
        assertTrue(meal(id).list("items").isEmpty())
        screenshot("03-two-dishes-final-review")
        click("确认菜单，去采购")
        available(hasText("采购清单"))
        await { draft(id).str("stage") == "APPLIED" }
        assertEquals(2, meal(id).list("items").size)
        assertEquals("3".toBigDecimal(), meal(id).list("items").first { it.optLong("recipeId") == first.optLong("recipeId") }.str("servings").toBigDecimal().stripTrailingZeros())
        File(evidence, "two-dishes-receipt.json").writeText(JSONObject().put("mealId", id).put("sessionId", changed.getLong("id")).put("applied", true).toString(2))
    }

    @Test fun sixDishesRetainedStateScopeAndDraftRemainConnected() {
        isolate()
        val id = createMeal(6)
        openMeal(id)
        await { draft(id).str("stage") == "REFINE" }
        assertEquals(6, draft(id).list("items").size)
        val first = draft(id).list("items").first()
        click(hasContentDescription("${first.str("name")}，详情"))
        click("更多操作")
        click("保留这道菜")
        await { draft(id).list("items").first { it.optLong("recipeId") == first.optLong("recipeId") }.optBoolean("locked") }
        click(hasContentDescription("返回"))
        screenshot("04-six-dishes-retained")
        val beforeScope = draft(id).list("items").map { it.optLong("recipeId") }
        click("加一道菜")
        click("全部")
        await { draft(id).str("recipeScope") == "ALL" }
        click("精选")
        await { draft(id).str("recipeScope") == "FEATURED" }
        assertEquals(beforeScope, draft(id).list("items").map { it.optLong("recipeId") })
        click(hasContentDescription("返回"))
        click("就做这一桌")
        await { draft(id).str("stage") == "REVIEW" }
        assertTrue(meal(id).list("items").isEmpty())
        screenshot("05-six-dishes-final-review")
        click("继续挑选和更换")
        await { draft(id).str("stage") == "REFINE" }
        assertEquals(beforeScope, draft(id).list("items").map { it.optLong("recipeId") })
        assertTrue(draft(id).list("items").first { it.optLong("recipeId") == first.optLong("recipeId") }.optBoolean("locked"))
        File(evidence, "six-dishes-receipt.json").writeText(JSONObject().put("mealId", id).put("draft", draft(id)).put("formalMenuEmpty", meal(id).list("items").isEmpty()).toString(2))
    }

    @Test fun existingAnchorDraftOpensAndReviewsWithoutRegeneratingIt() {
        isolate()
        val id = createMeal(2)
        var saved = runBlocking { LocalApi.objectRequest("POST", "/meals/$id/menu-sessions",
            JSONObject(newMenuSessionFields(UUID.randomUUID().toString(), meal(id).getLong("version")))) }
        fun turn(action: String, extra: JSONObject = JSONObject()) {
            val body = JSONObject().put("operationKey", UUID.randomUUID().toString())
                .put("expectedSessionVersion", saved.getLong("version")).put("action", action)
            extra.keys().forEach { key -> body.put(key, extra.get(key)) }
            saved = runBlocking { LocalApi.objectRequest("POST", "/meals/$id/menu-sessions/${saved.getLong("id")}/turns", body) }
        }
        repeat(2) { turn("ANSWER") }
        val candidates = saved.list("candidates").take(2).reversed()
        assertEquals(2, candidates.size)
        candidates.forEachIndexed { index, dish ->
            turn("SELECT_ANCHOR", JSONObject().put("recipeId", dish.getLong("recipeId")).put("locked", index == 1))
        }
        turn("ADJUST_PORTIONS", JSONObject().put("recipeId", candidates[0].getLong("recipeId")).put("servings", "3.5"))
        val before = saved.list("items").map { listOf(it.str("recipeId"), it.str("servings"), it.str("locked")) }
        openMeal(id)
        available(hasText("就做这一桌") and isEnabled())
        assertEquals("ANCHORS", draft(id).str("stage"))
        assertEquals(saved.getLong("version"), draft(id).getLong("version"))
        click("就做这一桌")
        await { draft(id).str("stage") == "REVIEW" }
        assertEquals(before, draft(id).list("items").map { listOf(it.str("recipeId"), it.str("servings"), it.str("locked")) })
        assertTrue(meal(id).list("items").isEmpty())
        click("继续挑选和更换")
        await { draft(id).str("stage") == "REFINE" }
        assertEquals(before, draft(id).list("items").map { listOf(it.str("recipeId"), it.str("servings"), it.str("locked")) })
        File(evidence, "anchor-recovery-receipt.json").writeText(JSONObject().put("mealId", id).put("sessionId", saved.getLong("id"))
            .put("preservedOrderPortionsRetention", true).toString(2))
    }

    @Test fun longCustomDishShowsFullDetailsAndReplacementSurvivesDraftReload() {
        isolate()
        // A separate published user recipe exercises ALL without renaming any featured recipe.
        val longName = "外婆周末为全家慢慢做好的鲜嫩鸡蛋与清香家常风味拼盘（长菜名适配）-${UUID.randomUUID().toString().take(6)}"
        val recipe = createLongNameRecipe(longName)
        val recipeId = recipe.getLong("id")
        val id = createMeal(2)
        var saved = runBlocking { LocalApi.objectRequest("POST", "/meals/$id/menu-sessions",
            JSONObject(newMenuSessionFields(UUID.randomUUID().toString(), meal(id).getLong("version")))
                .put("recipeScope", "ALL")) }
        fun turn(action: String, extra: JSONObject = JSONObject()) {
            val body = JSONObject().put("operationKey", UUID.randomUUID().toString())
                .put("expectedSessionVersion", saved.getLong("version")).put("action", action)
            extra.keys().forEach { key -> body.put(key, extra.get(key)) }
            saved = runBlocking { LocalApi.objectRequest("POST", "/meals/$id/menu-sessions/${saved.getLong("id")}/turns", body) }
        }
        repeat(2) { turn("ANSWER") }
        val companionId = saved.list("candidates").first { it.getLong("recipeId") != recipeId }.getLong("recipeId")
        turn("SELECT_ANCHOR", JSONObject().put("recipeId", recipeId).put("locked", false))
        turn("SELECT_ANCHOR", JSONObject().put("recipeId", companionId).put("locked", false))
        turn("ADJUST_PORTIONS", JSONObject().put("recipeId", recipeId).put("servings", "3.5"))
        turn("REVIEW")
        turn("BACK")
        val before = saved

        openMeal(id)
        available(hasContentDescription("$longName，详情")).assertIsDisplayed()
        assertEquals("ALL", draft(id).str("recipeScope"))
        screenshot("06-long-name-menu-card")
        click(hasContentDescription("$longName，详情"))
        val fullName = available(hasTestTag("recipe-detail-name") and hasText(longName))
        if (!fullName.isDisplayed()) fullName.performScrollTo()
        val layouts = mutableListOf<TextLayoutResult>()
        fullName.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertTrue("详情菜名必须提供真实文字布局", layouts.isNotEmpty())
        assertEquals(longName, layouts.single().layoutInput.text.text)
        assertFalse("详情菜名不能被省略或截断", layouts.single().hasVisualOverflow)
        screenshot("07-long-name-full-detail")

        val care = parseCarePreview(api("/meals/$id/menu-sessions/${saved.getLong("id")}/care?recipeId=$recipeId"))
        assertTrue(care.candidateBlockedReasons.isEmpty())
        assertFalse(care.stale)
        val replacement = care.candidates.first().card
        click("换一道菜")
        click(hasText(replacement.name) and isSelectable())
        click("确认替换")
        await { draft(id).list("items").any { it.getLong("recipeId") == replacement.recipeId } }
        click("知道了")
        val changed = draft(id)
        assertEquals(before.getLong("id"), changed.getLong("id"))
        assertEquals(before.getLong("version") + 1, changed.getLong("version"))
        assertEquals(listOf(replacement.recipeId, companionId), changed.list("items").map { it.getLong("recipeId") })
        assertEquals(0, changed.list("items").first().str("servings").toBigDecimal().compareTo("3.5".toBigDecimal()))
        assertFalse(changed.list("items").first().optBoolean("locked"))
        assertTrue(meal(id).list("items").isEmpty())
        available(hasContentDescription("${replacement.name}，详情")).assertIsDisplayed()
        screenshot("08-replacement-completed")

        click(hasContentDescription("返回"))
        click("继续定菜单")
        available(hasContentDescription("${replacement.name}，详情"))
        val restored = draft(id)
        assertEquals(changed.getLong("id"), restored.getLong("id"))
        assertEquals(changed.getLong("version"), restored.getLong("version"))
        assertEquals(changed.getJSONArray("items").toString(), restored.getJSONArray("items").toString())
        assertTrue(meal(id).list("items").isEmpty())
        assertEquals(longName, api("/recipes/$recipeId").str("name"))
        File(evidence, "long-name-replacement-receipt.json").writeText(JSONObject()
            .put("mealId", id).put("sessionId", saved.getLong("id")).put("recipeScope", "ALL")
            .put("customRecipeId", recipeId).put("customRecipeName", longName)
            .put("replacementRecipeId", replacement.recipeId).put("versionBefore", before.getLong("version"))
            .put("versionAfter", restored.getLong("version")).put("draft", restored.getJSONArray("items"))
            .put("formalMenuEmpty", true).toString(2))
    }

    private fun createLongNameRecipe(name: String): JSONObject = runBlocking {
        val ingredient = LocalApi.arrayRequest("/ingredients").objects().first { it.str("name") == "鸡蛋" }
        val part = JSONObject().put("ingredientId", ingredient.getLong("id"))
            .put("displayName", ingredient.getString("name")).put("quantity", 1).put("unit", ingredient.getString("baseUnit"))
        val step = JSONObject().put("stepOrder", 1).put("instructionText", "核对食材后完成家常拼盘并装盘")
            .put("shortTitle", "完成拼盘").put("durationSeconds", 60).put("activeCook", true)
            .put("dependsOnOrders", JSONArray())
        val created = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", name).put("servings", 2)
            .put("ingredients", JSONArray(listOf(part))).put("steps", JSONArray(listOf(step))))
        LocalApi.objectRequest("POST", "/recipes/${created.getLong("id")}/publish")
    }

    private fun isolate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage1") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, ApiEndpoint.restBaseUrl)
    }

    private fun createMeal(count: Int): Long = runBlocking {
        val guests = JSONArray(listOf("阿禾", "小满").map { JSONObject().put("displayName", it).put("ageGroup", "成人") })
        LocalApi.objectRequest("POST", "/meals", JSONObject()
            .put("title", "整改一期菜单-${count}道菜-${UUID.randomUUID().toString().take(6)}")
            .put("occasion", "家庭聚餐").put("serveAt", LocalDate.now().plusDays(1).atTime(18, 30).toString())
            .put("guests", guests).put("restrictionsConfirmed", true).put("targetDishCount", count)).getLong("id")
    }

    private fun openMeal(id: Long) {
        // Recreate refreshes the list. The selected card remains a real user-facing entry.
        ui.activityRule.scenario.recreate()
        click("全部聚餐")
        click(hasTestTag("meal-card-$id"))
        click("继续定菜单")
    }

    private fun api(path: String) = runBlocking { LocalApi.objectRequest("GET", path) }
    private fun meal(id: Long) = api("/meals/$id")
    private fun draft(id: Long) = api("/meals/$id/menu-sessions/latest")
    private fun await(condition: () -> Boolean) {
        ui.waitUntil(35_000) { try { condition() } catch (e: ApiException) { if (e.status == 404) false else throw e } }
        ui.waitForIdle()
    }

    private fun available(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        try { ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: Throwable) {
            File(evidence, "failure.txt").writeText("$matcher\n" + ui.onRoot().printToString())
            runCatching { screenshot("failure") }; throw e
        }
        return ui.onAllNodes(matcher).onLast()
    }
    private fun click(matcher: SemanticsMatcher) {
        val node = available(matcher and hasClickAction() and isEnabled())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }
    private fun click(text: String) = click(hasText(text))
    private fun screenshot(name: String) {
        ui.waitForIdle(); Thread.sleep(300)
        File(evidence, "$name.png").outputStream().use {
            assertTrue(checkNotNull(instrument.uiAutomation.takeScreenshot()).compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }
}
