package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.cooking.CookingSpace
import com.yanxu.android.ui.meal.ShoppingScreen
import org.junit.*
import org.json.JSONArray
import org.json.JSONObject

/** Compose density reproduces dp widths; no device or user's font settings are changed. */
class PhaseFiveLayoutTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val store=ViewModelStore()
    private lateinit var vm:FoodViewModel
    private var operationRequests=0
    private var profile by mutableStateOf(Triple(393,1f,"home"))
    @Before fun setup(){
        val app=ui.activity.application as Application
        val task=CookingTask(920001,"清炒时蔬",3,"锅热后倒入青菜，沿锅边翻动，使叶片均匀受热。",480,480,true,"炒锅","","RUNNING",1,"",0,480,shortTitle="翻炒蔬菜",heatLevel="大火",completionCriteria="菜叶变软、颜色鲜亮，菜梗仍有脆感。",technique="分次下锅，避免大量出水。",timerSource="EPOCH")
        val next=task.copy(id=920002,dish="香煎鸡胸肉",instruction="放入鸡胸肉，先煎至表面金黄再翻面。",shortTitle="香煎鸡胸肉",state="NOT_STARTED",remaining=300,duration=300,version=0)
        val rice=task.copy(id=920003,dish="米饭",instruction="保持锅盖合拢，等待焖饭完成。",shortTitle="焖饭并检查",state="RUNNING",active=false,equipment="电饭煲",remaining=1200,duration=1800)
        val meal=MealData(9200,"周末家宴","周末家宴","",null,"COOKING",6,true,listOf("家人一","家人二","朋友一","朋友二").map{Participant(it,"成人",emptyList(),emptyList())},emptyList())
        val partialPurchase=ShoppingLine(9001,1,"青菜","蔬果","500","克",null,"","",true,"100","0.02",canPurchase=true,suggestedPurchaseQuantity="600")
        val shopping=ShoppingData(900,"OPEN",listOf(
            partialPurchase,
            ShoppingLine(9002,2,"鸡胸肉","肉类","400","克",null,"","",false,null,null,canPurchase=true,suggestedPurchaseQuantity="400"),
            ShoppingLine(9003,3,"番茄","蔬果","300","克",null,"","",false,null,null,canPurchase=true,suggestedPurchaseQuantity="300")
        ),null,3,false,purchasedLines=listOf(partialPurchase),mealVersion=6)
        val plan=ScheduleData(9200,6,900,1,"SPEED","OPTIMAL","ACTIVE",1800,"","",null,listOf(task,next,rice),CookingAction(task,"COMPLETE","完成并继续",true),CookingAction(next,"START","接下来",false,"当前步骤完成后检查依赖与厨具"),listOf(CookingAction(rice,"WAIT","等待",true)),serverNowEpochMillis=System.currentTimeMillis(),totalTaskCount=3)
        val repo=object:FoodRepository(){
            override suspend fun meals()=listOf(meal)
            override suspend fun meal(id:Long)=meal
            override suspend fun shopping(id:Long)=shopping
            override suspend fun schedule(id:Long)=plan
            override suspend fun cookingCommand(command:CookingCommand):JSONObject{operationRequests++;return JSONObject().put("message","unexpected automatic write")}
        }
        ui.runOnUiThread{vm=FoodViewModel(app,repo);store.put("layout",vm);vm.preferences(reduce=true,touch=false,readSteps=false);vm.select(meal.id)}
        ui.waitUntil(5000){!vm.state.loading}
    }
    @After fun close(){ui.runOnUiThread{store.clear()}}
    @Test fun allCoreLayoutsHaveReadableActionsAtFourWidthsAndThreeFontScales(){
        val screenPixels=ui.activity.resources.displayMetrics.widthPixels
        ui.setContent{FarmhouseTheme{
            CompositionLocalProvider(LocalDensity provides Density(screenPixels/profile.first.toFloat(),profile.second),LocalReduceMotion provides true,LocalHaptics provides false){
                key(profile){when(profile.third){
                    "home"->MainScreen(vm=vm)
                    "shopping"->Column(Modifier.fillMaxSize()){PageHeader("采购清单",{});ShoppingScreen(vm){}}
                    else->CookingSpace(vm,{}, {})
                }}
            }
        }}
        val instrumentation=InstrumentationRegistry.getInstrumentation()
        val folder=java.io.File(instrumentation.targetContext.getExternalFilesDir(null),"phase5-evidence/layouts").apply{mkdirs()}
        val diagnostics=JSONArray()
        val failures=mutableListOf<String>()
        fun capture(name:String){java.io.File(folder,"$name.png").outputStream().use{instrumentation.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}}
        fun textLayouts(page:String,width:Int,scale:Float,position:String){
            for(node in ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text),useUnmergedTree=true).fetchSemanticsNodes()){
                val layouts=mutableListOf<TextLayoutResult>()
                node.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult){null}?.action?.invoke(layouts)
                layouts.forEach{layout->
                    val record=JSONObject().put("page",page).put("widthDp",width).put("fontScale",scale).put("position",position)
                        .put("text",layout.layoutInput.text.text).put("bounds",node.boundsInRoot.toString())
                        .put("size",layout.size.toString()).put("constraints",layout.layoutInput.constraints.toString())
                        .put("paragraphWidth",layout.multiParagraph.width).put("paragraphHeight",layout.multiParagraph.height)
                        .put("overflowWidth",layout.didOverflowWidth).put("overflowHeight",layout.didOverflowHeight)
                        .put("hasVisualOverflow",layout.hasVisualOverflow).put("exceededMaxLines",layout.multiParagraph.didExceedMaxLines)
                        .put("fontSize",layout.layoutInput.style.fontSize.toString()).put("lineHeight",layout.layoutInput.style.lineHeight.toString())
                        .put("density",layout.layoutInput.density.density).put("layoutFontScale",layout.layoutInput.density.fontScale)
                        .put("lines",JSONArray().apply{for(line in 0 until layout.lineCount)put(JSONObject().put("top",layout.getLineTop(line)).put("bottom",layout.getLineBottom(line)).put("left",layout.getLineLeft(line)).put("right",layout.getLineRight(line)).put("start",layout.getLineStart(line)).put("end",layout.getLineEnd(line)).put("ellipsis",layout.isLineEllipsized(line)))})
                    // Paragraph width may remain at the pre-intrinsic max constraint even when
                    // Compose reduces Text to its glyph width. Check actual line spans instead.
                    val lineOverflow=(0 until layout.lineCount).any{line->
                        layout.getLineRight(line)-layout.getLineLeft(line)>layout.size.width+1f ||
                            layout.getLineTop(line)<-1f || layout.getLineBottom(line)>layout.size.height+1f || layout.isLineEllipsized(line)
                    }
                    val incomplete=layout.multiParagraph.didExceedMaxLines || (layout.lineCount>0&&layout.getLineEnd(layout.lineCount-1)<layout.layoutInput.text.length)
                    record.put("actualLineOverflow",lineOverflow).put("incompleteText",incomplete)
                    diagnostics.put(record)
                    if(lineOverflow||incomplete)failures+="$page $width $scale $position text clipped: ${layout.layoutInput.text.text}; size=${layout.size}; constraints=${layout.layoutInput.constraints}; paragraph=${layout.multiParagraph.width}x${layout.multiParagraph.height}; width=${layout.didOverflowWidth}; height=${layout.didOverflowHeight}"
                }
            }
        }
        for(page in listOf("home","shopping","cooking"))for(width in listOf(320,360,393,430))for(scale in listOf(1f,1.3f,2f)){
            ui.runOnUiThread{profile=Triple(width,scale,page)}
            ui.waitForIdle();Thread.sleep(100)
            val prefix="$page-${width}dp-font$scale"
            if (width == 393 && scale == 1f) capture(prefix)
            textLayouts(page,width,scale,"top")
            if(page=="shopping")ui.onNodeWithText("0/3 项已购买").assertIsDisplayed()
            val matcher=when(page){"home"->(hasText("进入做饭空间") or hasContentDescription("进入做饭空间")) and hasClickAction();"shopping"->hasContentDescription("青菜，买到了，立即入库");else->hasText("这步完成")}
            try {
                if(page=="shopping")ui.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)).performScrollToNode(matcher)
                val action=ui.onNode(matcher)
                if (page == "shopping" && !action.isDisplayed()) action.performScrollTo()
                action.assertIsDisplayed().assertIsEnabled()
                val bounds=action.fetchSemanticsNode().boundsInRoot
                Assert.assertTrue("$page $width $scale action outside width: $bounds",bounds.left>=-1&&bounds.right<=screenPixels+1)
                if (width == 393 && scale == 1f) capture("$prefix-action")
                textLayouts(page,width,scale,"action")
            }catch(e:AssertionError){failures+="$page $width $scale action: ${e.message}"}
            java.io.File(folder,"text-layout-diagnostics.json").writeText(diagnostics.toString(2))
            java.io.File(folder,"layout-failures.txt").writeText(failures.joinToString("\n\n"))
        }
        Assert.assertTrue("${failures.size} layout failures; see phase5-evidence/layouts/text-layout-diagnostics.json and layout-failures.txt\n${failures.take(6).joinToString("\n")}",failures.isEmpty())
    }
    @Test fun optionalSpeechDoesNotAdvanceStepsAndCanBeDisabled(){
        var exitCount=0
        val before=vm.state.schedule!!.tasks.map{Triple(it.id,it.state,it.version)}
        ui.runOnUiThread{vm.preferences(readSteps=true)}
        ui.setContent{FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true,LocalHaptics provides false){CookingSpace(vm,{exitCount++},{})}}}
        ui.onNodeWithText("这步完成").assertIsEnabled()
        Thread.sleep(2500)
        ui.runOnIdle{Assert.assertEquals(0,operationRequests);Assert.assertEquals(before,vm.state.schedule!!.tasks.map{Triple(it.id,it.state,it.version)})}
        ui.runOnUiThread{vm.preferences(readSteps=false)}
        ui.waitForIdle()
        ui.onNodeWithText("这台设备的中文朗读暂不可用",substring=true).assertDoesNotExist()
        ui.onNodeWithContentDescription("返回").performClick()
        ui.runOnIdle{Assert.assertEquals(1,exitCount);Assert.assertFalse(vm.speech);Assert.assertEquals(0,operationRequests)}
    }

}
