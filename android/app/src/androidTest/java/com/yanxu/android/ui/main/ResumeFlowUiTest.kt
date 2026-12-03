package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.meal.CreateMealScreen
import com.yanxu.android.ui.meal.MenuScreen
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.util.UUID

/** User stories execute against the isolated acceptance database only. */
class ResumeFlowUiTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    private lateinit var vm:FoodViewModel
    @Before fun setup(){
        Assume.assumeTrue("Isolated acceptance service only",ApiEndpoint.restBaseUrl.contains(":8084/"))
        val app=ui.activity.application as Application
        if(android.os.Build.VERSION.SDK_INT>=37)InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        vm=ViewModelProvider(store,ViewModelProvider.AndroidViewModelFactory.getInstance(app))[FoodViewModel::class.java]
    }
    @After fun close(){ui.runOnUiThread{store.clear()}}
    private fun click(text:String){
        ui.waitUntil(25000){ui.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        val node=ui.onNodeWithText(text);try{node.assertIsDisplayed()}catch(_:AssertionError){node.performScrollTo()};node.performClick()
    }
    private fun waitText(text:String){ui.waitUntil(25000){ui.onAllNodesWithText(text,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    @Test fun creationUsesSequentialStepsAndPersistsFeaturelessPersonAndDishCount(){
        var created=0L
        ui.setContent{FarmhouseTheme{CreateMealScreen(vm){created=it}}}
        waitText("1 / 3 · 基本安排")
        ui.onNodeWithText("用餐人员").assertDoesNotExist()
        ui.onNodeWithText("核对创建").assertDoesNotExist()
        ui.onNodeWithContentDescription("聚餐名称（可选）").performTextReplacement("续接验收-${UUID.randomUUID().toString().take(6)}")
        click("下一步");waitText("2 / 3 · 用餐人员")
        click("添加任意人员")
        ui.onNodeWithContentDescription("计划菜品数量（1–12 道）").performScrollTo().performTextReplacement("4")
        ui.onNodeWithText("已核对所有人的过敏与禁食").assertDoesNotExist()
        click("下一步");waitText("计划 4 道菜")
        click("创建聚餐");ui.waitUntil(25000){created>0}
        val saved=runBlocking{vm.repository.meal(created)}
        Assert.assertEquals(4,saved.targetDishCount)
        Assert.assertEquals(1,saved.participants.size)
        Assert.assertTrue(saved.participants.single().name.startsWith("任意人员"))
        Assert.assertTrue(saved.participants.single().allergies.isEmpty())
        Assert.assertTrue(saved.participants.single().restrictions.isEmpty())
        Assert.assertTrue(saved.restrictionsConfirmed)
    }
    @Test fun generatedMenuPreviewsChangesAndLaterCountCanBeAdjusted(){
        val id=runBlocking{LocalApi.objectRequest("POST","/meals",JSONObject().put("title","续接菜单验收").put("occasion","周末家宴").put("targetDishCount",3).put("guests",JSONArray().put(JSONObject().put("displayName","任意人员 1").put("ageGroup","未指定")))).getLong("id")}
        ui.runOnUiThread{vm.select(id)}
        ui.waitUntil(25000){vm.state.meal?.id==id&&!vm.state.loading}
        ui.setContent{FarmhouseTheme{MenuScreen(vm){}}}
        click("继续：本餐条件");click("继续：挑主菜");click("生成菜单初案")
        waitText("调整菜单")
        val root="/meals/$id/menu-sessions/latest"
        val initial=runBlocking{LocalApi.objectRequest("GET",root)}
        click("让助手帮我调整")
        click("精简一道");waitText("建议菜单")
        Assert.assertEquals(initial.getLong("version"),runBlocking{LocalApi.objectRequest("GET",root).getLong("version")})
        click("取消")
        click("精简一道");click("应用调整")
        ui.waitUntil(25000){runBlocking{LocalApi.objectRequest("GET",root).list("items").size==2}}
        Assert.assertTrue(runBlocking{vm.repository.meal(id)}.items.isEmpty())
        click("更多选菜设置")
        click("修改菜数")
        ui.onNodeWithContentDescription("菜品数量（1–12 道）").performTextReplacement("4")
        click("调整数量");waitText("菜单已调整");click("知道了")
        ui.waitUntil(25000){runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest").optJSONObject("answers")?.optInt("targetDishCount")==4}}
        val session=runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest")}
        Assert.assertEquals(4,session.optJSONObject("answers")?.optInt("targetDishCount"))
        Assert.assertEquals(4,session.list("items").size)
    }
    @Test fun confirmedMealStillOffersPeopleAndSavedMenuModules(){
        val id=runBlocking{
            val meal=LocalApi.objectRequest("POST","/meals",JSONObject().put("title","回看入口验收").put("occasion","家庭聚餐").put("targetDishCount",1).put("guests",JSONArray().put(JSONObject().put("displayName","任意人员 1").put("ageGroup","未指定"))))
            val recipe=LocalApi.arrayRequest("/recipes").objects().first{it.str("name")=="白米饭"&&it.str("status")=="USABLE"}
            LocalApi.objectRequest("PUT","/meals/${meal.getLong("id")}/menu",JSONObject().put("expectedVersion",meal.getLong("version")).put("items",JSONArray().put(JSONObject().put("recipeId",recipe.getLong("id")).put("servings",1).put("locked",false))))
            LocalApi.objectRequest("POST","/meals/${meal.getLong("id")}/confirm")
            meal.getLong("id")
        }
        ui.runOnUiThread{vm.select(id)};ui.waitUntil(25000){vm.state.meal?.id==id&&!vm.state.loading}
        ui.setContent{FarmhouseTheme{MainScreen(vm=vm)}}
        click("本餐人员");waitText("人员档案限制自动检查")
        ui.onNodeWithText("确认本餐限制").assertDoesNotExist()
        ui.onNodeWithText("编辑本餐安排与人员").performScrollTo().assertIsEnabled()
        ui.onNodeWithContentDescription("返回").performClick()
        click("本餐菜单");waitText("直接编辑菜单")
        ui.onNodeWithText("白米饭").assertExists()
    }

    @Test fun adoptedMenuStaysViewableAndCanReplanAfterPeopleChange(){
        val id=runBlocking{
            val meal=LocalApi.objectRequest("POST","/meals",JSONObject().put("title","已采用菜单返回验收").put("occasion","家常便饭").put("targetDishCount",2).put("guests",JSONArray().put(JSONObject().put("displayName","任意人员 1").put("ageGroup","未指定"))))
            val id=meal.getLong("id")
            val root="/meals/$id/menu-sessions"
            var session=LocalApi.objectRequest("POST",root,JSONObject().put("operationKey",UUID.randomUUID().toString()).put("expectedMealVersion",meal.getLong("version")))
            suspend fun turn(action:String,answer:JSONObject?=null){
                val body=JSONObject().put("operationKey",UUID.randomUUID().toString()).put("expectedSessionVersion",session.getLong("version")).put("action",action)
                answer?.let{body.put("answer",it)}
                session=LocalApi.objectRequest("POST","$root/${session.getLong("id")}/turns",body)
            }
            turn("ANSWER",JSONObject().put("occasion","家常便饭"));turn("ANSWER");turn("ANSWER");turn("REVIEW")
            LocalApi.objectRequest("POST","$root/${session.getLong("id")}/apply",JSONObject().put("operationKey",UUID.randomUUID().toString()).put("expectedSessionVersion",session.getLong("version")).put("expectedMealVersion",session.getLong("mealVersion")))
            val saved=vm.repository.meal(id)
            LocalApi.objectRequest("PUT","/meals/$id",JSONObject().put("title",saved.title).put("occasion",saved.occasion).put("expectedVersion",saved.version).put("targetDishCount",saved.targetDishCount).put("guests",JSONArray().put(JSONObject().put("displayName","任意人员 1").put("ageGroup","未指定")).put(JSONObject().put("displayName","任意人员 2").put("ageGroup","未指定"))))
            id
        }
        ui.runOnUiThread{vm.select(id)};ui.waitUntil(25000){vm.state.meal?.id==id&&!vm.state.loading}
        var navigations=0
        ui.setContent{FarmhouseTheme{MenuScreen(vm){navigations++}}}
        waitText("这份菜单已经采用")
        ui.onNodeWithText("重新规划本餐菜单").performScrollTo().assertIsEnabled()
        ui.runOnIdle{Assert.assertEquals(0,navigations)}
        click("重新规划本餐菜单");waitText("场合与风格")
        val fresh=runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest")}
        Assert.assertEquals("SCENE",fresh.str("stage"))
        Assert.assertEquals(2,vm.state.meal?.participants?.size)
    }

    @Test fun lockedSavedDishUnlockConfirmationIsVisibleFromDetails(){
        val id=runBlocking{
            val meal=LocalApi.objectRequest("POST","/meals",JSONObject().put("title","详情解锁验收").put("occasion","家常便饭").put("guests",JSONArray().put(JSONObject().put("displayName","任意人员 1").put("ageGroup","未指定"))))
            val id=meal.getLong("id")
            val recipe=LocalApi.arrayRequest("/recipes").objects().first{it.str("name")=="白米饭"&&it.str("status")=="USABLE"}
            LocalApi.objectRequest("PUT","/meals/$id/menu",JSONObject().put("expectedVersion",meal.getLong("version")).put("items",JSONArray().put(JSONObject().put("recipeId",recipe.getLong("id")).put("servings",1).put("locked",true))))
            id
        }
        ui.runOnUiThread{vm.select(id)};ui.waitUntil(25000){vm.state.meal?.id==id&&!vm.state.loading}
        ui.setContent{FarmhouseTheme{com.yanxu.android.ui.meal.ManualMenuScreen(vm){}}}
        waitText("直接编辑菜单")
        ui.onNodeWithContentDescription("白米饭，详情").performScrollTo().performClick()
        waitText("本餐用量")
        click("更多操作");click("取消保留");waitText("取消保留这道菜？")
        ui.onNode(hasText("取消保留") and hasAnyAncestor(isDialog())).assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("白米饭，详情").performClick()
        ui.onNodeWithContentDescription("增加份量").assertExists()
        Assert.assertTrue(runBlocking{vm.repository.meal(id)}.items.single().locked)
    }

}
