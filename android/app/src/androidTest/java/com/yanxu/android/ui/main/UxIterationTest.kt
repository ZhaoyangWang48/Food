package com.yanxu.android.ui.main

import android.app.Application
import android.graphics.BitmapFactory
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.meal.MealPeople
import com.yanxu.android.ui.settings.SettingsScreen
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.util.UUID

/** All API mutations are confined to the isolated acceptance database, never the demo. */
class UxIterationTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    private lateinit var vm:FoodViewModel
    private val restore by lazy{StateRestorationTester(ui)}
    @Before fun setup(){
        Assume.assumeTrue("Use the isolated service",ApiEndpoint.restBaseUrl.contains(":8084/"))
        val app=ui.activity.application as Application
        if(android.os.Build.VERSION.SDK_INT>=37)InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        vm=ViewModelProvider(store,ViewModelProvider.AndroidViewModelFactory.getInstance(app))[FoodViewModel::class.java]
        vm.preferences(reduce=true,touch=false,readSteps=false)
    }
    @After fun cleanup(){ui.runOnUiThread{store.clear()}}
    private fun meal():Long=runBlocking{
        LocalApi.objectRequest("POST","/meals",JSONObject().put("title","体验验收-${UUID.randomUUID().toString().take(6)}").put("occasion","周末家宴").put("restrictionsConfirmed",true).put("guests",JSONArray().put(JSONObject().put("displayName","验收一号").put("ageGroup","成人")).put(JSONObject().put("displayName","验收二号").put("ageGroup","成人")))).getLong("id")
    }
    private fun launch(id:Long){ui.runOnUiThread{vm.select(id)};restore.setContent{Theme{MainScreen(vm=vm)}};ui.waitUntil(20000){!vm.state.loading&&vm.state.meal?.id==id}}
    private fun dismissExplanation(){
        ui.waitForIdle()
        val dialog=ui.onAllNodes(hasText("知道了") and hasAnyAncestor(isDialog()))
        if(dialog.fetchSemanticsNodes().isNotEmpty())dialog.onFirst().performClick()
    }
    private fun click(text:String){
        if(text!="知道了")dismissExplanation()
ui.waitUntil(20000){ui.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()};val n=ui.onNodeWithText(text);try{n.assertIsDisplayed()}catch(_:AssertionError){n.performScrollTo()};n.performClick()}
    private fun description(value:String){dismissExplanation();val n=ui.onNodeWithContentDescription(value);try{n.assertIsDisplayed()}catch(_:AssertionError){n.performScrollTo()};n.performClick()}
    private fun waitText(text:String){ui.waitUntil(20000){ui.onAllNodesWithText(text,substring=true).fetchSemanticsNodes().isNotEmpty()}}
    private fun screenshot(name:String){ui.waitForIdle();Thread.sleep(250);val i=InstrumentationRegistry.getInstrumentation();Assert.assertNotEquals("System UI overlay obscures evidence","com.android.systemui",i.uiAutomation.rootInActiveWindow?.packageName?.toString());val f=java.io.File(i.targetContext.getExternalFilesDir(null),"ux-20261012").apply{mkdirs()};java.io.File(f,"$name.png").outputStream().use{i.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}}

    @Test fun sceneStyleAndMenuGridDetailsKeepDraftAndLocks(){
        val id=meal();launch(id);click("选择菜单");waitText("场合与风格")
        click("春节团圆");click("清爽家常");click("丰盛待客")
        ui.onNodeWithContentDescription("春节团圆，2 个座位，丰盛待客").performScrollTo().assertExists();screenshot("scene-festive")
        click("商务宴请");ui.onNodeWithContentDescription("商务宴请，2 个座位，丰盛待客").performScrollTo().assertExists();screenshot("scene-business")
        click("继续：本餐条件");waitText("本餐条件")
        ui.onNodeWithText("这餐的风格").assertDoesNotExist()
        val answer=runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest").getJSONObject("answers")}
        Assert.assertEquals("商务宴请",answer.str("occasion"));Assert.assertEquals("丰盛待客",answer.str("style"))
        click("继续：挑主菜");waitText("挑主菜");ui.onNodeWithText("这餐的风格").assertDoesNotExist()
        restore.emulateSavedInstanceStateRestore();click("生成菜单初案");waitText("调整菜单")
        var session=runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest")}
        val dish=session.list("items").first{!it.optBoolean("locked")};val name=dish.str("name");val recipeId=dish.getLong("recipeId")
        description("$name，详情");waitText("食材用量");screenshot("menu-large-detail")
        click("关闭");description("$name，锁定")
        ui.waitUntil(15000){runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest").list("items").any{it.getLong("recipeId")==recipeId&&it.optBoolean("locked")}}}
        description("$name，取消");waitText("先解锁这道菜？");ui.onNode(hasText("取消") and hasAnyAncestor(isDialog())).performClick()
        session=runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest")}
        Assert.assertTrue(session.list("items").any{it.getLong("recipeId")==recipeId&&it.optBoolean("locked")})
        screenshot("menu-grid-locked")
        description("$name，解锁")
        ui.waitUntil(15000){runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest").list("items").any{it.getLong("recipeId")==recipeId&&!it.optBoolean("locked")}}}
        description("$name，取消")
        ui.waitUntil(15000){runBlocking{LocalApi.objectRequest("GET","/meals/$id/menu-sessions/latest").list("items").none{it.getLong("recipeId")==recipeId}}}
        click("回顾整份菜单");waitText("最终回顾");screenshot("menu-grid-review")
    }
    @Test fun participantTableAddsAndRemovesActualPeopleAfterReview(){
        val id=meal();launch(id);click("本餐人员")
        description("取消验收一号");waitText("调整本餐人员")
        waitText("人员 2 → 1 位");click("保存人员变化")
        ui.waitUntil(15000){vm.state.meal?.participants?.size==1}
        Assert.assertEquals("验收二号",runBlocking{vm.repository.meal(id)}.participants.single().name)
        description("增加用餐人数");click("添加有特点的临时客人")
        ui.onNodeWithContentDescription("称呼").performTextReplacement("新增来宾")
        ui.onNodeWithContentDescription("年龄段").performTextReplacement("成人")
        ui.onNodeWithContentDescription("过敏（逗号分隔）").performTextReplacement("花生")
        click("完成")
        waitText("人员 1 → 2 位");click("保存人员变化")
        ui.waitUntil(15000){vm.state.meal?.participants?.size==2}
        val saved=runBlocking{vm.repository.meal(id)}
        Assert.assertEquals(listOf("花生"),saved.participants.first{it.name=="新增来宾"}.allergies)
        ui.onNodeWithContentDescription("家常圆桌，2 个座位，清爽家常").assertExists();screenshot("people-grid-saved")
    }
    @Test fun groupedSettingsGuardUnsavedDefaultsAndShowDetailsOnlyOnDemand(){
        val before=runBlocking{LocalApi.objectRequest("GET","/preferences")}
        try{
            launch(meal());click("我的")
            ui.onNodeWithContentDescription("默认地区").assertDoesNotExist()
            ui.onNodeWithContentDescription("朗读做饭步骤").assertDoesNotExist();screenshot("settings-grouped")
            click("地区与用餐默认值");waitText("保存默认值")
            ui.onNodeWithContentDescription("常用场合").performScrollTo().performTextReplacement("体验验收场合")
            description("返回");waitText("放弃未保存的修改？");click("继续编辑")
            ui.onNodeWithText("体验验收场合").assertExists()
            Assert.assertEquals(before.str("defaultOccasion"),runBlocking{LocalApi.objectRequest("GET","/preferences")}.str("defaultOccasion"))
            click("保存默认值");waitText("默认值已保存");description("返回")
            click("交互偏好");ui.onNodeWithContentDescription("朗读做饭步骤").assertExists();screenshot("settings-interaction")
        }finally{
            runBlocking{val now=LocalApi.objectRequest("GET","/preferences");LocalApi.objectRequest("PUT","/preferences",JSONObject(before.toString()).put("expectedVersion",now.optLong("version")))}
        }
    }
    @Test fun bundledPhotosHaveSourcesAndFallbackForUnknownDish(){
        val c=InstrumentationRegistry.getInstrumentation().targetContext
        val credits=c.assets.open("recipe_photos/credits.json").bufferedReader().use{JSONArray(it.readText()).objects()}
        Assert.assertEquals(23,credits.size);Assert.assertEquals(23,credits.map{it.str("recipeName")}.distinct().size)
        credits.forEach{credit->
            Assert.assertTrue(credit.str("sourceUrl").startsWith("https://"));Assert.assertTrue(credit.str("author").isNotBlank());Assert.assertTrue(credit.str("license").isNotBlank())
            val options=BitmapFactory.Options().apply{inJustDecodeBounds=true}
            c.assets.open("recipe_photos/${credit.str("asset").substringAfterLast('/')}").use{BitmapFactory.decodeStream(it,null,options)}
            Assert.assertTrue(options.outWidth>0&&options.outHeight>0)
        }
        ui.setContent{Theme{Column{RecipePhoto("番茄炒蛋",Modifier.fillMaxWidth().height(androidx.compose.ui.unit.Dp(180f)));RecipePhoto("尚未补图的新菜",Modifier.fillMaxWidth().height(androidx.compose.ui.unit.Dp(120f)))}}}
        ui.waitForIdle();screenshot("photo-and-fallback")
    }
    @Test fun variedJsonResponsesStayCompleteWithoutMutatingMeal(){
        val id=meal();val before=runBlocking{vm.repository.meal(id)}
        runBlocking{repeat(30){index->
            Assert.assertEquals(id,LocalApi.objectRequest("GET","/meals/$id").getLong("id"))
            Assert.assertTrue(LocalApi.objectRequest("GET","/preferences").str("regionCode").isNotBlank())
            if(index%5==0)Assert.assertTrue(LocalApi.arrayRequest("/recipes").objects().any{it.str("name")=="番茄炒蛋"})
        }}
        val after=runBlocking{vm.repository.meal(id)}
        Assert.assertEquals(before.version,after.version);Assert.assertEquals(before.participants,after.participants)
    }
    @Test fun compactGridsAndSettingsRemainReadableAcross36Layouts(){
        var profile by mutableStateOf(Triple(393,1f,"menu"))
        val pixels=ui.activity.resources.displayMetrics.widthPixels
        val people=listOf("家常口味（示例）","临时朋友","喜辣口味（示例）","清淡口味（示例）").map{JSONObject().put("displayName",it).put("ageGroup","成人").put("notes","用餐示例")}
        val names=listOf("番茄炒蛋","香菇青菜","蒸南瓜","白米饭")
        ui.setContent{Theme{CompositionLocalProvider(LocalDensity provides Density(pixels/profile.first.toFloat(),profile.second),LocalReduceMotion provides true){key(profile){
            when(profile.third){
                "menu"->PageColumn{RecipeTileGrid(names,{it}){name->RecipeTile(name,listOf(RecipeTileAction("取消"){},RecipeTileAction("锁定"){},RecipeTileAction("详情"){}))}}
                "people"->PageColumn{DiningTablePreview("周末家宴","清爽家常",4,onAdd={},onRemove={});CompactPeopleGrid(people,onRemove={}){}}
                else->SettingsScreen(vm,onNavigate={}){}
            }
        }}}}
        val failures=mutableListOf<String>()
        for(page in listOf("menu","people","settings"))for(width in listOf(320,360,393,430))for(scale in listOf(1f,1.3f,2f)){
            ui.runOnUiThread{profile=Triple(width,scale,page)};ui.waitForIdle()
            val matcher=when(page){"menu"->hasContentDescription("番茄炒蛋，详情");"people"->hasContentDescription("家常口味（示例）详情");else->hasText("交互偏好")}
            val action=ui.onNode(matcher);try{action.assertIsDisplayed()}catch(_:AssertionError){action.performScrollTo()};action.assertIsDisplayed()
            val bounds=action.fetchSemanticsNode().boundsInRoot
            Assert.assertTrue("$page $width $scale action width",bounds.left>=-1&&bounds.right<=pixels+1)
            val layouts=mutableListOf<TextLayoutResult>()
            for(node in ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),useUnmergedTree=true).fetchSemanticsNodes()){
                layouts.clear();node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult){null}?.action?.invoke(layouts)
                for(layout in layouts){
                    val overflow=(0 until layout.lineCount).any{line->layout.getLineRight(line)-layout.getLineLeft(line)>layout.size.width+1f||layout.getLineBottom(line)>layout.size.height+1f||layout.isLineEllipsized(line)}
                    if(overflow)failures+="$page $width $scale clipped ${layout.layoutInput.text}"
                }
            }
            screenshot("layout-$page-${width}dp-font$scale")
        }
        Assert.assertTrue(failures.joinToString("\n"),failures.isEmpty())
    }
}
