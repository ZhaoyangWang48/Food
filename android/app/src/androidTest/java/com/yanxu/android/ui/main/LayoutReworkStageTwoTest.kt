package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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

@RunWith(AndroidJUnit4::class)
class LayoutReworkStageTwoTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrumentation.targetContext.getExternalFilesDir(null), "layout-rework-stage2").apply { mkdirs() }
    private val repository = FoodRepository()

    private fun isolated() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage2") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, ApiEndpoint.restBaseUrl)
    }

    private fun available(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        try {
            ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: Throwable) {
            runCatching { File(evidence, "failure.txt").writeText("$matcher\n" + ui.onRoot().printToString()) }
            runCatching { screenshot("failure") }
            throw failure
        }
        return ui.onAllNodes(matcher).onLast()
    }

    private fun click(matcher: SemanticsMatcher) {
        val node = available(matcher and hasClickAction() and isEnabled())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }

    private fun click(text: String) = click(hasText(text))
    private fun tag(value: String) = click(hasTestTag(value))
    private fun description(value: String) = click(hasContentDescription(value))
    private fun fill(label: String, value: String) {
        val node = available(hasContentDescription(label) and hasSetTextAction())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performTextReplacement(value)
        Espresso.closeSoftKeyboard()
    }

    private fun screenshot(name: String) {
        ui.waitUntil(30_000) {
            ui.onAllNodes(hasText("正在提交",substring=true)).fetchSemanticsNodes().isEmpty()
        }
        ui.waitForIdle()
        Thread.sleep(600)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(evidence, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun api(path: String) = runBlocking { LocalApi.objectRequest("GET", path) }
    private fun meal(id: Long) = api("/meals/$id")
    private fun plan(id: Long) = runBlocking { repository.schedule(id) }
    private fun shopping(id: Long) = runBlocking { repository.shopping(id) }
    private fun session(id: Long) = api("/meals/$id/menu-sessions/latest")
    private fun await(condition: () -> Boolean) {
        ui.waitUntil(35_000) {
            try {
                condition()
            } catch (e: ApiException) {
                if (e.status == 404) false else throw e
            }
        }
        ui.waitForIdle()
    }

    private fun profile(name: String): Long = runBlocking {
        LocalApi.objectRequest("POST", "/profiles", JSONObject().put("displayName", name)
            .put("ageGroup", "成人").put("gender", "UNSPECIFIED").put("avatarMode", "AUTO")).getLong("id")
    }

    @Test
    fun createThroughRunningWait() {
        isolated()
        available(hasText("我的") and hasClickAction())
        val suffix = System.currentTimeMillis().toString().takeLast(8)
        val title = "二期家宴·$suffix"
        // Use a published ingredient and require more than is currently in this isolated pantry.
        val purchaseDish = "整改二期拼盘-$suffix"
        runBlocking {
            val ingredient = LocalApi.arrayRequest("/ingredients").objects().first { it.str("name") == "番茄" }
            val ingredientId = ingredient.getLong("id")
            val stock = LocalApi.arrayRequest("/inventory").objects().firstOrNull { it.getLong("ingredientId") == ingredientId }
                ?.str("quantity")?.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO
            val part = JSONObject().put("ingredientId", ingredientId).put("displayName", ingredient.str("name"))
                .put("quantity", stock + java.math.BigDecimal(120)).put("unit", ingredient.str("baseUnit"))
            val steps=JSONArray(listOf(
                JSONObject().put("stepOrder",1).put("shortTitle","核对并准备").put("instructionText","核对演练食材后准备拼盘").put("durationSeconds",60).put("activeCook",true).put("dependsOnOrders",JSONArray()),
                JSONObject().put("stepOrder",2).put("shortTitle","等待后检查").put("instructionText","等待后检查拼盘状态").put("completionCriteria","确认已经准备完成").put("reminderNote","到时检查拼盘状态").put("durationSeconds",60).put("activeCook",false).put("dependsOnOrders",JSONArray(listOf(1)))))
            val recipe=LocalApi.objectRequest("POST","/recipes",JSONObject().put("name",purchaseDish).put("servings",2).put("ingredients",JSONArray(listOf(part))).put("steps",steps))
            LocalApi.objectRequest("POST","/recipes/${recipe.getLong("id")}/publish")
        }
        val people = listOf(profile("阿禾"), profile("小满"))
        val newMeal = hasText("新建聚餐") and hasClickAction()
        val more = hasText("更多本餐操作") and hasClickAction()
        available(newMeal or more)
        if (ui.onAllNodes(newMeal).fetchSemanticsNodes().isEmpty()) click(more)
        click(newMeal)
        tag("meal-occasion-duo")
        click("时间、预算与菜数")
        fill("聚餐名称（可选）", title)
        click("应用安排")
        click("调整人员")
        for (id in people) {
            val matcher = hasTestTag("people-profile-$id")
            ui.onNodeWithTag("meal-people-grid").performScrollToNode(matcher)
            click(matcher)
        }
        tag("people-confirm")
        tag("meal-submit")
        val setup = hasText("先布置厨房") and hasClickAction()
        val addDish = hasText("加一道菜") and hasClickAction()
        available(setup or addDish)
        if (ui.onAllNodes(setup).fetchSemanticsNodes().isNotEmpty()) {
            click(setup)
            click("保存厨房")
            await { runBlocking { LocalApi.arrayRequest("/kitchens").length() == 1 } }
            available(hasText("厨房配置已保存")).assertIsDisplayed()
            description("返回")
            val sync = hasText("同步本餐最新条件") and hasClickAction()
            available(sync or addDish)
            if (ui.onAllNodes(sync).fetchSemanticsNodes().isNotEmpty()) click(sync)
        }
        available(hasText("加一道菜") and isEnabled())
        val id = runBlocking { LocalApi.arrayRequest("/meals").objects() }.single { it.str("title") == title }.getLong("id")
        assertEquals(2, meal(id).list("participants").size)
        await { session(id).str("stage") == "REFINE" }
        assertTrue(meal(id).list("items").isEmpty())
        click("加一道菜")
        click("全部")
        await { session(id).str("recipeScope")=="ALL" }
        fill("搜索菜名",purchaseDish)
        description("$purchaseDish，加入")
        await { session(id).list("items").any { it.str("name")==purchaseDish } }
        if (session(id).list("items").size < 2) {
            click("加一道菜")
            fill("搜索菜名", "白米饭")
            description("白米饭，加入")
            await { session(id).list("items").size >= 2 }
        }
        screenshot("01-menu-draft")
        val beforePreviews=session(id).getLong("version")
        click("调整搭配")
        listOf("便宜些","少炒锅","补蔬菜","不辣","精简一道","清淡一点").forEachIndexed { index, option ->
            click(option)
            available(hasTestTag("menu-apply-adjustment") and isEnabled())
            screenshot("02-adjustment-${index+1}")
            assertEquals(beforePreviews,session(id).getLong("version"))
            assertTrue(meal(id).list("items").isEmpty())
            click("取消")
        }
        description("返回")
        description("返回")
        screenshot("00-home")
        click("更多本餐操作")
        click("AI 辅助填写")
        available(hasText("生成建议")).assertExists()
        screenshot("00-ai-assistance")
        description("返回")
        click("继续定菜单")
        available(hasText("就做这一桌") and isEnabled())
        click("就做这一桌")
        await { session(id).str("stage") == "REVIEW" }
        screenshot("03-menu-review")
        click("确认菜单，去采购")
        available(hasText("采购清单"))
        await { meal(id).list("items").isNotEmpty() }
        available(hasTestTag("shopping-edit-${shopping(id).lines.first().id}"))
        screenshot("04-shopping")
        click("复制清单")
        available(hasText("已复制")).assertIsDisplayed()

        val first = shopping(id).lines.first()
        tag("shopping-edit-${first.id}")
        val priceLabel = "实付单价（元/${first.unit}，可不填）"
        fill(priceLabel, "2.50")
        screenshot("04-purchase-draft")
        description("收起购买信息")
        tag("shopping-edit-${first.id}")
        available(hasContentDescription(priceLabel) and hasText("2.50")).assertExists()
        tag("shopping-save-${first.id}")
        await { shopping(id).purchasedLines.any { it.id == first.id && it.actualPrice?.toBigDecimal()?.compareTo("2.50".toBigDecimal()) == 0 } }
        tag("shopping-tab-purchased")
        tag("shopping-edit-${first.id}")
        fill(priceLabel, "3.25")
        tag("shopping-save-${first.id}")
        await { shopping(id).purchasedLines.any { it.id == first.id && it.actualPrice?.toBigDecimal()?.compareTo("3.25".toBigDecimal()) == 0 } }
        tag("shopping-edit-${first.id}")
        click("撤销购买")
        await { shopping(id).lines.any { it.id == first.id } && shopping(id).purchasedLines.none { it.id == first.id } }

        tag("shopping-tab-pending")
        var purchases = 0
        while (true) {
            val line = shopping(id).lines.firstOrNull() ?: break
            assertTrue("Purchase loop exceeded the expected list", purchases++ < 40)
            val purchase = "${line.name}，买到了，立即入库"
            val before = if (purchases == 1) meal(id).getLong("version") else null
            if (purchases == 1) {
                val node = available(hasContentDescription(purchase) and hasClickAction() and isEnabled())
                if (!node.isDisplayed()) node.performScrollTo()
                val invoke = checkNotNull(node.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
                ui.runOnUiThread { invoke(); invoke() }
            } else description(purchase)
            await { shopping(id).lines.none { it.id == line.id } }
            if (purchases == 1) {
                val recorded = shopping(id).purchasedLines.single { it.id == line.id }
                assertEquals(checkNotNull(before) + 1, meal(id).getLong("version"))
                assertEquals(0, line.suggestedPurchaseQuantity.toBigDecimal().compareTo(checkNotNull(recorded.bought).toBigDecimal()))
            }
        }
        await { meal(id).str("status") == "READY" }
        tag("shopping-tab-purchased")
        screenshot("05-purchased")
        tag("shopping-plan")
        val strategy = hasText("省时优先") and hasClickAction()
        val openStrategies = hasText("选择安排") and hasClickAction()
        available(strategy or openStrategies)
        if (ui.onAllNodes(strategy).fetchSemanticsNodes().isEmpty()) click("选择安排")
        click("省时优先")
        click("选好")
        tag("schedule-generate")
        await { plan(id).state == "ACTIVE" && plan(id).mode == "SPEED" }
        screenshot("06-schedule-summary")
        click("本餐完整计划")
        screenshot("07-full-plan")
        description("返回")
        click("进入做饭空间")
        tag("cook-start")
        await { meal(id).str("status") == "COOKING" }

        var steps = 0
        while (true) {
            val snapshot = plan(id)
            if (runningWaits(snapshot).length() > 0) break
            val action = checkNotNull(snapshot.currentAction) { "No executable step before a waiting task" }
            assertTrue(action.canExecute)
            assertTrue("Could not reach a real wait step", steps++ < 40)
            tag("cook-current-${action.task.id}")
            await { plan(id).tasks.first { it.id == action.task.id }.version != action.task.version }
        }
        val waiting = plan(id)
        screenshot("08-live-wait")
        File(evidence, "checkpoint.json").writeText(JSONObject().put("mealId", id).put("title", title)
            .put("purchases", purchases).put("activePlanId", waiting.planId).put("waits", runningWaits(waiting)).toString(2))
    }

    @Test
    fun resumeWaitingAndFinishHistory() {
        isolated()
        available(hasText("我的") and hasClickAction())
        val checkpoint = JSONObject(File(evidence, "checkpoint.json").readText())
        val id = checkpoint.getLong("mealId")
        assertEquals("COOKING", meal(id).str("status"))
        click("进入做饭空间")
        val restored = plan(id)
        assertEquals(checkpoint.getLong("activePlanId"), restored.planId)
        assertEquals(checkpoint.getJSONArray("waits").toString(), runningWaits(restored).toString())
        if (restored.parallelWaiting.isNotEmpty()) available(hasTestTag("cook-parallel-wait")).assertExists()
        else available(hasTestTag("cook-current-${checkNotNull(restored.currentAction).task.id}")).assertExists()
        screenshot("09-wait-restored")

        var operations = 0
        while (meal(id).str("status") != "COMPLETED") {
            val snapshot = plan(id)
            val current = snapshot.currentAction?.takeIf { it.canExecute }
            val parallel = snapshot.parallelWaiting.firstOrNull { it.canExecute }
            val task = checkNotNull(current?.task ?: parallel?.task) { "No executable step during cooking" }
            assertTrue("Completion loop exceeded the expected steps", operations++ < 120)
            tag(if (current != null) "cook-current-${task.id}" else "cook-wait-${task.id}")
            await { meal(id).str("status") == "COMPLETED" || plan(id).tasks.any { it.id == task.id && it.version != task.version } }
        }
        click("查看餐后记录")
        available(hasTestTag("history-meal-$id")).assertExists()
        screenshot("10-history")
        val history = api("/history/$id")
        assertEquals(checkpoint.getString("title"), history.getJSONObject("meal").str("title"))
        assertTrue(history.list("menu").size >= 2)
        assertTrue(history.list("menu").all { it.optInt("recipeVersion") > 0 })
        assertTrue(history.list("purchases").isNotEmpty())
        assertTrue(history.list("cooking").isNotEmpty())
        assertTrue(history.list("cooking").all { it.str("state") == "COMPLETED" && it.str("completedAt").isNotBlank() })
        click("本餐反馈")
        fill("备注", "演练后记录")
        click("照片与营养")
        available(hasText("保存修改？")).assertExists()
        click("继续编辑")
        available(hasContentDescription("备注") and hasText("演练后记录")).assertExists()
        click("保存菜品反馈")
        await { api("/history/$id").list("dishFeedback").any { it.str("notes") == "演练后记录" } }
        screenshot("10-feedback")
        click("照片与营养")
        available(hasText("从相册选择") and isEnabled()).assertExists()
        screenshot("11-photos-available")
        File(evidence, "receipt.json").writeText(JSONObject().put("mealId", id).put("title", checkpoint.getString("title"))
            .put("purchases", checkpoint.getInt("purchases")).put("restoredWaits", runningWaits(restored))
            .put("finishedTasks", history.list("cooking").size).put("completionOperations", operations)
            .put("note", "隔离库使用真实配方与排程。采购、到时检查及烹调完成由自动化模拟人员确认。").toString(2))
    }

    private fun runningWaits(snapshot: ScheduleData) = JSONArray(snapshot.tasks.filter { !it.active && it.state == "RUNNING" }
        .sortedBy { it.id }.map { JSONObject().put("id", it.id).put("startedAt", it.startedAt).put("version", it.version) })
}
