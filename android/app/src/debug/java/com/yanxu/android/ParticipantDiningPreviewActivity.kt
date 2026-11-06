package com.yanxu.android

import android.os.Bundle
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.meal.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Real shared 2D/people components with explicit offline fixtures; no repository or network. */
class ParticipantDiningPreviewActivity:ComponentActivity(){
    var rosterJson by mutableStateOf("[]")
    var reduced by mutableStateOf(false)
    var scale by mutableFloatStateOf(1f)
    var editor by mutableStateOf(false)
    var lastClickedKey by mutableStateOf("")
    var peopleEditorJson by mutableStateOf("")
    private var compactPreview=false
    private var demoJob:Job?=null
    private var demoStep by mutableStateOf("")
    private var removedJson:String?=null
    fun showCount(count:Int){rosterJson=JSONArray(fixtures(count)).toString();peopleEditorJson=OrderedPeopleDraft(JSONArray(rosterJson).objects().map(::personDraftFromJson)).savedJson()}
    fun removeMiddle(){val rows=JSONArray(rosterJson).objects();if(rows.isNotEmpty()){val key=diningParticipantKey(rows[rows.size/2]);removedJson=rosterJson;rosterJson=JSONArray(rows.filter{diningParticipantKey(it)!=key}).toString()}}
    fun restore(){removedJson?.let{rosterJson=it;removedJson=null}}
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        compactPreview=intent.getBooleanExtra("compact",false)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT),navigationBarStyle=SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.TRANSPARENT))
        rosterJson=savedInstanceState?.getString("roster")?:JSONArray(fixtures(intent.getIntExtra("count",8).coerceIn(0,32))).toString()
        reduced=savedInstanceState?.getBoolean("reduced")?:intent.getBooleanExtra("reduced",false);scale=savedInstanceState?.getFloat("scale")?:intent.getFloatExtra("fontScale",1f);editor=savedInstanceState?.getBoolean("editor")?:intent.getBooleanExtra("editor",false)
        peopleEditorJson=savedInstanceState?.getString("editorDraft")?:OrderedPeopleDraft(JSONArray(rosterJson).objects().map(::personDraftFromJson)).savedJson()
        setContent{Theme{
            val actualDensity=LocalDensity.current
            CompositionLocalProvider(LocalReduceMotion provides reduced,LocalHaptics provides false,LocalDensity provides Density(actualDensity.density,scale)){
                Surface(Modifier.fillMaxSize(),color=FoodColors.Canvas){PageColumn(modifier=Modifier.safeDrawingPadding()){
                    if(!compactPreview){
                    Text("真实人员2D圆桌 · 离线预览",style=MaterialTheme.typography.titleLarge)
                    Text("模拟人员与限制 · 不连接后端 · 不写入餐次",style=MaterialTheme.typography.bodySmall)
                    Row{listOf(0,1,2,8,9,16).forEach{n->TextButton(onClick={showCount(n)},modifier=Modifier.weight(1f)){Text("$n")}}}
                    Row{TextButton(onClick=::removeMiddle){Text("移除中间人员")};TextButton(onClick=::restore){Text("恢复刚才人员")}}
                    CheckRow("减少动态效果",reduced,{reduced=it})
                    }else Text(demoStep.ifBlank{"人员圆桌 · 离线示例"},style=MaterialTheme.typography.bodySmall)
                    if(editor){
                        val flow=peopleFlowFromJson(peopleEditorJson)
                        PeopleEditor(flow,{peopleEditorJson=it.savedJson()},profiles=emptyList(),ingredients=emptyList(),occasion="双人晚餐")
                    }else ParticipantDiningTables(JSONArray(rosterJson).objects(),onPerson={lastClickedKey=it},onAdd={showCount((JSONArray(rosterJson).length()+1).coerceAtMost(32))},onRemovePerson={key->removedJson=rosterJson;rosterJson=JSONArray(JSONArray(rosterJson).objects().filter{diningParticipantKey(it)!=key}).toString()})
                }}
            }
        }}
    }
    override fun onNewIntent(intent:Intent){
        super.onNewIntent(intent)
        if(intent.getStringExtra("previewCommand")!="seat-demo")return
        demoJob?.cancel()
        demoJob=lifecycleScope.launch{
            val started=SystemClock.elapsedRealtime()
            fun note(text:String){demoStep=text;Log.i("SeatPolishDemo","${SystemClock.elapsedRealtime()-started}ms $text")}
            showCount(7);note("离线动效示例 · 7 人就座")
            delay(1200);showCount(8);note("离线动效示例 · 加入第 8 人")
            delay(1800);removeMiddle();note("离线动效示例 · 移除中间人员")
            delay(1400);restore();note("离线动效示例 · 恢复同一人员")
            delay(1600);note("离线动效示例 · 演示结束")
        }
    }
    override fun onSaveInstanceState(outState:Bundle){outState.putString("roster",rosterJson);outState.putString("editorDraft",peopleEditorJson);outState.putBoolean("editor",editor);outState.putBoolean("reduced",reduced);outState.putFloat("scale",scale);super.onSaveInstanceState(outState)}
    companion object{
        fun fixtureKey(index:Int)=UUID.nameUUIDFromBytes("stage5-fixture-person-$index".toByteArray()).toString()
        fun fixtures(count:Int)=List(count){i->
            val ages=listOf("儿童","成人","长者","未指定")
            val gender=listOf("MALE","FEMALE","UNSPECIFIED","OTHER")
            newGuestPerson(if(i<2)"同名客人"else"客人${i+1}",ages[i%4]).put("participantKey",fixtureKey(i)).put("gender",gender[i%4])
                .put("allergies",JSONArray(if(i%3==0)listOf("花生")else emptyList<String>())).put("dietaryRestrictions",JSONArray(if(i==1)listOf("不吃辣")else if(i%4==1)listOf("羊肉")else emptyList<String>()))
                .put("dislikedIngredientIds",JSONArray(if(i%3==2)listOf(2L)else emptyList<Long>())).put("dislikedIngredients",JSONArray(if(i%3==2)listOf(JSONObject().put("id",2).put("name","香菜"))else emptyList<JSONObject>()))
        }
    }
}
