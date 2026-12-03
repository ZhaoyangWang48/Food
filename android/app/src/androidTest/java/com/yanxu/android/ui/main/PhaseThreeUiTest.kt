package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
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
import java.util.UUID

/** Writes only new fixtures on the separate P1-P3 preview service. */
class PhaseThreeUiTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    private lateinit var vm:FoodViewModel
    private val restore by lazy{StateRestorationTester(ui)}
    @Before fun setup(){
        Assume.assumeTrue("Use the isolated P5 service",ApiEndpoint.restBaseUrl.contains(":8084/"))
        val app=ui.activity.application as Application
        if(android.os.Build.VERSION.SDK_INT>=37)InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        vm=ViewModelProvider(store,ViewModelProvider.AndroidViewModelFactory.getInstance(app))[FoodViewModel::class.java]
        vm.preferences(reduce=true,touch=false)
    }
    @After fun close(){store.clear()}
    private fun createMeal():Long=runBlocking{
        LocalApi.objectRequest("POST","/meals",JSONObject().put("title","阶段三设备-${UUID.randomUUID().toString().take(8)}").put("occasion","周末家宴").put("restrictionsConfirmed",true).put("guests",JSONArray().put(JSONObject().put("displayName","验收来宾").put("ageGroup","成人")).put(JSONObject().put("displayName","另一位来宾").put("ageGroup","成人")))).getLong("id")
    }
    private fun launch(id:Long){ui.runOnUiThread{vm.select(id)};restore.setContent{FarmhouseTheme{MainScreen(vm=vm)}};ui.waitUntil(20000){!vm.state.loading&&vm.state.meal?.id==id}}
    private fun dismissExplanation(){
        ui.waitForIdle()
        val dialog=ui.onAllNodes(hasText("知道了") and hasAnyAncestor(isDialog()))
        if(dialog.fetchSemanticsNodes().isNotEmpty())dialog.onFirst().performClick()
    }
    private fun click(text:String){
        if(text!="知道了")dismissExplanation()

        ui.waitUntil(20000){ui.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        val node=ui.onNodeWithText(text)
        try{node.assertIsDisplayed()}catch(_:AssertionError){node.performScrollTo()}
        node.performClick()
    }
    private fun screenshot(name:String){
        ui.waitForIdle()
        Thread.sleep(300) // Allow the device compositor to present the already-idle Compose frame.
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val folder=java.io.File(instrumentation.targetContext.getExternalFilesDir(null),"phase3-evidence").apply{mkdirs()}
        java.io.File(folder,"$name.png").outputStream().use{instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }
    private fun waitText(text:String){ui.waitUntil(25000){ui.onAllNodesWithText(text,substring=true).fetchSemanticsNodes().isNotEmpty()}}

    @Test fun shoppingMealCanEditPeopleAndReviewImpact(){
        val id=createMeal()
        runBlocking{
            val recipe=LocalApi.arrayRequest("/recipes").objects().first{it.str("status")=="USABLE"&&it.str("name")=="番茄炒蛋"}
            val meal=vm.repository.meal(id)
            LocalApi.objectRequest("PUT","/meals/$id/menu",JSONObject().put("expectedVersion",meal.version).put("items",JSONArray().put(JSONObject().put("recipeId",recipe.getLong("id")).put("servings",2).put("locked",false))))
            LocalApi.objectRequest("POST","/meals/$id/confirm")
        }
        launch(id)
        click("本餐人员")
        ui.onNodeWithText("编辑本餐安排与人员").performScrollTo().assertIsEnabled().performClick()
        ui.onNodeWithContentDescription("聚餐名称（可选）").performTextReplacement("阶段三已修改安排")
        click("下一步");click("下一步")
        waitText("这次修改会影响什么");screenshot("person-edit-preview")
        click("保存本餐修改")
        ui.waitUntil(20000){!vm.state.submitting&&vm.state.meal?.title=="阶段三已修改安排"}
        val saved=runBlocking{vm.repository.meal(id)}
        Assert.assertEquals("阶段三已修改安排",saved.title)
        Assert.assertEquals(2,saved.participants.size)
    }

    @Test fun menuWizardRestoresAndAppliesOnce(){
        val id=createMeal();launch(id)
        click("选择菜单")
        waitText("场合与风格");screenshot("menu-scene")
        click("朋友聚餐")
        click("继续：本餐条件")
        waitText("本餐条件")
        ui.waitUntil(25000){ui.onAllNodesWithContentDescription("预算（元，可不填）").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithContentDescription("预算（元，可不填）").performScrollTo().performTextReplacement("160")
        click("继续：挑主菜")
        waitText("挑主菜")
        restore.emulateSavedInstanceStateRestore()
        waitText("挑主菜")
        click("生成菜单初案")
        waitText("调整菜单");screenshot("menu-refine")
        click("让助手帮我调整");click("便宜些")
        ui.waitUntil(20000){ui.onAllNodesWithText("回顾整份菜单").fetchSemanticsNodes().isNotEmpty()}
        click("回顾整份菜单")
        waitText("最终回顾");screenshot("menu-review")
        click("采用菜单，进入采购")
        ui.waitUntil(20000){vm.state.meal?.occasion=="朋友聚餐"&&vm.state.meal?.status in listOf("SHOPPING","READY")}
        waitText("采购清单")
        val latest=runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest")}
        Assert.assertEquals("APPLIED",latest.str("stage"))
        val meal=runBlocking{vm.repository.meal(id)}
        Assert.assertEquals("朋友聚餐",meal.occasion)
        Assert.assertTrue(meal.items.isNotEmpty())
    }

    @Test fun sameStageRebaseRefreshesUneditedBudget(){
        val id=createMeal();launch(id);click("选择菜单");waitText("场合与风格");click("继续：本餐条件");waitText("本餐条件")
        runBlocking{
            val meal=vm.repository.meal(id)
            LocalApi.objectRequest("PUT","/meals/$id",JSONObject().put("title",meal.title).put("occasion",meal.occasion).put("expectedVersion",meal.version).put("budgetAmount",200).put("restrictionsConfirmed",true).put("guests",JSONArray().put(JSONObject().put("displayName","验收来宾").put("ageGroup","成人")).put(JSONObject().put("displayName","另一位来宾").put("ageGroup","成人"))))
        }
        ui.runOnUiThread{vm.refresh()}
        click("同步本餐最新条件")
        ui.waitUntil(20000){
            val value=ui.onNodeWithContentDescription("预算（元，可不填）").fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.EditableText].text
            value.toDoubleOrNull()==200.0
        }
        screenshot("menu-rebased-conditions")
    }

    @Test fun defaultsCanBeChangedWithoutRewritingExistingMeal(){
        val id=createMeal()
        restore.setContent{FarmhouseTheme{com.yanxu.android.ui.components.PageColumn{com.yanxu.android.ui.catalog.MarketPreferencesCard()}}}
        click("北京");click("上海")
        click("农贸市场零售");click("超市零售")
        ui.onNodeWithContentDescription("常用场合").performScrollTo().performTextReplacement("周末家宴")
        click("保存默认值");waitText("默认值已保存")
        val preferences=runBlocking{LocalApi.objectRequest("GET","/preferences")}
        Assert.assertEquals("310000",preferences.str("regionCode"))
        Assert.assertEquals("SUPERMARKET_RETAIL",preferences.str("channel"))
        Assert.assertEquals("周末家宴",preferences.str("defaultOccasion"))
        val previousContext=runBlocking{LocalApi.objectRequest("GET","/meals/$id/market-context")}
        Assert.assertEquals("110000",previousContext.str("regionCode"))
        screenshot("preferences-editable")
        runBlocking{LocalApi.objectRequest("PUT","/preferences",preferences.put("regionCode","110000").put("regionName","北京").put("channel","FARMERS_RETAIL").put("defaultOccasion","家常便饭").put("expectedVersion",preferences.optLong("version")))}
    }

    @Test fun marketAndTemplatesAreReachable(){
        launch(createMeal())
        click("资料库");click("食材行情")
        waitText("食材行情");waitText("待补充");screenshot("market-prices")
        ui.onNodeWithContentDescription("返回").performClick()
        click("人员档案");click("从 12 份示例人员开始")
        waitText("从示例开始")
        ui.waitUntil(15000){ui.onAllNodesWithText("复制这份示例").fetchSemanticsNodes().size==12}
        screenshot("profile-templates")
        ui.onAllNodesWithText("复制这份示例").onFirst().performScrollTo().performClick()
        ui.waitUntil(15000){!vm.state.submitting&&vm.state.receipt!=null}
        Assert.assertNull(vm.state.error)
    }
}
