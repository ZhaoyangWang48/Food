package com.yanxu.android

import android.content.Intent
import android.app.Application
import android.graphics.Bitmap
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
import com.yanxu.android.theme.Theme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.*
import org.junit.Assert.*
import java.io.File

class MealTicketRegressionTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val args get()=InstrumentationRegistry.getArguments()
    private val id get()=args.getString("mealId","3").toLong()
    private val evidence get()=File(context.getExternalFilesDir(null),"ticket-regression/${args.getString("case","default")}").apply{mkdirs()}
    private fun get()=runBlocking{LocalApi.objectRequest("GET","/meals/$id/ticket")}
    private fun waitText(t:String){ui.waitUntil("出现 $t", 20000){ui.onAllNodesWithText(t).fetchSemanticsNodes().isNotEmpty()}}
    private fun click(t:String){
        val matches = ui.onAllNodes(hasText(t) and hasClickAction() and isEnabled())
        ui.waitUntil("可以点击 $t", 20000) { matches.fetchSemanticsNodes().isNotEmpty() }
        val node = matches.onLast()
        if(!node.isDisplayed())node.performScrollTo()
        node.performClick()
    }
    private fun input(label:String,value:String){ui.onNode(hasSetTextAction() and hasText(label)).performScrollTo().performTextReplacement(value);androidx.test.espresso.Espresso.closeSoftKeyboard()}
    private fun shot(name:String){ui.waitForIdle();Thread.sleep(500);inst.uiAutomation.takeScreenshot().let{b->File(evidence,name).outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}}}
    private fun launch()=ActivityScenario.launch<MealTicketActivity>(Intent(context,MealTicketActivity::class.java).putExtra("mealId",id))
    @Before fun setup(){
        if (args.getString("farmhouseStage3") == "true") {
            KitchenSecrets.configure(context)
            assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
            val meal = runBlocking { LocalApi.objectRequest("GET", "/meals/$id") }
            assertTrue(meal.str("title").startsWith("阶段三饭票演练"))
            assertEquals("COMPLETED", meal.str("status"))
        } else assertTrue(ApiEndpoint.restBaseUrl.contains(":8086/"))
        inst.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
    }
    @Test fun firstCreationSelectionsAndDraft(){
        val src=runBlocking{LocalApi.objectRequest("GET","/meals/$id/ticket/source")}
        assertTrue(src.isNull("serveDate"))
        context.getSharedPreferences("food-ui",0).edit().putLong(ApiEndpoint.scopedName("current-meal"),id).commit()
        ActivityScenario.launch(MainActivity::class.java).use{
            waitText("查看餐后记录");click("查看餐后记录")
            // Current-meal history now opens this record directly.
            waitText(src.getString("title"))
            waitText("制作像素饭票");click("制作像素饭票")
            waitText("点击出票");click("点击出票");waitText("请填写有效用餐日期 YYYY-MM-DD")
            input("用餐日期 YYYY-MM-DD","2026-02-30");click("点击出票");waitText("请填写有效用餐日期 YYYY-MM-DD")
            input("用餐日期 YYYY-MM-DD","2026-11-06")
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
            ui.onAllNodes(hasText("下次再聚") or hasText("返回编辑")).fetchSemanticsNodes().forEach{node->if(node.config.contains(SemanticsActions.GetTextLayoutResult))node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)}
            File(evidence,"text-metrics.txt").writeText(layouts.joinToString("\n"){"${it.layoutInput.text.text}: size=${it.size}, lines=${it.lineCount}, widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, paragraphHeight=${it.multiParagraph.height}, end=${it.getLineEnd(it.lineCount-1)}"})
            assertTrue(layouts.all{it.getLineEnd(it.lineCount-1)==it.layoutInput.text.length})
            click("返回编辑");click("返回餐后记录")
            assertEquals(before.toString(),get().toString())
            File(evidence,"layout-pass.txt").writeText("saved restore; all critical controls reachable; full stamp label text laid out; screenshots retained for clipping review; no unintended save")
        }
    }
    @Test fun cookingCompletedEntry(){
        var destination=""
        ActivityScenario.launch(ComponentActivity::class.java).use{host->
            host.onActivity{activity->val vm=FoodViewModel(activity.application);vm.select(id);activity.setContent{Theme{CookingSpace(vm,{}, {destination=it})}}}
            waitText("查看餐后记录");click("查看餐后记录");assertEquals("history",destination)
            click("制作像素饭票");waitText("再次编辑");shot("cooking-entry.png")
        }
    }
    @Test fun historyListEntryAndSkip(){
        val before=get()
        ActivityScenario.launch(MainActivity::class.java).use{
            waitText("全部聚餐");click("全部聚餐");click("已结束");click("历史详情与复制")
            val title=before.getJSONObject("document").getJSONObject("source").getString("title")
            waitText(title);click(title);waitText("查看像素饭票");click("查看像素饭票");waitText("再次编辑")
            click("再次编辑");ui.onNodeWithText("点击出票").performScrollTo()
            ui.mainClock.autoAdvance=false
            ui.onNodeWithText("点击出票").performClick();ui.mainClock.advanceTimeBy(80)
            ui.onNodeWithText("直接查看完整饭票").performClick();ui.mainClock.autoAdvance=true
            waitText("选一枚章，亲手盖上");click("返回编辑");click("返回餐后记录")
            waitText("查看像素饭票");click("查看像素饭票");waitText("重播出票")
            ui.onNodeWithText("重播出票").performScrollTo();ui.mainClock.autoAdvance=false
            ui.onNodeWithText("重播出票").performClick();ui.mainClock.advanceTimeBy(80)
            ui.onNodeWithText("直接查看成品").performClick();ui.mainClock.autoAdvance=true
            waitText("再次编辑");shot("history-skip.png");assertEquals(before.toString(),get().toString())
        }
    }
}
