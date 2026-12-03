package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.io.File

/** Stage 6: real Spring/MySQL only. No repository doubles or artificial recipe durations. */
class StageSixRealBackendUiTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()
    private lateinit var vm: FoodViewModel
    private val stamp = System.currentTimeMillis().toString().takeLast(8)
    private val title = "stage6-ui-双人晚餐-$stamp"
    private val firstName = "阿宁${stamp.takeLast(4)}"
    private val secondName = "小满${stamp.takeLast(4)}"
    private val evidence get() = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "stage6-real-ui/$stamp").apply { mkdirs() }

    @Before fun setup() {
        Assert.assertTrue("Only isolated port 8084 is authorized", ApiEndpoint.restBaseUrl.contains(":8084/"))
        val app = ui.activity.application as Application
        if (android.os.Build.VERSION.SDK_INT >= 37) InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        app.getSharedPreferences("food-ui", 0).edit().remove("current-meal").commit()
        vm = ViewModelProvider(store, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[FoodViewModel::class.java]
        vm.preferences(reduce = true, touch = false)
    }
    @After fun cleanup() { ui.runOnUiThread { store.clear() } }
    private fun api(path: String): JSONObject = runBlocking { LocalApi.objectRequest("GET", path) }
    private fun saveJson(name: String, value: JSONObject) { File(evidence, "$name.json").writeText(value.toString(2)) }
    private fun ready(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        val lazy = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        if (lazy.fetchSemanticsNodes().isNotEmpty()) lazy[0].performScrollToNode(matcher)
        try { ui.waitUntil(30000) {
            val changes = ui.onAllNodes(hasText("菜单已调整")).fetchSemanticsNodes().isNotEmpty()
            if (changes) {
                val acknowledgement = ui.onAllNodes(hasText("知道了") and hasClickAction())
                if (acknowledgement.fetchSemanticsNodes().isNotEmpty()) acknowledgement.onFirst().performClick()
            }
            ui.onAllNodes(matcher and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        } }
        catch (failure: Throwable) {
            File(evidence, "failure-semantics.txt").writeText("Waiting for: $matcher\n" + ui.onRoot().printToString())
            screenshot("failure-screen")
            throw failure
        }
        val node = ui.onAllNodes(matcher and isEnabled()).onFirst()
        try { node.performScrollTo() } catch (e: AssertionError) {
            if (e.message?.contains("no parent layout with a Scroll") != true) throw e
        }
        return node
    }
    private fun click(text: String) { android.util.Log.i("StageSixUI", "Click: $text"); ready(hasText(text, substring = false)).performClick() }
    private fun description(text: String) { ready(hasContentDescription(text)).performClick() }
    private fun input(label: String, value: String) {
        ready(hasContentDescription(label)).performTextReplacement(value)
        ui.waitForIdle()
        androidx.test.espresso.Espresso.closeSoftKeyboard()
    }
    private fun screenshot(name: String) {
        ui.waitForIdle(); Thread.sleep(250)
        File(evidence, "$name.png").outputStream().use {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
    private fun session(id: Long) = api("/meals/$id/menu-sessions/latest")
    private fun awaitSession(id: Long, predicate: (JSONObject) -> Boolean) {
        ui.waitUntil(30000) { try { predicate(session(id)) } catch (e: ApiException) { if (e.status == 404) false else throw e } }
        ui.waitForIdle()
    }

    @Test fun realDoubleDinnerFromCreateThroughWaitingAndResume() {
        runBlocking {
            val ingredients = LocalApi.arrayRequest("/ingredients").objects()
            val chili = ingredients.first { it.str("name") == "干辣椒" }.getLong("id")
            fun profile(name: String, allergy: String?, banned: String?, disliked: Boolean) = JSONObject()
                .put("displayName", name).put("ageGroup", "成人").put("gender", "UNSPECIFIED").put("avatarMode", "AUTO")
                .put("allergies", JSONArray().apply { allergy?.let { put(it) } })
                .put("dietaryRestrictions", JSONArray().apply { banned?.let { put(it) } })
                .put("dislikedIngredientIds", JSONArray().apply { if (disliked) put(chili) })
                .put("notes", "隔离 UI 演示；操作演练，不代表真实食物已制作")
            LocalApi.objectRequest("POST", "/profiles", profile(firstName, "花生", null, false))
            LocalApi.objectRequest("POST", "/profiles", profile(secondName, null, "猪肉", true))
        }
        ui.setContent { FarmhouseTheme { MainScreen(vm = vm) } }
        ui.waitUntil(30000) { !vm.state.loading }
        screenshot("00-home")
        if (ui.onAllNodes(hasContentDescription("首页快捷入口")).fetchSemanticsNodes().isNotEmpty()) description("首页快捷入口")
        click("新建聚餐")
        input("聚餐名称（可选）", title)
        val defaultOccasion = api("/preferences").str("defaultOccasion").ifBlank { "家庭聚餐" }
        click(if (defaultOccasion in listOf("家庭聚餐", "双人晚餐", "周末家宴", "朋友聚餐", "生日", "春节团圆", "中秋聚餐", "自带菜聚会", "商务宴请")) defaultOccasion else "自定义")
        click("双人晚餐")
        click("下一步")
        ready(hasText("双人晚餐建议 2 人", substring = true)).assertExists()
        screenshot("01-two-person-suggestion")
        click("主动按 2 人调整")
        click("添加档案 · $firstName")
        click("添加档案 · $secondName")
        click("完成选择")
        ready(hasText("实际用餐人员 · 2 人")).assertExists()
        screenshot("02-real-two-people")
        click("下一步"); click("创建聚餐")
        ui.waitUntil(30000) { vm.state.meal?.title == title && !vm.state.submitting }
        val id = vm.state.meal!!.id
        val created = api("/meals/$id")
        saveJson("created-meal", created)
        Assert.assertEquals(2, created.list("participants").size)
        Assert.assertEquals("双人晚餐", created.str("occasion"))
        click("本餐人员")
        // The exact server-backed person is selected; full restrictions stay in the selected card.
        ready(hasContentDescription("$firstName；", substring = true)).performClick()
        ui.onNodeWithTag("dining-selected-person").assertIsDisplayed()
        screenshot("03-allergy-selected")
        ready(hasContentDescription("$secondName；", substring = true)).performClick()
        screenshot("04-dietary-soft-selected")
        description("返回")
        click("选择菜单")
        awaitSession(id) { it.str("recipeScope") == "FEATURED" }
        screenshot("05-default-featured")
        click("全部"); awaitSession(id) { it.str("recipeScope") == "ALL" }
        screenshot("06-full-scope")
        click("精选"); awaitSession(id) { it.str("recipeScope") == "FEATURED" }
        click("继续：本餐条件"); click("继续：挑主菜")
        // A non-featured locked choice remains when returning to FEATURED; remove it explicitly afterwards.
        click("全部"); awaitSession(id) { it.str("recipeScope") == "ALL" }
        input("搜索菜名", "酸辣土豆丝")
        description("酸辣土豆丝，加入")
        awaitSession(id) { it.list("items").any { row -> row.str("name") == "酸辣土豆丝" } }
        val allChoice = session(id).list("items").single()
        Assert.assertTrue(allChoice.optBoolean("locked"))
        click("精选"); awaitSession(id) { it.str("recipeScope") == "FEATURED" }
        Assert.assertEquals(allChoice.getLong("recipeId"), session(id).list("items").single().getLong("recipeId"))
        screenshot("scope-nonfeatured-lock-retained")
        description("酸辣土豆丝，解锁")
        awaitSession(id) { !it.list("items").single().optBoolean("locked") }
        description("酸辣土豆丝，取消")
        awaitSession(id) { it.list("items").isEmpty() }
        val dishes = listOf("番茄炒蛋", "黄瓜拌木耳", "白米饭")
        dishes.forEachIndexed { index, name ->
            input("搜索菜名", name)
            description("$name，加入")
            awaitSession(id) { it.list("items").size == index + 1 }
        }
        input("搜索菜名", "")
        screenshot("07-selected-three")
        click("全部"); awaitSession(id) { it.str("recipeScope") == "ALL" }
        click("精选"); awaitSession(id) { it.str("recipeScope") == "FEATURED" }
        Assert.assertEquals(dishes.toSet(), session(id).list("items").map { it.str("name") }.toSet())
        click("生成菜单初案"); click("回顾整份菜单")
        screenshot("08-menu-review")
        click("采用菜单，进入采购")
        ui.waitUntil(30000) { vm.state.meal?.items?.size == 3 && !vm.state.submitting }
        saveJson("applied-menu-session", session(id))
        screenshot("09-shopping")
        var count = 0
        while (true) {
            val shopping = runBlocking { vm.repository.shopping(id) }
            if (shopping.lines.isEmpty()) break
            Assert.assertTrue("purchase loop must remain bounded", count++ < 35)
            val line = shopping.lines.first()
            description("${line.name}，买到了，立即入库")
            ui.waitUntil(20000) { runBlocking { vm.repository.shopping(id) }.lines.none { it.id == line.id } }
        }
        ui.waitUntil(30000) { vm.state.meal?.status == "READY" }
        click("已购买"); screenshot("10-purchases-persisted"); click("待购买")
        click("食材备齐，制定排程"); click("生成排程提案")
        click("确认采用")
        // The dialog is the later matching confirm button, not the underlying proposal.
        ui.onAllNodes(hasText("确认采用") and hasClickAction()).onLast().performClick()
        ui.waitUntil(30000) { vm.state.schedule?.state == "ACTIVE" && !vm.state.submitting }
        screenshot("11-active-schedule")
        click("进入做饭空间"); click("开始做饭")
        ui.waitUntil(30000) { vm.state.meal?.status == "COOKING" }
        // Explicit operator confirmations simulate prep progress. Never complete a waiting task or rewrite duration.
        var advances = 0
        while (runBlocking { vm.repository.schedule(id) }.parallelWaiting.isEmpty()) {
            val plan = runBlocking { vm.repository.schedule(id) }
            val action = plan.currentAction ?: break
            if (!action.task.active || !action.canExecute) break
            Assert.assertTrue("bounded preparatory progress", advances++ < 15)
            click(if (action.task.state == "RUNNING") "完成并继续" else "开始这一步")
            ui.waitUntil(20000) { runBlocking { vm.repository.schedule(id) }.tasks.first { it.id == action.task.id }.state != action.task.state }
        }
        val waiting = runBlocking { vm.repository.schedule(id) }
        Assert.assertTrue("real passive wait has started", waiting.parallelWaiting.isNotEmpty())
        screenshot("12-cooking-with-real-wait")
        val before = waiting.tasks.map { Triple(it.id, it.state, it.startedAt) }
        click("退出做饭空间")
        screenshot("13-home-after-exit")
        click("进入做饭空间")
        val restored = runBlocking { vm.repository.schedule(id) }
        Assert.assertEquals(before, restored.tasks.map { Triple(it.id, it.state, it.startedAt) })
        screenshot("14-restored-cooking")
        saveJson("final-meal", api("/meals/$id"))
        saveJson("run-receipt", JSONObject().put("mealId", id).put("title", title).put("server", ApiEndpoint.restBaseUrl)
            .put("purchasesViaUi", count).put("simulatedPrepConfirmations", advances)
            .put("waitingTasksNotCompleted", JSONArray(restored.parallelWaiting.map { it.task.id }))
            .put("note", "真实隔离后端；采购及备料为演练确认；等待按真实时长运行，未宣称已完成；退出返回状态相同"))
    }
}
