package com.yanxu.android

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.ui.meal.careRelevantIssues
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

/** Opt-in, real isolated backend. Every fixture owns a meal and session; catalog recipes are untouched. */
@RunWith(AndroidJUnit4::class)
class LayoutReworkCareTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(inst.targetContext.getExternalFilesDir(null), "layout-rework-stage3-care").apply { mkdirs() }
    private fun key() = UUID.randomUUID().toString()
    private fun request(method: String, path: String, body: JSONObject? = null) = runBlocking { LocalApi.objectRequest(method, path, body) }
    private fun get(path: String) = request("GET", path)
    private data class Fixture(val mealId: Long, val path: String, val personKey: String, val secondPersonKey: String, val original: Long, val replacement: Long)
    private fun isolate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage3") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, ApiEndpoint.restBaseUrl)
    }
    private fun fixture(count: Int): Fixture {
        val recipes = runBlocking { LocalApi.arrayRequest("/recipes?scope=FEATURED").objects() }.associateBy { it.str("name") }
        val names = if (count == 2) listOf("宫保鸡丁", "白米饭") else listOf("宫保鸡丁", "白米饭", "冬瓜排骨汤", "黄瓜拌木耳", "清蒸鲈鱼", "烤南瓜")
        val guests = JSONArray((if (count == 2) listOf("照顾阿禾", "照顾小满") else listOf("照顾阿禾", "照顾小满", "照顾外婆", "照顾小乔")).map {
            JSONObject().put("displayName", it).put("ageGroup", if (it == "照顾外婆") "长者" else "成人")
                .put("allergies", JSONArray(listOf("无"))).put("dietaryRestrictions", JSONArray(listOf("无")))
        })
        val meal = request("POST", "/meals", JSONObject().put("title", "整改三期照顾-${count}菜-${key().take(6)}")
            .put("occasion", "家庭聚餐").put("serveAt", LocalDate.now().plusDays(1).atTime(18, 30).toString())
            .put("targetDishCount", count).put("restrictionsConfirmed", true).put("guests", guests))
        val mealId = meal.getLong("id")
        var session = request("POST", "/meals/$mealId/menu-sessions", JSONObject().put("operationKey", key())
            .put("expectedMealVersion", meal.getLong("version")).put("recipeScope", "FEATURED"))
        val path = "/meals/$mealId/menu-sessions/${session.getLong("id")}"
        fun turn(action: String, recipeId: Long? = null) {
            val body = JSONObject().put("operationKey", key()).put("expectedSessionVersion", session.getLong("version")).put("action", action)
            recipeId?.let { body.put("recipeId", it).put("locked", false) }
            session = request("POST", "$path/turns", body)
        }
        repeat(2) { turn("ANSWER") }
        names.forEach { turn("SELECT_ANCHOR", recipes.getValue(it).getLong("id")) }
        val participants = meal.list("participants").mapIndexed { index, person ->
            JSONObject(guests.getJSONObject(index).toString()).put("participantKey", person.str("participantKey")).apply {
                if (index == 0) put("allergies", JSONArray(listOf("花生")))
            }
        }
        request("PUT", "/meals/$mealId", JSONObject().put("expectedVersion", meal.getLong("version"))
            .put("title", meal.str("title")).put("occasion", meal.str("occasion")).put("serveAt", meal.str("serveAt"))
            .put("targetDishCount", count).put("restrictionsConfirmed", true).put("participants", JSONArray(participants)))
        turn("REBASE")
        turn("ANSWER") // CONSTRAINTS -> ANCHORS; REVIEW keeps these exact dishes, without regenerating.
        turn("REVIEW")
        assertEquals(count, session.list("items").size)
        val initial = get("$path/care")
        val original = recipes.getValue("宫保鸡丁").getLong("id")
        val personKey = participants.first().str("participantKey")
        assertTrue(initial.list("issues").any { it.optLong("recipeId") == original && it.str("participantKey") == personKey && it.str("severity") == "HARD" && it.str("status") == "CONFLICT" })
        File(evidence, "${count}-initial.json").writeText(JSONObject().put("meal", get("/meals/$mealId")).put("session", session).put("care", initial).toString(2))
        return Fixture(mealId, path, personKey, participants[1].str("participantKey"), original, recipes.getValue("番茄炒蛋").getLong("id"))
    }
    private fun open(f: Fixture) {
        ui.activityRule.scenario.recreate()
        click("全部聚餐")
        click(hasTestTag("meal-card-${f.mealId}"))
        click("继续定菜单")
        click("本餐核对")
        click("看看每个人的饮食要求")
        available(hasTestTag("care-dish-${f.original}"))
    }
    @Test fun existingIncompleteMealShowsGroupedChecksWithoutMutatingItsRecords() {
        isolate()
        val mealId = InstrumentationRegistry.getArguments().getString("careExistingMealId")?.toLongOrNull()
        assumeTrue(mealId != null)
        val before = get("/meals/$mealId")
        val session = get("/meals/$mealId/menu-sessions/latest")
        val path = "/meals/$mealId/menu-sessions/${session.getLong("id")}"
        val preview = parseCarePreview(get("$path/care"))
        val groups = com.yanxu.android.ui.meal.careCheckGroups(preview.issues)
        assertTrue(groups.isNotEmpty())
        open(Fixture(mealId!!, path, preview.people.first().key, preview.people.last().key,
            preview.items.first().card.recipeId, preview.items.first().card.recipeId))
        available(hasText(before.str("title"))).performScrollTo()
        available(hasTestTag("care-overview-summary")).assertExists()
        if (preview.stale) {
            available(hasTestTag("care-resync")).assertIsEnabled()
            ui.onAllNodes(hasTestTag("care-confirm-replacement")).assertCountEquals(0)
        }
        ui.onAllNodes(hasText("按已记录条件未发现冲突")).assertCountEquals(0)
        shot("11-existing-meal-overview")
        click("${groups.size} 位用餐者的资料待核对")
        groups.forEach { available(hasTestTag("care-check-group-${it.key}")).performScrollTo() }
        shot("12-existing-meal-grouped-checks")
        assertEquals(before.toString(), get("/meals/$mealId").toString())
        assertEquals(session.toString(), get(path).toString())
        File(evidence, "existing-meal-read-only.json").writeText(JSONObject().put("mealId", mealId)
            .put("unchanged", true).put("checkGroups", groups.size).put("care", get("$path/care")).toString(2))
    }
    @Test fun twoDishesConflictPreviewUndoAndUnifiedConfirmation() {
        isolate()
        val f = fixture(2)
        try {
            open(f)
            inspectLayout(f, 2)
            shot("01-two-dishes-overview")
            click(hasTestTag("care-person-${f.personKey}"))
            available(hasText("禁食 · 花生")).assertExists()
            available(hasTestTag("care-related-${f.original}")).assertExists()
            click(hasTestTag("care-dish-${f.original}"))
            available(hasText("过敏“花生” · 配方含花生")).assertExists()
            shot("02-person-ingredient-dish")
            val before = get(f.path)
            val originalIndex = before.list("items").indexOfFirst { it.optLong("recipeId") == f.original }
            val originalPortions = before.list("items")[originalIndex].str("servings")
            fun replace(capture: Boolean) {
                click("查看替换菜品")
                click(hasTestTag("care-candidate-${f.replacement}"))
                ui.onAllNodes(hasTestTag("care-filter-basis")).assertCountEquals(1)
                available(hasTestTag("care-replacement-preview")).assertExists()
                assertTrue(get(f.path).list("items").any { it.optLong("recipeId") == f.original })
                assertTrue(get("/meals/${f.mealId}").list("items").isEmpty())
                if (capture) shot("03-candidate-preview")
                click(hasTestTag("care-confirm-replacement"))
                await { get(f.path).list("items").any { it.optLong("recipeId") == f.replacement } }
                available(hasTestTag("care-dish-${f.replacement}"))
            }
            replace(true)
            val replaced = get(f.path)
            assertEquals(f.replacement, replaced.list("items")[originalIndex].optLong("recipeId"))
            assertEquals(originalPortions, replaced.list("items")[originalIndex].str("servings"))
            assertTrue(get("${f.path}/care").optBoolean("canUndo"))
            shot("04-replacement-draft")
            click(hasTestTag("care-undo"))
            await { get(f.path).list("items").any { it.optLong("recipeId") == f.original } }
            val restored = get(f.path)
            assertEquals(before.getJSONArray("items").toString(), restored.getJSONArray("items").toString())
            val restoredCare = get("${f.path}/care")
            assertFalse(restoredCare.optBoolean("canUndo"))
            assertTrue(restoredCare.list("issues").any { it.optLong("recipeId") == f.original && it.str("status") == "CONFLICT" })
            shot("05-undo-restored-conflict")
            click(hasTestTag("care-dish-${f.original}"))
            replace(false)
            click(hasTestTag("care-review"))
            available(hasText("确认菜单，去采购") and isEnabled())
            assertTrue(get("/meals/${f.mealId}").list("items").isEmpty())
            shot("06-unified-confirmation")
            click("确认菜单，去采购")
            await { get(f.path).str("stage") == "APPLIED" }
            available(hasText("采购清单"))
            val finalMeal = get("/meals/${f.mealId}")
            assertEquals(2, finalMeal.list("items").size)
            assertTrue(finalMeal.list("items").any { it.optLong("recipeId") == f.replacement })
            assertFalse(finalMeal.list("items").any { it.optLong("recipeId") == f.original })
            File(evidence, "two-dishes-receipt.json").writeText(JSONObject().put("mealId", f.mealId)
                .put("before", before).put("replaced", replaced).put("restored", restored).put("restoredCare", restoredCare)
                .put("finalSession", get(f.path)).put("finalMeal", finalMeal).toString(2))
            shot("07-adopted-menu")
        } catch (error: Throwable) { failure("two", error); throw error }
    }
    @Test fun sixDishesKeepAssociationsAndOptionalPreferenceBlankIsNotATask() {
        isolate()
        val kitchen = runBlocking { LocalApi.arrayRequest("/kitchens").objects().first() }
        val kitchenPath = "/kitchens/${kitchen.getLong("id")}"
        val equipment = listOf("stoveBurners", "woks", "steamers", "riceCookers", "ovens")
        fun kitchenBody(snapshot: JSONObject, expectedVersion: Long) = JSONObject()
            .put("name", snapshot.getString("name")).put("notes", snapshot.opt("notes") ?: JSONObject.NULL)
            .put("expectedVersion", expectedVersion).apply {
                equipment.forEach { put(it, snapshot.getInt(it)) }
            }
        var configured: JSONObject? = null
        File(evidence, "six-kitchen-before.json").writeText(kitchen.toString(2))
        try {
            // The selected six recipes include steaming and baking. Borrow equipment only for this fixture.
            val temporary = kitchenBody(kitchen, kitchen.getLong("version")).apply {
                equipment.forEach { put(it, maxOf(getInt(it), 2)) }
            }
            val temporarySaved = request("PUT", kitchenPath, temporary)
            configured = temporarySaved
            File(evidence, "six-kitchen-temporary.json").writeText(temporarySaved.toString(2))
            val f = fixture(6)
            open(f)
            inspectLayout(f, 6)
            shot("08-six-dishes-overview")
            click(hasTestTag("care-person-${f.personKey}"))
            available(hasTestTag("care-related-${f.original}")).assertExists()
            click(hasTestTag("care-dish-${f.original}"))
            available(hasText("过敏“花生” · 配方含花生")).assertExists()
            shot("09-six-dishes-association")
            click(hasTestTag("care-person-${f.secondPersonKey}"))
            available(hasText("禁食 · 已确认无")).assertExists()
            click("查看禁食来源")
            available(hasText("不喜欢 · 未填写（可选）")).assertExists()
            ui.onAllNodes(hasText("不喜欢未填写，需核对", substring = true)).assertCountEquals(0)
            val care = parseCarePreview(get("${f.path}/care"))
            val optional = CareIssue(null, "optional", "可选偏好", "DISLIKE", "VERIFY", "INFO", "MISSING", "", "")
            val uncertain = optional.copy(source = "ALLERGY", status = "UNRESOLVED", restriction = "待说明")
            assertEquals(listOf(uncertain), careRelevantIssues(listOf(optional, uncertain)))
            assertTrue(careRelevantIssues(care.issues).any { it.status == "CONFLICT" && it.recipeId == f.original })
            shot("10-optional-preference-source")
            assertEquals(6, get(f.path).list("items").size)
            assertTrue(get("/meals/${f.mealId}").list("items").isEmpty())
            File(evidence, "six-dishes-receipt.json").writeText(JSONObject().put("mealId", f.mealId)
                .put("session", get(f.path)).put("care", get("${f.path}/care")).put("formalMeal", get("/meals/${f.mealId}")).toString(2))
        } catch (error: Throwable) { failure("six", error); throw error }
        finally {
            configured?.let { temporary ->
                // A concurrent edit must fail version checking rather than silently being overwritten.
                val restored = request("PUT", kitchenPath, kitchenBody(kitchen, temporary.getLong("version")))
                File(evidence, "six-kitchen-restored.json").writeText(restored.toString(2))
                equipment.forEach { assertEquals("Restore kitchen $it", kitchen.getInt(it), restored.getInt(it)) }
                assertEquals(kitchen.str("name"), restored.str("name"))
                assertEquals(kitchen.str("notes"), restored.str("notes"))
            }
        }
    }
    private fun inspectLayout(f: Fixture, count: Int) {
        val items = get(f.path).list("items")
        val density = inst.targetContext.resources.displayMetrics.density
        val table = ui.onNodeWithTag("care-table-surface").fetchSemanticsNode()
        val tableBounds = Rect(table.positionInRoot, Size(table.size.width.toFloat(), table.size.height.toFloat()))
        val arts = items.map { item ->
            val node = ui.onNodeWithTag("care-dish-art-${item.optLong("recipeId")}", useUnmergedTree = true).fetchSemanticsNode()
            Rect(node.positionInRoot, Size(node.size.width.toFloat(), node.size.height.toFloat()))
        }
        arts.forEach { assertTrue("Dish illustration should fill its card", it.width / density >= if (count == 2) 130f else 90f) }
        val middle = arts.map { it.center.y }.average().toFloat()
        assertTrue("Dish group remains around the centre of the tabletop", kotlin.math.abs(middle - tableBounds.center.y) / density < 55f)
        arts.forEachIndexed { i, a -> arts.drop(i + 1).forEach { b -> assertFalse("Dish art must not overlap", a.overlaps(b)) } }
        File(evidence, "$count-layout-bounds.json").writeText(JSONObject().put("table", tableBounds.toString())
            .put("dishArt", JSONArray(arts.map { it.toString() })).put("density", density).toString(2))
    }
    private fun available(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(matcher).onLast()
    }
    private fun click(matcher: SemanticsMatcher) {
        val node = available(matcher and hasClickAction() and isEnabled())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }
    private fun click(text: String) = click(hasText(text))
    private fun await(condition: () -> Boolean) { ui.waitUntil(35_000) { condition() }; ui.waitForIdle() }
    private fun shot(name: String) {
        ui.waitForIdle(); Thread.sleep(300)
        File(evidence, "$name.png").outputStream().use { checkNotNull(inst.uiAutomation.takeScreenshot()).compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun failure(label: String, error: Throwable) {
        File(evidence, "$label-failure.txt").writeText(error.stackTraceToString() + "\n" + runCatching { ui.onRoot().printToString() }.getOrDefault(""))
        runCatching { shot("$label-failure") }
    }
}
