package com.yanxu.android

import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.meal.MenuCareScreen
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Controlled read responses exercise the real care UI without duplicating server safety rules. */
class MenuCareComponentTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private fun issue(recipeId:Long?,person:String,category:String="ALLERGY",severity:String="HARD",status:String="CONFLICT")=JSONObject()
        .put("recipeId",recipeId?:JSONObject.NULL).put("participantKey",person).put("participantName","同名客人")
        .put("source",category).put("category",category).put("severity",severity).put("status",status)
        .put("restriction",if(category=="DISLIKE")"不喜欢"else"花生").put("matchedIngredient",if(category=="DISLIKE")"黄瓜"else"花生")
    private fun card(id:Long,locked:Boolean=false)=JSONObject().put("recipeId",id).put("name",if(id==11L)"宫保鸡丁"else"烤南瓜")
        .put("assetKey",if(id==11L)"dish.kung_pao_chicken"else"dish.roasted_pumpkin").put("servings","4").put("locked",locked).put("role","配菜")
    private fun response(version:Long=1,locked:Boolean=false):JSONObject {
        val global=issue(null,"b","VERIFY","INFO","MISSING")
        val problems=if(version==1L)listOf(issue(11,"a"),issue(11,"b","DISLIKE","SOFT"))else emptyList()
        val participants=listOf("a","b").map{key->JSONObject().put("participantKey",key).put("displayName","同名客人").put("avatarKey","avatar.adult.neutral")
            .put("information",JSONArray(listOf(JSONObject().put("source","ALLERGY").put("status",if(key=="a")"RECORDED"else"EXPLICIT_NONE").put("values",JSONArray(listOf(if(key=="a")"花生"else"无"))))))}
        return JSONObject().put("sessionId",9).put("mealId",3).put("sessionVersion",version).put("mealVersion",2).put("currentMealVersion",2)
            .put("stale",false).put("recipeScope","FEATURED").put("participants",JSONArray(participants))
            .put("items",JSONArray(listOf(JSONObject().put("card",card(if(version==1L)11 else 12,locked)).put("issues",JSONArray(problems)))))
            .put("issues",JSONArray(problems+global)).put("candidates",JSONArray(listOf(JSONObject().put("card",card(12)).put("issues",JSONArray(listOf(global))))))
            .put("canUndo",version>1).put("blockedReasons",JSONArray()).put("candidateBlockedReasons",JSONArray())
    }
    private fun ready(matcher:SemanticsMatcher):SemanticsNodeInteraction {
        ui.waitUntil(10000){ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()}
        return ui.onAllNodes(matcher).onFirst().also{
            try{it.performScrollTo()}catch(error:AssertionError){if(error.message?.contains("no parent layout with a Scroll")!=true)throw error}
        }
    }
    private fun click(text:String)=ready(hasText(text) and hasClickAction()).performClick()

    @Test fun candidateNeedsExplicitConfirmationAndUnknownResultBlocksDuplicateWrites(){
        var pending by mutableStateOf(false)
        val writes=mutableListOf<String>()
        var retries=0
        ui.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){
            MenuCareScreen("组件测试",3,9,1,2,true,false,pending,null,
                onTurn={action,_,_->writes+=action;pending=true},onRetryPending={retries++},onRefresh={},onBack={},onEditPeople={},onEditMenu={},loadPreview={response()})
        }}}
        ready(hasTestTag("care-person-b")).performClick()
        ui.onNodeWithTag("care-person-b").assertIsSelected()
        ui.onNodeWithTag("care-person-a").assertIsNotSelected()
        ready(hasTestTag("care-related-11")).assertExists()
        ready(hasTestTag("care-dish-11")).performClick()
        // The same-name participants keep distinct keys. Both causes are visible before expanding sources.
        listOf("a", "b").forEachIndexed { seat, key ->
            val group = hasAnyAncestor(hasTestTag("care-issue-person-$key"))
            ready(hasText("同名客人") and group).assertIsDisplayed()
            ready(hasText("本餐座位 ${seat + 1}") and group).assertIsDisplayed()
        }
        ready(hasText("涉及禁食") and hasAnyAncestor(hasTestTag("care-issue-a-11"))).assertExists()
        ready(hasText("过敏“花生” · 配方含花生") and hasAnyAncestor(hasTestTag("care-issue-a-11"))).assertExists()
        ready(hasText("饮食偏好 · 可保留") and hasAnyAncestor(hasTestTag("care-issue-b-11"))).assertExists()
        ready(hasText("不喜欢 · 配方含黄瓜，可选择保留") and hasAnyAncestor(hasTestTag("care-issue-b-11"))).assertExists()
        click("查看禁食来源")
        ready(hasText("过敏 · 已明确填写无")).assertExists()
        click("查看替换菜品")
        ready(hasTestTag("care-candidate-12")).performClick()
        ui.runOnIdle{assertTrue(writes.isEmpty())}
        click("返回圆桌")
        ui.runOnIdle{assertTrue(writes.isEmpty())}
        click("查看替换菜品")
        ready(hasTestTag("care-candidate-12")).performClick()
        click("确认替换")
        ready(hasText("确认替换") and hasClickAction()).assertIsNotEnabled()
        click("查询并重试上次操作")
        ui.runOnIdle{assertEquals(listOf("REPLACE"),writes);assertEquals(1,retries)}
    }

    @Test fun successfulReceiptRefreshesBaselineBeforeAnyOldRecipeCandidateQuery(){
        var parentVersion by mutableLongStateOf(1)
        var serverVersion=1L
        var returned=false
        val queries=mutableListOf<Pair<Long,String>>()
        val writes=mutableListOf<String>()
        ui.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){
            MenuCareScreen("组件测试",3,9,parentVersion,2,true,false,false,null,
                onTurn={action,_,_->writes+=action;if(action=="REPLACE"){serverVersion=2;parentVersion=2}},onRetryPending={},onRefresh={},onBack={fail("菜单回顾应使用自己的导航入口")},onEditPeople={},onEditMenu={},
                onReviewMenu={returned=true},
                loadPreview={path->queries+=serverVersion to path;response(serverVersion)})
        }}}
        ready(hasTestTag("care-dish-11")).performClick()
        click("查看替换菜品")
        ready(hasTestTag("care-candidate-12")).performClick()
        click("确认替换")
        ready(hasTestTag("care-dish-12")).assertExists()
        ready(hasText("撤销上次替换") and hasClickAction()).assertIsEnabled()
        ui.runOnIdle{assertFalse(queries.any{it.first==2L&&it.second.contains("recipeId=11")});assertEquals("/meals/3/menu-sessions/9/care",queries.last().second)}
        ready(hasTestTag("care-review") and hasText("返回菜单回顾")).assertIsEnabled().performClick()
        ui.runOnIdle{assertTrue(returned);assertEquals(listOf("REPLACE"),writes)}
    }

    @Test fun successHintExpiresWithoutRemovingUndoOrSendingMoreRequests(){
        var parentVersion by mutableLongStateOf(1)
        var serverVersion=1L
        var reads=0
        val writes=mutableListOf<String>()
        ui.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){
            MenuCareScreen("成功提示计时验收",3,9,parentVersion,2,true,false,false,null,
                onTurn={action,_,_->writes+=action;serverVersion=2;parentVersion=2},onRetryPending={},onRefresh={},onBack={},onEditPeople={},onEditMenu={},
                loadPreview={reads++;response(serverVersion)})
        }}}
        ready(hasTestTag("care-dish-11")).performClick();click("查看替换菜品")
        ready(hasTestTag("care-candidate-12")).performClick();click("确认替换")
        ready(hasTestTag("care-dish-12")).assertExists()
        ui.onNodeWithTag("care-success").assertExists()
        ready(hasText("撤销上次替换") and hasClickAction()).assertIsEnabled()
        val initialReads=reads
        ui.mainClock.autoAdvance=false
        try{
            ui.mainClock.advanceTimeBy(3100);ui.waitForIdle()
            ui.onNodeWithTag("care-success").assertDoesNotExist()
            ready(hasText("撤销上次替换") and hasClickAction()).assertIsEnabled()
            ui.runOnIdle{assertEquals(initialReads,reads);assertEquals(listOf("REPLACE"),writes)}
        }finally{ui.mainClock.autoAdvance=true}
    }

    @Test fun futureVersionRequiresParentRefreshAndLockedDishRequiresExplicitUnlock(){
        var parentVersion by mutableLongStateOf(1)
        var refreshed=false
        val writes=mutableListOf<String>()
        ui.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){
            MenuCareScreen("组件测试",3,9,parentVersion,2,true,false,false,null,
                onTurn={action,_,_->writes+=action},onRetryPending={},onRefresh={refreshed=true;parentVersion=2},onBack={},onEditPeople={},onEditMenu={},loadPreview={response(2,true)})
        }}}
        ready(hasTestTag("care-dish-12")).performClick()
        ready(hasText("取消保留后再替换") and hasClickAction()).assertIsNotEnabled()
        click("读取最新草稿")
        click("取消保留后再替换")
        ui.runOnIdle{assertTrue(refreshed);assertTrue(writes.isEmpty())}
        click("确认取消保留")
        ui.runOnIdle{assertEquals(listOf("LOCK"),writes)}
    }
}
