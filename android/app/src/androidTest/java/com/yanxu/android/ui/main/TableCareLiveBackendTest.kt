package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.meal.MenuScreen
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.UUID

/** Explicit opt-in live test, isolated 8084 only. All created meals remain unconfirmed. */
class TableCareLiveBackendTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ui.activity.application as Application
    private val evidence get() = File(app.getExternalFilesDir(null), "table-care-stageB").apply { mkdirs() }
    private fun key() = UUID.randomUUID().toString()
    private fun request(method: String, path: String, body: JSONObject? = null) =
        runBlocking { LocalApi.objectRequest(method, path, body) }
    private fun get(path: String) = request("GET", path)
    private fun shot(name: String) {
        ui.waitForIdle()
        File(evidence, "$name.png").outputStream().use { out ->
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                .compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
        }
    }
    private fun ready(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30000) { ui.onAllNodes(matcher and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(matcher and isEnabled()).onFirst().also {
            try { it.performScrollTo() } catch (e: AssertionError) {
                if (e.message?.contains("no parent layout with a Scroll") != true) throw e
            }
        }
    }
    private fun click(text: String) = ready(hasText(text, substring = text == "返回菜单回顾") and hasClickAction()).performClick()
    private fun acknowledgeIfPresent() {
        if (ui.onAllNodes(hasText("菜单已调整")).fetchSemanticsNodes().isNotEmpty()) click("知道了")
    }
    private fun turn(v: JSONObject, action: String, recipeId: Long? = null, extra: JSONObject? = null): JSONObject {
        val body = JSONObject().put("operationKey", key()).put("expectedSessionVersion", v.getLong("version")).put("action", action)
        recipeId?.let { body.put("recipeId", it) }
        extra?.keys()?.forEach { body.put(it, extra.get(it)) }
        return request("POST", "/meals/${v.getLong("mealId")}/menu-sessions/${v.getLong("id")}/turns", body)
    }

    @Test fun realDraftReplacementUndoAndReturnPreserveFormalMenu() {
        assertEquals("http://127.0.0.1:8084/api/v1", ApiEndpoint.restBaseUrl)
        assertEquals("true", InstrumentationRegistry.getArguments().getString("careLive"))
        val prefs = app.getSharedPreferences("food-ui", 0)
        val previous = prefs.getLong("current-meal", -1)
        val store = ViewModelStore()
        var navigated = ""
        try {
            val recipes = runBlocking { LocalApi.arrayRequest("/recipes?scope=FEATURED").objects() }.associateBy { it.str("catalogKey") }
            val ingredients = runBlocking { LocalApi.arrayRequest("/ingredients").objects() }
            val cucumber = ingredients.single { it.str("name") == "黄瓜" }.getLong("id")
            val roster = JSONArray((0..3).map { i -> JSONObject().put("participantKey", key())
                .put("displayName", listOf("联调小明", "联调阿岚", "联调小乔", "联调周叔")[i])
                .put("ageGroup", if(i == 0) "儿童" else if(i == 3) "长者" else "成人")
                .put("gender", if(i == 1) "FEMALE" else "MALE").put("avatarMode", "AUTO")
                .put("allergies", JSONArray(listOf("无"))).put("dietaryRestrictions", JSONArray(listOf("无")))
                .put("dislikedIngredientIds", JSONArray()) })
            var meal = request("POST", "/meals", JSONObject().put("title", "阶段B联调·一桌照顾·${key().take(8)}")
                .put("occasion", "周末家宴").put("targetDishCount", 4).put("participants", roster))
            val id = meal.getLong("id")
            var v = request("POST", "/meals/$id/menu-sessions", JSONObject().put("operationKey", key())
                .put("expectedMealVersion", meal.getLong("version")).put("recipeScope", "FEATURED"))
            v = turn(turn(v, "ANSWER"), "ANSWER")
            val dishKeys = listOf("recipe.kung_pao_chicken", "recipe.wintermelon_rib_soup", "recipe.tomato_egg", "recipe.cucumber_wood_ear")
            dishKeys.forEach { v = turn(v, "SELECT_ANCHOR", recipes.getValue(it).getLong("id")) }
            roster.getJSONObject(0).put("allergies", JSONArray(listOf("花生")))
            roster.getJSONObject(1).put("dietaryRestrictions", JSONArray(listOf("猪肉")))
            roster.getJSONObject(2).put("dislikedIngredientIds", JSONArray(listOf(cucumber)))
            meal = request("PUT", "/meals/$id", JSONObject().put("expectedVersion", meal.getLong("version"))
                .put("title", meal.str("title")).put("occasion", meal.str("occasion")).put("targetDishCount", 4).put("participants", roster))
            v = turn(v, "REBASE")
            v = turn(turn(v, "ANSWER"), "ANSWER")
            val originalId = recipes.getValue("recipe.kung_pao_chicken").getLong("id")
            v = turn(v, "LOCK", originalId, JSONObject().put("locked", false))
            val root = "/meals/$id/menu-sessions/${v.getLong("id")}"
            val formalBefore = get("/meals/$id")
            assertTrue(formalBefore.list("items").isEmpty())
            val preview = get("$root/care?recipeId=$originalId")
            assertEquals(4, preview.list("items").size)
            assertTrue(preview.list("issues").any { it.str("source") == "ALLERGY" && it.optLong("recipeId") == originalId })
            val candidate = preview.list("candidates").first().getJSONObject("card")
            val replacementId = candidate.getLong("recipeId")
            val original = v.list("items").first { it.getLong("recipeId") == originalId }
            val index = v.list("items").indexOf(original)
            val originalVersion = v.getLong("version")
            val vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[FoodViewModel::class.java]
            ui.runOnUiThread { vm.select(id) }
            ui.waitUntil(30000) { vm.state.meal?.id == id && !vm.state.loading }
            ui.setContent { FarmhouseTheme { CompositionLocalProvider(LocalReduceMotion provides true) { MenuScreen(vm, navigate = { navigated = it }) } } }
            click("一桌照顾")
            ready(hasTestTag("care-person-${roster.getJSONObject(0).getString("participantKey")}")).performClick()
            shot("01-person")
            ready(hasTestTag("care-dish-$originalId")).performClick()
            click("看看替换选择")
            ready(hasTestTag("care-candidate-$replacementId")).performClick()
            shot("02-candidate-confirm")
            click("确认替换")
            ui.waitUntil(30000) { get(root).getLong("version") > originalVersion }
            ui.waitForIdle(); acknowledgeIfPresent()
            val replaced = get(root)
            assertEquals(replacementId, replaced.list("items")[index].getLong("recipeId"))
            assertEquals(original.str("servings"), replaced.list("items")[index].str("servings"))
            assertTrue(get("$root/care").getBoolean("canUndo"))
            shot("03-replaced")
            click("撤销上次替换")
            ui.waitUntil(30000) { get(root).getLong("version") > replaced.getLong("version") }
            ui.waitForIdle(); acknowledgeIfPresent()
            val restored = get(root)
            assertEquals(originalId, restored.list("items")[index].getLong("recipeId"))
            assertFalse(get("$root/care").getBoolean("canUndo"))
            assertTrue(get("$root/care").list("issues").any { it.str("source") == "ALLERGY" && it.optLong("recipeId") == originalId })
            shot("04-undo-conflict")
            click("返回菜单回顾")
            ready(hasText("回顾整份菜单") and hasClickAction()).assertExists()
            assertEquals("REFINE", get(root).str("stage"))
            click("回顾整份菜单")
            ui.waitUntil(30000) { get(root).str("stage") == "REVIEW" }
            click("一桌照顾"); click("返回菜单回顾")
            assertEquals("REVIEW", get(root).str("stage"))
            assertEquals("", navigated)
            val formalAfter = get("/meals/$id")
            assertEquals(formalBefore.getLong("version"), formalAfter.getLong("version"))
            assertEquals(formalBefore.list("items").size, formalAfter.list("items").size)
            assertEquals("DRAFT", formalAfter.str("status"))
            File(evidence, "receipt.json").writeText(JSONObject().put("mealId", id).put("sessionId", v.getLong("id"))
                .put("formalMenuUnchanged", true).put("replacedRecipeId", replacementId).put("restoredRecipeId", originalId).toString(2))
            shot("05-return-review")
        } catch (error: Throwable) {
            File(evidence, "failure.txt").writeText(error.stackTraceToString() + "\n" + runCatching { ui.onRoot().printToString() }.getOrDefault(""))
            runCatching { shot("failure") }
            throw error
        } finally {
            ui.runOnUiThread { store.clear() }
            prefs.edit().apply { if(previous > 0) putLong("current-meal", previous) else remove("current-meal") }.commit()
        }
    }
}
