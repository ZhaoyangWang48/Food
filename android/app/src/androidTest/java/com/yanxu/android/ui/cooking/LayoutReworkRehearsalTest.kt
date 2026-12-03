package com.yanxu.android.ui.cooking

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LayoutReworkRehearsalTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val repository = FoodRepository()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrument.targetContext.getExternalFilesDir(null), "layout-rework-stage1-rehearsal").apply { mkdirs() }

    @Test
    fun proposalPlaybackRestoresAndLeavesCookingUntouched() {
        isolate()
        val catalog = runBlocking { LocalApi.arrayRequest("/recipes?scope=FEATURED").objects() }
        val recipes = listOf("番茄炒蛋", "白米饭").map { name -> catalog.first { it.str("name") == name } }
        val meal = prepare(recipes, "两道家常菜")
        selectMeal(meal)
        click("安排做饭")
        click(hasTestTag("schedule-generate"))
        available(hasTestTag("schedule-adopt") and isEnabled())
        val before = facts(meal, recipes)
        click("开饭彩排")
        available(hasTestTag("rehearsal-kitchen"))
        available(hasText("排程提案"))
        available(hasText("2 道菜 · 约 ", substring = true))
        assertEquals("00:00", position().substringBefore(" / "))
        ui.onAllNodes(hasText("操作中") or hasText("等待中")).assertCountEquals(0)
        screenshot("rehearsal-proposal-initial")

        ui.mainClock.autoAdvance = false
        try {
            val controlsBefore = available(hasTestTag("rehearsal-play")).fetchSemanticsNode().boundsInRoot
            click("播放")
            ui.mainClock.advanceTimeBy(3200)
            available(hasTestTag("rehearsal-playback-time") and hasText("播放中", substring = true))
            assertFalse(position().startsWith("00:00 /"))
            click("暂停")
            ui.mainClock.advanceTimeByFrame()
            val stopped = position()
            val controlsAfter = available(hasTestTag("rehearsal-play")).fetchSemanticsNode().boundsInRoot
            assertEquals("暂停时主操作不应移动", controlsBefore, controlsAfter)
            ui.mainClock.advanceTimeBy(1500)
            assertEquals(stopped, position())
        } finally {
            ui.mainClock.autoAdvance = true
        }

        val slider = available(hasTestTag("rehearsal-slider") and isEnabled())
        if (!slider.isDisplayed()) slider.performScrollTo()
        slider.performTouchInput {
            swipe(Offset(width * .10f, height * .5f), Offset(width * .65f, height * .5f), 450)
        }
        val dragged = position()
        assertFalse(dragged.startsWith("00:00 /"))
        assertNotEquals(dragged.substringBefore(" / "), dragged.substringAfter(" / "))
        click(hasContentDescription("下一节点"))
        val next = position()
        assertNotEquals(dragged, next)
        click(hasContentDescription("上一节点"))
        val previous = position()
        assertNotEquals(next, previous)
        screenshot("rehearsal-proposal-paused")
        back()
        // Wait for the saved proposal to reload before reading the expansion state after navigation.
        available(hasText("排程计划")).assertIsDisplayed()
        available(hasTestTag("schedule-adopt") and isEnabled())
        click("开饭彩排")
        available(hasText("已恢复上次位置，当前暂停"))
        assertEquals(previous, position())

        ui.mainClock.autoAdvance = false
        try {
            click("从头重播")
            ui.mainClock.advanceTimeBy(1500)
            assertTrue(position().substringBefore(" / ") < previous.substringBefore(" / "))
            click("暂停")
            ui.mainClock.advanceTimeByFrame()
        } finally {
            ui.mainClock.autoAdvance = true
        }
        assertEquals(before, facts(meal, recipes))
        File(evidence, "proposal-receipt.txt").writeText("meal=$meal\npaused=$previous\nreadOnly=true\n")
    }

    @Test
    fun adoptedPlanRendersUnmappedActionAndMissingDishAsset() {
        isolate()
        val recipe = customRecipe()
        assertTrue(recipe.isNull("assetKey"))
        val recipes = listOf(recipe)
        val meal = prepare(recipes, "自定义三步骤")
        val plan = runBlocking {
            val proposed = repository.propose(repository.meal(meal), "SIMPLE")
            repository.adopt(proposed)
            repository.rehearsal(meal, checkNotNull(proposed.planId))
        }
        val before = facts(meal, recipes)
        selectMeal(meal)
        click("进入做饭空间")
        click("查看完整计划")
        click("开饭彩排")
        available(hasText("正式计划"))
        available(hasText("1 道菜 · 约 ", substring = true))
        available(hasTestTag("rehearsal-kitchen"))
        val unknown = plan.tasks.single { it.title == "核对风味层次" }
        val missingDish = plan.dishes.single()
        progress(.2f)
        available(hasTestTag("rehearsal-action-fallback-${unknown.id}"), unmerged = true)
        click(hasTestTag("rehearsal-step-${unknown.id}"))
        available(hasText("前置步骤"))
        screenshot("rehearsal-adopted-fallback")
        click("关闭详情")
        progress(1f)
        available(hasTestTag("rehearsal-dish-art-fallback-${missingDish.id}"), unmerged = true)
        available(hasText("已完成 1 / 1"))
        screenshot("rehearsal-adopted-served")
        assertEquals(before, facts(meal, recipes))
        File(evidence, "adopted-receipt.txt").writeText("meal=$meal\nplan=${plan.planId}\nunknownTask=${unknown.id}\nmissingAssetMenuItem=${missingDish.id}\nreadOnly=true\n")
    }

    @Test
    fun sixDishPlanShowsRealParallelEquipmentWaitingAndAllServedDishes() {
        isolate()
        val catalog = runBlocking { LocalApi.arrayRequest("/recipes?scope=FEATURED").objects() }
        val kitchen = runBlocking { LocalApi.arrayRequest("/kitchens").objects().first() }
        listOf("stoveBurners", "woks", "steamers", "riceCookers").forEach { resource ->
            assertTrue("六菜夹具需要现有厨房具备 $resource", kitchen.optInt(resource) > 0)
        }
        // The default kitchen intentionally has no oven; choose a real featured dish it can cook.
        val sixthDish = if (kitchen.optInt("ovens") > 0) "烤南瓜" else "宫保鸡丁"
        val recipes = listOf("番茄炒蛋", "清蒸鲈鱼", "冬瓜排骨汤", "黄瓜拌木耳", sixthDish, "白米饭")
            .map { name -> catalog.first { it.str("name") == name } }
        val meal = prepare(recipes, "六菜厨房")
        val plan = runBlocking {
            val proposed = repository.propose(repository.meal(meal), "SIMPLE")
            File(evidence, "six-plan-build.txt").writeText("meal=$meal\nplan=${proposed.planId}\nsolver=${proposed.solver}\nkitchen=$kitchen\n")
            assertTrue("六菜排程必须可行，实际为 ${proposed.solver}", proposed.solver in setOf("OPTIMAL", "FEASIBLE"))
            repository.adopt(proposed)
            repository.rehearsal(meal, checkNotNull(proposed.planId))
        }
        val timeline = RehearsalTimeline(plan)
        // Pick an actual overlap from this plan, not a hard-coded recipe step or a sample timestamp.
        val overlap = timeline.nodes.asSequence().filter { it > 0 && it < timeline.finishMs }
            .map { it to timeline.frameAt(it) }
            .filter { (_, frame) ->
                frame.waiting.isNotEmpty() && frame.occupied.flatMap { it.slots.values }
                    .filter { it in timeline.stations }.distinct().size >= 2
            }.maxByOrNull { (_, frame) -> frame.occupied.size }
        assertNotNull("六菜真实计划应包含多设备占用与等待重叠", overlap)
        val (positionMs, frame) = checkNotNull(overlap)
        val before = facts(meal, recipes)
        selectMeal(meal)
        click("进入做饭空间")
        click("查看完整计划")
        click("开饭彩排")
        available(hasText("正式计划"))
        available(hasText("6 道菜 · 约 ", substring = true))
        available(hasTestTag("rehearsal-kitchen"))
        ui.onAllNodes(hasText("操作中") or hasText("等待中")).assertCountEquals(0)
        assertMainComposition("six-initial")
        screenshot("rehearsal-six-initial")

        // Aim just inside the interval so float slider rounding cannot land on the preceding node.
        progress((positionMs + 1L).toFloat() / timeline.finishMs)
        available(hasTestTag("rehearsal-playback-time") and hasText("已暂停", substring = true))
        val occupied = frame.occupied.flatMap { it.slots.values }.filter { it in timeline.stations }.distinct()
        occupied.forEach { slot ->
            val station = showStation(slot, timeline.stations.size)
            assertTrue("真实占用的 ${slot.resource}/${slot.number} 不能显示为空闲",
                station.fetchSemanticsNode().config[SemanticsProperties.Text].none { it.text == "空闲" })
        }
        screenshot("rehearsal-six-parallel-wait")

        val waiting = frame.waiting.first()
        click(hasTestTag("rehearsal-dish-${waiting.dishId}"))
        click("${waiting.order}. ${waiting.title}")
        available(hasText("这一步怎么衔接"))
        available(hasText("前置步骤"))
        available(hasText("下一步"))
        screenshot("rehearsal-six-waiting-dependencies")
        click("关闭详情")

        progress(1f)
        available(hasText("已完成 6 / 6"))
        available(hasTestTag("rehearsal-playback-time") and hasText("彩排完成", substring = true))
        screenshot("rehearsal-six-served-first")
        // Every real menu-item remains reachable in the same serving counter, including the final dish.
        plan.dishes.forEach { dish ->
            val node = available(hasTestTag("rehearsal-dish-${dish.id}"))
            node.performScrollTo()
            node.assertIsDisplayed()
            node.assert(hasText(timeline.dishLabel(dish.id)))
        }
        screenshot("rehearsal-six-served-last")
        assertEquals(before, facts(meal, recipes))
        File(evidence, "six-dish-receipt.txt").writeText(
            "meal=$meal\nplan=${plan.planId}\ndishes=${plan.dishes.map { it.id }}\n" +
                "parallelAtMs=$positionMs\noccupied=$occupied\nwaiting=${frame.waiting.map { it.id }}\nreadOnly=true\n",
        )
    }

    @Test
    fun adaptivePlaybackFinishesWithoutChangingCooking() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage3") == "true")
        isolate()
        val recipes = runBlocking { LocalApi.arrayRequest("/recipes?scope=FEATURED").objects() }
            .filter { it.str("name") in listOf("番茄炒蛋", "白米饭") }
        assertEquals(2, recipes.size)
        val meal = prepare(recipes, "完整播放")
        val plan = runBlocking {
            val proposed = repository.propose(repository.meal(meal), "SIMPLE")
            repository.adopt(proposed)
            repository.rehearsal(meal, checkNotNull(proposed.planId))
        }
        val before = facts(meal, recipes)
        selectMeal(meal)
        click("进入做饭空间")
        click("查看完整计划")
        click("开饭彩排")
        available(hasTestTag("rehearsal-kitchen"))
        ui.onAllNodes(hasText("操作中") or hasText("等待中")).assertCountEquals(0)
        assertMainComposition("final-playback-initial")
        screenshot("final-playback-initial")
        val startedAt = android.os.SystemClock.elapsedRealtime()
        ui.mainClock.autoAdvance = false
        try {
            click("播放")
            // Keep the visible emulator playback at real-time pace; no seeking to the end.
            val durationSeconds = (RehearsalTimeline(plan).playbackDurationMs / 1000).toInt()
            repeat(durationSeconds + 2) { second ->
                Thread.sleep(1000)
                ui.mainClock.advanceTimeBy(1000)
                if (second == durationSeconds / 2) screenshot("final-playback-middle")
            }
        } finally { ui.mainClock.autoAdvance = true }
        available(hasTestTag("rehearsal-playback-time") and hasText("彩排完成", substring = true))
        available(hasText("已完成 2 / 2"))
        screenshot("final-playback-completed")
        assertEquals(before, facts(meal, recipes))
        File(evidence, "final-playback-receipt.json").writeText(JSONObject()
            .put("mealId", meal).put("planId", plan.planId).put("playbackDurationMs", RehearsalTimeline(plan).playbackDurationMs)
            .put("wallElapsedMs", android.os.SystemClock.elapsedRealtime() - startedAt)
            .put("seekUsed", false).put("readOnly", true).toString(2))
    }

    private fun showStation(slot: RehearsalSlot, stationCount: Int): SemanticsNodeInteraction {
        val tag = "rehearsal-station-${slot.resource}-${slot.number}"
        // Reset the equipment pager when the previous assertion left it on a later page.
        repeat(stationCount) {
            val previous = ui.onAllNodes(hasContentDescription("厨具上一页") and isEnabled())
            if (previous.fetchSemanticsNodes().isNotEmpty()) previous.onLast().performClick()
        }
        repeat(stationCount) {
            val nodes = ui.onAllNodes(hasTestTag(tag))
            if (nodes.fetchSemanticsNodes().isNotEmpty()) return nodes.onLast().also { it.assertIsDisplayed() }
            click(hasContentDescription("厨具下一页"))
        }
        error("真实排程中的设备未显示：$tag")
    }

    private fun assertMainComposition(name: String) {
        val root = ui.onRoot().getUnclippedBoundsInRoot()
        val scene = available(hasTestTag("rehearsal-kitchen")).getUnclippedBoundsInRoot()
        val control = available(hasTestTag("rehearsal-play")).getUnclippedBoundsInRoot()
        assertTrue("厨房场景应完整位于初始首屏", scene.top >= root.top && scene.bottom <= root.bottom)
        assertTrue("主操作应完整位于初始首屏", control.top >= root.top && control.bottom <= root.bottom)
        assertTrue("主操作不能覆盖厨房", scene.bottom <= control.top)
        File(evidence, "$name-bounds.txt").writeText("root=$root\nkitchen=$scene\nmainAction=$control\n")
    }

    private fun isolate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage1") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, ApiEndpoint.restBaseUrl)
    }

    private fun selectMeal(id: Long) {
        ui.activityRule.scenario.recreate()
        click("全部聚餐")
        click(hasTestTag("meal-card-$id"))
    }

    private fun progress(value: Float) {
        available(hasTestTag("rehearsal-slider") and isEnabled()).performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        ui.waitForIdle()
    }

    private fun position(): String =
        available(hasTestTag("rehearsal-time")).fetchSemanticsNode().config[SemanticsProperties.Text].single().text

    private fun available(matcher: SemanticsMatcher, unmerged: Boolean = false): SemanticsNodeInteraction {
        val matches = ui.onAllNodes(matcher, useUnmergedTree = unmerged)
        try {
            ui.waitUntil(30_000) { matches.fetchSemanticsNodes().isNotEmpty() }
        } catch (error: Throwable) {
            runCatching { File(evidence, "rehearsal-failure.txt").writeText("$matcher\n" + ui.onRoot().printToString()) }
            runCatching { screenshot("rehearsal-failure") }
            throw error
        }
        return matches.onLast()
    }

    private fun click(matcher: SemanticsMatcher) {
        val target = available(matcher and hasClickAction() and isEnabled())
        if (!target.isDisplayed()) target.performScrollTo()
        target.performClick()
    }

    private fun click(text: String) = click(hasText(text))
    private fun back() = click(hasContentDescription("返回"))

    private fun screenshot(name: String) {
        ui.waitForIdle()
        Thread.sleep(250)
        val bitmap = checkNotNull(instrument.uiAutomation.takeScreenshot())
        File(evidence, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun prepare(recipes: List<JSONObject>, case: String): Long = runBlocking {
        val title = "整改一期彩排-$case-${UUID.randomUUID().toString().take(6)}"
        val guests = JSONArray(listOf(JSONObject().put("displayName", "彩排来宾").put("ageGroup", "成人")))
        val meal = LocalApi.objectRequest("POST", "/meals", JSONObject().put("title", title).put("occasion", "朋友聚餐")
            .put("guests", guests).put("restrictionsConfirmed", true).put("targetDishCount", recipes.size))
        val id = meal.getLong("id")
        val items = recipes.map { JSONObject().put("recipeId", it.getLong("id")).put("servings", 2).put("locked", false) }
        LocalApi.objectRequest("PUT", "/meals/$id/menu", JSONObject()
            .put("expectedVersion", meal.getLong("version")).put("items", JSONArray(items)))
        LocalApi.objectRequest("POST", "/meals/$id/confirm")
        repeat(40) {
            val line = repository.shopping(id).lines.firstOrNull()
            if (line == null) {
                assertEquals("READY", repository.meal(id).status)
                return@runBlocking id
            }
            repository.setPurchased(id, line.id, ShoppingPurchaseRules.command(line, ShoppingPurchaseRules.suggested(line), ""))
        }
        error("彩排夹具未完成备料")
    }

    private fun customRecipe(): JSONObject = runBlocking {
        val ingredient = LocalApi.arrayRequest("/ingredients").objects().first { it.str("name") == "鸡蛋" }
        val part = JSONObject().put("ingredientId", ingredient.getLong("id"))
            .put("displayName", ingredient.getString("name")).put("quantity", 1).put("unit", ingredient.getString("baseUnit"))
        val steps = listOf("核对风味层次", "静置检查", "装盘").mapIndexed { index, title ->
            JSONObject().put("stepOrder", index + 1).put("instructionText", "校验流程 · $title")
                .put("shortTitle", title).put("durationSeconds", 30).put("activeCook", index != 1)
                .put("dependsOnOrders", JSONArray(if (index == 0) emptyList<Int>() else listOf(index)))
                .put("reminderNote", if (index == 1) "到时检查" else "")
        }
        val recipe = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", "未配图的彩排菜-${UUID.randomUUID().toString().take(6)}")
            .put("ingredients", JSONArray(listOf(part))).put("steps", JSONArray(steps)).put("servings", 2))
        LocalApi.objectRequest("POST", "/recipes/${recipe.getLong("id")}/publish")
    }

    private data class Facts(val meal: MealData, val plan: String, val tasks: List<List<Any?>>, val inventory: Map<Long, String>)

    private fun facts(id: Long, recipes: List<JSONObject>): Facts = runBlocking {
        val meal = repository.meal(id)
        val schedule = LocalApi.objectRequest("GET", "/meals/$id/schedule")
        val ids = recipes.flatMap { it.list("ingredients") }.map { it.getLong("ingredientId") }.toSet()
        val inventory = LocalApi.arrayRequest("/inventory").objects().filter { it.getLong("ingredientId") in ids }
            .associate { it.getLong("ingredientId") to it.str("quantity") }
        val tasks = schedule.list("tasks").map {
            listOf(it.getLong("id"), it.getString("state"), it.getLong("version"), it.str("actualStartedAt"), it.str("actualCompletedAt"))
        }
        Facts(meal, schedule.str("planId"), tasks, inventory)
    }
}
