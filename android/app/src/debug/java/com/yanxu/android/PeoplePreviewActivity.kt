package com.yanxu.android

import com.yanxu.android.theme.useWarmSystemBars
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.*
import org.json.JSONArray
import org.json.JSONObject

/** Offline debug fixture: uses production components, never a repository, backend or database. */
class PeoplePreviewActivity:ComponentActivity(){
    var previewMode by mutableStateOf("cards")
    var previewPersonJson by mutableStateOf("")
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        useWarmSystemBars()
        previewMode=intent.getStringExtra("mode")?:"cards"
        previewPersonJson=fixturePerson().apply{if(previewMode=="edit_manual")put("avatarMode","MANUAL").put("avatarKey","avatar.child.feminine")}.toString()
        setContent{FarmhouseTheme{Surface(Modifier.fillMaxSize()){
            Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
                Text("人员界面离线预览",style=MaterialTheme.typography.titleLarge)
                Text("模拟人员 · 未连接后端 · 不写入档案或餐次",style=MaterialTheme.typography.bodySmall)
                if(previewMode=="cards")CompactPeopleGrid(fixturePeople()){}
                else PersonEditorFields(JSONObject(previewPersonJson),{previewPersonJson=it.toString()},fixtureIngredients())
            }
        }}}
    }
    companion object {
        fun fixtureIngredients()=listOf(1L to "花生",2L to "香菜",3L to "羊肉",4L to "番茄").map{JSONObject().put("id",it.first).put("name",it.second)}
        fun fixturePerson()=JSONObject().put("displayName","同名客人").put("ageGroup","大学阶段（旧值）").put("gender","UNSPECIFIED").put("avatarMode","AUTO")
            .put("participantKey","7c3cd72b-1509-4b31-a13c-4de47f20f301").put("allergies",JSONArray(listOf("花生"))).put("dietaryRestrictions",JSONArray(listOf("羊肉")))
            .put("dislikedIngredientIds",JSONArray(listOf(2L))).put("dislikedIngredients",JSONArray(listOf(JSONObject().put("id",2).put("name","香菜"))))
            .put("flavorPreferences",JSONArray(listOf("旧口味：清淡但偶尔吃辣"))).put("notes","原有备注保持不变")
        fun fixturePeople()=listOf(
            fixturePerson().put("displayName","林女士").put("ageGroup","成人").put("gender","FEMALE")
                .put("allergies",JSONArray(listOf("花生","鸡蛋","牛奶","小麦"))).put("dietaryRestrictions",JSONArray(listOf("羊肉","猪肉","牛肉")))
                .put("dislikedIngredientIds",JSONArray(listOf(1L,2L,4L))).put("dislikedIngredients",JSONArray(fixtureIngredients().filter{it.getLong("id") in listOf(1L,2L,4L)})),
            newGuestPerson("信息待补").put("restrictionsConfirmed",true),
            fixturePerson().put("displayName","小禾").put("ageGroup","儿童").put("gender","UNSPECIFIED").put("allergies",JSONArray()).put("dietaryRestrictions",JSONArray(listOf("无"))),
            fixturePerson().put("displayName","周先生").put("ageGroup","长者").put("gender","MALE").put("allergies",JSONArray(listOf("鸡蛋")))
        )
    }
}
