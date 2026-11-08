package com.yanxu.android.ui.records
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import org.json.JSONObject
import java.time.LocalDateTime

@Composable fun HistoryRecords(vm:FoodViewModel,create:()->Unit){
    val ticketContext=androidx.compose.ui.platform.LocalContext.current
    var history by remember{mutableStateOf(emptyList<JSONObject>())}
    var selected by rememberSaveable{mutableStateOf<Long?>(null)}
    var itemId by rememberSaveable{mutableStateOf("")}
    var personId by rememberSaveable{mutableStateOf("")}
    var rating by rememberSaveable{mutableStateOf("")}
    var minutes by rememberSaveable{mutableStateOf("")}
    var difficulty by rememberSaveable{mutableStateOf("")}
    var notes by rememberSaveable{mutableStateOf("")}
    var sentiment by rememberSaveable{mutableStateOf("")}
    var reason by rememberSaveable{mutableStateOf("")}
    var target by rememberSaveable{mutableStateOf("")}
    var confirmCopy by remember{mutableStateOf(false)}
    var refresh by remember{mutableIntStateOf(0)}
    val ticketLifecycle=androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(ticketLifecycle){
        val observer=androidx.lifecycle.LifecycleEventObserver{_,event->if(event==androidx.lifecycle.Lifecycle.Event.ON_RESUME)refresh++}
        ticketLifecycle.lifecycle.addObserver(observer)
        onDispose{ticketLifecycle.lifecycle.removeObserver(observer)}
    }
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var details by rememberSaveable(selected){mutableStateOf(false)}
    var showMenu by rememberSaveable(selected){mutableStateOf(false)}
    var showDishFeedback by rememberSaveable(selected){mutableStateOf(false)}
    var showPersonFeedback by rememberSaveable(selected){mutableStateOf(false)}
    var showReuse by rememberSaveable(selected){mutableStateOf(false)}
    var showFlavorSuggestions by rememberSaveable{mutableStateOf(false)}
    var duration by remember{mutableStateOf<JSONObject?>(null)}
    var profiles by remember{mutableStateOf(emptyList<JSONObject>())}
    var profile by rememberSaveable{mutableStateOf("")}
    var suggestions by remember{mutableStateOf(emptyList<JSONObject>())}
    val reportDirty=LocalEditorDirty.current
    var dishDirty by rememberSaveable{mutableStateOf(false)}
    var personDirty by rememberSaveable{mutableStateOf(false)}
    var dishLoaded by rememberSaveable{mutableStateOf("")}
    var personLoaded by rememberSaveable{mutableStateOf("")}
    var pendingKind by rememberSaveable{mutableStateOf("")}
    var pendingValue by rememberSaveable{mutableStateOf("")}
    LaunchedEffect(dishDirty,personDirty){reportDirty(dishDirty||personDirty)}
    fun switch(kind:String,value:String){
        if((kind!="person"&&dishDirty)||personDirty){pendingKind=kind;pendingValue=value}
        else when(kind){"item"->itemId=value;"person"->personId=value;else->selected=null}
    }
    val record=history.find{it.getJSONObject("meal").getLong("id")==selected}
    LaunchedEffect(refresh){loading=true;try{history=LocalApi.arrayRequest("/history").objects();profiles=LocalApi.arrayRequest("/profiles").objects();error=null}catch(e:Exception){error=readableError(e)}finally{loading=false}}
    LaunchedEffect(selected,itemId,record!=null){
        val key="$selected:$itemId"
        if(record!=null&&dishLoaded!=key){
            val feedback=record.list("dishFeedback").find{it.optLong("menuItemId").toString()==itemId}
            rating=feedback?.str("satisfaction").orEmpty();minutes=feedback?.str("actualMinutes").orEmpty();difficulty=feedback?.str("difficultyNote").orEmpty();notes=feedback?.str("notes").orEmpty();duration=null;dishLoaded=key;dishDirty=false
        }
    }
    LaunchedEffect(selected,itemId,personId,record!=null){
        val key="$selected:$itemId:$personId"
        if(record!=null&&personLoaded!=key){val feedback=record.list("personFeedback").find{it.optLong("menuItemId").toString()==itemId&&it.optLong("participantId").toString()==personId};sentiment=feedback?.str("sentiment").orEmpty();reason=feedback?.str("reason").orEmpty();personLoaded=key;personDirty=false}
    }
    PageColumn {
        (error?:vm.state.error)?.let{Notice(it){refresh++}}
        vm.state.receipt?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
        if(loading)BusyState()
        if(record==null){
            if(history.isEmpty()&&!loading)SoftSurface(Modifier.fillMaxWidth()){Text("完成一餐后，记录会出现在这里。",style=MaterialTheme.typography.titleLarge);ActionButton("新建聚餐",create)}
            history.forEach{row->val meal=row.getJSONObject("meal");EntryRow(meal.str("title"),Glyph.Book,"${displayTime(meal.str("serveAt"))} · 已完成"){selected=meal.getLong("id");itemId="";personId="";details=false}}
            SoftSurface(Modifier.fillMaxWidth()){
                TextButton(onClick={showFlavorSuggestions=!showFlavorSuggestions}){Text(if(showFlavorSuggestions)"收起口味建议"else"从历史反馈了解口味")}
                if(showFlavorSuggestions){
                ChoiceField("选择人员",profile,profiles.map{it.getLong("id").toString() to it.str("displayName")}){profile=it;suggestions=emptyList()}
                ActionButton("查看建议依据",{vm.action("建议依据已读取"){suggestions=LocalApi.arrayRequest("/profiles/$profile/flavor-suggestions").objects()}},primary=false,enabled=profile.isNotBlank(),busy=vm.state.submitting)
                if(suggestions.isEmpty()&&profile.isNotBlank())Text("暂无已读取的建议。建议需要至少两条一致的有效反馈。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                suggestions.forEach{suggestion->Text("${suggestion.str("flavor")} · 喜欢 ${suggestion.optInt("likes")} / 不喜欢 ${suggestion.optInt("dislikes")}");if(suggestion.str("sentiment")=="LIKE")ActionButton("确认加入喜欢的口味",{vm.action("偏好已确认",onSuccess={refresh++}){val p=profiles.first{it.getLong("id").toString()==profile};LocalApi.objectRequest("POST","/profiles/$profile/flavor-suggestions/confirm",JSONObject().put("expectedVersion",p.getLong("version")).put("flavor",suggestion.str("flavor")))}},primary=false,busy=vm.state.submitting)}
                }
            }
        }else{
            val meal=record.getJSONObject("meal")
            val menu=record.list("menu")
            val purchases=record.list("purchases")
            val cooking=record.list("cooking")
            Text(meal.str("title"),style=MaterialTheme.typography.headlineLarge)
            ActionButton(if(record.optLong("ticketRevision",0)>0)"查看像素饭票" else "制作像素饭票",{MealTicketActivity.open(ticketContext,meal.getLong("id"))})
            Text("${displayTime(meal.str("serveAt"))} · ${record.list("participants").size} 人 · 已完成",color=FoodColors.Secondary)
            record.optJSONObject("collaboration")?.let { collaboration ->
                val members=collaboration.list("members")
                if(members.isNotEmpty())SoftSurface(Modifier.fillMaxWidth()){
                    Text("一起做饭",style=MaterialTheme.typography.titleLarge)
                    Text(members.joinToString("、"){it.str("displayName")}+"参与了这顿饭的制作。")
                    Text(members.joinToString(" · "){"${it.str("displayName")}完成 ${it.optInt("completedSteps")} 步"}+" · 已接受交接 ${collaboration.optInt("acceptedHandoffs")} 次",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
                }
            }
            SoftSurface(Modifier.fillMaxWidth()){
                Text("这一餐的概况",style=MaterialTheme.typography.titleLarge)
                Text("${menu.size} 道菜 · ${cooking.count{it.str("state")=="COMPLETED"}} / ${cooking.size} 个执行步骤已完成")
                Text("已存反馈 · ${record.list("dishFeedback").size} 道菜 · ${record.list("personFeedback").size} 条人员评价",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                val missingPrices=purchases.count{it.str("boughtQuantity").toBigDecimalOrNull()?.signum()==1&&it.isNull("actualUnitPrice")}
                if(missingPrices>0)Text("$missingPrices 项采购记录未填写实际单价，不能据此计算完整花费。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                val incomplete=cooking.count{it.str("state")!="COMPLETED"}
                if(incomplete>0)Notice("聚餐已标记完成，但 $incomplete 个执行步骤未标记完成，请展开执行记录核对。")
                val inconsistent=cooking.count{row->
                    val started=runCatching{LocalDateTime.parse(row.str("startedAt"))}.getOrNull()
                    val ended=runCatching{LocalDateTime.parse(row.str("completedAt"))}.getOrNull()
                    started!=null&&ended!=null&&ended.isBefore(started)
                }
                if(inconsistent>0)Notice("$inconsistent 个执行记录的结束早于开始，实际耗时不可直接采用。")
                val missingTimes=cooking.count{it.str("state")=="COMPLETED"&&(it.str("startedAt").isBlank()||it.str("completedAt").isBlank())}
                if(missingTimes>0)Text("$missingTimes 个完成步骤的时间不完整，实际全餐耗时仍需核对。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }
            SoftSurface(Modifier.fillMaxWidth()){
                TextButton(onClick={showMenu=!showMenu}){Text(if(showMenu)"收起当时菜单"else"查看当时菜单 · ${menu.size} 道")}
                if(showMenu)menu.forEach{Text("${it.str("recipeName")} · ${numberText(it.str("servings"))} 份 · v${it.optInt("recipeVersion")}")}
                TextButton(onClick={details=!details}){Text(if(details)"收起执行与采购记录"else"查看执行与采购记录")}
                if(details){
                    Text("采购",style=MaterialTheme.typography.titleMedium)
                    purchases.forEach{Text("${it.str("ingredientName")} · ${numberText(it.str("boughtQuantity"))} ${it.str("unit")} · ${if(it.isNull("actualUnitPrice"))"单价未知"else it.str("actualUnitPrice")+" 元"}",style=MaterialTheme.typography.bodyMedium)}
                    Text("执行",style=MaterialTheme.typography.titleMedium)
                    cooking.forEach{Text("${it.str("dishName")} · ${statusLabel(it.str("state"))} · ${it.str("instruction")}\n${displayTime(it.str("startedAt"))} → ${displayTime(it.str("completedAt"))}",style=MaterialTheme.typography.bodyMedium)}
                    Text("库存流水",style=MaterialTheme.typography.titleMedium)
                    record.list("inventory").forEach{Text("${it.str("ingredientName")} ${numberText(it.str("quantityChange"))} ${it.str("unit")}",style=MaterialTheme.typography.bodyMedium)}
                }
            }
            SoftSurface(Modifier.fillMaxWidth()){
                Text("餐后反馈",style=MaterialTheme.typography.titleLarge)
                if(showDishFeedback||showPersonFeedback)ChoiceField("选择菜品",itemId,menu.map{it.getLong("id").toString() to it.str("recipeName")}){switch("item",it)}
                TextButton(onClick={showDishFeedback=!showDishFeedback}){Text((if(showDishFeedback)"收起菜品反馈"else"评价菜品")+(if(dishDirty)" · 未保存"else""))}
                if(showDishFeedback){
                    ChoiceField("满意度",rating,listOf("" to "未评价")+(1..5).map{it.toString() to "$it 分"}){rating=it;dishDirty=true}
                    InputField("实际用时（分钟，可不填）",minutes,{minutes=it;dishDirty=true},numeric=true)
                    InputField("制作难点",difficulty,{difficulty=it;dishDirty=true},multiline=true)
                    InputField("备注",notes,{notes=it;dishDirty=true},multiline=true)
                    ActionButton("保存菜品反馈",{vm.action("菜品反馈已保存",onSuccess={dishDirty=false;refresh++}){
                        val actual=if(minutes.isBlank())null else minutes.toIntOrNull()?.takeIf{it>0}?:throw IllegalArgumentException("实际用时须为正整数")
                        LocalApi.objectRequest("PUT","/meals/$selected/menu-items/$itemId/feedback",JSONObject().put("satisfaction",rating.toIntOrNull()?:JSONObject.NULL).put("actualMinutes",actual?:JSONObject.NULL).put("difficultyNote",difficulty).put("notes",notes))
                    }},enabled=itemId.isNotBlank(),busy=vm.state.submitting)
                    ActionButton("查看用时建议",{vm.action("用时依据已读取"){val item=menu.first{it.getLong("id").toString()==itemId};duration=LocalApi.objectRequest("GET","/recipes/${item.getLong("recipeId")}/duration-estimate")}},primary=false,enabled=itemId.isNotBlank(),busy=vm.state.submitting)
                    duration?.let{Text("有效样本 ${it.optInt("sampleCount")}；${if(it.isNull("recommendedMinutes"))"样本不足，暂无建议"else"建议 ${it.str("recommendedMinutes")} 分钟"}",style=MaterialTheme.typography.bodyMedium)}
                }
                TextButton(onClick={showPersonFeedback=!showPersonFeedback}){Text((if(showPersonFeedback)"收起人员反馈"else"评价人员口味")+(if(personDirty)" · 未保存"else""))}
                if(showPersonFeedback){
                    ChoiceField("参与者",personId,record.list("participants").map{it.getLong("id").toString() to it.str("displayName")}){switch("person",it)}
                    ChoiceField("喜欢程度",sentiment,listOf("" to "未评价","LIKE" to "喜欢","NEUTRAL" to "一般","DISLIKE" to "不喜欢")){sentiment=it;personDirty=true}
                    InputField("原因",reason,{reason=it;personDirty=true},multiline=true)
                    ActionButton("保存参与者反馈",{vm.action("参与者反馈已保存",onSuccess={personDirty=false;refresh++}){LocalApi.objectRequest("PUT","/meals/$selected/menu-items/$itemId/participants/$personId/feedback",JSONObject().put("sentiment",sentiment).put("reason",reason))}},primary=false,enabled=itemId.isNotBlank()&&personId.isNotBlank()&&sentiment.isNotBlank(),busy=vm.state.submitting)
                }
            }
            SoftSurface(Modifier.fillMaxWidth()){
                TextButton(onClick={showReuse=!showReuse}){Text(if(showReuse)"收起菜单复用"else"复用这份菜单到新聚餐")}
                if(showReuse){
                    val drafts=vm.state.meals.filter{it.status=="DRAFT"&&it.restrictionsConfirmed}
                    ChoiceField("目标聚餐（已核对本餐限制）",target,drafts.map{it.id.toString() to it.title}){target=it}
                    if(drafts.isEmpty()){
                        Text("请先新建聚餐并核对人员限制。",style=MaterialTheme.typography.bodyMedium)
                        ActionButton("新建目标聚餐",create,primary=false)
                    }
                    ActionButton("核对并复制菜单",{confirmCopy=true},enabled=drafts.any{it.id.toString()==target},primary=false)
                    Text("只复制菜单，重新校验本餐限制；不复制库存扣减、任务状态与照片。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                }
            }
            ActionButton("返回历史列表",{switch("list","")},primary=false)
        }
    }
    if(pendingKind.isNotBlank())ConfirmDialog("放弃未保存的反馈？","已提交的反馈会保留。","放弃修改",onDismiss={pendingKind=""},onConfirm={
        if(pendingKind!="person")dishDirty=false
        personDirty=false
        when(pendingKind){"item"->itemId=pendingValue;"person"->personId=pendingValue;else->selected=null}
        pendingKind=""
    })
    if(confirmCopy)ConfirmDialog("复制菜单到目标聚餐？","目标菜单将更新，仍需人工确认。已锁定菜与本餐限制由服务端校验。","复制菜单",vm.state.submitting,{confirmCopy=false},{vm.action("历史菜单已复制，请在本餐复核",onSuccess={confirmCopy=false}){val meal=vm.state.meals.first{it.id.toString()==target};LocalApi.objectRequest("POST","/meals/$target/copy-from-history/$selected",JSONObject().put("expectedVersion",meal.version))}},error=vm.state.error)
}
