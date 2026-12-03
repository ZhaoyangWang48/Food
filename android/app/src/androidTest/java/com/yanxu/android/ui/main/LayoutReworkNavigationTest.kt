package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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

/** Opt-in real API navigation evidence. Run completedHistoryNavigation after the full-flow finish test. */
@RunWith(AndroidJUnit4::class)
class LayoutReworkNavigationTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrumentation.targetContext.getExternalFilesDir(null), "layout-rework-navigation").apply { mkdirs() }

    private fun isolated() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage2") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, ApiEndpoint.restBaseUrl)
        assertEquals("Use the normal font scale", 1f, ui.activity.resources.configuration.fontScale, .001f)
        val frame = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            assertEquals("Use the normal portrait viewport", 1080, frame.width)
            assertEquals("Use the normal portrait viewport", 2400, frame.height)
        } finally { frame.recycle() }
    }

    private fun available(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        try {
            ui.waitUntil(30_000) {
                if (ui.onAllNodes(matcher).fetchSemanticsNodes().isEmpty()) {
                    // Lazy content must be brought into composition before matching its text/tag.
                    val lazy = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
                    repeat(lazy.fetchSemanticsNodes().size) { index ->
                        runCatching { lazy[index].performScrollToNode(matcher) }
                    }
                }
                ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
            }
        } catch (failure: Throwable) {
            runCatching { File(evidence, "failure.txt").writeText("$matcher\n" + ui.onRoot().printToString()) }
            runCatching { screenshot("failure") }
            throw failure
        }
        return ui.onAllNodes(matcher).onLast()
    }

    private fun visible(matcher: SemanticsMatcher): SemanticsNodeInteraction = available(matcher).also {
        if (!it.isDisplayed()) it.performScrollTo()
    }
    private fun click(matcher: SemanticsMatcher) = visible(matcher and hasClickAction() and isEnabled()).performClick()
    private fun click(text: String) = click(hasText(text))
    private fun tag(value: String) = click(hasTestTag(value))
    private fun back() = click(hasContentDescription("返回"))
    private fun fill(label: String, value: String) {
        visible(hasContentDescription(label) and hasSetTextAction()).performTextReplacement(value)
        Espresso.closeSoftKeyboard()
    }
    private fun screenshot(name: String) {
        ui.waitUntil(30_000) {
            ui.onAllNodes(hasText("正在提交",substring=true)).fetchSemanticsNodes().isEmpty()
        }
        ui.waitForIdle()
        instrumentation.waitForIdleSync()
        Thread.sleep(600)
        val frame = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        try {
            File(evidence, "$name.png").outputStream().use { assertTrue(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { frame.recycle() }
    }
    private fun api(path: String) = runBlocking { LocalApi.objectRequest("GET", path) }
    private fun createDraft(prefix: String, withMenu: Boolean): JSONObject = runBlocking {
        val title = "$prefix-${UUID.randomUUID().toString().take(6)}"
        val created = LocalApi.objectRequest("POST", "/meals", JSONObject()
            .put("title", title).put("occasion", "双人晚餐")
            .put("serveAt", LocalDate.now().plusDays(1).atTime(18, 30).toString())
            .put("guests", JSONArray(listOf("阿禾", "小满", "阿宁").map {
                JSONObject().put("displayName", it).put("ageGroup", "成人")
            })).put("restrictionsConfirmed", true).put("targetDishCount", 3))
        val id = created.getLong("id")
        if (withMenu) {
            val catalog = LocalApi.arrayRequest("/recipes?scope=FEATURED").objects()
            val items = listOf("番茄炒蛋", "黄瓜拌木耳", "白米饭").map { name ->
                val recipe = catalog.single { it.str("name") == name }
                JSONObject().put("recipeId", recipe.getLong("id")).put("servings", 3).put("locked", false)
            }
            val current = LocalApi.objectRequest("GET", "/meals/$id")
            // The supported direct-menu API saves a real unconfirmed menu and retains DRAFT status.
            LocalApi.objectRequest("PUT", "/meals/$id/menu", JSONObject()
                .put("expectedVersion", current.getLong("version")).put("allowUnlock", false).put("items", JSONArray(items)))
        }
        LocalApi.objectRequest("GET", "/meals/$id").also {
            assertEquals("DRAFT", it.str("status"))
            assertEquals(if (withMenu) 3 else 0, it.list("items").size)
        }
    }

    private fun selectFromHome(id: Long, ended: Boolean, screenshotName: String) {
        ui.activityRule.scenario.recreate()
        click("全部聚餐")
        click(if (ended) "已结束" else "进行中")
        visible(hasTestTag("meal-card-$id")).assertIsDisplayed()
        screenshot(screenshotName)
        tag("meal-card-$id")
        available(hasContentDescription("主导航")).assertIsDisplayed()
    }

    @Test fun draftNavigation() {
        isolated()
        val before = createDraft("整改二期导航草稿", withMenu = true)
        val id = before.getLong("id")
        val title = before.str("title")
        File(evidence, "draft-fixture.json").writeText(before.toString(2))
        selectFromHome(id, ended = false, screenshotName = "01-meal-list-draft")
        available(hasText(title)).assertExists()
        available(hasText("继续定菜单") and hasClickAction()).assertIsDisplayed()
        screenshot("02-home-with-draft-menu")

        click("编辑本餐")
        available(hasText("双人晚餐建议 2 位，当前 3 位")).assertExists()
        visible(hasText("双人晚餐建议 2 位，当前 3 位"))
        screenshot("03-people-suggestion")
        if(ui.onAllNodes(hasText("时间、预算与菜数") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()) click("时间、预算与菜数")
        visible(hasContentDescription("聚餐名称（可选）") and hasSetTextAction())
        screenshot("04-edit-more-arrangements")
        fill("聚餐名称（可选）", "$title·暂改")
        click("应用安排")
        click("调整人员")
        available(hasText("请保留 2 位，已选 3 位")).assertIsDisplayed()
        screenshot("05-people-suggestion-picker")
        click(hasContentDescription("取消选择"))
        tag("meal-people-picker")
        tag("people-add-more")
        tag("people-add-guest")
        fill("称呼", "临时来宾")
        screenshot("06-temporary-guest")
        tag("guest-save")
        tag("people-confirm")
        available(hasText("4 位 · 添加或调整")).assertExists()
        back()
        available(hasText("保存修改？")).assertIsDisplayed()
        screenshot("07-edit-unsaved")
        click("放弃修改")
        available(hasContentDescription("主导航")).assertIsDisplayed()
        val after = api("/meals/$id")
        assertEquals(before.getLong("version"), after.getLong("version"))
        assertEquals(title, after.str("title"))
        assertEquals(before.getJSONArray("participants").toString(), after.getJSONArray("participants").toString())
        assertEquals(before.getJSONArray("items").toString(), after.getJSONArray("items").toString())

        click("我的")
        click("交互设置")
        available(hasText("朗读做饭步骤")).assertExists()
        screenshot("08-interaction-settings")
        back()
        click("帮助与连接")
        screenshot("09-help-entries")
        click("使用帮助与隐私")
        click("如何安排一顿聚餐")
        visible(hasText("确认人员与用餐安排", substring = true))
        screenshot("10-help-expanded")
        back()
        click("图片素材来源")
        available(hasText("菜品图片用于展示摆盘", substring = true)).assertExists()
        screenshot("11-photo-credits")
        File(evidence, "draft-navigation-receipt.json").writeText(JSONObject()
            .put("mealId", id).put("versionUnchangedAfterDiscard", after.getLong("version"))
            .put("participantsAfterDiscard", after.list("participants").size).put("status", after.str("status")).toString(2))
    }

    @Test fun completedHistoryNavigation() {
        isolated()
        val checkpointFile = File(instrumentation.targetContext.getExternalFilesDir(null), "layout-rework-stage2/checkpoint.json")
        assertTrue("Run the stage-two full flow before this test; checkpoint is required", checkpointFile.isFile)
        val checkpoint = JSONObject(checkpointFile.readText())
        val id = checkpoint.getLong("mealId")
        val completed = api("/meals/$id")
        assertEquals("Run resumeWaitingAndFinishHistory before history navigation", "COMPLETED", completed.str("status"))
        val copyTarget = createDraft("整改二期复制目标", withMenu = false)
        selectFromHome(id, ended = true, screenshotName = "12-meal-list-completed")
        available(hasText(completed.str("title"))).assertExists()
        click("查看餐后记录")
        available(hasTestTag("history-meal-$id")).assertIsDisplayed()
        ui.onAllNodes(hasContentDescription("搜索聚餐") and hasSetTextAction()).assertCountEquals(0)
        screenshot("13-current-meal-history")
        back()
        available(hasContentDescription("主导航")).assertIsDisplayed()
        available(hasText("查看餐后记录") and hasClickAction()).assertIsDisplayed()

        click("查看餐后记录")
        available(hasTestTag("history-meal-$id")).assertExists()
        click("本餐反馈")
        visible(hasContentDescription("备注") and hasSetTextAction())
        screenshot("14-dish-feedback")
        click("人员")
        visible(hasText("喜欢") and hasClickAction())
        screenshot("15-person-feedback")
        val feedbackBefore = api("/history/$id").getJSONArray("personFeedback").toString()
        fill("原因（可不填）", "导航检查临时反馈，放弃后不保存")
        back()
        available(hasText("保存修改？")).assertIsDisplayed()
        screenshot("15b-feedback-unsaved-back")
        click("放弃修改")
        available(hasContentDescription("主导航")).assertIsDisplayed()
        assertEquals(feedbackBefore, api("/history/$id").getJSONArray("personFeedback").toString())
        click("查看餐后记录")
        available(hasTestTag("history-meal-$id")).assertExists()
        ui.onAllNodes(hasText("再做这一桌")).assertCountEquals(0)
        back() // The direct history detail must return to the home tab.
        available(hasContentDescription("主导航")).assertIsDisplayed()
        click("更多本餐操作")
        click("历史聚餐")
        fill("搜索聚餐", completed.str("title"))
        available(hasText(completed.str("title")) and hasClickAction()).assertExists()
        screenshot("19-history-list")
        assertTrue(api("/meals/${copyTarget.getLong("id")}").list("items").isEmpty())
        File(evidence, "history-navigation-receipt.json").writeText(JSONObject()
            .put("mealId", id).put("directDetailTag", "history-meal-$id").put("returnedHome", true)
            .put("copyTargetMealId", copyTarget.getLong("id")).put("copyExecuted", false).toString(2))
    }
}
