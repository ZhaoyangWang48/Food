package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private fun Participant.snapshot()=JSONObject().put("displayName",name).put("ageGroup",age).put("profileId",profileId?:JSONObject.NULL).put("allergies",JSONArray(allergies)).put("dietaryRestrictions",JSONArray(restrictions)).put("notes",notes).put("hometown",hometown?:JSONObject.NULL).put("cuisinePreferences",JSONArray(cuisinePreferences)).put("flavorPreferences",JSONArray(flavorPreferences))
/** A single editing surface for actual meal participants; opening it never creates empty seats. */
@Composable fun MealGuestControls(vm:FoodViewModel,occasion:String,style:String,onChanged:()->Unit,modifier:Modifier=Modifier,enabled:Boolean=true){
    val meal=vm.state.meal?:return
    var editing by rememberSaveable(meal.id){mutableStateOf(false)}
    var removeIndex by rememberSaveable(meal.id){mutableStateOf<Int?>(null)}
    var detail by rememberSaveable(meal.id){mutableStateOf<Int?>(null)}
    var profiles by remember{mutableStateOf(emptyList<JSONObject>())}
    LaunchedEffect(meal.id,meal.version){try{profiles=vm.repository.profiles()}catch(e:CancellationException){throw e}catch(_:Exception){}}
    val rows=meal.participants.map{p->p.snapshot().put("restrictionsConfirmed",meal.restrictionsConfirmed)}
    Column(modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
        DiningTablePreview(occasion,style,rows.size,onAdd=if(enabled&&meal.canEditArrangement())({removeIndex=null;editing=true})else null,onRemove=if(enabled&&meal.canEditArrangement())({removeIndex=rows.lastIndex;editing=true})else null)
        CompactPeopleGrid(rows,onRemove=if(enabled&&meal.canEditArrangement())({index->removeIndex=index;editing=true})else null){detail=it}
        Text("人员档案限制自动检查；任意人员只增加人数。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
    }
    detail?.let{index->rows.getOrNull(index)?.let{PersonReadDetails(it){detail=null}}}
    if(editing)MealGuestEditor(vm,meal,occasion,style,removeIndex,{editing=false;removeIndex=null}){editing=false;removeIndex=null;onChanged()}
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun MealGuestEditor(vm:FoodViewModel,original:MealData,occasion:String,style:String,initialRemove:Int?,onClose:()->Unit,onSaved:()->Unit){
    val scope=rememberCoroutineScope()
    var base by remember{mutableStateOf(original)}
    var ids by rememberSaveable{mutableStateOf(original.participants.mapNotNull{it.profileId}.joinToString(","))}
    var guestsJson by rememberSaveable{mutableStateOf(JSONArray(original.participants.filter{it.profileId==null}.map{it.snapshot()}).toString())}
    var confirmed by rememberSaveable{mutableStateOf(original.restrictionsConfirmed)}
    var changed by rememberSaveable{mutableStateOf(false)}
    var busy by remember{mutableStateOf(false)}
    var profiles by remember{mutableStateOf(emptyList<JSONObject>())}
    var profileError by remember{mutableStateOf<String?>(null)}
    var reload by remember{mutableIntStateOf(0)}
    var guestDetail by rememberSaveable{mutableStateOf<Int?>(null)}
    var personDetail by rememberSaveable{mutableStateOf<Int?>(null)}
    var showAdd by rememberSaveable{mutableStateOf(initialRemove==null)}
    var appliedRemove by rememberSaveable{mutableStateOf(false)}
    var preview by remember{mutableStateOf<JSONObject?>(null)}
    var error by remember{mutableStateOf<String?>(null)}
    var discard by remember{mutableStateOf(false)}
    val selected=ids.split(',').mapNotNull(String::toLongOrNull)
    val guests=JSONArray(guestsJson).objects()
    val selectedProfiles=selected.map{id->base.participants.firstOrNull{it.profileId==id}?.snapshot()?.put("id",id)?:profiles.find{it.optLong("id")==id}?:JSONObject().put("id",id).put("displayName","保留档案 $id")}
    val people=selectedProfiles+guests
    fun change(unknown:Boolean=false){changed=true;preview=null;error=null;if(unknown)confirmed=false}
    fun remove(index:Int){if(index<selected.size)ids=selected.filterIndexed{i,_->i!=index}.joinToString(",")else guestsJson=JSONArray(guests.filterIndexed{i,_->i!=index-selected.size}).toString();change()}
    LaunchedEffect(Unit){if(initialRemove!=null&&!appliedRemove){
        // API participants put profiles first; map by identity to avoid removing another person.
        val target=original.participants.getOrNull(initialRemove)
        val index=if(target?.profileId!=null)selected.indexOf(target.profileId)else selected.size+original.participants.take(initialRemove+1).count{it.profileId==null}-1
        if(target!=null&&index in people.indices)remove(index)
        appliedRemove=true
    }}
    LaunchedEffect(reload){try{profiles=vm.repository.profiles();profileError=null}catch(e:CancellationException){throw e}catch(e:Exception){profileError=readableError(e)}}
    fun body():JSONObject{
        require(people.isNotEmpty()){ "请至少保留一位用餐人员" }
        val normalized=JSONArray(guests.map{g->JSONObject(g.toString()).apply{
            require(str("displayName").isNotBlank()&&str("ageGroup").isNotBlank()){ "请填写临时客人的称呼与年龄段" }
            listOf("allergies","dietaryRestrictions").forEach{k->if(opt(k) !is JSONArray)put(k,JSONArray(str(k).split(',', '，','、').map(String::trim).filter(String::isNotBlank)))}
        }})
        return JSONObject().put("title",base.title).put("occasion",base.occasion).put("serveAt",base.serveAt.ifBlank{null}?:JSONObject.NULL).put("budgetAmount",base.budget?.toBigDecimal()?:JSONObject.NULL).put("profileIds",JSONArray(selected)).put("guests",normalized).put("restrictionsConfirmed",true).put("targetDishCount",base.targetDishCount?:JSONObject.NULL).put("expectedVersion",base.version)
    }
    LaunchedEffect(ids,guestsJson,base.version){
        if(changed&&people.isNotEmpty()){
            delay(350)
            try{preview=LocalApi.objectRequest("POST","/meals/${base.id}/edit-preview",body());error=null}
            catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}
        }
    }
    val sheet=rememberModalBottomSheetState(skipPartiallyExpanded=true)
    ModalBottomSheet(onDismissRequest={if(!busy){if(changed)discard=true else onClose()}},sheetState=sheet,containerColor=FoodColors.Canvas){
        Column(Modifier.fillMaxWidth().weight(1f,false).verticalScroll(rememberScrollState()).padding(horizontal=20.dp).padding(bottom=28.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            Text("调整本餐人员",style=MaterialTheme.typography.headlineSmall)
            DiningTablePreview(occasion,style,people.size,onAdd=if(!busy)({showAdd=true})else null,onRemove=if(!busy)({if(people.isNotEmpty())remove(people.lastIndex)})else null)
            CompactPeopleGrid(people,onRemove=if(!busy)({index->remove(index)})else null){index->if(index<selected.size)personDetail=index else guestDetail=index-selected.size}
            if(showAdd){
                Text("添加档案或临时客人",style=MaterialTheme.typography.titleMedium)
                profileError?.let{Notice("档案暂不可用，仍可添加临时客人。${it}"){reload++}}
                profiles.filter{it.optLong("id") !in selected}.chunked(2).forEach{pair->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){pair.forEach{p->SoftSurface(Modifier.weight(1f),radius=18.dp,padding=10.dp){Text(p.str("displayName"),style=MaterialTheme.typography.titleMedium);TextButton(enabled=!busy,onClick={ids=(selected+p.getLong("id")).joinToString(",");change(true);showAdd=false}){Text("添加")}}};if(pair.size==1)Spacer(Modifier.weight(1f))}}
                ActionButton("添加任意人员",{guestsJson=JSONArray(guestsJson).put(JSONObject().put("displayName","任意人员 ${people.size+1}").put("ageGroup","未指定").put("allergies",JSONArray()).put("dietaryRestrictions",JSONArray())).toString();change();showAdd=false},primary=false,enabled=!busy,icon=Glyph.Plus)
                ActionButton("添加有特点的临时客人",{guestDetail=guests.size;guestsJson=JSONArray(guestsJson).put(JSONObject().put("displayName","临时客人 ${people.size+1}").put("ageGroup","待核对")).toString();change(true);showAdd=false},primary=false,enabled=!busy,icon=Glyph.Plus)
            }
            if(people.isEmpty())Text("请至少保留一位用餐人员，添加人员后才能保存。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
            Text("已自动带入档案限制并检查菜单；无需单独确认。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
            error?.let{Notice(it)}
            if(error?.contains("版本")==true)ActionButton("按最新版本重新检查",{scope.launch{try{base=vm.repository.meal(base.id);preview=null;error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}}},primary=false,enabled=!busy)
            preview?.let{p->SoftSurface(Modifier.fillMaxWidth(),padding=16.dp){
                Text("人员 ${p.optInt("oldParticipantCount")} → ${p.optInt("newParticipantCount")} 位",style=MaterialTheme.typography.titleMedium)
                p.textList("messages").forEach{Text(it,style=MaterialTheme.typography.bodyMedium)}
                p.list("menuConflicts").forEach{Text("需换菜：${it.str("recipeName")} · ${it.str("participantName")} ${it.str("restriction")}")}
                p.textList("unresolvedRestrictions").forEach{Text("待核对：$it")}
                if(p.optBoolean("scheduleInvalidated"))Text("排程需更新：${p.str("scheduleInvalidationReason")}")
                Text("已买到的库存保留；菜单条件将需要重新同步。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
            }}
            ActionButton("保存人员变化",{
                if(!busy){busy=true;scope.launch{try{
                    val request=body()
                    LocalApi.objectRequest("PUT","/meals/${base.id}",request);vm.refresh();changed=false;onSaved()
                }catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{busy=false}}}
            },enabled=changed&&people.isNotEmpty(),busy=busy,icon=Glyph.Check)
            TextButton(enabled=!busy,onClick={if(changed)discard=true else onClose()}){Text("关闭")}
        }
    }
    if(discard)ConfirmDialog("放弃本次人员变化？","尚未保存的增减不会写入本餐。","放弃修改",onDismiss={discard=false},onConfirm={discard=false;onClose()})
    personDetail?.let{index->people.getOrNull(index)?.let{PersonReadDetails(it){personDetail=null}}}
    guestDetail?.let{index->guests.getOrNull(index)?.let{g->AlertDialog(onDismissRequest={guestDetail=null},title={Text("临时客人详情")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        fun update(key:String,value:String){guestsJson=JSONArray(guestsJson).apply{getJSONObject(index).put(key,value)}.toString();change(true)}
        InputField("称呼",g.str("displayName"),{update("displayName",it)})
        InputField("年龄段",g.str("ageGroup"),{update("ageGroup",it)})
        InputField("备注（可不填）",g.str("notes"),{update("notes",it)},multiline=true)
        InputField("过敏（逗号分隔）",if(g.opt("allergies") is JSONArray)g.textList("allergies").joinToString(",")else g.str("allergies"),{update("allergies",it)})
        InputField("明确禁食（逗号分隔）",if(g.opt("dietaryRestrictions") is JSONArray)g.textList("dietaryRestrictions").joinToString(",")else g.str("dietaryRestrictions"),{update("dietaryRestrictions",it)})
    }},confirmButton={TextButton(onClick={guestDetail=null}){Text("完成")}},containerColor=FoodColors.Surface)}}
}
