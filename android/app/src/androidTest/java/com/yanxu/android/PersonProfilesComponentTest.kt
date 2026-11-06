package com.yanxu.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import com.yanxu.android.data.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Offline fixture only. These tests do not establish backend or real meal behavior. */
@RunWith(AndroidJUnit4::class)
class PersonProfilesComponentTest {
    @get:Rule val rule=createAndroidComposeRule<PeoplePreviewActivity>()

    @Test fun cardsShowAllThreeSourcesAndEmptyRestrictionsRemainUnknown(){
        rule.onNodeWithText("信息待补").assertExists()
        rule.onAllNodesWithText("过敏：未填写，请核对").assertCountEquals(2)
        rule.onAllNodesWithText("明确禁食：未填写，请核对").assertCountEquals(1)
        rule.onAllNodesWithText("不喜欢：香菜").assertCountEquals(2)
        rule.onNodeWithText("过敏：花生、鸡蛋 等4项").assertExists()
        rule.onNodeWithText("明确禁食：羊肉、猪肉 等3项").assertExists()
        rule.onNodeWithText("不喜欢：花生、香菜 等3项").assertExists()
        rule.onNodeWithText("明确禁食：无").assertExists()
        screenshot("cards.png")
    }

    @Test fun manualAppearanceKeepsUnspecifiedGenderAndLegacyAgeAndPreferences(){
        rule.runOnUiThread{rule.activity.previewMode="edit_auto"}
        rule.onNodeWithText("大学阶段（旧值）").assertExists()
        screenshot("editor-auto.png")
        rule.onNodeWithText("手选").performScrollTo().performClick()
        rule.onNodeWithTag("avatar.child.feminine").performScrollTo().performClick()
        rule.runOnIdle{
            val p=JSONObject(rule.activity.previewPersonJson)
            assertEquals("UNSPECIFIED",p.str("gender"))
            assertEquals("大学阶段（旧值）",p.str("ageGroup"))
            assertEquals("avatar.child.feminine",p.str("avatarKey"))
            assertEquals(listOf("花生"),p.textList("allergies"))
            assertEquals(listOf("羊肉"),p.textList("dietaryRestrictions"))
            assertEquals(listOf("旧口味：清淡但偶尔吃辣"),p.textList("flavorPreferences"))
            assertEquals(listOf(2L),p.longList("dislikedIngredientIds"))
        }
        rule.onNodeWithText("头像预览").performScrollTo()
        screenshot("editor-manual.png")
        rule.onNodeWithText("选择不喜欢的标准食材").performScrollTo().performClick()
        rule.onNodeWithText("番茄").performScrollTo().performClick()
        rule.runOnIdle{
            val p=JSONObject(rule.activity.previewPersonJson)
            assertEquals(listOf(2L,4L),p.longList("dislikedIngredientIds"))
            assertEquals(listOf("花生"),p.textList("allergies"))
            assertEquals(listOf("羊肉"),p.textList("dietaryRestrictions"))
            assertEquals("原有备注保持不变",p.str("notes"))
        }
        screenshot("dislikes-picker.png")
    }

    @Test fun snapshotsKeepKeysAndAllFieldsThroughJsonEncodingAndSameNameReordering(){
        val a=PeoplePreviewActivity.fixturePerson().put("profileId",17L).toParticipant()
        val b=PeoplePreviewActivity.fixturePerson().put("participantKey","7c3cd72b-1509-4b31-a13c-4de47f20f302").toParticipant()
        val encoded=JSONArray(listOf(b.snapshotJson(),a.snapshotJson())).toString()
        val restored=JSONArray(encoded).objects().map{it.toParticipant()}
        assertEquals(listOf(b,a),restored)
        assertNotEquals(restored[0].participantKey,restored[1].participantKey)
        assertEquals(17L,restored[1].profileId)
        val normalized=normalizedPersonSnapshot(a.snapshotJson().put("notes","只改备注"))
        assertEquals(a.participantKey,normalized.str("participantKey"))
        assertEquals(a.allergies,normalized.textList("allergies"))
        assertEquals(a.dislikedIngredientIds,normalized.longList("dislikedIngredientIds"))
        val first=newGuestPerson("同名客人")
        val second=newGuestPerson("同名客人")
        assertNotEquals(first.str("participantKey"),second.str("participantKey"))
        val afterRemoval=JSONArray(JSONArray(listOf(first,second)).toString()).objects().drop(1)
        assertEquals(second.str("participantKey"),normalizedPersonSnapshot(afterRemoval.single()).str("participantKey"))
        val hard=JSONObject().put("recipeId",1).put("recipeName","示例菜").put("restriction","花生").put("participantName",a.name).put("matchedIngredient","花生").put("source","ALLERGY").put("severity","HARD").put("participantKey",a.participantKey).put("profileId",17)
        val soft=JSONObject(hard.toString()).put("restriction","香菜").put("source","DISLIKE").put("severity","SOFT")
        val unknown=JSONObject().put("restriction","旧限制文本").put("participantName",b.name).put("source","DIETARY_RESTRICTION").put("status","UNKNOWN").put("participantKey",b.participantKey)
        val meal=JSONObject().put("id",1).put("title","离线测试").put("occasion","家庭聚餐").put("serveAt","").put("status","DRAFT").put("version",2)
            .put("participants",JSONArray(listOf(a.snapshotJson(),b.snapshotJson()))).put("items",JSONArray()).put("menuConflicts",JSONArray(listOf(hard)))
            .put("menuWarnings",JSONArray(listOf(soft))).put("unresolvedRestrictionDetails",JSONArray(listOf(unknown))).toMeal()
        assertEquals("ALLERGY",meal.menuConflicts.single().source)
        assertEquals("HARD",meal.menuConflicts.single().severity)
        assertEquals(a.participantKey,meal.menuConflicts.single().participantKey)
        assertEquals("DISLIKE",meal.menuWarnings.single().source)
        assertEquals("SOFT",meal.menuWarnings.single().severity)
        assertEquals("UNKNOWN",meal.unresolvedRestrictionDetails.single().status)
        assertEquals(b.participantKey,meal.unresolvedRestrictionDetails.single().participantKey)
        assertEquals("UNKNOWN",JSONObject().toMenuConflict().source)
    }

    private fun screenshot(name:String){
        rule.waitForIdle()
        val directory=File(rule.activity.getExternalFilesDir(null),"stage4").apply{mkdirs()}
        val bitmap=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        requireNotNull(bitmap){"Device screenshot unavailable"}
        File(directory,name).outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        bitmap.recycle()
    }
}
