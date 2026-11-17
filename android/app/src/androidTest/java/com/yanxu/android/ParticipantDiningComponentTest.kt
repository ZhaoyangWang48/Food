package com.yanxu.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.ParcelFileDescriptor
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import java.io.File
import com.yanxu.android.data.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.meal.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ParticipantDiningComponentTest {
    @get:Rule val rule=createAndroidComposeRule<ParticipantDiningPreviewActivity>()
    private fun node(index:Int)=rule.onNodeWithTag("dining-person-${ParticipantDiningPreviewActivity.fixtureKey(index)}")
    private fun avatar(index:Int)=node(index).fetchSemanticsNode().config[DiningPersonAvatar]
    private fun shell(command:String)=ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)).bufferedReader().use{it.readText()}
    private fun captureEntryFrame(label:String){
        val bitmap=rule.onRoot().captureToImage().asAndroidBitmap()
        val folder=File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),"seat-polish-frames-final").apply{mkdirs()}
        File(folder,"$label.png").outputStream().use{assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
    }

    @Test fun middleRemovalAndCrossTableKeepSameNameAvatarsAndRetainedOpacity(){
        val previous=shell("settings get global animator_duration_scale").trim().toFloatOrNull()?:1f
        try{
        shell("settings put global animator_duration_scale 1")
        rule.waitForIdle()
        rule.runOnUiThread{rule.activity.reduced=true;rule.activity.showCount(7)}
        rule.waitForIdle()
        rule.runOnUiThread{rule.activity.reduced=false}
        rule.waitForIdle()
        rule.mainClock.autoAdvance=false
        rule.runOnUiThread{rule.activity.showCount(8)}
        rule.mainClock.advanceTimeBy(80);captureEntryFrame("entry-080ms")
        assertEquals(0f,node(7).fetchSemanticsNode().config[DiningPersonPresence],0f)
        assertEquals(0f,node(7).fetchSemanticsNode().config[DiningPersonEntryProgress],0f)
        rule.mainClock.advanceTimeBy(260);captureEntryFrame("entry-340ms")
        rule.mainClock.advanceTimeBy(160);captureEntryFrame("entry-500ms")
        rule.mainClock.advanceTimeBy(120);captureEntryFrame("entry-620ms")
        rule.mainClock.advanceTimeBy(200);captureEntryFrame("entry-820ms")
        rule.mainClock.autoAdvance=true
        val original=(0..7).associateWith(::avatar)
        assertNotEquals(original[0],original[1])
        rule.mainClock.autoAdvance=false
        rule.runOnUiThread{rule.activity.showCount(9)}
        rule.mainClock.advanceTimeBy(80)
        original.forEach{(i,key)->assertEquals(key,avatar(i));assertEquals(1f,node(i).fetchSemanticsNode().config[DiningPersonPresence],0f);assertEquals(1f,node(i).fetchSemanticsNode().config[DiningPersonEntryScale],0f);assertEquals(1f,node(i).fetchSemanticsNode().config[DiningPersonEntryProgress],0f)}
        assertEquals("New person waits invisibly while existing seats move",0f,node(8).fetchSemanticsNode().config[DiningPersonPresence],0f)
        val entry80=node(8).fetchSemanticsNode().config[DiningPersonEntryProgress]
        assertEquals(0f,entry80,0f)
        val x80=node(8).fetchSemanticsNode().config[DiningPersonX]
        val y80=node(8).fetchSemanticsNode().config[DiningPersonY]
        rule.mainClock.advanceTimeBy(260)
        val entry340=node(8).fetchSemanticsNode().config[DiningPersonEntryProgress]
        val scale340=node(8).fetchSemanticsNode().config[DiningPersonEntryScale]
        assertTrue(entry340>0f&&entry340<.4f)
        assertTrue(scale340<1f)
        rule.mainClock.advanceTimeBy(160)
        assertTrue(node(8).fetchSemanticsNode().config[DiningPersonEntryProgress]>entry340)
        assertTrue(node(8).fetchSemanticsNode().config[DiningPersonEntryScale]>scale340)
        original.keys.forEach{assertEquals(1f,node(it).fetchSemanticsNode().config[DiningPersonEntryScale],0f)}
        rule.mainClock.advanceTimeBy(320)
        assertEquals(1f,node(8).fetchSemanticsNode().config[DiningPersonEntryProgress],0f)
        assertEquals(1f,node(8).fetchSemanticsNode().config[DiningPersonEntryScale],0f)
        assertTrue("New seat must approach its final position",kotlin.math.abs(x80-node(8).fetchSemanticsNode().config[DiningPersonX])+kotlin.math.abs(y80-node(8).fetchSemanticsNode().config[DiningPersonY])>.1f)
        val beforeRemoval=(0..8).associateWith(::avatar)
        rule.runOnUiThread{rule.activity.removeMiddle()}
        rule.mainClock.advanceTimeBy(80)
        beforeRemoval.filterKeys{it!=4}.forEach{(i,key)->assertEquals(key,avatar(i));assertEquals(1f,node(i).fetchSemanticsNode().config[DiningPersonPresence],0f)}
        rule.mainClock.advanceTimeBy(500)
        node(4).assertDoesNotExist()
        rule.runOnUiThread{rule.activity.restore()}
        rule.mainClock.advanceTimeBy(500)
        node(4).assertExists()
        // Interrupt entry and removal twice; stable people must not replay their entrance.
        rule.runOnUiThread{rule.activity.showCount(10)}
        rule.mainClock.advanceTimeBy(80)
        rule.runOnUiThread{rule.activity.showCount(9)}
        rule.mainClock.advanceTimeBy(32)
        rule.runOnUiThread{rule.activity.showCount(10)}
        rule.mainClock.advanceTimeBy(900)
        (0..9).forEach{assertEquals(1f,node(it).fetchSemanticsNode().config[DiningPersonPresence],0f);assertEquals(1f,node(it).fetchSemanticsNode().config[DiningPersonEntryProgress],0f);assertEquals(1f,node(it).fetchSemanticsNode().config[DiningPersonEntryScale],0f)}
        rule.runOnUiThread{rule.activity.showCount(9)}
        rule.mainClock.advanceTimeBy(600)
        node(9).assertDoesNotExist()
        rule.mainClock.autoAdvance=true
        node(0).performScrollTo().performClick()
        rule.onNodeWithTag("dining-selected-details").performScrollTo().performClick()
        rule.runOnIdle{assertEquals(ParticipantDiningPreviewActivity.fixtureKey(0),rule.activity.lastClickedKey)}
        }finally{rule.mainClock.autoAdvance=true;shell("settings put global animator_duration_scale $previous")}
    }

    @Test fun reducedMotionSmallWidthFontsAndRecreationKeepIdentities(){
        val previous=shell("settings get global animator_duration_scale").trim().toFloatOrNull()?:1f
        try{
        shell("settings put global animator_duration_scale 0")
        rule.runOnUiThread{rule.activity.reduced=false;rule.activity.scale=1.6f;rule.activity.showCount(2)}
        rule.waitForIdle()
        rule.onNodeWithTag("participant-dining-scene").assertContentDescriptionContains("减少动态效果",substring=true)
        val first=avatar(0)
        rule.runOnUiThread{rule.activity.showCount(16)}
        rule.waitForIdle()
        (0..15).forEach{assertEquals(1f,node(it).fetchSemanticsNode().config[DiningPersonPresence],0f);assertEquals(1f,node(it).fetchSemanticsNode().config[DiningPersonEntryProgress],0f);assertEquals(1f,node(it).fetchSemanticsNode().config[DiningPersonEntryScale],0f)}
        assertEquals(first,avatar(0))
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        (0..15).forEach{node(it).assertExists()}
        assertEquals(first,avatar(0))
        rule.runOnUiThread{rule.activity.showCount(0)}
        rule.waitForIdle()
        node(0).assertDoesNotExist()
        rule.onNodeWithText("还没有用餐人员，添加真实人员后显示头像与限制。").assertExists()
        }finally{shell("settings put global animator_duration_scale $previous")}
    }

    @Test fun realPeopleEditorSuggestionRequiresExplicitPersonAndJsonKeepsMixedKeys(){
        rule.runOnUiThread{rule.activity.showCount(3);rule.activity.reduced=true;rule.activity.editor=true}
        rule.onNodeWithText("调整人员").performScrollTo().performClick()
        val firstKey=ParticipantDiningPreviewActivity.fixtureKey(0)
        val confirm=rule.onNodeWithTag("people-confirm")
        confirm.assertIsDisplayed().assertIsNotEnabled()
        rule.runOnIdle{assertEquals(3,peopleFlowFromJson(rule.activity.peopleEditorJson).people.size)}
        rule.onNodeWithTag("people-guest-$firstKey").assertIsSelected().performClick()
        confirm.assertIsEnabled()
        rule.runOnIdle{assertEquals(3,peopleFlowFromJson(rule.activity.peopleEditorJson).people.size)}
        confirm.performClick()
        rule.runOnIdle{
            val remaining=peopleFlowFromJson(rule.activity.peopleEditorJson)
            assertEquals(listOf(ParticipantDiningPreviewActivity.fixtureKey(1),ParticipantDiningPreviewActivity.fixtureKey(2)),remaining.people.map{it.key})
            assertEquals(listOf(firstKey),remaining.removed.map{it.key})
            assertEquals(listOf("不吃辣"),JSONObject(remaining.people[0].snapshot).textList("dietaryRestrictions"))
            assertEquals(listOf(2L),JSONObject(remaining.people[1].snapshot).longList("dislikedIngredientIds"))
            val profile=personDraftFromJson(JSONObject().put("id",17).put("displayName","新档案").put("ageGroup","自填年龄").put("notes",JSONObject.NULL))
            val mixed=remaining.add(profile).move(profile.key,-1)
            val restored=peopleFlowFromJson(mixed.savedJson())
            assertEquals(mixed.people.map{it.key},restored.people.map{it.key})
            val payload=restored.requestParticipants().objects()
            val p=payload.single{it.optLong("profileId")==17L}
            assertTrue(p.isNull("participantKey"));assertFalse(p.has("uiDraftKey"))
            assertEquals("",p.getString("notes"))
            payload.filter{it.isNull("profileId")}.forEach{assertTrue(it.str("participantKey").isNotBlank())}
        }
    }

    @Test fun restrictionsAppearOnlyAfterSelectionAndSameNamesRemainDistinct(){
        rule.runOnUiThread{rule.activity.showCount(2);rule.activity.reduced=true}
        rule.onNodeWithTag("dining-selected-person").assertDoesNotExist()
        rule.onAllNodes(hasText("过敏：",substring=true)).assertCountEquals(0)
        rule.onAllNodes(hasText("禁食：",substring=true)).assertCountEquals(0)
        rule.onNodeWithTag("dining-badge-ALLERGY-花生",useUnmergedTree=true).assertContentDescriptionEquals("过敏：花生")
        rule.onNodeWithTag("dining-badge-DIETARY-不吃辣",useUnmergedTree=true).assertContentDescriptionEquals("禁食：不吃辣")
        node(0).performScrollTo().performClick()
        rule.onNodeWithTag("dining-selected-person").assertExists()
        assertEquals(ParticipantDiningPreviewActivity.fixtureKey(0),rule.onNodeWithTag("dining-selected-person").fetchSemanticsNode().config[DiningSelectedPersonKey])
        rule.onNodeWithText("过敏：花生").assertExists()
        rule.onNodeWithTag("dining-selected-details").performScrollTo().performClick()
        rule.runOnIdle{assertEquals(ParticipantDiningPreviewActivity.fixtureKey(0),rule.activity.lastClickedKey)}
        node(1).performScrollTo().performClick()
        assertEquals(ParticipantDiningPreviewActivity.fixtureKey(1),rule.onNodeWithTag("dining-selected-person").fetchSemanticsNode().config[DiningSelectedPersonKey])
        rule.onNodeWithText("禁食：不吃辣").assertExists()
        rule.onNodeWithText("过敏：花生").assertDoesNotExist()
        rule.onNodeWithTag("dining-selected-details").performScrollTo().performClick()
        rule.runOnIdle{assertEquals(ParticipantDiningPreviewActivity.fixtureKey(1),rule.activity.lastClickedKey)}
        rule.activityRule.scenario.recreate()
        rule.waitForIdle()
        rule.onNodeWithTag("dining-selected-person").assertExists()
        assertEquals(ParticipantDiningPreviewActivity.fixtureKey(1),rule.onNodeWithTag("dining-selected-person").fetchSemanticsNode().config[DiningSelectedPersonKey])
        rule.onNodeWithText("禁食：不吃辣").assertExists()
        rule.onNodeWithTag("dining-selected-details").performScrollTo().performClick()
        rule.runOnIdle{assertEquals(ParticipantDiningPreviewActivity.fixtureKey(1),rule.activity.lastClickedKey)}
        rule.runOnUiThread{rule.activity.removeMiddle()}
        rule.waitForIdle()
        rule.onNodeWithTag("dining-selected-person").assertDoesNotExist()
        rule.runOnUiThread{rule.activity.restore()}
        rule.waitForIdle()
        rule.onNodeWithTag("dining-selected-person").assertDoesNotExist()
        node(0).performScrollTo().performClick()
        rule.onNodeWithTag("dining-selected-details").performScrollTo().performClick()
        rule.runOnIdle{assertEquals(ParticipantDiningPreviewActivity.fixtureKey(0),rule.activity.lastClickedKey)}
        rule.runOnUiThread{rule.activity.showCount(16);rule.activity.reduced=true}
        node(1).performScrollTo().performClick()
        rule.onNodeWithTag("dining-selected-person").assertIsDisplayed()
        rule.onNodeWithTag("dining-selected-details").assertIsDisplayed()
        assertEquals(ParticipantDiningPreviewActivity.fixtureKey(1),rule.onNodeWithTag("dining-selected-person").fetchSemanticsNode().config[DiningSelectedPersonKey])
        rule.runOnUiThread{rule.activity.reduced=false}
        node(0).performScrollTo().performClick()
        rule.onNodeWithTag("dining-selected-person").assertIsDisplayed()
        rule.onNodeWithTag("dining-selected-details").assertIsDisplayed()
        assertEquals(ParticipantDiningPreviewActivity.fixtureKey(0),rule.onNodeWithTag("dining-selected-person").fetchSemanticsNode().config[DiningSelectedPersonKey])
    }
}
