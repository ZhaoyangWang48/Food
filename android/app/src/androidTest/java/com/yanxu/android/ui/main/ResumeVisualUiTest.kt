package com.yanxu.android.ui.main

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import org.junit.*

class ResumeVisualUiTest{
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private fun screenshot(name:String){
        ui.waitForIdle();Thread.sleep(200)
        val i=InstrumentationRegistry.getInstrumentation()
        Assert.assertNotEquals("System error overlay","com.android.systemui",i.uiAutomation.rootInActiveWindow?.packageName?.toString())
        val folder=java.io.File(i.targetContext.getExternalFilesDir(null),"resume-evidence").apply{mkdirs()}
        java.io.File(folder,"$name.png").outputStream().use{i.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun sixTableThemesAndLargeGroupsRemainTruthfulOnSmallScreens(){
        val scenes=listOf("家常便饭","春节团圆","商务宴请","生日聚会","中秋团圆","户外野餐")
        var scene by mutableStateOf(scenes.first())
        var count by mutableIntStateOf(8)
        var scale by mutableFloatStateOf(1f)
        var width by mutableIntStateOf(393)
        ui.setContent{val normal=LocalDensity.current;CompositionLocalProvider(LocalDensity provides Density(normal.density,scale),LocalReduceMotion provides true){FarmhouseTheme{Box(Modifier.width(width.dp)){PageColumn{DiningTablePreview(scene,"清爽家常",count,onAdd={count++},onRemove={count--})}}}}}
        for(s in scenes){ui.runOnUiThread{scene=s};ui.waitForIdle();ui.onNodeWithContentDescription("${diningTheme(s,"清爽家常").label}，8 个座位，清爽家常").assertExists();screenshot("table-${diningTheme(s,"清爽家常").name}")}
        for(n in listOf(0,1,12,13,25))for(font in listOf(1f,2f)){
            ui.runOnUiThread{count=n;width=320;scale=font};ui.waitForIdle()
            ui.onNodeWithContentDescription("${diningTheme(scene,"清爽家常").label}，$n 个座位，清爽家常").assertExists()
            Assert.assertEquals(n,diningSeatGroups(n).sum())
            if(n==13&&font==1f)screenshot("table-13-small")
        }
        ui.runOnUiThread{count=13;scale=1f};ui.onNodeWithContentDescription("增加用餐人数").performClick();ui.runOnIdle{Assert.assertEquals(14,count)}
        ui.onNodeWithContentDescription("减少用餐人数").performClick();ui.runOnIdle{Assert.assertEquals(13,count)}
    }
    @Test fun allToolIllustrationsRenderWithoutFoodSpecificAssets(){
        val tools=listOf(Art.CutTools,Art.WashTools,Art.PrepareTools,Art.WokTools,Art.PanTools,Art.FryTools,Art.BoilTools,Art.SteamTools,Art.OvenTools,Art.WaitTools)
        var art by mutableStateOf(tools.first())
        ui.setContent{FarmhouseTheme{Column{TextForTest(art.name);Artwork(art,Modifier.fillMaxWidth().height(280.dp))}}}
        tools.forEach{a->ui.runOnUiThread{art=a};ui.waitForIdle();ui.onNodeWithText(a.name).assertExists();screenshot("tools-${a.name}")}
    }
}
@Composable private fun TextForTest(text:String){androidx.compose.material3.Text(text)}
