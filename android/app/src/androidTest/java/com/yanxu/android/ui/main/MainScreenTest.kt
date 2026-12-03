package com.yanxu.android.ui.main

import android.app.Application
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.cooking.TaskTimer
import com.yanxu.android.ui.cooking.ParallelTaskRow
import kotlinx.coroutines.runBlocking
import org.junit.*
import org.json.JSONObject
import java.util.UUID

/** UI checks; API mutations are restricted to fixtures on the isolated 8084 service. */
class MainScreenTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    private lateinit var vm:FoodViewModel
    private val restore by lazy{StateRestorationTester(ui)}

    @Before fun setup(){
        val app=ui.activity.application as Application
        if(android.os.Build.VERSION.SDK_INT>=37)InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("pm grant ${app.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        vm=ViewModelProvider(store,ViewModelProvider.AndroidViewModelFactory.getInstance(app))[FoodViewModel::class.java]
        vm.preferences(reduce=true,touch=false)
    }
    @After fun cleanup(){ui.runOnUiThread{store.clear()}}
    private fun launch(){restore.setContent{FarmhouseTheme{MainScreen(vm=vm)}};ui.waitUntil(15000){!vm.state.loading}}

    @Test fun onlyThreeRootDestinationsAndDetailsHaveBack(){
        launch()
        ui.onNodeWithContentDescription("主导航").assertExists()
        ui.onNodeWithText("宴序").assertDoesNotExist()
        ui.onNodeWithText("资料库").performClick()
        ui.onNodeWithText("人员档案").performScrollTo().performClick()
        ui.onNodeWithContentDescription("主导航").assertDoesNotExist()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithContentDescription("主导航").assertExists()
        ui.onNodeWithText("我的").performClick()
        ui.onNodeWithText("交互偏好").performScrollTo().assertIsDisplayed()
    }

    @Test fun unsavedMealSurvivesRestorationAndNeedsDiscard(){
        launch()
        ui.onNodeWithText("新建聚餐").performScrollTo().performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextReplacement("未保存的聚餐安排")
        restore.emulateSavedInstanceStateRestore()
        ui.onNodeWithText("未保存的聚餐安排").assertExists()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("放弃未保存的修改？").assertExists()
        ui.onNodeWithText("继续编辑").performClick()
        ui.onNodeWithText("未保存的聚餐安排").assertExists()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.onNodeWithText("放弃修改").performClick()
        ui.onNodeWithText("当前聚餐").assertExists()
    }

    @Test fun zeroTimerAtDoubleFontIsReadableAndStillRequiresInspection(){
        val task=CookingTask(98,"验证等待",1,"等待结束后检查",60,0,false,"电饭煲","","RUNNING",0,"",0,60)
        ui.setContent{FarmhouseTheme{CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density,2f),LocalHaptics provides false){Column{TaskTimer(task,SystemClock.elapsedRealtime(),large=true)}}}}
        ui.onNodeWithText("00:00").assertIsDisplayed()
        ui.onNodeWithText("到时检查 · 以完成判断为准").assertIsDisplayed()
        Assert.assertEquals("RUNNING",task.state)
    }

    @Test fun parallelWaitNeedsAnExplicitCompletionEvenAtZero(){
        val task=CookingTask(99,"米饭",1,"米饭焖煮等待",60,0,false,"电饭煲","","RUNNING",60,"",0,60)
        var requests=0
        ui.setContent{FarmhouseTheme{CompositionLocalProvider(LocalHaptics provides false){Column{ParallelTaskRow(CookingAction(task,"CHECK","检查后完成",true),SystemClock.elapsedRealtime(),false){requests++}}}}}
        ui.onNodeWithText("米饭").assertIsDisplayed()
        ui.onNodeWithText("到时检查").assertIsDisplayed()
        ui.runOnIdle{Assert.assertEquals(0,requests);Assert.assertEquals("RUNNING",task.state)}
        ui.onNodeWithText("检查完成 · 米饭").performClick()
        ui.runOnIdle{Assert.assertEquals(1,requests);Assert.assertEquals("RUNNING",task.state)}
    }

    @Test fun editingSavedRecipeUsesResponseVersion(){
        Assume.assumeTrue("Recipe editing test requires the isolated service",ApiEndpoint.restBaseUrl.contains(":8084/"))
        val name="设备菜谱-${UUID.randomUUID().toString().take(8)}"
        val original=runBlocking{LocalApi.objectRequest("POST","/recipes",JSONObject().put("name",name))}
        launch()
        ui.onNodeWithText("资料库").performClick()
        ui.onNodeWithText("菜谱").performScrollTo().performClick()
        ui.waitUntil(10000){ui.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty()}
        ui.onAllNodes(hasSetTextAction())[0].performTextReplacement(name)
        ui.onNodeWithContentDescription("$name，编辑").performScrollTo().performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextReplacement(name+"已修改")
        ui.onNodeWithText("保存菜谱草稿").performScrollTo().performClick()
        ui.waitUntil(10000){!vm.state.submitting}
        ui.runOnIdle{Assert.assertNull(vm.state.error)}
        val saved=runBlocking{LocalApi.objectRequest("GET","/recipes/${original.getLong("id")}")}
        Assert.assertEquals(name+"已修改",saved.getString("name"))
        Assert.assertTrue(saved.getLong("version")>original.getLong("version"))
    }
}
