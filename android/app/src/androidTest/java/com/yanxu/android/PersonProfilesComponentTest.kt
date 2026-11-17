package com.yanxu.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.graphics.Bitmap
import java.io.File
import com.yanxu.android.data.*
import com.yanxu.android.ui.catalog.profileWriteBody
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

    @Test fun cardsUseOneSummaryAndDoNotRepeatAgeOrSourceRows(){
        rule.onNodeWithText("信息待补").assertExists()
        rule.onNodeWithText("禁食：花生、鸡蛋 等9项").assertExists()
        rule.onNodeWithText("禁食：香菜").assertExists()
        rule.onNodeWithText("过敏：未填写，请核对").assertDoesNotExist()
        rule.onNodeWithText("成人 · 女").assertDoesNotExist()
        screenshot("cards.png")
    }

    @Test fun manualAppearanceKeepsUnspecifiedGenderAndLegacyAgeAndPreferences(){
        rule.runOnUiThread{rule.activity.previewMode="edit_auto"}
        rule.onNodeWithText("大学阶段（旧值）").assertExists()
        screenshot("editor-auto.png")
        rule.onNodeWithText("换头像").performScrollTo().performClick()
        rule.onNodeWithText("自己选").performScrollTo().performClick()
        rule.onNodeWithTag("avatar.child.feminine").performScrollTo().performClick()
        screenshot("avatar-picker.png")
        rule.onNodeWithText("使用这个头像").performClick()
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
        screenshot("editor-manual.png")
    }

    @Test fun restrictionPickerWritesNewFoodsToDietaryAndEditsExistingSourcesByIdentity(){
        rule.runOnUiThread {
            rule.activity.previewMode = "edit_auto"
            rule.activity.previewPersonJson = PeoplePreviewActivity.fixturePerson()
                .put("dietaryRestrictions", JSONArray(listOf("羊肉", "无法匹配的旧食材")))
                .put("dislikedIngredientIds", JSONArray(listOf(2L, 998L))).toString()
        }
        rule.onNodeWithText("禁食").performScrollTo().performClick()
        rule.onNodeWithText("明确禁食").performClick()
        rule.onNodeWithTag("restriction-catalog").performScrollToNode(hasTestTag("restriction-ingredient-4"))
        rule.onNodeWithTag("restriction-ingredient-4").performClick().assertIsOn()
        rule.runOnIdle{
            assertEquals(listOf("羊肉", "无法匹配的旧食材"), JSONObject(rule.activity.previewPersonJson).textList("dietaryRestrictions"))
        }
        screenshot("restriction-picker.png")
        rule.onNodeWithText("完成").performClick()
        rule.onNodeWithText("过敏").performClick()
        rule.onNodeWithContentDescription("移除待核对：花生").performScrollTo().performClick()
        rule.onNodeWithText("完成").performClick()
        rule.onNodeWithText("不喜欢").performClick()
        rule.onNodeWithText("标准食材 #998").performScrollTo().assertExists()
        rule.onNodeWithText("完成").performClick()
        rule.onNodeWithText("保存饮食要求").performClick()
        rule.runOnIdle {
            val p=JSONObject(rule.activity.previewPersonJson)
            assertEquals(listOf(2L, 998L),p.longList("dislikedIngredientIds"))
            assertEquals(emptyList<String>(),p.textList("allergies"))
            assertEquals(setOf("羊肉", "无法匹配的旧食材", "番茄"),p.textList("dietaryRestrictions").toSet())
            assertEquals(listOf(4L), p.getJSONObject("dietarySelection").longList("conceptIds"))
            assertEquals(setOf("羊肉", "无法匹配的旧食材"), p.getJSONObject("dietarySelection").textList("pendingText").toSet())
            assertEquals("原有备注保持不变",p.str("notes"))
        }
    }

    @Test fun unrelatedProfileEditRetainsDietAndDoesNotRewriteUnchangedDislikeIds(){
        val original = PeoplePreviewActivity.fixturePerson()
            .put("id", 12L).put("version", 3L).put("gender", "OTHER")
            .put("allergies", "花生、未匹配过敏项")
            .put("dislikedIngredientIds", JSONArray(listOf(2L, 998L)))
        val draft = JSONObject(original.toString()).put("displayName", "改过的称呼")
        val body = profileWriteBody(original, draft)
        assertEquals(3L, body.getLong("expectedVersion"))
        assertEquals("大学阶段（旧值）", body.str("ageGroup"))
        assertEquals("OTHER", body.str("gender"))
        assertEquals(listOf("花生", "未匹配过敏项"), body.textList("allergies"))
        assertEquals(listOf("羊肉"), body.textList("dietaryRestrictions"))
        assertFalse(body.has("dislikedIngredientIds"))
        draft.put("dislikedIngredientIds", JSONArray(listOf(2L)))
        assertEquals(listOf(2L), profileWriteBody(original, draft).longList("dislikedIngredientIds"))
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

    @Test fun structuredSelectionsSurviveSnapshotsAndOnlyChangedFieldsAreSubmitted() {
        val selection = JSONObject().put("state", "HAS_RECORDS").put("conceptIds", JSONArray(listOf(77L)))
            .put("pendingText", JSONArray(listOf("待补充")))
        val original = PeoplePreviewActivity.fixturePerson().put("id", 12L).put("version", 3L)
            .put("allergySelection", selection)
        val restored = original.toParticipant().snapshotJson()
        assertEquals(77L, restored.getJSONObject("allergySelection").getJSONArray("conceptIds").getLong(0))
        assertEquals("待补充", restored.getJSONObject("allergySelection").getJSONArray("pendingText").getString(0))
        val unchanged = JSONObject(original.toString()).put("displayName", "只改称呼")
        assertFalse(profileWriteBody(original, unchanged).has("allergySelection"))
        unchanged.put("allergySelection", JSONObject().put("state", "EXPLICIT_NONE").put("conceptIds", JSONArray()).put("pendingText", JSONArray()))
        assertEquals("EXPLICIT_NONE", profileWriteBody(original, unchanged).getJSONObject("allergySelection").getString("state"))
    }

    private fun screenshot(name:String){
        rule.waitForIdle()
        val directory=File(rule.activity.getExternalFilesDir(null),"farmhouse-profiles").apply{mkdirs()}
        val bitmap=InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        requireNotNull(bitmap){"Device screenshot unavailable"}
        File(directory,name).outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))}
        bitmap.recycle()
    }
}
