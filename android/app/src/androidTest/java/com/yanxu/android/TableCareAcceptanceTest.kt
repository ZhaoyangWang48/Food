package com.yanxu.android

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.ui.components.participantDiningGroups
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.meal.MenuCareScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException

/** Offline fixtures are explicitly labelled. These assertions inspect the production care layout. */
class TableCareAcceptanceTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private val evidence get()=File(ui.activity.getExternalFilesDir(null),"table-care-stageC").apply{mkdirs()}
    private data class Case(val people:Int,val dishes:Int,val scale:Float,val reduced:Boolean,val sessionId:Long)
    private val names=listOf("宫保鸡丁","冬瓜排骨汤","番茄炒蛋","黄瓜拌木耳","清蒸鲈鱼","烤南瓜","白米饭","麻婆豆腐")
    private val assets=listOf("dish.kung_pao_chicken","dish.wintermelon_rib_soup","dish.tomato_egg","dish.cucumber_wood_ear","dish.steamed_bass","dish.roasted_pumpkin","dish.white_rice","dish.mapo_tofu")
    private fun card(index:Int)=JSONObject().put("recipeId",1001+index).put("name",names.getOrElse(index){"测试自建菜谱${index+1}"})
        .put("assetKey",assets.getOrNull(index)?:JSONObject.NULL).put("servings","4").put("locked",index==1).put("role","配菜")
    private fun issue(recipeId:Long?,person:Int,source:String="ALLERGY",status:String="CONFLICT")=JSONObject()
        .put("recipeId",recipeId?:JSONObject.NULL).put("participantKey","fixture-$person").put("participantName","客人${person+1}")
        .put("source",source).put("category",if(status=="CONFLICT")source else "VERIFY").put("status",status)
        .put("severity",if(status=="MISSING")"INFO"else if(source=="DISLIKE")"SOFT"else"HARD")
        .put("restriction",if(status=="UNRESOLVED")"待说明限制"else if(source=="DISLIKE")"不喜欢"else"花生").put("matchedIngredient",if(source=="DISLIKE")"大米"else"花生")
    private fun fixture(c:Case,version:Long=1,unknown:Boolean=false,candidates:Boolean=false):JSONObject {
        val rows=(0 until c.people).map{i->
            val information=listOf("ALLERGY","DIETARY_RESTRICTION","DISLIKE").map{source->
                val unknownField=unknown&&i==0&&source=="ALLERGY"
                val knownField=source=="DISLIKE"||(i==0&&source=="ALLERGY")||(i==8&&source=="DIETARY_RESTRICTION")
                val status=if(unknownField)"UNRESOLVED"else if(knownField)"RECORDED"else"EXPLICIT_NONE"
                val values=if(unknownField)listOf("花生","待说明限制")else listOf(if(source=="DISLIKE")"大米"else if(knownField)"花生"else"无")
                JSONObject().put("source",source).put("status",status).put("values",JSONArray(values))
            }
            JSONObject().put("participantKey","fixture-$i").put("displayName","客人${i+1}")
                .put("avatarKey",if(i%2==0)"avatar.adult.masculine"else"avatar.adult.feminine").put("information",JSONArray(information))
        }
        val allIssues=mutableListOf<JSONObject>()
        if(c.people>0&&c.dishes>0)allIssues+=issue(1001,0)
        if(c.people>0&&c.dishes>6)allIssues+=issue(1007,0,"DISLIKE")
        if(c.people>8&&c.dishes>0)allIssues+=issue(1001,8,"DIETARY_RESTRICTION")
        if(unknown&&c.people>0)allIssues+=issue(null,0,"ALLERGY","UNRESOLVED")
        val items=(0 until c.dishes).map{i->JSONObject().put("card",card(i)).put("issues",JSONArray(allIssues.filter{it.optLong("recipeId")==1001L+i}))}
        return JSONObject().put("sessionId",c.sessionId).put("mealId",3).put("sessionVersion",version).put("mealVersion",2).put("currentMealVersion",2)
            .put("stale",false).put("recipeScope","FEATURED").put("participants",JSONArray(rows)).put("items",JSONArray(items)).put("issues",JSONArray(allIssues))
            .put("candidates",JSONArray(if(candidates&&!unknown)listOf(JSONObject().put("card",card(5)).put("issues",JSONArray(allIssues.filter{it.optLong("recipeId")!=1001L})))else emptyList<JSONObject>()))
            .put("canUndo",false).put("blockedReasons",JSONArray()).put("candidateBlockedReasons",JSONArray(if(unknown)listOf("客人1的过敏限制无法识别，核对后再推荐")else emptyList<String>()))
    }
    private fun prefix(value:String)=SemanticsMatcher("tag starts $value"){node->
        val tag=node.config.getOrNull(SemanticsProperties.TestTag).orEmpty()
        tag.startsWith(value)&&(value!="care-dish-"||tag.removePrefix(value).toLongOrNull()!=null)
    }
    private fun ready(matcher:SemanticsMatcher):SemanticsNodeInteraction {
        ui.waitUntil("菜单照顾页出现 $matcher", 15000){ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()}
        return ui.onAllNodes(matcher).onFirst().also{try{it.performScrollTo()}catch(error:AssertionError){if(error.message?.contains("no parent layout with a Scroll")!=true)throw error}}
    }
    private fun click(text:String)=ready(hasText(text) and hasClickAction()).performClick()
    private fun rawBounds(node:androidx.compose.ui.semantics.SemanticsNode)=Rect(node.positionInRoot,Size(node.size.width.toFloat(),node.size.height.toFloat()))
    private fun assertLayout(label:String):JSONObject {
        ui.waitForIdle()
        val nodes=ui.onAllNodes(prefix("care-person-") or prefix("care-dish-")).fetchSemanticsNodes()
        val bounds=nodes.map{it.config[SemanticsProperties.TestTag] to rawBounds(it)}
        bounds.forEach{(tag,r)->assertTrue("$label $tag has measured area",r.width>0&&r.height>0)}
        val scene=rawBounds(ui.onNodeWithTag("care-table-scene").fetchSemanticsNode())
        bounds.forEach{(tag,r)->assertTrue("$label $tag escapes the scene",r.left>=scene.left-1&&r.top>=scene.top-1&&r.right<=scene.right+1&&r.bottom<=scene.bottom+1)}
        bounds.forEachIndexed{i,a->bounds.drop(i+1).forEach{b->
            val overlapX=minOf(a.second.right,b.second.right)-maxOf(a.second.left,b.second.left)
            val overlapY=minOf(a.second.bottom,b.second.bottom)-maxOf(a.second.top,b.second.top)
            assertFalse("$label touch targets overlap ${a.first} ${a.second} and ${b.first} ${b.second}",overlapX>1f&&overlapY>1f)
        }}
        val textNodes=ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult) and hasAnyAncestor(hasTestTag("care-table-scene")),useUnmergedTree=true)
        repeat(textNodes.fetchSemanticsNodes().size){index->
            val results=mutableListOf<TextLayoutResult>()
            textNodes[index].performSemanticsAction(SemanticsActions.GetTextLayoutResult){it(results)}
            results.forEach{assertFalse("$label text clipped: ${it.layoutInput.text.text}; size=${it.size}, paragraph=${it.multiParagraph.width}x${it.multiParagraph.height}, widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}",it.hasVisualOverflow)}
        }
        return JSONObject().put("case",label).put("targets",JSONArray(bounds.map{JSONObject().put("tag",it.first).put("bounds",it.second.toString())}))
    }
    private fun shot(name:String){File(evidence,"$name.png").outputStream().use{InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it)}}

    @Test fun largeTypeDishLabelsStayInsideTheTableWithDarkDialogBarIcons() {
        val sample = Case(4, 4, 1.3f, true, 904)
        var dialogWindow: android.view.Window? = null
        ui.setContent {
            FarmhouseTheme {
                androidx.compose.ui.window.Dialog(onDismissRequest = {}, properties = androidx.compose.ui.window.DialogProperties(
                    usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
                )) {
                    com.yanxu.android.theme.WarmDialogSystemBars()
                    val view = androidx.compose.ui.platform.LocalView.current
                    SideEffect {
                        dialogWindow = generateSequence(view.parent) { it.parent }
                            .filterIsInstance<androidx.compose.ui.window.DialogWindowProvider>().first().window
                    }
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, sample.scale), LocalReduceMotion provides true) {
                        MenuCareScreen("周末家宴", 3, sample.sessionId, 1, 2, true, false, false, null,
                            onTurn = { _, _, _ -> fail("Read-only layout") }, onRetryPending = {}, onRefresh = {},
                            onBack = {}, onEditPeople = {}, onEditMenu = {}, loadPreview = { fixture(sample) })
                    }
                }
            }
        }
        ready(hasTestTag("care-person-fixture-0")).performClick()
        ready(hasTestTag("care-dish-1004"))
        val table = rawBounds(ui.onNodeWithTag("care-table-surface").fetchSemanticsNode())
        val radius = table.width * .49f
        for (index in 2..3) {
            val node = ui.onNode(hasText(names[index]) and hasAnyAncestor(hasTestTag("care-dish-${1001 + index}")),
                useUnmergedTree = true)
            val label = rawBounds(node.fetchSemanticsNode())
            // The lower corners of a dish name must clear the dark circular rim.
            for (x in listOf(label.left, label.right)) {
                val distance = kotlin.math.hypot(x - table.center.x, label.bottom - table.center.y)
                assertTrue("${names[index]} crosses the tabletop rim: $label, $table", distance < radius * .96f)
            }
        }
        ui.runOnIdle {
            val window = requireNotNull(dialogWindow)
            val bars = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            assertTrue(bars.isAppearanceLightStatusBars)
            assertTrue(bars.isAppearanceLightNavigationBars)
        }
        acceptanceEvidence("17-large-type-table-dark-icons")
    }

    @Test fun fullRosterDishAndTypographyMatrixHasDistinctReadableTargets(){
        val modes=listOf(1f to false,1.3f to false,1.3f to true)
        val cases=modes.flatMap{(scale,reduced)->listOf(0,1,4,8,9).flatMap{people->listOf(0,1,4,6,7,12).map{dishes->Triple(people,dishes,scale to reduced)}}}
            .mapIndexed{i,c->Case(c.first,c.second,c.third.first,c.third.second,200L+i)}
        var current by mutableStateOf(cases.first())
        var peopleEdits=0;var menuEdits=0;var returns=0
        val writes=mutableListOf<String>()
        val receipts=JSONArray()
        ui.setContent {FarmhouseTheme{val d=LocalDensity.current;CompositionLocalProvider(LocalDensity provides Density(d.density,current.scale),LocalReduceMotion provides current.reduced){
            MenuCareScreen("离线验收样例 · ${current.people}人${current.dishes}菜",3,current.sessionId,1,2,true,false,false,null,
                onTurn={action,_,_->writes+=action},onRetryPending={},onRefresh={},onBack={returns++},onEditPeople={peopleEdits++},onEditMenu={menuEdits++},loadPreview={fixture(current)})
        }}}
        try{cases.forEach{c->
            ui.runOnIdle{current=c}
            ready(hasText("${c.people} 人 · ${c.dishes} 道菜")).assertExists()
            val label="${c.people}p-${c.dishes}d-font${c.scale}-reduced${c.reduced}"
            if(c.people==0){click("返回编辑用餐人员");ui.onAllNodes(prefix("care-person-")).assertCountEquals(0)}
            if(c.dishes==0){click("返回调整菜单");ui.onAllNodes(prefix("care-dish-")).assertCountEquals(0)}
            if(c.people>0&&c.dishes>0){
                val groups=participantDiningGroups(c.people)
                val pages=((c.dishes+5)/6).coerceAtLeast(1)
                groups.forEachIndexed{table,count->
                    if(table>0){ready(hasTestTag("care-table-pages-next")).performClick();if(pages>1)ready(hasTestTag("care-dish-pages-previous")).performClick()}
                    repeat(pages){page->
                        if(page>0)ready(hasTestTag("care-dish-pages-next")).performClick()
                        ui.onAllNodes(prefix("care-person-")).assertCountEquals(count)
                        ui.onAllNodes(prefix("care-dish-")).assertCountEquals(minOf(6,c.dishes-page*6))
                        val ids=ui.onAllNodes(prefix("care-dish-")).fetchSemanticsNodes().map{it.config[SemanticsProperties.TestTag]}
                        assertEquals((page*6 until minOf(c.dishes,page*6+6)).map{"care-dish-${1001+it}"},ids)
                        if (page == 0 && c.dishes >= 2) {
                            ui.onNode(hasText("已保留") and hasAnyAncestor(hasTestTag("care-dish-1002")), useUnmergedTree = true).assertExists()
                        }
                        receipts.put(assertLayout("$label-table${table+1}-page${page+1}"))
                        val inspectPerson=if(c.people==9&&table==1)8 else groups.take(table).sum()
                        ready(hasTestTag("care-person-fixture-$inspectPerson")).performClick().assertIsSelected()
                        receipts.put(assertLayout("$label-table${table+1}-page${page+1}-personSelected"))
                    }
                }
            }
            if(c.people==4&&c.dishes==4)shot(label)
        }}catch(error:Throwable){shot("matrix-failure");throw error}
        finally{File(evidence,"matrix-bounds.json").writeText(receipts.toString(2))}
        ui.runOnIdle{assertEquals(18,peopleEdits);assertEquals(15,menuEdits);assertEquals(0,returns);assertTrue(writes.isEmpty())}
        File(evidence,"matrix-summary.json").writeText(JSONObject().put("configurations",90).put("layoutPages",receipts.length()).put("fontScales",JSONArray(listOf(1,1.3))).put("reducedMotionBoth",true).put("writes",0).toString(2))
    }

    @Test fun sharedMenuShowsOtherTableCausesAndOtherDishPageReminderWithoutAutoPaging(){
        val c=Case(9,7,1.3f,true,901)
        ui.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){MenuCareScreen("离线多桌验收样例",3,c.sessionId,1,2,true,false,false,null,onTurn={_,_,_->fail("Read-only inspection wrote a command")},onRetryPending={},onRefresh={},onBack={},onEditPeople={},onEditMenu={},loadPreview={fixture(c)})}}}
        ready(hasTestTag("care-person-fixture-0")).performClick()
        ready(hasText("其他菜品页还有 1 道菜涉及这位用餐者")).assertExists()
        ui.onNodeWithTag("care-dish-1007").assertDoesNotExist()
        ready(hasTestTag("care-dish-1001")).performClick()
        checkConflict("fixture-8", "客人9", "禁食“花生” · 配方含花生")
        ui.onNodeWithTag("care-person-fixture-8").assertDoesNotExist()
        ready(hasTestTag("care-table-pages-next")).performClick()
        ready(hasTestTag("care-person-fixture-8")).performClick()
        ready(hasTestTag("care-dish-1001")).performClick()
        checkConflict("fixture-0", "客人1", "过敏“花生” · 配方含花生")
        ui.onNodeWithTag("care-person-fixture-0").assertDoesNotExist()
        ready(hasTestTag("care-dish-pages-next")).performClick()
        ready(hasTestTag("care-dish-1007")).assertExists()
        assertLayout("shared-second-table-second-dish-page")
    }

    private fun checkConflict(personKey: String, personName: String, evidence: String) {
        val group = hasTestTag("care-issue-person-$personKey")
        ready(hasText(personName) and hasAnyAncestor(group)).assertIsDisplayed()
        val ingredient = hasTestTag("care-issue-$personKey-1001")
        ready(hasText(evidence) and hasAnyAncestor(ingredient) and hasAnyAncestor(group)).assertIsDisplayed()
    }

    @Test fun unknownRestrictionReadFailureRetryAndReturnDoNotWrite(){
        val c=Case(4,4,1.3f,true,902)
        var failRead=true;var reads=0;var returned=false
        ui.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){MenuCareScreen("离线故障验收样例",3,c.sessionId,1,2,true,false,false,null,
            onTurn={_,_,_->fail("Unknown restriction must not generate a write")},onRetryPending={},onRefresh={},onBack={},onEditPeople={},onEditMenu={},onReviewMenu={returned=true},loadPreview={reads++;if(failRead)throw IOException("fixture network disconnected");fixture(c,unknown=true)})}}}
        ready(hasText("重新连接") and hasClickAction()).assertExists()
        ui.runOnIdle{failRead=false}
        click("重新连接")
        ready(hasTestTag("care-dish-1001")).performClick()
        click("1 位用餐者的资料待核对")
        val group = hasAnyAncestor(hasTestTag("care-check-group-fixture-0"))
        ready(hasText("客人1") and group).assertIsDisplayed()
        ready(hasText("过敏：待说明限制\n系统暂时无法判断相关食材，请核实") and group).assertIsDisplayed()
        click("查看替换菜品")
        ready(hasText("客人1的过敏限制无法识别，核对后再推荐")).assertExists()
        ready(hasText("确认替换") and hasClickAction()).assertIsNotEnabled()
        ui.onAllNodes(prefix("care-candidate-")).assertCountEquals(0)
        click("返回圆桌")
        ready(hasTestTag("care-review") and hasText("返回菜单回顾")).performClick()
        ui.runOnIdle{assertTrue(returned);assertTrue(reads>=3)}
    }

    @Test fun lateOldGetCannotFlashBackAfterParentVersionAdvances(){
        val c=Case(4,1,1f,true,903)
        val oldRead=CompletableDeferred<Unit>()
        var version by mutableLongStateOf(1)
        var calls=0
        ui.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){MenuCareScreen("离线迟到响应验收",3,c.sessionId,version,2,true,false,false,null,
            onTurn={_,_,_->fail("Read-only fixture wrote command")},onRetryPending={},onRefresh={},onBack={},onEditPeople={},onEditMenu={},loadPreview={
                calls++;if(calls==1){withContext(NonCancellable){oldRead.await()};fixture(c,1)}else fixture(c,2).apply{getJSONArray("items").getJSONObject(0).put("card",card(5))}
            })}}}
        try{
            ui.waitUntil(10000){calls==1}
            ui.runOnIdle{version=2}
            ui.waitForIdle()
            ui.onNodeWithTag("care-dish-1001").assertDoesNotExist()
            oldRead.complete(Unit)
            ready(hasTestTag("care-dish-1006")).assertExists()
            ui.onNodeWithTag("care-dish-1001").assertDoesNotExist()
            ui.runOnIdle{assertEquals(2,calls)}
        }finally{oldRead.complete(Unit)}
    }

    @Test fun recreationKeepsUnknownOperationPausedAndRetainsChosenDish(){
        val c=Case(4,4,1f,true,904)
        val restoration=StateRestorationTester(ui)
        var pending by mutableStateOf(false)
        var writes=0;var retries=0
        restoration.setContent {FarmhouseTheme{CompositionLocalProvider(LocalReduceMotion provides true){MenuCareScreen("离线恢复验收",3,c.sessionId,1,2,true,false,pending,null,
            onTurn={action,_,_->assertEquals("REPLACE",action);writes++;pending=true},onRetryPending={retries++},onRefresh={},onBack={},onEditPeople={},onEditMenu={},loadPreview={fixture(c,candidates=it.contains("recipeId="))})}}}
        ready(hasTestTag("care-dish-1001")).performClick()
        click("查看替换菜品")
        ready(hasTestTag("care-candidate-1006")).performClick()
        click("确认替换")
        restoration.emulateSavedInstanceStateRestore()
        ready(hasText("查询并重试上次操作") and hasClickAction()).assertExists()
        ready(hasText("确认替换") and hasClickAction()).assertIsNotEnabled()
        click("查询并重试上次操作")
        ui.runOnIdle{assertEquals(1,writes);assertEquals(1,retries)}
    }
}
