package com.yanxu.android.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

fun JSONObject.longList(key:String):List<Long> = optJSONArray(key)?.let{a->(0 until a.length()).map{a.getLong(it)}}.orEmpty()
fun JSONObject.personTextValues(key:String):List<String> = if(opt(key) is JSONArray)textList(key)else str(key).split(',', '，','、').map(String::trim).filter(String::isNotBlank)
fun restrictionSourceLabel(source:String)=when(source){"ALLERGY"->"过敏";"DIETARY_RESTRICTION"->"明确禁食";"DISLIKE"->"不喜欢（软偏好）";else->"限制来源待核对"}
fun JSONObject.restrictionIssueText():String="${restrictionSourceLabel(str("source"))} · ${str("participantName")}：${str("restriction")}${str("matchedIngredient").takeIf{it.isNotBlank()}?.let{"（$it）"}.orEmpty()}"
fun JSONObject.toMenuConflict()=MenuConflict(optLong("recipeId"),str("recipeName"),str("restriction"),str("participantName"),str("matchedIngredient"),str("source").ifBlank{"UNKNOWN"},str("severity").ifBlank{"HARD"},str("participantKey").ifBlank{null},if(isNull("profileId"))null else optLong("profileId"))

fun JSONObject.toParticipant()=Participant(str("displayName"),str("ageGroup"),textList("allergies"),textList("dietaryRestrictions"),if(isNull("profileId"))null else optLong("profileId"),str("notes"),if(isNull("hometown"))null else str("hometown"),textList("cuisinePreferences"),textList("flavorPreferences"),str("participantKey").ifBlank{null},str("gender").ifBlank{"UNSPECIFIED"},str("avatarMode").ifBlank{"AUTO"},str("avatarKey").ifBlank{null},longList("dislikedIngredientIds"),list("dislikedIngredients").map{it.getLong("id") to it.str("name")},optJSONObject("allergySelection")?.toString(),optJSONObject("dietarySelection")?.toString())

fun Participant.snapshotJson()=JSONObject().put("displayName",name).put("ageGroup",age).put("profileId",profileId?:JSONObject.NULL).put("participantKey",participantKey?:JSONObject.NULL)
    .put("allergies",JSONArray(allergies)).put("dietaryRestrictions",JSONArray(restrictions)).put("notes",notes).put("hometown",hometown?:JSONObject.NULL)
    .put("cuisinePreferences",JSONArray(cuisinePreferences)).put("flavorPreferences",JSONArray(flavorPreferences))
    .put("gender",gender).put("avatarMode",avatarMode).put("avatarKey",avatarKey?:JSONObject.NULL).put("dislikedIngredientIds",JSONArray(dislikedIngredientIds))
    .put("dislikedIngredients",JSONArray(dislikedIngredients.map{JSONObject().put("id",it.first).put("name",it.second)}))
    .apply { allergySelection?.let { put("allergySelection", JSONObject(it)) }; dietarySelection?.let { put("dietarySelection", JSONObject(it)) } }

fun newGuestPerson(name:String,ageGroup:String="未指定")=JSONObject().put("displayName",name).put("ageGroup",ageGroup)
    .put("participantKey",UUID.randomUUID().toString()).put("gender","UNSPECIFIED").put("avatarMode","AUTO")
    .put("allergies",JSONArray()).put("dietaryRestrictions",JSONArray()).put("dislikedIngredientIds",JSONArray())

/** Normalize only the array representation; preserve free text, IDs and unknown fields verbatim. */
fun normalizedPersonSnapshot(person:JSONObject):JSONObject=JSONObject(person.toString()).apply{
    listOf("allergies","dietaryRestrictions","cuisinePreferences","flavorPreferences").forEach{key->
        if(has(key)&&opt(key) !is JSONArray)put(key,JSONArray(str(key).split(',', '，','、').map(String::trim).filter(String::isNotBlank)))
    }
    if(!has("profileId")&&has("id"))put("profileId",getLong("id"))
}
