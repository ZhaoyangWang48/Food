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
class FarmhouseStageTwoTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrumentation.targetContext.getExternalFilesDir(null), "farmhouse-stage2").apply { mkdirs() }
    private val repository = FoodRepository()

    private fun isolated() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("farmhouseStage2") == "true")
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
        ui.waitForIdle()
        Thread.sleep(250)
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
        val suffix = System.currentTimeMillis().toString().takeLast(8)
        val title = "阶段二单人做饭演练-$suffix"
        val people = listOf(profile("阿禾-$suffix"), profile("小满-$suffix"))
        click("新建聚餐")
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
        available(hasText("全部聚餐") and hasClickAction()).assertIsDisplayed()
        val id = runBlocking { LocalApi.arrayRequest("/meals").objects() }.single { it.str("title") == title }.getLong("id")
        assertEquals(2, meal(id).list("participants").size)

        if (ui.onAllNodes(hasText("更多本餐操作")).fetchSemanticsNodes().isNotEmpty()) click("更多本餐操作")
        click("AI 辅助填写")
        available(hasText("生成建议")).assertExists()
        screenshot("00-ai-assistance")
        description("返回")
        click("继续定菜单")
        await { session(id).str("recipeScope") == "FEATURED" }
        click("继续：本餐条件")
        click("继续：挑主菜")
        click("更多选菜设置")
        click("全部")
        await { session(id).str("recipeScope") == "ALL" }
        screenshot("01-full-scope")
        click("精选")
        await { session(id).str("recipeScope") == "FEATURED" }

        val dishes = listOf("番茄炒蛋", "黄瓜拌木耳", "白米饭")
        dishes.forEachIndexed { index, name ->
            fill("搜索菜名", name)
            description("$name，加入")
            await { session(id).list("items").size == index + 1 }
        }
        val selected = session(id).list("items")
        assertTrue(selected.all { it.optBoolean("locked") })
        assertTrue(meal(id).list("items").isEmpty())

        description("返回")
        click("继续定菜单")
        await { session(id).list("items").map { it.str("name") }.toSet() == dishes.toSet() }
        click("生成菜单初案")
        click("让助手帮我调整")
        val draft = session(id)
        click("精简一道")
        available(hasTestTag("menu-apply-adjustment") and isEnabled()).assertIsDisplayed()
        screenshot("02-adjustment-preview")
        assertEquals(draft.getLong("version"), session(id).getLong("version"))
        assertTrue(meal(id).list("items").isEmpty())
        tag("menu-apply-adjustment")
        await { session(id).getLong("version") > draft.getLong("version") }
        assertEquals(dishes.toSet(), session(id).list("items").filter { it.optBoolean("locked") }.map { it.str("name") }.toSet())
        assertTrue(meal(id).list("items").isEmpty())
        click("回顾整份菜单")
        screenshot("03-menu-review")
        click("采用菜单，进入采购")
        available(hasText("采购清单")).assertIsDisplayed()
        await { meal(id).list("items").isNotEmpty() }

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
        click("选择安排")
        click("省时优先")
        tag("schedule-generate")
        tag("schedule-adopt")
        screenshot("06-schedule-adoption")
        click("确认采用")
        await { plan(id).state == "ACTIVE" && plan(id).mode == "SPEED" }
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
        assertTrue(history.list("menu").size >= 3)
        assertTrue(history.list("menu").all { it.optInt("recipeVersion") > 0 })
        assertTrue(history.list("purchases").isNotEmpty())
        assertTrue(history.list("cooking").isNotEmpty())
        assertTrue(history.list("cooking").all { it.str("state") == "COMPLETED" && it.str("completedAt").isNotBlank() })
        click("本餐反馈")
        click("请选择")
        click("番茄炒蛋")
        fill("备注", "演练后记录")
        click("照片与营养")
        available(hasText("保存修改？")).assertExists()
        click("继续编辑")
        available(hasContentDescription("备注") and hasText("演练后记录")).assertExists()
        click("保存菜品反馈")
        await { api("/history/$id").list("dishFeedback").any { it.str("notes") == "演练后记录" } }
        click("照片与营养")
        available(hasText("照片功能暂不可用")).assertExists()
        screenshot("11-photos-unavailable")
        File(evidence, "receipt.json").writeText(JSONObject().put("mealId", id).put("title", checkpoint.getString("title"))
            .put("purchases", checkpoint.getInt("purchases")).put("restoredWaits", runningWaits(restored))
            .put("finishedTasks", history.list("cooking").size).put("completionOperations", operations)
            .put("note", "隔离库使用真实配方与排程。采购、到时检查及烹调完成由自动化模拟人员确认。").toString(2))
    }

    private fun runningWaits(snapshot: ScheduleData) = JSONArray(snapshot.tasks.filter { !it.active && it.state == "RUNNING" }
        .sortedBy { it.id }.map { JSONObject().put("id", it.id).put("startedAt", it.startedAt).put("version", it.version) })
}
