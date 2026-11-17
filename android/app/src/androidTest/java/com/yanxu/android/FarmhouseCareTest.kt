package com.yanxu.android

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FarmhouseCareTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val output get() = File(inst.targetContext.getExternalFilesDir(null), "farmhouse-stage3-care").apply { mkdirs() }

    private fun get(path: String) = request("GET", path)
    private fun request(method: String, path: String, data: JSONObject? = null) = runBlocking { LocalApi.objectRequest(method, path, data) }
    private fun click(matcher: SemanticsMatcher) {
        val match = matcher and hasClickAction() and isEnabled()
        ui.waitUntil(30_000) { ui.onAllNodes(match).fetchSemanticsNodes().isNotEmpty() }
        val node = ui.onAllNodes(match).onLast()
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }
    private fun click(text: String) = click(hasText(text))
    private fun tag(value: String) = click(hasTestTag(value))
    private fun shot(name: String) {
        ui.waitForIdle()
        Thread.sleep(350)
        val bitmap = checkNotNull(inst.uiAutomation.takeScreenshot())
        File(output, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun personRestrictionReplacementUndoAndOfficialConfirmation() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("farmhouseStage3") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        val recipes = runBlocking { LocalApi.arrayRequest("/recipes?scope=FEATURED").objects() }
        val original = recipes.first { it.str("name") == "宫保鸡丁" }.getLong("id")
        val rice = recipes.first { it.str("name") == "白米饭" }.getLong("id")
        val replacement = recipes.first { it.str("name") == "番茄炒蛋" }.getLong("id")
        val title = "阶段三照顾演练-" + UUID.randomUUID().toString().take(6)
        val guests = listOf("阿禾", "小满").map { name -> JSONObject().put("displayName", name).put("ageGroup", "成人")
            .put("allergies", JSONArray().put("无")).put("dietaryRestrictions", JSONArray().put("无")) }
        val meal = request("POST", "/meals", JSONObject().put("title", title).put("occasion", "双人晚餐")
            .put("restrictionsConfirmed", true).put("targetDishCount", 2).put("guests", JSONArray(guests)))
        val mealPath = "/meals/${meal.getLong("id")}"
        val root = "$mealPath/menu-sessions"
        var current = request("POST", root, JSONObject().put("operationKey", UUID.randomUUID().toString())
            .put("expectedMealVersion", meal.getLong("version")).put("recipeScope", "FEATURED"))
        val sessionPath = "$root/${current.getLong("id")}"
        fun turn(action: String, recipeId: Long? = null) {
            val body = JSONObject().put("operationKey", UUID.randomUUID().toString())
                .put("expectedSessionVersion", current.getLong("version")).put("action", action)
            recipeId?.let { body.put("recipeId", it) }
            current = request("POST", "$sessionPath/turns", body)
        }
        turn("ANSWER")
        turn("ANSWER")
        turn("SELECT_ANCHOR", original)
        turn("SELECT_ANCHOR", rice)
        val guestsWithKeys = meal.list("participants").mapIndexed { index, item ->
            JSONObject(guests[index].toString()).put("participantKey", item.str("participantKey")).apply {
                if (index == 0) put("allergies", JSONArray().put("花生"))
            }
        }
        val updated = request("PUT", mealPath, JSONObject().put("title", title).put("occasion", "双人晚餐")
            .put("targetDishCount", 2).put("restrictionsConfirmed", true).put("expectedVersion", meal.getLong("version"))
            .put("participants", JSONArray(guestsWithKeys)))
        val guestKey = updated.list("participants").first().str("participantKey")
        turn("REBASE")
        turn("ANSWER")
        turn("ANSWER")
        val initial = get("$sessionPath/care")
        assertTrue(initial.list("issues").any { it.optLong("recipeId") == original && it.str("participantKey") == guestKey && it.str("severity") == "HARD" })

        try {
            ui.activityRule.scenario.recreate()
            click("全部聚餐")
            click(title)
            click("继续定菜单")
            click("一桌照顾")
            tag("care-person-$guestKey")
            ui.onNodeWithText("禁食 · 花生").assertExists()
            click("查看需要调整的菜")
            ui.onNodeWithTag("care-dish-$original").assertIsSelected()
            shot("01-person-restriction")
            click("取消保留后再替换")
            click("确认取消保留")

            fun currentItems() = get(sessionPath).list("items").map { it.getLong("recipeId") }
            fun replace() {
                click("查看替换菜品")
                tag("care-candidate-$replacement")
                assertTrue(original in currentItems())
                tag("care-confirm-replacement")
                ui.waitUntil(30_000) { replacement in currentItems() && original !in currentItems() }
            }
            click("查看替换菜品")
            tag("care-candidate-$replacement")
            shot("02-replacement-candidates")
            assertTrue(original in currentItems())
            tag("care-confirm-replacement")
            ui.waitUntil(30_000) { replacement in currentItems() && original !in currentItems() }
            assertTrue(get(mealPath).list("items").isEmpty())
            tag("care-undo")
            ui.waitUntil(30_000) { original in currentItems() && replacement !in currentItems() }
            tag("care-dish-$original")
            replace()
            tag("care-review")
            click("采用菜单，进入采购")
            ui.waitUntil(30_000) { get(sessionPath).str("stage") == "APPLIED" }
            assertEquals(setOf(rice, replacement), get(mealPath).list("items").map { it.getLong("recipeId") }.toSet())
            shot("03-menu-adopted")
            File(output, "receipt.json").writeText(JSONObject().put("mealId", meal.getLong("id")).put("title", title)
                .put("originalRecipeId", original).put("replacementRecipeId", replacement).put("undoVerified", true).toString(2))
        } catch (failure: Throwable) {
            File(output, "failure.txt").writeText(ui.onRoot().printToString())
            shot("failure")
            throw failure
        }
    }
}
