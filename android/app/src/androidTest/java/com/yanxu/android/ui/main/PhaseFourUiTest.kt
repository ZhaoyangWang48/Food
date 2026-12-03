package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.Segments
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.*
import java.net.SocketTimeoutException
import java.util.UUID

/** API writes only target the independent 8084 acceptance service. */
class PhaseFourUiTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    private lateinit var vm:FoodViewModel
    @Before fun setup(){
        Assume.assumeTrue("Use isolated P5 service",ApiEndpoint.restBaseUrl.contains(":8084/"))
        val app=ui.activity.application as Application
        if(android.os.Build.VERSION.SDK_INT>=37)InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        vm=ViewModelProvider(store,ViewModelProvider.AndroidViewModelFactory.getInstance(app))[FoodViewModel::class.java]
        vm.preferences(reduce=true,touch=false)
    }
    @After fun cleanup(){ui.runOnUiThread{store.clear()}}
    private fun click(text:String){
        val lazy=ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex))
        if(lazy.fetchSemanticsNodes().isNotEmpty())lazy[0].performScrollToNode(hasText(text))
        ui.waitUntil(20000){ui.onAllNodes(hasText(text) and isEnabled()).fetchSemanticsNodes().isNotEmpty()}
        val node=ui.onNodeWithText(text)
        try{node.performScrollTo()}catch(e:AssertionError){if(e.message?.contains("no parent layout with a Scroll")==false)throw e}
        node.performClick()
    }
    private fun screenshot(name:String){
        ui.waitForIdle();Thread.sleep(300)
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val folder=java.io.File(instrumentation.targetContext.getExternalFilesDir(null),"phase5-evidence").apply{mkdirs()}
        java.io.File(folder,"$name.png").outputStream().use{instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun oneTouchShoppingAndCookingAdvanceKeepHistoryOnExit(){
        val id=runBlocking{
            val id=LocalApi.objectRequest("POST","/meals",JSONObject().put("title","设备验收家宴").put("occasion","周末家宴").put("restrictionsConfirmed",true).put("guests",JSONArray().put(JSONObject().put("displayName","验收示例来宾").put("ageGroup","成人")))).getLong("id")
            val recipes=LocalApi.arrayRequest("/recipes").objects().filter{it.str("name") in listOf("清炒时蔬","香煎鸡胸肉","白米饭")&&it.str("status")=="USABLE"}
            Assert.assertEquals(3,recipes.size)
            val stock=LocalApi.arrayRequest("/inventory").objects().associateBy{it.getLong("ingredientId")}
            val pivot=recipes.firstNotNullOfOrNull{recipe->recipe.list("ingredients").firstOrNull{ingredient->
                val inventory=stock[ingredient.optLong("ingredientId")]
                inventory!=null&&ingredient.str("unit")==inventory.str("unit")&&(ingredient.str("quantity").toBigDecimalOrNull()?:java.math.BigDecimal.ZERO)>java.math.BigDecimal.ZERO
            }?.let{ingredient->ingredient to recipe}}
            val servings=pivot?.let{(ingredient,recipe)->
                val balance=stock.getValue(ingredient.getLong("ingredientId")).str("quantity").toBigDecimal()
                balance.multiply(recipe.str("servings").toBigDecimal()).divide(ingredient.str("quantity").toBigDecimal(),0,java.math.RoundingMode.CEILING).add(java.math.BigDecimal.ONE).max(java.math.BigDecimal("6"))
            }?:java.math.BigDecimal("6")
            Assert.assertTrue("Isolated fixture inventory is unexpectedly large",servings<=java.math.BigDecimal("10000"))
            val meal=vm.repository.meal(id)
            vm.repository.saveMenu(meal,recipes.map{MenuItem(it.getLong("id"),it.str("name"),servings.toPlainString(),false)},false)
            LocalApi.objectRequest("POST","/meals/$id/confirm")
            id
        }
        ui.runOnUiThread{vm.select(id)}
        ui.setContent{FarmhouseTheme{MainScreen(vm=vm)}}
        ui.waitUntil(20000){vm.state.meal?.id==id&&!vm.state.loading}
        click("查看采购")
        val initial=runBlocking{vm.repository.shopping(id)}
        val line=initial.lines.first()
        ui.onNodeWithContentDescription("${line.name}，买到了，立即入库").performScrollTo().performClick()
        ui.waitUntil(15000){vm.state.shopping?.purchasedLines?.any{it.id==line.id}==true}
        click("已购买");screenshot("shopping-purchased")
        ui.onNodeWithContentDescription("${line.name}，取消购买").performScrollTo().performClick()
        ui.waitUntil(15000){vm.state.shopping?.purchasedLines?.none{it.id==line.id}==true}
        click("待购买");screenshot("shopping-pending")
        runBlocking{
            var shopping=vm.repository.shopping(id)
            var guard=0
            while(shopping.lines.isNotEmpty()&&guard++<80){
                val item=shopping.lines.first()
                shopping=vm.repository.setPurchased(id,item.id,ShoppingPurchaseCommand(true,item.suggestedPurchaseQuantity,null,item.version,UUID.randomUUID().toString()))
            }
            Assert.assertTrue(shopping.lines.isEmpty())
            val meal=vm.repository.meal(id)
            val proposal=vm.repository.propose(meal,"SPEED")
            vm.repository.adopt(proposal)
        }
        ui.runOnUiThread{vm.refresh()};ui.waitUntil(15000){vm.state.meal?.status=="READY"&&vm.state.schedule?.state=="ACTIVE"}
        ui.onNodeWithContentDescription("返回").performClick()
        click("进入做饭空间")
        ui.onNodeWithContentDescription("主导航").assertDoesNotExist()
        click("开始做饭")
        ui.waitUntil(20000){vm.state.meal?.status=="COOKING"&&vm.state.schedule?.tasks?.count{it.state=="RUNNING"}==1}
        screenshot("cooking-current")
        val before=runBlocking{vm.repository.schedule(id)}
        val previous=before.currentAction!!.task
        click("完成并继续")
        ui.waitUntil(15000){vm.state.schedule?.tasks?.firstOrNull{it.id==previous.id}?.state=="COMPLETED"}
        val after=runBlocking{vm.repository.schedule(id)}
        Assert.assertEquals(before.tasks.count{it.state=="COMPLETED"}+1,after.tasks.count{it.state=="COMPLETED"})
        Assert.assertTrue(after.tasks.any{it.state=="RUNNING"})
        screenshot("cooking-continued")
        click("退出做饭空间")
        ui.onNodeWithText("退出做饭空间？").assertDoesNotExist()
        ui.onNodeWithContentDescription("主导航").assertExists()
        click("进入做饭空间")
        val reopened=runBlocking{vm.repository.schedule(id)}
        Assert.assertEquals(after.tasks.map{Triple(it.id,it.state,it.startedAt)},reopened.tasks.map{Triple(it.id,it.state,it.startedAt)})
        // Complete the fixture as explicit simulated checks, leaving no running test meal behind.
        runBlocking{
            repeat(100){
                val plan=vm.repository.schedule(id)
                val action=plan.currentAction?:return@runBlocking
                vm.repository.cookingCommand(CookingCommand(id,plan.mealVersion,if(action.task.state=="RUNNING")"ADVANCE"else"START",action.task.id,action.task.version))
            }
        }
        Assert.assertEquals("COMPLETED",runBlocking{vm.repository.meal(id)}.status)
    }
    @Test fun segmentDragOnlyChangesSelection(){
        var selected by mutableIntStateOf(0);var changes=0
        ui.setContent{FarmhouseTheme{Column(Modifier.fillMaxWidth()){Segments(listOf("待购买","已买到"),selected,{selected=it;changes++},accent=true)}}}
        ui.onNodeWithText("待购买").performTouchInput{swipeRight(startX=centerX,endX=width.toFloat()*2,durationMillis=400)}
        ui.waitForIdle()
        Assert.assertEquals(1,selected);Assert.assertEquals(1,changes)
        ui.onNodeWithText("已买到").assertIsSelected()
    }
    @Test fun committedCookingTimeoutRestoresReceiptWithoutAnotherAdvance(){
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        val prefs=ui.activity.getSharedPreferences("cooking-recovery-${UUID.randomUUID()}",0)
        val received=mutableListOf<CookingCommand>();var lookups=0
        val repo=object:FoodRepository(){
            override suspend fun cookingCommand(command:CookingCommand):JSONObject{received+=command;throw SocketTimeoutException("response lost after commit")}
            override suspend fun cookingOperation(mealId:Long,key:String):JSONObject{lookups++;Assert.assertEquals(received.single().operationKey,key);return JSONObject().put("message","已完成")}
        }
        lateinit var first:CookingOperationController;lateinit var restored:CookingOperationController
        ui.runOnUiThread{first=CookingOperationController(999,repo,prefs,scope){};first.submit(CookingCommand(999,8,"ADVANCE",12,2))}
        ui.waitUntil(10000){!first.busy&&first.pending!=null}
        ui.runOnUiThread{restored=CookingOperationController(999,repo,prefs,scope){};restored.recover()}
        ui.waitUntil(10000){!restored.busy&&restored.pending==null}
        Assert.assertEquals(1,received.size);Assert.assertEquals(1,lookups)
        scope.cancel()
    }
    @Test fun corruptCookingJournalPreservesRecordAndBlocksNewCommands(){
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        val prefs=ui.activity.getSharedPreferences("cooking-corrupt-${UUID.randomUUID()}",0)
        val storageKey="cooking-operation-${ApiEndpoint.restBaseUrl.hashCode()}-998"
        val raw="{\"operationKey\":\"damaged-operation\""
        prefs.edit().putString(storageKey,raw).commit()
        var requests=0
        val repo=object:FoodRepository(){override suspend fun cookingCommand(command:CookingCommand):JSONObject{requests++;return JSONObject().put("message","已开始")}}
        lateinit var controller:CookingOperationController
        ui.runOnUiThread{controller=CookingOperationController(998,repo,prefs,scope){};controller.submit(CookingCommand(998,5,"START_MEAL"));controller.recover()}
        ui.runOnIdle{Assert.assertTrue(controller.storageBlocked);Assert.assertEquals(0,requests);Assert.assertEquals(raw,prefs.getString(storageKey,null))}
        ui.runOnUiThread{controller.clearCorruptAfterReview()}
        ui.runOnIdle{Assert.assertFalse(controller.storageBlocked);Assert.assertNull(prefs.getString(storageKey,null));Assert.assertTrue(prefs.all.any{it.key.startsWith("$storageKey-backup-")&&it.value==raw})}
        scope.cancel()
    }

}
