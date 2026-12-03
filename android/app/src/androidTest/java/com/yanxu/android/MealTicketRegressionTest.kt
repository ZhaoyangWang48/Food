package com.yanxu.android

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import com.yanxu.android.data.*
import com.yanxu.android.ui.records.*
import com.yanxu.android.ui.cooking.CookingSpace
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.theme.FarmhouseTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TestName
import java.io.File
import java.time.Instant
import java.util.UUID

class MealTicketRegressionTest {
    @get:Rule val ui=createEmptyComposeRule()
    @get:Rule val scenarioName = TestName()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val args get()=InstrumentationRegistry.getArguments()
    private var id = -1L
    private val reviewRun get() = args.getString("ticketReviewRun")
    private val reviewFixtures get() = context.getSharedPreferences(ApiEndpoint.scopedName("ticket-test-fixtures"), 0)
    private val evidence get()=File(context.getExternalFilesDir(null),"ticket-regression/${args.getString("case","default")}").apply{mkdirs()}
    private fun get()=runBlocking{LocalApi.objectRequest("GET","/meals/$id/ticket")}
    private fun waitFor(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        val nodes = ui.onAllNodes(matcher)
        ui.waitUntil("出现 $matcher", 30_000) {
            try {
                nodes.fetchSemanticsNodes().isNotEmpty()
            } catch (transition: IllegalStateException) {
                if (transition.message?.startsWith("No compose hierarchies found") == true) false else throw transition
            }
        }
        return nodes.onLast()
    }
    private fun waitText(t:String) = waitFor(hasText(t))
    private fun click(t:String){
        val node = waitFor(hasText(t) and hasClickAction() and isEnabled())
        if(!node.isDisplayed())node.performScrollTo()
        node.performClick()
    }
    private fun input(label:String,value:String){waitFor(hasSetTextAction() and (hasText(label) or hasContentDescription(label))).performScrollTo().performTextReplacement(value);androidx.test.espresso.Espresso.closeSoftKeyboard()}
    private fun shot(name:String){ui.waitForIdle();Thread.sleep(500);inst.uiAutomation.takeScreenshot().let{b->File(evidence,name).outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}}}
    private fun launch()=ActivityScenario.launch<MealTicketActivity>(Intent(context,MealTicketActivity::class.java).putExtra("mealId",id))
    @Before fun setup(){
        ApiEndpoint.initialize(context)
        KitchenSecrets.configure(context)
        if (Build.VERSION.SDK_INT >= 37) inst.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.ACCESS_LOCAL_NETWORK")
        val run = reviewRun
        if (run != null) {
            assertTrue(BuildConfig.APPLICATION_ID.endsWith(".review"))
            assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
            assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
            require(run.matches(Regex("[A-Za-z0-9_-]{1,48}")))
            require(args.getString("ticketTestDatabase").orEmpty().matches(Regex("[A-Za-z0-9_]+_test_[A-Za-z0-9_]+"))) { "需要已核实的隔离测试库名" }
            val account = requireNotNull(args.getString("ticketReviewAccount")) { "需要已登录的测试账号名" }
            runBlocking {
                val token = requireNotNull(AccountSessionStore(context).load()) { "请先在 review 包登录隔离账号" }
                val session = AccountApi().restore(token)
                assertEquals(account, session.account.username)
                ApiEndpoint.setAccountScope(session.account.id)
                LocalApi.setAccountSession(session.token)
                args.getString("ticketAccountStamp")?.let { expected ->
                    val actual = LocalApi.objectRequest("GET", "/accounts/me")
                    assertEquals("设备会话必须属于指定测试库里的账号", expected,
                        "${actual.getLong("id")}@${Instant.parse(actual.getString("createdAt")).epochSecond}")
                }
                val title = "饭票历史回归-$run"
                if (scenarioName.methodName == "firstCreationSelectionsAndDraft") {
                    id = prepareTicketReviewMeal(title)
                    check(reviewFixtures.edit().putLong(run, id).remove("$run-process").commit())
                } else {
                    id = reviewFixtures.getLong(run, -1L)
                    check(id > 0) { "请先以同一个 ticketReviewRun 执行 firstCreationSelectionsAndDraft" }
                    if (scenarioName.methodName == "restoreDraftAfterForceStop") {
                        val origin = requireNotNull(reviewFixtures.getString("$run-process", null)) { "首次出票和草稿尚未完成" }
                        assertNotEquals("请在两次 instrumentation 之间强制停止 review 包", origin, processInstance)
                    }
                }
                val meal = LocalApi.objectRequest("GET", "/meals/$id")
                assertEquals(title, meal.str("title"))
                assertEquals("COMPLETED", meal.str("status"))
            }
        } else {
            id = args.getString("mealId","3").toLong()
            val stage3 = args.getString("farmhouseStage3") == "true"
            if (stage3) assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
            else assertTrue(ApiEndpoint.restBaseUrl.contains(":8086/"))
            runBlocking {
                AccountSessionStore(context).load()?.let { token ->
                    val session = AccountApi().restore(token)
                    ApiEndpoint.setAccountScope(session.account.id)
                    LocalApi.setAccountSession(session.token)
                }
            }
            if (stage3) {
                val meal = runBlocking { LocalApi.objectRequest("GET", "/meals/$id") }
                assertTrue(meal.str("title").startsWith("阶段三饭票演练"))
                assertEquals("COMPLETED", meal.str("status"))
            }
        }
    }
    @Test fun firstCreationSelectionsAndDraft(){
        val src=runBlocking{LocalApi.objectRequest("GET","/meals/$id/ticket/source")}
        assertTrue(src.isNull("serveDate"))
        assertTrue(src.list("people").size >= 2 && src.list("dishes").size >= 2)
        assertTrue(context.getSharedPreferences(ApiEndpoint.scopedName("food-ui"),0).edit().putLong(ApiEndpoint.scopedName("current-meal"),id).commit())
        ActivityScenario.launch(MainActivity::class.java).use{
            waitText("查看餐后记录");click("查看餐后记录")
            // Current-meal history now opens this record directly.
            waitFor(hasTestTag("history-meal-$id"))
            waitText("制作像素饭票");click("制作像素饭票")
            waitText("选日期");click("选日期");waitText("取消");click("取消")
            waitText("点击出票");click("点击出票");waitText("请选择有效的用餐日期")
            input("用餐日期","2026-02-30");click("点击出票");waitText("请选择有效的用餐日期")
            input("用餐日期","2026-11-06")
            val tags=src.list("people").map{"person-${it.getLong("id")}"}+src.list("dishes").map{"dish-${it.getLong("id")}"}
            fun toggle(tag:String)=ui.onNode(isToggleable() and hasAnyAncestor(hasTestTag(tag))).performScrollTo().performClick()
            tags.forEach{toggle(it)};click("点击出票");waitText("至少留下一位人物或一道菜")
            src.list("people").take(2).forEach{toggle("person-${it.getLong("id")}")}
            src.list("dishes").take(2).forEach{toggle("dish-${it.getLong("id")}")}
            val p=src.list("people").first()
            ui.onNode(hasContentDescription(p.getString("name")) and hasAnyAncestor(hasTestTag("person-${p.getLong("id")}"))).performScrollTo().performClick()
            input("给这一顿写句话（选填）","首次制作与选择回归😊")
            input("下次想吃什么（选填，30字）","下次一起吃面")
            click("点击出票");waitText("选一枚章，亲手盖上");click("一起吃饭");waitText("饭票已保存在本餐记录中")
            val options=get().getJSONObject("document").getJSONObject("options")
            assertEquals(1,get().getLong("revision"));assertEquals(2,options.getJSONArray("people").length());assertEquals(1,options.getJSONArray("namedPeople").length());assertEquals(2,options.getJSONArray("dishes").length());assertEquals("2026-11-06",options.getString("date"))
            click("返回餐后记录");waitText("查看像素饭票");click("查看像素饭票");waitText("再次编辑")
            click("再次编辑");input("给这一顿写句话（选填）","强制结束前的草稿😊");shot("draft-before-stop.png")
            File(evidence,"saved-before-stop.json").writeText(get().toString(2))
            reviewRun?.let { check(reviewFixtures.edit().putString("$it-process", processInstance).commit()) }
        }
    }
    @Test fun restoreDraftAfterForceStop(){
        launch().use{
            waitText("已恢复本机未保存的编辑")
            ui.onNode(hasSetTextAction() and hasText("强制结束前的草稿😊")).assertExists()
            click("返回餐后记录");waitText("放弃未保存的修改？");ui.onNodeWithText("继续编辑").performClick()
            ui.onNode(hasSetTextAction() and hasText("强制结束前的草稿😊")).performScrollTo();shot("draft-restored.png")
            click("返回餐后记录");waitText("放弃未保存的修改？");ui.onNodeWithText("放弃修改").performClick()
        }
        launch().use{
            waitText("再次编辑")
            assertEquals("首次制作与选择回归😊",get().getJSONObject("document").getJSONObject("options").getString("message"))
            for(stamp in listOf("家常好味","下次再聚")){
                click("再次编辑");click("点击出票");waitText("选一枚章，亲手盖上");click(stamp);waitText("饭票已保存在本餐记录中")
                assertEquals(stamp,get().getJSONObject("document").getJSONObject("options").getString("stamp"))
            }
            File(evidence,"saved-final.json").writeText(get().toString(2))
        }
    }
    @Test fun savedRestoreAndLayout(){
        val before=get()
        launch().use{
            waitText("再次编辑");click("保存图片");waitText("已保存到相册 · Pictures/宴序");shot("saved-layout.png")
            click("再次编辑")
            ui.onNode(hasSetTextAction() and hasText("给这一顿写句话（选填）")).performScrollTo();shot("editor-layout.png")
            ui.onNode(hasSetTextAction() and hasText(before.getJSONObject("document").getJSONObject("options").getString("message"))).assertExists()
            click("点击出票");waitText("选一枚章，亲手盖上")
            ui.onNodeWithText("下次再聚").performScrollTo().assertIsDisplayed();shot("stamp-layout.png")
            val layouts=mutableListOf<TextLayoutResult>()
            listOf("下次再聚", "返回编辑").forEach { label ->
                ui.onNode(hasText(label) and SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
                    .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { action -> assertTrue(action(layouts)) }
            }
            File(evidence,"text-metrics.txt").writeText(layouts.joinToString("\n"){"${it.layoutInput.text.text}: size=${it.size}, lines=${it.lineCount}, widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, paragraphHeight=${it.multiParagraph.height}, end=${it.getLineEnd(it.lineCount-1)}"})
            assertTrue(layouts.any { it.layoutInput.text.text == "下次再聚" })
            assertTrue(layouts.all{it.getLineEnd(it.lineCount-1)==it.layoutInput.text.length})
            click("返回编辑");click("返回餐后记录")
            assertEquals(before.toString(),get().toString())
            File(evidence,"layout-pass.txt").writeText("saved restore; all critical controls reachable; full stamp label text laid out; screenshots retained for clipping review; no unintended save")
        }
    }
    @Test fun cookingCompletedEntry(){
        var destination=""
        ActivityScenario.launch(ComponentActivity::class.java).use{host->
            host.onActivity{activity->val vm=FoodViewModel(activity.application);vm.select(id);activity.setContent{FarmhouseTheme{CookingSpace(vm,{}, {destination=it})}}}
            waitText("查看餐后记录");click("查看餐后记录");assertEquals("history",destination)
            click("制作像素饭票");waitText("再次编辑");shot("cooking-entry.png")
            click("返回做饭空间")
            waitText("聚餐已完成")
        }
    }
    @Test fun historyListEntryAndSkip(){
        val before=get()
        ActivityScenario.launch(MainActivity::class.java).use{
            val allMeals = hasText("全部聚餐") and hasClickAction()
            val more = hasText("更多本餐操作") and hasClickAction()
            waitFor(allMeals or more)
            if (ui.onAllNodes(allMeals).fetchSemanticsNodes().isEmpty()) click("更多本餐操作")
            click("全部聚餐");click("已结束")
            waitFor(hasTestTag("meal-list")).performScrollToNode(hasText("历史详情与复制"))
            click("历史详情与复制")
            val title=before.getJSONObject("document").getJSONObject("source").getString("title")
            input("搜索聚餐", title)
            waitText(title);click(title);waitText("查看像素饭票");click("查看像素饭票");waitText("再次编辑")
            click("再次编辑");skipAnimation("点击出票", "直接查看完整饭票")
            waitText("选一枚章，亲手盖上");click("返回编辑");click("返回餐后记录")
            waitText("查看像素饭票");click("查看像素饭票");waitText("重播出票")
            skipAnimation("重播出票", "直接查看成品")
            waitText("再次编辑");shot("history-skip.png");assertEquals(before.toString(),get().toString())
            click("返回餐后记录");waitFor(hasTestTag("history-meal-$id"))
        }
    }

    private fun skipAnimation(start: String, skip: String) {
        val action = waitFor(hasText(start) and hasClickAction() and isEnabled()).performScrollTo()
        ui.mainClock.autoAdvance = false
        try {
            action.performClick()
            ui.mainClock.advanceTimeBy(80)
            ui.onNodeWithText(skip).performClick()
        } finally {
            ui.mainClock.autoAdvance = true
        }
    }

    private companion object {
        val processInstance = UUID.randomUUID().toString()
    }
}
