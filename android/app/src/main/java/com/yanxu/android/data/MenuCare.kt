package com.yanxu.android.data

import org.json.JSONObject
import kotlin.math.*

data class CareInformation(val source:String,val status:String,val values:List<String>)
data class CarePerson(val key:String,val name:String,val avatarKey:String,val information:List<CareInformation>)
data class CareEvidenceStep(val fromName:String,val toName:String,val type:String)
data class CareIssue(val recipeId:Long?,val personKey:String,val personName:String,val source:String,val category:String,val severity:String,val status:String,val restriction:String,val ingredient:String,val ingredientId:Long?=null,val issueType:String="",val evidencePath:List<CareEvidenceStep> = emptyList())
data class CareCard(val recipeId:Long,val name:String,val assetKey:String?,val servings:String,val locked:Boolean,val role:String)
data class CareDish(val card:CareCard,val issues:List<CareIssue>)
data class CarePreview(val sessionId:Long,val mealId:Long,val version:Long,val mealVersion:Long,val currentMealVersion:Long,val stale:Boolean,val recipeScope:String,val people:List<CarePerson>,val items:List<CareDish>,val issues:List<CareIssue>,val candidates:List<CareDish>,val canUndo:Boolean,val blockedReasons:List<String>,val candidateBlockedReasons:List<String>)

fun parseCarePreview(json:JSONObject):CarePreview {
    fun issue(j:JSONObject)=CareIssue(if(j.has("recipeId")&&!j.isNull("recipeId"))j.optLong("recipeId")else null,j.str("participantKey"),j.str("participantName"),j.str("source"),j.str("category"),j.str("severity"),j.str("status"),j.str("restriction"),j.str("matchedIngredient"),if(j.has("ingredientId")&&!j.isNull("ingredientId"))j.optLong("ingredientId")else null,j.str("issueType"),j.list("evidencePath").map{CareEvidenceStep(it.str("fromName"),it.str("toName"),it.str("type"))})
    fun dish(j:JSONObject):CareDish {
        val c=j.getJSONObject("card")
        return CareDish(CareCard(c.getLong("recipeId"),c.str("name"),c.str("assetKey").ifBlank{null},c.str("servings"),c.optBoolean("locked"),c.str("role")),j.list("issues").map(::issue))
    }
    return CarePreview(json.getLong("sessionId"),json.getLong("mealId"),json.getLong("sessionVersion"),json.getLong("mealVersion"),json.getLong("currentMealVersion"),json.optBoolean("stale"),json.str("recipeScope"),json.list("participants").map{p->CarePerson(p.str("participantKey"),p.str("displayName"),p.str("avatarKey"),p.list("information").map{CareInformation(it.str("source"),it.str("status"),it.textList("values"))})},json.list("items").map(::dish),json.list("issues").map(::issue),json.list("candidates").map(::dish),json.optBoolean("canUndo"),json.textList("blockedReasons"),json.textList("candidateBlockedReasons"))
}

/** Query identity and both versions are checked before displaying asynchronous results. */
fun careResponseAccepted(response:CarePreview,sessionId:Long,expectedVersion:Long,currentMealVersion:Long,queriedRecipeId:Long?,currentQueryRecipeId:Long?)=
    response.sessionId==sessionId && response.version>=expectedVersion && response.currentMealVersion>=currentMealVersion && queriedRecipeId==currentQueryRecipeId

fun menuSessionResponseAccepted(currentId:Long,currentVersion:Long,responseId:Long,responseVersion:Long)=responseId>currentId||(responseId==currentId&&responseVersion>=currentVersion)

fun careIssueLabel(issue:CareIssue):String=when {
    issue.category=="VERIFY" -> "? 待核对"
    issue.category=="ALLERGY" -> "! 过敏"
    issue.category=="DIETARY_RESTRICTION" -> "! 禁食"
    issue.category=="DISLIKE" -> "△ 不喜欢"
    else -> "? 待核对"
}
fun careSourceLabel(source:String)=when(source){"ALLERGY"->"过敏";"DIETARY_RESTRICTION"->"禁食";"DISLIKE"->"不喜欢";else->"限制"}
fun careIssueText(issue:CareIssue):String=when(issue.status){
    "MISSING" -> "${issue.personName}：${careSourceLabel(issue.source)}未填写，需核对"
    "UNRESOLVED" -> "${issue.personName}：${careSourceLabel(issue.source)}“${issue.restriction}”无法识别，需核对"
    else -> "${issue.personName}：${careSourceLabel(issue.source)}${issue.restriction.takeUnless{it=="不喜欢"}?.let{"“$it”"}.orEmpty()} · 配方含${issue.ingredient}${if(issue.severity=="SOFT")"，可选择保留"else""}"
}
fun careOrderedIssues(issues:List<CareIssue>,personKey:String):List<CareIssue> = issues.sortedWith(compareBy<CareIssue>{if(it.personKey==personKey)0 else 1}.thenBy{when(it.severity){"HARD"->0;"SOFT"->1;else->2}}.thenBy{it.personKey}.thenBy{it.recipeId?:Long.MAX_VALUE})
fun careOtherPageDishCount(issues:List<CareIssue>,personKey:String,currentRecipeIds:Set<Long>):Int=issues.filter{it.personKey==personKey&&it.recipeId!=null&&it.recipeId !in currentRecipeIds}.mapNotNull{it.recipeId}.distinct().size

data class CareSeat(val key:String,val x:Float,val y:Float)
data class CareTableLayout(val centerY:Float,val height:Float,val personWidth:Float,val personHeight:Float,val seats:List<CareSeat>)
/** The same balanced groups as the personnel table; scene growth preserves readable text. */
fun careTableLayout(keys:List<String>,width:Float,fontScale:Float,dishCount:Int,measuredRowHeight:Float=0f,measuredPersonHeight:Float=0f):CareTableLayout {
    require(keys.size<=8 && keys.distinct().size==keys.size && width>=240 && fontScale>0)
    val cardWidth=minOf(80f,width/4-6)
    val cardHeight=maxOf(82+18*(fontScale-1).coerceAtLeast(0f),measuredPersonHeight)
    val radius=width*.395f
    val rx=(width-cardWidth)/2
    val innerTop=maxOf(if(dishCount>4)120f else 104f,measuredRowHeight)
    var ry=maxOf(radius+2,innerTop+cardHeight/2+8)
    val angles=when(keys.size){
        2->listOf(PI,0.0)
        5->listOf(-90,0,45,135,180).map{it*PI/180}
        6->listOf(-135,-45,0,45,135,180).map{it*PI/180}
        7->listOf(-90,-45,0,45,135,180,225).map{it*PI/180}
        else->keys.indices.map{-PI/2+2*PI*it/keys.size}
    }
    val columns=if(dishCount>4)3 else 2
    val tileWidth=if(columns==3)((width-2*cardWidth-24-12)/3).coerceAtLeast(64f) else minOf(98f,(width-2*cardWidth-12-6)/2)
    val menuHalfWidth=(tileWidth*columns+6*(columns-1))/2
    val rowHeight=measuredRowHeight.coerceAtLeast(96f)
    val menuBottom=-innerTop+((dishCount+columns-1)/columns)*rowHeight
    fun points()=angles.map{rx*cos(it).toFloat() to ry*sin(it).toFloat()}
    fun overlaps(p:List<Pair<Float,Float>>)=p.indices.any{i->(i+1 until p.size).any{j->abs(p[i].first-p[j].first)<cardWidth+6&&abs(p[i].second-p[j].second)<cardHeight+6}}
    fun touchesMenu(p:List<Pair<Float,Float>>)=dishCount>0&&p.any{(x,y)->
        x-cardWidth/2<menuHalfWidth+4&&x+cardWidth/2> -menuHalfWidth-4&&y-cardHeight/2<menuBottom+4&&y+cardHeight/2> -innerTop-4
    }
    var positions=points()
    repeat(200){if(overlaps(positions)||touchesMenu(positions)){ry+=8;positions=points()}}
    val minY=minOf(-radius,positions.minOfOrNull{it.second-cardHeight/2}?:-radius)
    val maxY=maxOf(radius,positions.maxOfOrNull{it.second+cardHeight/2}?:radius)
    val cy=12-minY
    return CareTableLayout(cy,maxY-minY+24,cardWidth,cardHeight,positions.mapIndexed{i,p->CareSeat(keys[i],width/2+p.first-cardWidth/2,cy+p.second-cardHeight/2)})
}
