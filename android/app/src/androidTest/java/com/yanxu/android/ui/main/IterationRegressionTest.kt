package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.lifecycle.ViewModelStore
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.meal.ShoppingScreen
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.*
import java.net.SocketTimeoutException

/** Deterministic network failures and delayed responses, with real Compose navigation. */
class IterationRegressionTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    private lateinit var vm:FoodViewModel
    private lateinit var repository:FakeRepository
    private val restore by lazy{StateRestorationTester(ui)}

    @Before fun setup(){
        repository=FakeRepository()
        ui.runOnUiThread{
            val app=ui.activity.application as Application
            app.getSharedPreferences("shopping-purchase-journal",0).edit().clear().commit()
            app.getSharedPreferences("food-ui",0).edit().putLong("current-meal",101).apply()
            vm=FoodViewModel(app,repository)
            store.put("iteration",vm)
            vm.preferences(reduce=true,touch=false)
        }
        ui.waitUntil(5000){!vm.state.loading}
    }
    @After fun cleanup(){ui.runOnUiThread{store.clear()}}
    private fun launch(){restore.setContent{FarmhouseTheme{MainScreen(vm=vm)}}}

    @Test fun failedProfileLoadKeepsSnapshotsAndBlocksOnlyUnresolvedPeople(){
        repository.failProfiles=true
        launch()
        ui.onNodeWithText("本餐人员").assertIsDisplayed().performClick()
        ui.onNodeWithText("编辑本餐安排与人员").performScrollTo().performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("档案读取失败，请重试").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("下一步").performScrollTo().assertIsEnabled()
        ui.onAllNodes(hasSetTextAction())[0].performTextReplacement("保留修改的聚餐名称")
        ui.onNodeWithText("档案读取失败，请重试").assertExists()
        ui.onNodeWithText("下一步").performScrollTo().performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("2 / 3 · 用餐人员").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("原有家人").assertExists()
        ui.onNodeWithText("原有朋友").assertExists()
        ui.onNodeWithContentDescription("原有家人详情").performScrollTo().performClick()
        ui.onNodeWithText("过敏：花生").assertExists()
        ui.onNodeWithText("关闭").performClick()
        ui.onNodeWithText("下一步").performScrollTo().assertIsNotEnabled()
        repository.failProfiles=false
        ui.onNodeWithText("重新连接").performScrollTo().performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("档案读取失败，请重试").fetchSemanticsNodes().isEmpty()}
        ui.onNodeWithText("下一步").performScrollTo().assertIsEnabled()
        ui.onNodeWithText("原有家人").assertExists()
        ui.onNodeWithText("原有朋友").assertExists()
        restore.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("原有朋友").assertExists()
        ui.onNodeWithText("下一步").performScrollTo().performClick()
        ui.onNodeWithText("保留修改的聚餐名称").assertExists()
        ui.onNodeWithText("2 人：原有家人、原有朋友").assertExists()
        // Review only: a failed initialization never issued a write to any service.
    }

    @Test fun changedLibraryProfileDoesNotMisrepresentMealRestrictionSnapshot(){
        repository.profileRows=listOf(JSONObject().put("id",7).put("displayName","长期档案已改名").put("ageGroup","成人").put("allergies",org.json.JSONArray()).put("dietaryRestrictions",org.json.JSONArray()))
        launch()
        ui.onNodeWithText("本餐人员").assertIsDisplayed().performClick()
        ui.onNodeWithText("编辑本餐安排与人员").performScrollTo().performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("下一步").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("下一步").performScrollTo().performClick()
        ui.onNodeWithText("原有家人").assertExists()
        ui.onNodeWithText("长期档案已改名").assertDoesNotExist()
        ui.onNodeWithContentDescription("原有家人详情").performScrollTo().performClick()
        ui.onNodeWithText("过敏：花生").assertExists()
        ui.onNodeWithText("关闭").performClick()
        ui.onNodeWithText("下一步").performScrollTo().performClick()
        ui.onNodeWithText("2 人：原有家人、原有朋友").assertExists()
    }

    @Test fun stoppedServiceHasRecoveryActionAndRetryLoadsSavedMeal(){
        repository.readMeal={throw java.net.ConnectException("Connection refused")}
        ui.runOnUiThread{vm.refresh()}
        ui.waitUntil(5000){vm.state.error!=null}
        launch()
        ui.onNodeWithText("无法连接聚餐服务。请在电脑上运行‘启动二阶段试用’，保持 Docker 与服务运行，再点击重试").assertExists()
        repository.readMeal={repository.first.copy(title="恢复后的聚餐")}
        ui.onNodeWithText("重新连接").assertIsDisplayed().performClick()
        ui.waitUntil(5000){vm.state.error==null&&vm.state.meal?.title=="恢复后的聚餐"}
        ui.onNodeWithText("恢复后的聚餐").assertExists()
    }

    @Test fun oldMealFailureCannotReplaceNewMealLoadingState(){
        val oldEntered=CompletableDeferred<Unit>()
        val failOld=CompletableDeferred<Unit>()
        val newEntered=CompletableDeferred<Unit>()
        val finishNew=CompletableDeferred<Unit>()
        repository.readMeal={id->
            if(id==101L){oldEntered.complete(Unit);failOld.await();throw SocketTimeoutException("old meal timed out")}
            else{newEntered.complete(Unit);finishNew.await();repository.second}
        }
        ui.runOnUiThread{vm.refresh()}
        ui.waitUntil(5000){oldEntered.isCompleted}
        ui.runOnUiThread{vm.select(102)}
        failOld.complete(Unit)
        ui.waitUntil(5000){newEntered.isCompleted}
        ui.runOnIdle{Assert.assertTrue(vm.state.loading);Assert.assertNull(vm.state.error);Assert.assertNull(vm.state.meal)}
        finishNew.complete(Unit)
        ui.waitUntil(5000){!vm.state.loading}
        ui.runOnIdle{Assert.assertEquals(102L,vm.state.meal?.id);Assert.assertNull(vm.state.error)}
    }

    @Test fun oneTapPurchaseMovesToBoughtAndUncheckReturnsItToPending(){
        repository.first=repository.first.copy(status="SHOPPING")
        val legacy=line(30,"旧购青菜",true).copy(canPurchase=false,canUndo=false,consumedQuantity=null,reversibleQuantity="0",undoReason="旧采购缺少批次分摊证据")
        repository.purchase=ShoppingData(4,"OPEN",listOf(line(40,"待购番茄",false)),null,1,false,listOf(legacy),3)
        ui.runOnUiThread{vm.refresh()}
        ui.waitUntil(5000){vm.state.shopping?.batchId==4L}
        launch()
        ui.onNodeWithText("查看采购").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("待购番茄，买到了，立即入库").performClick()
        ui.waitUntil(5000){repository.commands.size==1&&ui.onAllNodesWithText("当前食材已备齐").fetchSemanticsNodes().isNotEmpty()}
        ui.onNodeWithText("记录购买").assertDoesNotExist()
        ui.onNodeWithText("已购买").performClick()
        ui.onNodeWithText("待购番茄").assertIsDisplayed()
        ui.onNodeWithText("旧购青菜").performScrollTo().performClick()
        ui.onNodeWithContentDescription("已买总量（克）").assertIsNotEnabled()
        ui.onNodeWithContentDescription("实付单价（元/克，可不填）").assertIsEnabled()
        ui.onNodeWithText("撤销购买").assertDoesNotExist()
        ui.onNodeWithContentDescription("收起购买信息").performScrollTo().performClick()
        ui.onNodeWithContentDescription("待购番茄，取消购买").performScrollTo().performClick()
        ui.waitUntil(5000){repository.commands.size==2&&repository.purchase.lines.any{it.id==40L}}
        ui.onNodeWithText("待购买").performScrollTo().performClick()
        ui.onNodeWithText("待购番茄").assertExists()
        ui.runOnIdle{
            Assert.assertEquals("100",repository.commands[0].quantity)
            Assert.assertNull(repository.commands[0].actualUnitPrice)
            Assert.assertFalse(repository.commands[1].desiredState)
            Assert.assertEquals("0",repository.commands[1].quantity)
        }
    }

    @Test fun timeoutKeepsTypedAmountAndRetriesSameKeyAfterUiRestore(){
        repository.first=repository.first.copy(status="SHOPPING")
        repository.purchase=ShoppingData(4,"OPEN",listOf(line(40,"断网番茄",false)),null,1,false,mealVersion=3)
        repository.loseNextResponse=true
        ui.runOnUiThread{vm.refresh()}
        ui.waitUntil(5000){vm.state.shopping?.batchId==4L}
        launch()
        ui.onNodeWithText("查看采购").assertIsDisplayed().performClick()
        ui.onNodeWithText("断网番茄").performClick()
        ui.onNodeWithContentDescription("已买总量（克）").performTextReplacement("45")
        ui.onNodeWithContentDescription("实付单价（元/克，可不填）").performTextReplacement("0.02")
        ui.onNodeWithText("保存并入库").performScrollTo().performClick()
        ui.waitUntil(5000){ui.onAllNodesWithText("重试").fetchSemanticsNodes().isNotEmpty()}
        restore.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("重试").performScrollTo().performClick()
        ui.waitUntil(5000){repository.commands.size==2&&ui.onAllNodesWithText("重试").fetchSemanticsNodes().isEmpty()}
        ui.onNodeWithText("已购买").performScrollTo().performClick()
        ui.onNodeWithText("断网番茄").assertIsDisplayed()
        ui.runOnIdle{
            Assert.assertEquals(repository.commands[0],repository.commands[1])
            Assert.assertEquals("45",repository.purchase.purchasedLines.single().bought)
            Assert.assertEquals("0.02",repository.purchase.purchasedLines.single().actualPrice)
            Assert.assertEquals("55",repository.purchase.lines.single().quantity)
        }
    }

    private fun line(id:Long,name:String,checked:Boolean)=ShoppingLine(id,id,name,"蔬菜","100","克","0.006","参考来源","",checked,if(checked)"40"else null,null,version=3,canPurchase=true,canUndo=checked,reversibleQuantity=if(checked)"40"else"0",consumedQuantity="0",suggestedPurchaseQuantity=if(checked)"140"else"100")
    private class FakeRepository:FoodRepository(){
        var first=MealData(101,"本轮测试聚餐","家庭聚餐","",null,"DRAFT",3,true,listOf(Participant("原有家人","成人",listOf("花生"),emptyList(),7),Participant("原有朋友","成人",emptyList(),listOf("虾"))),emptyList())
        val second=first.copy(id=102,title="切换后的聚餐")
        var failProfiles=false
        var profileRows:List<JSONObject> = emptyList()
        var readMeal:suspend (Long)->MealData={id->if(id==101L)first else second}
        var purchase=ShoppingData(null,"NONE",emptyList(),null,0,false)
        val commands=java.util.concurrent.CopyOnWriteArrayList<ShoppingPurchaseCommand>()
        val receipts=mutableMapOf<String,ShoppingData>()
        var loseNextResponse=false
        override suspend fun profiles():List<JSONObject>{if(failProfiles)error("档案读取失败，请重试");return profileRows}
        override suspend fun meals()=listOf(first,second)
        override suspend fun meal(id:Long)=readMeal(id)
        override suspend fun shopping(id:Long)=purchase
        override suspend fun setPurchased(mealId:Long,lineId:Long,command:ShoppingPurchaseCommand):ShoppingData {
            commands+=command
            receipts[command.operationKey]?.let{return it}
            val old=(purchase.lines+purchase.purchasedLines).first{it.id==lineId}
            val quantity=command.quantity.toBigDecimal()
            val missing=(java.math.BigDecimal("100")-quantity).max(java.math.BigDecimal.ZERO)
            val bought=old.copy(bought=command.quantity,checked=command.desiredState,actualPrice=command.actualUnitPrice?:old.actualPrice,version=old.version+1,canUndo=quantity>java.math.BigDecimal.ZERO,reversibleQuantity=command.quantity,consumedQuantity="0")
            val pending=purchase.lines.filterNot{it.id==lineId}+if(missing>java.math.BigDecimal.ZERO)listOf(bought.copy(quantity=missing.toPlainString(),suggestedPurchaseQuantity="100"))else emptyList()
            val purchased=purchase.purchasedLines.filterNot{it.id==lineId}+if(command.desiredState)listOf(bought)else emptyList()
            purchase=purchase.copy(status=if(pending.isEmpty())"COMPLETED"else"OPEN",lines=pending,purchasedLines=purchased,mealVersion=purchase.mealVersion+1)
            receipts[command.operationKey]=purchase
            if(loseNextResponse){loseNextResponse=false;throw SocketTimeoutException("response lost after commit")}
            return purchase
        }
        override suspend fun purchaseOperation(mealId:Long,operationKey:String)=receipts[operationKey]?:throw ApiException(404,"没有回执")
        override suspend fun schedule(id:Long)=ScheduleData(id,3,null,null,"","","NONE",null,"","",null,emptyList())
    }
}
