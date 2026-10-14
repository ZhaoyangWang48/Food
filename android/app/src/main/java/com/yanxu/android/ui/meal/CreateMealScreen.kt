package com.yanxu.android.ui.meal
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import org.json.*
import kotlinx.coroutines.CancellationException

@Composable fun CreateMealScreen(vm:FoodViewModel,edit:Boolean=false,onCreated:(Long)->Unit) {
    val current=if(edit)vm.state.meal else null
    val markDirty=LocalEditorDirty.current
    var step by rememberSaveable{mutableIntStateOf(0)}
    var profilePicker by rememberSaveable{mutableStateOf(false)}
    var personDetail by rememberSaveable{mutableStateOf<Int?>(null)}
    var guestEditor by rememberSaveable{mutableStateOf<Int?>(null)}
    var peopleUndo by rememberSaveable{mutableStateOf<String?>(null)}
    var removedName by rememberSaveable{mutableStateOf("")}
    var title by rememberSaveable{mutableStateOf(current?.title.orEmpty())}
    var occasion by rememberSaveable{mutableStateOf(current?.occasion?:"家庭聚餐")}
    var serveAt by rememberSaveable{mutableStateOf(current?.serveAt.orEmpty())}
    var budget by rememberSaveable{mutableStateOf(current?.budget.orEmpty())}
    var ids by rememberSaveable{mutableStateOf(current?.participants.orEmpty().mapNotNull{it.profileId}.joinToString(","))}
    var guestsJson by rememberSaveable{mutableStateOf(JSONArray().apply{current?.participants.orEmpty().filter{it.profileId==null}.forEach{put(it.toGuestJson())}}.toString())}
    var confirmed by rememberSaveable{mutableStateOf(true)}
    var targetDishCount by rememberSaveable{mutableStateOf(current?.targetDishCount?.toString().orEmpty())}
    var dishCountEdited by rememberSaveable{mutableStateOf(edit&&current?.targetDishCount!=null)}
    var profiles by remember{mutableStateOf(emptyList<JSONObject>())}
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var profileError by remember{mutableStateOf<String?>(null)}
    var profilesReady by remember{mutableStateOf(false)}
    var loadAttempt by remember{mutableIntStateOf(0)}
    var version by rememberSaveable{mutableLongStateOf(current?.version?:0L)}
    var preview by remember{mutableStateOf<JSONObject?>(null)}
    var previewBusy by remember{mutableStateOf(false)}
    var previewError by remember{mutableStateOf<String?>(null)}
    var previewAttempt by remember{mutableIntStateOf(0)}
    val scroll=rememberScrollState()
    val guests=JSONArray(guestsJson).objects()
    val selected=ids.split(',').mapNotNull(String::toLongOrNull)
    LaunchedEffect(loadAttempt){
        loading=true;profileError=null
        try{
            val active=vm.repository.profiles()
            val retained=current?.participants.orEmpty().filter{p->p.profileId!=null&&active.none{it.optLong("id")==p.profileId}}
                .map{it.toGuestJson().put("id",it.profileId).put("retained",true)}
            profiles=active+retained
            profilesReady=true
        }catch(e:CancellationException){throw e}
        catch(e:Exception){profileError=readableError(e);profilesReady=false}
        finally{loading=false}
    }
    LaunchedEffect(edit){
        if(!edit)try{
            val defaults=LocalApi.objectRequest("GET","/preferences")
            if(occasion=="家庭聚餐")occasion=defaults.str("defaultOccasion").ifBlank{"家庭聚餐"}
        }catch(e:CancellationException){throw e}catch(_:Exception){ /* The occasion remains editable if defaults are unavailable. */ }
    }
    fun change(){markDirty(true);error=null}
    fun updateGuest(index:Int,key:String,value:String){val rows=JSONArray(guestsJson);rows.getJSONObject(index).put(key,value);guestsJson=rows.toString();change();confirmed=false}
    val selectedPeople=selected.map{id->current?.participants?.firstOrNull{it.profileId==id}?.toGuestJson()?.put("id",id)?:profiles.find{it.optLong("id")==id}?:JSONObject().put("id",id).put("displayName","保留档案 $id")}+guests
    fun removePerson(index:Int){
        peopleUndo=JSONObject().put("ids",ids).put("guests",guestsJson).put("confirmed",confirmed).toString()
        removedName=selectedPeople.getOrNull(index)?.str("displayName").orEmpty()
        if(index<selected.size)ids=selected.filterIndexed{i,_->i!=index}.joinToString(",")
        else guestsJson=JSONArray(guests.filterIndexed{i,_->i!=index-selected.size}).toString()
        confirmed=false;change()
    }
    fun addGuest(){
        val index=guests.size
        guestsJson=JSONArray(guestsJson).put(JSONObject().put("displayName","临时客人 ${selected.size+guests.size+1}").put("ageGroup","成人")).toString()
        confirmed=false;change();profilePicker=false;guestEditor=index
    }
    fun addAnyPerson(){
        guestsJson=JSONArray(guestsJson).put(JSONObject().put("displayName","任意人员 ${selected.size+guests.size+1}").put("ageGroup","未指定").put("allergies",JSONArray()).put("dietaryRestrictions",JSONArray())).toString()
        change();profilePicker=false
    }
    LaunchedEffect(selected.size,guests.size){if(!dishCountEdited)targetDishCount=((selected.size+guests.size+1).coerceIn(1,12)).toString()}
    fun requestBody():JSONObject {
        val normalized=JSONArray().apply{guests.forEach{g->put(JSONObject(g.toString()).apply{listOf("allergies","dietaryRestrictions").forEach{k->if(opt(k) !is JSONArray)put(k,JSONArray(str(k).split(',', '，','、').map(String::trim).filter(String::isNotBlank)))}})}}
        return JSONObject().put("title",title).put("occasion",occasion).put("serveAt",serveAt.ifBlank{null}?:JSONObject.NULL).put("budgetAmount",nonNegativeNumber(budget,"预算")?:JSONObject.NULL).put("profileIds",JSONArray(selected)).put("guests",normalized).put("restrictionsConfirmed",true).put("targetDishCount",targetDishCount.toIntOrNull()?.takeIf{it in 1..12}?:throw IllegalArgumentException("菜品数量须为 1–12 道")).apply{if(edit)put("expectedVersion",version)}
    }
    LaunchedEffect(step){scroll.scrollTo(0)}
    LaunchedEffect(step,previewAttempt,version){
        if(edit&&step==2&&current!=null){
            previewBusy=true;preview=null;previewError=null
            try{preview=LocalApi.objectRequest("POST","/meals/${current.id}/edit-preview",requestBody())}
            catch(e:CancellationException){throw e}
            catch(e:Exception){previewError=readableError(e)}
            finally{previewBusy=false}
        }
    }
    PageColumn(state=scroll) {
        Text("${step+1} / 3 · ${listOf("基本安排","用餐人员",if(current==null)"核对创建"else"核对修改")[step]}",style=MaterialTheme.typography.titleMedium,color=FoodColors.Secondary)
        profileError?.let{Notice(it,{loadAttempt++})}
        error?.let{Notice(it)}
        vm.state.error?.let{Notice(it,vm::refresh)}
        if(loading)BusyState()
        when(step){
            0->SoftSurface(Modifier.fillMaxWidth()){
                Text(if(edit)"本餐安排"else"准备一次相聚",style=MaterialTheme.typography.headlineLarge)
                InputField("聚餐名称",title,{title=it;change()})
                if(edit)InputField("场景",occasion,{occasion=it;change()})else Text("场合将在制定菜单时选择",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
                DateTimeField(serveAt){serveAt=it;change()}
                InputField("预算（元，可不填）",budget,{budget=it;change()},numeric=true)
            }
            1->{
                DiningTablePreview(occasion,"清爽家常",selected.size+guests.size,onAdd={profilePicker=true},onRemove={if(selectedPeople.isNotEmpty())removePerson(selectedPeople.lastIndex)})
                if(profilesReady&&profiles.isEmpty())Text("暂无长期档案，可添加临时客人。",color=FoodColors.Secondary)
                CompactPeopleGrid(selectedPeople,onRemove=::removePerson){index->if(index<selected.size)personDetail=index else guestEditor=index-selected.size}
                if(selectedPeople.isEmpty())Text("还没有添加人员，点圆桌上的 + 开始。",color=FoodColors.Secondary)
                peopleUndo?.let{TextButton(onClick={val old=JSONObject(it);ids=old.str("ids");guestsJson=old.str("guests");confirmed=old.optBoolean("confirmed");peopleUndo=null;change()}){Text("已取消$removedName · 撤回")}}
                ActionButton("添加用餐人员",{profilePicker=true},primary=false,icon=Glyph.Plus)
                ActionButton("添加任意人员",::addAnyPerson,primary=false,icon=Glyph.Plus)
                Text("任意人员只计入人数，不附加过敏、禁食或口味特点；档案限制自动检查。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
                InputField("计划菜品数量（1–12 道）",targetDishCount,{targetDishCount=it;dishCountEdited=true;change()},numeric=true)
                Text("默认按人数 + 1 建议，可现在修改，也可在菜单调整时改变。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
            }
            else->SoftSurface(Modifier.fillMaxWidth()){
                Text(title,style=MaterialTheme.typography.headlineLarge)
                Text(occasion);Text("开饭：${displayTime(serveAt)}");Text("预算：${if(budget.isBlank())"未设置"else"${budget} 元"}")
                Text("${selected.size+guests.size} 人："+(selectedPeople.map{it.str("displayName")}).joinToString("、"))
                Text("计划 ${targetDishCount} 道菜；人员档案的限制自动带入菜单检查。",color=FoodColors.Secondary)
            }
        }
        if(edit&&step==2){
            if(previewBusy){Text("正在核对修改影响",color=FoodColors.Secondary);BusyState()}
            previewError?.let{Notice(it){previewAttempt++}}
            if(previewError?.contains("版本")==true)ActionButton("保留输入，按最新版本重新检查",{vm.action("已读取最新版本，请重新核对修改影响"){version=vm.repository.meal(current!!.id).version}},primary=false,busy=vm.state.submitting)
            preview?.let{impact->SoftSurface(Modifier.fillMaxWidth()){
                Text("这次修改会影响什么",style=MaterialTheme.typography.titleLarge)
                Text("人员：${impact.optInt("oldParticipantCount")} → ${impact.optInt("newParticipantCount")} 人")
                impact.textList("messages").forEach{Text(it,style=MaterialTheme.typography.bodyMedium)}
                if(impact.optBoolean("scheduleInvalidated"))Text("排程需要更新：${impact.str("scheduleInvalidationReason")}")
                impact.list("menuConflicts").forEach{Text("需要换菜：${it.str("recipeName")} · ${it.str("participantName")} ${it.str("restriction")}")}
                impact.textList("unresolvedRestrictions").forEach{Text("待核对：$it")}
                impact.list("servingSuggestions").forEach{Text("${it.str("recipeName")}：当前 ${numberText(it.str("currentServings"))} 份，建议 ${numberText(it.str("suggestedServings"))} 份")}
                if(impact.list("servingSuggestions").isNotEmpty())Text("份量建议供菜单调整时参考，保存人员不会擅自修改份量。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                impact.list("shoppingChanges").forEach{Text("${it.str("ingredientName")}待购：${numberText(it.str("currentRequestedQuantity"))} → ${numberText(it.str("suggestedRequestedQuantity"))} ${it.str("unit")}",style=MaterialTheme.typography.bodyMedium)}
                Text("已购买和已入库的记录会保留。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }}
        }
        if(step<2)ActionButton("下一步",{try{if(step==0){require(title.isNotBlank()&&occasion.isNotBlank()){ "请填写聚餐名称" };nonNegativeNumber(budget,"预算")};if(step==1)require(selected.size+guests.size>0){ "请至少添加一位用餐人员" };if(step==1)require(targetDishCount.toIntOrNull()?.takeIf{it in 1..12}!=null){ "菜品数量须为 1–12 道" };if(step==1)guests.forEach{require(it.str("displayName").isNotBlank()&&it.str("ageGroup").isNotBlank()){ "请填写临时客人的称呼和年龄段" }};step++;error=null}catch(e:Exception){error=readableError(e)}},enabled=(!loading||step==0)&&(!edit||current!=null)&&!vm.state.submitting&&(step==0||profilesReady||selected.isEmpty()),icon=Glyph.Arrow)
        else ActionButton(if(edit)"保存本餐修改"else"创建聚餐",{
            vm.action(if(edit)"本餐已更新"else"聚餐已创建"){
                val body=requestBody()
                val created=LocalApi.objectRequest(if(edit)"PUT"else"POST",if(edit)"/meals/${current!!.id}"else"/meals",body)
                markDirty(false);onCreated(created.getLong("id"))
            }
        },enabled=(profilesReady||selected.isEmpty())&&!loading&&(!edit||(current!=null&&preview!=null&&!previewBusy)),busy=vm.state.submitting)
        if(step>0)ActionButton("上一步",{step--},primary=false,enabled=!vm.state.submitting)
    }
    if(profilePicker)AlertDialog(onDismissRequest={profilePicker=false},title={Text("添加用餐人员")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        val availableProfiles=profiles.filter{it.optLong("id") !in selected}
        if(availableProfiles.isEmpty())Text(if(profilesReady)"档案已全部加入，也可以添加临时客人。"else"档案暂不可用，可以先添加临时客人。")
        availableProfiles.chunked(2).forEach{pair->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(12.dp)){pair.forEach{profile->SoftSurface(Modifier.weight(1f),radius=18.dp,padding=10.dp){Text(profile.str("displayName"),style=MaterialTheme.typography.titleMedium);TextButton(onClick={ids=(selected+profile.getLong("id")).distinct().joinToString(",");confirmed=false;change();profilePicker=false}){Text("添加")}}};if(pair.size==1)Spacer(Modifier.weight(1f))}}
        ActionButton("添加任意人员",::addAnyPerson,primary=false,icon=Glyph.Plus)
        ActionButton("添加有特点的临时客人",::addGuest,primary=false,icon=Glyph.Plus)
    }},confirmButton={TextButton(onClick={profilePicker=false}){Text("关闭")}},containerColor=FoodColors.Surface)
    personDetail?.let{index->selectedPeople.getOrNull(index)?.let{PersonReadDetails(it){personDetail=null}}}
    guestEditor?.let{index->guests.getOrNull(index)?.let{g->AlertDialog(onDismissRequest={guestEditor=null},title={Text("临时客人详情")},text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)){
        InputField("称呼",g.str("displayName"),{updateGuest(index,"displayName",it)})
        InputField("年龄段",g.str("ageGroup"),{updateGuest(index,"ageGroup",it)})
        InputField("备注（可不填）",g.str("notes"),{updateGuest(index,"notes",it)},multiline=true)
        InputField("过敏（逗号分隔）",if(g.opt("allergies") is JSONArray)g.textList("allergies").joinToString(",")else g.str("allergies"),{updateGuest(index,"allergies",it)})
        InputField("明确禁食（逗号分隔）",if(g.opt("dietaryRestrictions") is JSONArray)g.textList("dietaryRestrictions").joinToString(",")else g.str("dietaryRestrictions"),{updateGuest(index,"dietaryRestrictions",it)})
    }},confirmButton={TextButton(onClick={guestEditor=null}){Text("完成")}},containerColor=FoodColors.Surface)}}
}

private fun Participant.toGuestJson()=JSONObject().put("displayName",name).put("ageGroup",age).put("allergies",JSONArray(allergies)).put("dietaryRestrictions",JSONArray(restrictions)).put("notes",notes).put("hometown",hometown?:JSONObject.NULL).put("cuisinePreferences",JSONArray(cuisinePreferences)).put("flavorPreferences",JSONArray(flavorPreferences))
