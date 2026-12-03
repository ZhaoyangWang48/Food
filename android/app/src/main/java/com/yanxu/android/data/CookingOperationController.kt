package com.yanxu.android.data

import android.content.SharedPreferences
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONObject
import java.util.UUID
import com.yanxu.android.ui.main.readableError

data class CookingCommand(val mealId:Long,val mealVersion:Long,val action:String,val taskId:Long?=null,val taskVersion:Long?=null,val operationKey:String=UUID.randomUUID().toString()) {
    fun json()=JSONObject().put("mealId",mealId).put("mealVersion",mealVersion).put("action",action).put("taskId",taskId?:JSONObject.NULL).put("taskVersion",taskVersion?:JSONObject.NULL).put("operationKey",operationKey)
    companion object {fun from(json:JSONObject)=CookingCommand(json.getLong("mealId"),json.getLong("mealVersion"),json.getString("action"),if(json.isNull("taskId"))null else json.getLong("taskId"),if(json.isNull("taskVersion"))null else json.getLong("taskVersion"),json.getString("operationKey"))}
}

/** Persist intent before the request; retries always replay the exact same operation. */
class CookingOperationController(private val mealId:Long,private val repository:FoodRepository,private val prefs:SharedPreferences,private val scope:CoroutineScope,private val onUpdated:()->Unit) {
    private val storageKey=if(ApiEndpoint.isDefault) "cooking-operation-${ApiEndpoint.restBaseUrl.hashCode()}-$mealId" else "cooking-operation-server-${ApiEndpoint.scope}-$mealId"
    private val saved=prefs.getString(storageKey,null)
    private val decoded=saved?.let{runCatching{CookingCommand.from(JSONObject(it))}}
    var storageBlocked by mutableStateOf(decoded?.isFailure==true);private set
    var pending by mutableStateOf(decoded?.getOrNull());private set
    var busy by mutableStateOf(false);private set
    var error by mutableStateOf<String?>(if(storageBlocked)"本机待办记录无法读取，原记录已保留。请先核对完整计划再恢复操作"else null);private set
    var errorCode by mutableStateOf<String?>(null);private set
    var confirmedCommand by mutableStateOf<CookingCommand?>(null);private set
    var receipt by mutableStateOf<String?>(null);private set
    fun submit(command:CookingCommand){
        if(busy||pending!=null||storageBlocked)return
        require(command.mealId==mealId)
        if(!prefs.edit().putString(storageKey,command.json().toString()).commit()){error="操作未能保存在本机，请重试";return}
        pending=command
        execute(command,false)
    }
    fun clearCorruptAfterReview(){
        if(!storageBlocked||busy)return
        val raw=prefs.getString(storageKey,null)
        if(prefs.edit().putString("$storageKey-backup-${System.currentTimeMillis()}",raw).remove(storageKey).commit()){
            storageBlocked=false;error=null;receipt="本机记录已备份，请按最新计划继续";onUpdated()
        }
    }
    fun recover(){if(!busy)pending?.let{execute(it,true)}}
    fun acknowledgeShortage() {
        if (errorCode != "INSUFFICIENT_STOCK") return
        errorCode = null
        error = null
    }
    private fun execute(command:CookingCommand,lookup:Boolean){
        busy=true;error=null;errorCode=null;receipt=null
        scope.launch {
            try {
                val result=if(lookup){
                    try{repository.cookingOperation(mealId,command.operationKey)}
                    catch(e:ApiException){if(e.status==404)repository.cookingCommand(command)else throw e}
                }else repository.cookingCommand(command)
                // A receipt may contain an old schedule snapshot. Always load a fresh projection/timer.
                prefs.edit().remove(storageKey).commit();pending=null;confirmedCommand=command
                receipt=result.str("message").ifBlank{when(command.action){"START_MEAL"->"本餐和首个步骤已开始";"ADVANCE"->"已完成，计划已更新";"START"->"步骤已开始";else->"检查已完成"}}
                onUpdated()
            }catch(e:CancellationException){throw e}
            catch(e:Exception){
                val knownRejection=e is ApiException&&e.status in 400..499&&e.status !in listOf(408,429)
                if(knownRejection){prefs.edit().remove(storageKey).commit();pending=null;errorCode=e.code;error=readableError(e);onUpdated()}
                else error="结果待确认，已保留这次操作。${readableError(e)}"
            }finally{busy=false}
        }
    }
}
