package com.yanxu.android.ui.main

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.MainActivity
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/** Requires the opt-in loopback QA proxy. It drops responses AFTER real commits, never retries writes. */
class TableCareNetworkAcceptanceTest {
    @get:Rule val ui=createAndroidComposeRule<MainActivity>()
    private val args get()=InstrumentationRegistry.getArguments()
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    private val evidence get()=File(context.getExternalFilesDir(null),"table-care-stageC/network").apply{mkdirs()}
    private fun api(method:String,path:String,body:JSONObject?=null)=runBlocking{LocalApi.objectRequest(method,path,body)}
    private fun get(path:String)=api("GET",path)
    private fun control(drop:Boolean=false,offline:Boolean=false)=api("POST","/__qa_control",JSONObject().put("dropNextReplace",drop).put("offlineCare",offline))
    private fun ready(matcher:SemanticsMatcher):SemanticsNodeInteraction {
        val lazy=ui.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.ScrollToIndex))
        if(lazy.fetchSemanticsNodes().isNotEmpty()&&ui.onAllNodes(matcher).fetchSemanticsNodes().isEmpty())lazy[0].performScrollToNode(matcher)
        ui.waitUntil(30000){ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()}
        return ui.onAllNodes(matcher).onFirst().also{node->try{node.performScrollTo()}catch(e:AssertionError){if(e.message?.contains("no parent layout with a Scroll")!=true)throw e}}
    }
    private fun click(text:String):SemanticsNodeInteraction {
        val careButtons=setOf("看看替换选择","确认替换","查询并重试上次操作","撤销上次替换","重新读取草稿","取消","返回菜单回顾")
        val matcher=hasText(text) and hasClickAction() and isEnabled()
        return ready(if(text in careButtons)matcher and hasAnyAncestor(hasTestTag("care-root")) else matcher).also{it.performClick()}
    }
    private fun shell(command:String):String {
        val fd=InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return FileInputStream(fd.fileDescriptor).bufferedReader().use{it.readText()}.also{fd.close()}
    }
    private fun shot(name:String){
        ui.waitForIdle()
        assertFalse("ANR invalidates visual evidence",shell("dumpsys window").lineSequence().filter{it.contains("mCurrentFocus=")}.any{it.contains("Not Responding")})
        Thread.sleep(350)
        File(evidence,"$name.png").outputStream().use{InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun lostResponseReplaysOriginalOperationAndRecreationRecoversWithoutDuplicateReplace(){
        assertEquals("true",args.getString("careNetwork"))
        assertEquals("http://127.0.0.1:8084/api/v1",ApiEndpoint.restBaseUrl)
        val mealId=requireNotNull(args.getString("careMealId")).toLong()
        val sessionId=requireNotNull(args.getString("careSessionId")).toLong()
        val root="/meals/$mealId/menu-sessions/$sessionId"
        val meal=get("/meals/$mealId")
        assertTrue(meal.str("title").contains("阶段C测试·网络测试"))
        assertTrue(meal.list("items").isEmpty())
        control()
        try{
            click("全部聚餐");click(meal.str("title"));click("选择菜单");click("一桌照顾")
            val start=get(root)
            val originalId=start.list("items").first().getLong("recipeId")
            ready(hasTestTag("care-dish-$originalId")).performClick()
            click("看看替换选择")
            val candidate=get("$root/care?recipeId=$originalId").list("candidates").first().getJSONObject("card").getLong("recipeId")
            ready(hasTestTag("care-candidate-$candidate")).performClick()
            control(drop=true)
            click("确认替换")
            ready(hasText("查询并重试上次操作") and hasClickAction())
            ready(hasText("确认替换") and hasClickAction()).assertIsNotEnabled()
            val committed=get(root)
            assertEquals(start.getLong("version")+1,committed.getLong("version"))
            assertEquals(candidate,committed.list("items").first().getLong("recipeId"))
            shot("01-committed-response-lost")
            click("查询并重试上次操作")
            ready(hasText("撤销上次替换") and hasClickAction() and isEnabled())
            assertEquals(committed.getLong("version"),get(root).getLong("version"))
            shot("02-replay-did-not-replace-twice")
            click("撤销上次替换")
            ui.waitUntil(30000){get(root).list("items").first().getLong("recipeId")==originalId}
            ready(hasTestTag("care-dish-$originalId")).performClick()
            click("看看替换选择")
            ready(hasTestTag("care-candidate-$candidate")).performClick()
            control(drop=true);click("确认替换")
            ready(hasText("查询并重试上次操作") and hasClickAction())
            val beforeRecreate=get(root)
            ui.activityRule.scenario.recreate()
            ready(hasText("撤销上次替换") and hasClickAction() and isEnabled())
            assertEquals(beforeRecreate.getLong("version"),get(root).getLong("version"))
            assertEquals(candidate,get(root).list("items").first().getLong("recipeId"))
            shot("03-recreated-pending-operation-recovered")
            click("撤销上次替换")
            ui.waitUntil(30000){get(root).list("items").first().getLong("recipeId")==originalId}
            ready(hasTestTag("care-dish-$originalId")).performClick()
            control(offline=true);click("看看替换选择")
            ready(hasText("网络中断演练",substring=true)).assertExists()
            shot("04-care-network-error-retains-selection")
            control();click("重新读取草稿")
            ready(hasTestTag("care-candidate-$candidate"))
            click("取消");click("返回菜单回顾")
            val after=get("/meals/$mealId")
            assertEquals(meal.getLong("version"),after.getLong("version"))
            assertTrue(after.list("items").isEmpty())
            val finalDraft=get(root).list("items")
            assertEquals(start.list("items").map{it.getLong("recipeId")},finalDraft.map{it.getLong("recipeId")})
            assertEquals(start.list("items").map{it.str("servings")},finalDraft.map{it.str("servings")})
            assertEquals(start.list("items").map{it.optBoolean("locked")},finalDraft.map{it.optBoolean("locked")})
            File(evidence,"receipt.json").writeText(JSONObject().put("mealId",mealId).put("sessionId",sessionId)
                .put("formalMenuUnchanged",true).put("replayNoDuplicate",true).put("activityRecreationRecovered",true).toString(2))
        }catch(e:Throwable){
            File(evidence,"failure.txt").writeText(e.stackTraceToString()+"\n"+runCatching{ui.onAllNodes(isRoot()).printToString()}.getOrDefault(""))
            runCatching{shot("failure")};throw e
        }finally{control()}
    }
}
