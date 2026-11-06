package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import com.yanxu.android.ui.catalog.marketRegions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/** Server-backed draft; only the final review applies the official menu. */
@Composable fun MenuScreen(vm:FoodViewModel,onEditPeople:((Int?)->Unit)?=null,navigate:(String)->Unit) {
    val meal=vm.state.meal ?: return
    val scope=rememberCoroutineScope()
    val dirty=LocalEditorDirty.current
    val scroll=rememberScrollState()
    var sessionJson by rememberSaveable(meal.id){mutableStateOf<String?>(null)}
    var pendingPath by rememberSaveable(meal.id){mutableStateOf("")}
    var pendingBody by rememberSaveable(meal.id){mutableStateOf("")}
    var loading by remember{mutableStateOf(true)}
    var submitting by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    var reload by remember{mutableIntStateOf(0)}
    var hydrateRevision by remember{mutableIntStateOf(0)}
    var hydratedAnswers by rememberSaveable(meal.id){mutableStateOf("{}")}
    var formEdited by rememberSaveable(meal.id){mutableStateOf(false)}
    var requestEdited by rememberSaveable(meal.id){mutableStateOf(false)}
    var occasion by rememberSaveable(meal.id){mutableStateOf(meal.occasion)}
    var budget by rememberSaveable(meal.id){mutableStateOf(meal.budget.orEmpty())}
    var serveAt by rememberSaveable(meal.id){mutableStateOf(meal.serveAt)}
    var available by rememberSaveable(meal.id){mutableStateOf("")}
    var regionCode by rememberSaveable(meal.id){mutableStateOf("110000")}
    var channel by rememberSaveable(meal.id){mutableStateOf("FARMERS_RETAIL")}
    var notes by rememberSaveable(meal.id){mutableStateOf("")}
    var style by rememberSaveable(meal.id){mutableStateOf("清爽家常")}
    var request by rememberSaveable(meal.id){mutableStateOf("")}
    var showCandidates by rememberSaveable(meal.id){mutableStateOf(false)}
    var candidateSearch by rememberSaveable(meal.id){mutableStateOf("")}
    var showAdjustments by rememberSaveable(meal.id){mutableStateOf(false)}
    var showExtraConditions by rememberSaveable(meal.id){mutableStateOf(false)}
    var changeExplanation by rememberSaveable(meal.id){mutableStateOf<String?>(null)}
    var lockedRemoval by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var portion by rememberSaveable(meal.id){mutableStateOf("")}
    var countEditor by rememberSaveable(meal.id){mutableStateOf(false)}
    var targetCount by rememberSaveable(meal.id){mutableStateOf(meal.targetDishCount?.toString().orEmpty())}
    var detailId by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var showCare by rememberSaveable(meal.id){mutableStateOf(false)}
    val session=sessionJson?.let(::JSONObject)
    val stage=session?.str("stage").orEmpty()
    val recipeScope=RecipeScope.fromSession(session?.str("recipeScope"))
    val running=session?.str("runStatus")=="RUNNING"
    val sessionStale=session!=null&&stage!="APPLIED"&&(meal.version!=session.optLong("mealVersion")||session.str("runStatus")=="STALE"||session.optLong("currentMealVersion",meal.version)!=session.optLong("mealVersion"))
    val busy=loading||submitting||running||sessionStale||!meal.canEditArrangement()
    // Unknown outcomes retain their original key; only that request can be retried until resolved.
    val awaitingConfirmation=pendingBody.isNotBlank()
    val switchingRecipeScope=pendingBody.isNotBlank()&&JSONObject(pendingBody).str("action")=="SET_RECIPE_SCOPE"
    val candidateItems=if(switchingRecipeScope)emptyList()else session?.list("candidates").orEmpty()
    val canMutateDraft=!busy&&!awaitingConfirmation
    val canControlRun=!loading&&!submitting&&!awaitingConfirmation&&meal.canEditArrangement()
    val root="/meals/${meal.id}/menu-sessions"
    val stages=listOf("SCENE","CONSTRAINTS","ANCHORS","REFINE","REVIEW")
    val stageIndex=stages.indexOf(stage).coerceAtLeast(0)
    val stageLabels=listOf("场合与风格","本餐条件","挑主菜","调整菜单","最终回顾")
    val stageQuestions=listOf("这次想怎样一起吃饭？","核对人数、预算和开饭时间","挑一两道想保留的主菜，也可直接生成初案","保留喜欢的菜，再按需要调整","看看这桌菜是否合适，再进入采购")

    LaunchedEffect(formEdited,requestEdited){dirty(formEdited||requestEdited)}

    fun markFormEdited(){formEdited=true;dirty(true)}
    fun markRequestEdited(){requestEdited=true;dirty(true)}
    fun commit(path:String,body:JSONObject,rememberOperation:Boolean=true){
        if(submitting||(rememberOperation&&pendingBody.isNotBlank()))return
        if(rememberOperation){pendingPath=path;pendingBody=body.toString()}
        submitting=true;error=null
        scope.launch {
            try {
                val receipt=LocalApi.objectRequest("POST",path,body)
                val current=sessionJson?.let(::JSONObject)
                val updated=if(!rememberOperation||(current?.optLong("id")==receipt.optLong("id")&&receipt.optLong("version")<current.optLong("version")))LocalApi.objectRequest("GET","$root/latest")else receipt
                if(current==null||menuSessionResponseAccepted(current.optLong("id"),current.optLong("version"),updated.optLong("id"),updated.optLong("version")))sessionJson=updated.toString()
                pendingPath="";pendingBody=""
                if(!showCare&&body.str("action") in setOf("ANSWER","REMOVE","LOCK","SELECT_ANCHOR","REPLACE","ADJUST_PORTIONS","SET_DISH_COUNT") && updated.str("runStatus")!="RUNNING" && updated.textList("changes").isNotEmpty())changeExplanation=updated.textList("changes").joinToString("\n")
                if(body.str("action")=="ANSWER"){
                    if(body.has("answer"))formEdited=false
                    if(body.str("text").isNotBlank()&&body.str("text")==request){request="";requestEdited=false}
                }
                dirty(formEdited||requestEdited)
                if(body.str("action")=="REBASE")hydrateRevision++
                if(updated.str("stage")=="APPLIED"){vm.refresh();navigate("shopping")}
            }catch(e:CancellationException){throw e}
            catch(e:ApiException){
                if(e.status in 400..499&&e.status !in listOf(408,429)){pendingPath="";pendingBody=""}
                error=readableError(e)
                if(e.status==409){vm.refresh();hydrateRevision++;reload++}
            }
            catch(e:Exception){error=readableError(e)}
            finally{submitting=false}
        }
    }
    fun turn(action:String,answer:JSONObject?=null,recipeId:Long?=null,extra:JSONObject?=null){
        if(session==null||!meal.canEditArrangement()||submitting||loading||(sessionStale&&action !in setOf("CANCEL_RUN","REBASE"))||(running&&action !in setOf("CANCEL_RUN","REBASE"))||pendingBody.isNotBlank())return
        val body=JSONObject().put("operationKey",UUID.randomUUID().toString()).put("expectedSessionVersion",session.optLong("version")).put("action",action)
        answer?.let{body.put("answer",it)};recipeId?.let{body.put("recipeId",it)}
        extra?.keys()?.forEach{k->body.put(k,extra.get(k))}
        commit("$root/${session.optLong("id")}/turns",body)
    }
    LaunchedEffect(meal.id,reload){
        loading=true;error=null
        try{
            val existing=try{LocalApi.objectRequest("GET","$root/latest")}catch(e:ApiException){if(e.status==404)null else throw e}
            if(existing!=null){
                // Resolve a response interrupted by recreation with its original operation key.
                // The receipt can be older than the current draft, so reload after replay.
                if(pendingPath.isNotBlank()&&pendingBody.isNotBlank()){
                    val body=JSONObject(pendingBody)
                    LocalApi.objectRequest("POST",pendingPath,body)
                    pendingPath="";pendingBody=""
                    if(body.str("action")=="ANSWER"){
                        if(body.has("answer"))formEdited=false
                        if(body.str("text").isNotBlank()&&body.str("text")==request){request="";requestEdited=false}
                    }
                    dirty(formEdited||requestEdited)
                    sessionJson=LocalApi.objectRequest("GET","$root/latest").toString()
                }else sessionJson=existing.toString()
                hydrateRevision++
                // An adopted menu is a viewable state; only an explicit apply navigates forward.
            }
            else if(meal.canEditArrangement()){
                if(pendingPath==root&&pendingBody.isNotBlank())sessionJson=LocalApi.objectRequest("POST",root,JSONObject(pendingBody)).toString()
                else{
                    val body=JSONObject(newMenuSessionFields(UUID.randomUUID().toString(),meal.version))
                    pendingPath=root;pendingBody=body.toString()
                    sessionJson=LocalApi.objectRequest("POST",root,body).toString()
                }
                pendingPath="";pendingBody=""
            }
        }catch(e:CancellationException){throw e}
        catch(e:ApiException){
            if(e.status in 400..499&&e.status !in listOf(408,429)){pendingPath="";pendingBody=""}
            if(e.status==409)vm.refresh()
            error=readableError(e)
        }
        catch(e:Exception){error=readableError(e)}
        finally{loading=false}
    }
    LaunchedEffect(session?.optLong("id"),stage,hydrateRevision){
        session?.optJSONObject("answers")?.let{a->
            val previous=JSONObject(hydratedAnswers)
            fun merge(current:String,key:String,fallback:String=""):String {
                val prior=previous.str(key).ifBlank{fallback}
                return if(formEdited&&current!=prior)current else a.str(key).ifBlank{fallback}
            }
            occasion=merge(occasion,"occasion",meal.occasion);budget=merge(budget,"budgetAmount");serveAt=merge(serveAt,"serveAt")
            available=merge(available,"availableMinutes");regionCode=merge(regionCode,"regionCode","110000")
            channel=merge(channel,"channel","FARMERS_RETAIL");notes=merge(notes,"notes");style=merge(style,"style","清爽家常")
            hydratedAnswers=a.toString()
        }
        scroll.scrollTo(0)
    }
    LaunchedEffect(session?.optLong("id"),session?.str("runId"),running,reload){
        if(running){
            try{while(true){delay(1200);val fresh=LocalApi.objectRequest("GET","$root/${session.optLong("id")}");sessionJson=fresh.toString();if(fresh.str("runStatus")!="RUNNING"){if(fresh.textList("changes").isNotEmpty())changeExplanation=fresh.textList("changes").joinToString("\n");break}}}
            catch(e:CancellationException){throw e}
            catch(e:Exception){error=readableError(e)}
        }
    }
    if(showCare&&session!=null&&stage in setOf("REFINE","REVIEW")){
        Dialog(onDismissRequest={showCare=false},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        val careView=LocalView.current
        val careWindow=(careView.parent as? DialogWindowProvider)?.window
        DisposableEffect(careWindow,careView){
            val bars=careWindow?.let{WindowCompat.getInsetsController(it,careView)}
            val previousStatus=bars?.isAppearanceLightStatusBars?:false
            val previousNavigation=bars?.isAppearanceLightNavigationBars?:false
            bars?.isAppearanceLightStatusBars=true
            bars?.isAppearanceLightNavigationBars=true
            onDispose{bars?.isAppearanceLightStatusBars=previousStatus;bars?.isAppearanceLightNavigationBars=previousNavigation}
        }
        MenuCareScreen(meal.title,meal.id,session.optLong("id"),session.optLong("version"),meal.version,
            canMutateDraft,submitting,awaitingConfirmation,error,
            onTurn={action,id,extra->turn(action,recipeId=id,extra=extra)},
            onRetryPending={if(pendingBody.isNotBlank())commit(pendingPath,JSONObject(pendingBody),false)},
            onRefresh={reload++;vm.refresh()},onBack={showCare=false},
            onEditPeople={showCare=false;onEditPeople?.invoke(null)?:navigate("editPeople")},
            onEditMenu={showCare=false})
        }
    }
    Column(Modifier.fillMaxSize()){
        PageColumn(modifier=Modifier.weight(1f),state=scroll){
        Text(meal.title,style=MaterialTheme.typography.headlineLarge)
        if(error!=null)Notice(error!!){reload++}
        if(pendingBody.isNotBlank()&&!submitting&&!loading){
            Text("上次提交结果尚未确认。新增、替换、锁定和采用已暂停；输入与原操作编号已保留，请先核实上次操作。",color=FoodColors.Secondary)
            ActionButton("查询并重试上次操作",{commit(pendingPath,JSONObject(pendingBody),false)},primary=false)
        }
        if(loading)BusyState()
        if(!meal.canEditArrangement())Notice(meal.capabilities?.editArrangementReason?:"本餐已进入做饭或结束状态，菜单仅供查看。")
        if(session!=null){
            if(stage=="APPLIED"){
                Text("这份菜单已经采用",style=MaterialTheme.typography.titleLarge)
                ActionButton("查看采购清单",{navigate("shopping")},icon=Glyph.Arrow)
                if(meal.canEditArrangement())ActionButton("重新规划本餐菜单",{commit(root,JSONObject(newMenuSessionFields(UUID.randomUUID().toString(),meal.version)))},primary=false,enabled=canMutateDraft)
            }else{
                SoftSurface(Modifier.fillMaxWidth()){
                    Text("${stageIndex+1} / 5 · ${stageLabels[stageIndex]}",style=MaterialTheme.typography.titleLarge)
                    Text(stageQuestions[stageIndex],style=MaterialTheme.typography.bodyLarge)
                    Text(if(session.str("mode")=="AI")"草稿 · AI 建议，已按条件校验"else"草稿 · 规则建议，可手动调整",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                    if(stage!="SCENE")Text("$occasion · $style · ${meal.participants.size} 人",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    session.str("message").takeIf(String::isNotBlank)?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
                }
                if(sessionStale){
                    Notice("本餐资料、厨房或价格已变化，请保留当前选择并重新检查条件。")
                    ActionButton("同步本餐最新条件",{turn("REBASE")},primary=false,enabled=canControlRun)
                }
                Text("选菜范围：${recipeScope.label} · 切换会保留已选菜、锁定和份量",color=FoodColors.Secondary)
                if(switchingRecipeScope&&submitting){Text("正在切换选菜范围…",color=FoodColors.Secondary);BusyState()}
                Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    RecipeScope.entries.forEach{value->TextButton(enabled=canMutateDraft&&value!=recipeScope,onClick={
                        turn("SET_RECIPE_SCOPE",extra=JSONObject().put("recipeScope",value.name))
                    }){Text(value.label)}}
                }
                if(recipeScope==RecipeScope.FEATURED){
                    Text("候选按本餐人员与厨房条件筛选；不足时可切换全部，不会自动扩大范围。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                }
                if(stage !in setOf("REFINE","REVIEW"))session.optJSONObject("review")?.textList("warnings")?.forEach{
                    Text(it,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                }
                if(stage in setOf("REFINE","REVIEW")){
                    ActionButton("一桌照顾",{showCare=true},primary=false,enabled=!loading&&!running&&!awaitingConfirmation&&!submitting)
                    Text("本餐 ${meal.participants.size} 位人员 · 使用同一份有序快照",color=FoodColors.Secondary)
                    TextButton(enabled=canMutateDraft,onClick={onEditPeople?.invoke(occasionPeopleSuggestion(occasion))?:navigate("editPeople")}){Text("编辑用餐人员")}
                }
                when(stage){
                    "SCENE"->{
                        MealGuestControls(vm=vm,occasion=occasion,style=style,enabled=canMutateDraft,onEditPeople={count->onEditPeople?.invoke(count)?:navigate("editPeople")})
                        SoftSurface(Modifier.fillMaxWidth()){
                            val sceneChoices=(session.list("choices").map{it.str("value")}+"商务宴请").distinct()
                            sceneChoices.chunked(2).forEach{row->Row(horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                row.forEach{value->ActionButton(value,{occasion=if(value=="自定义")""else value;markFormEdited()},Modifier.weight(1f),primary=false,enabled=canMutateDraft)}
                                if(row.size==1)Spacer(Modifier.weight(1f))
                            }}
                            if(occasion.isBlank()||occasion !in sceneChoices)InputField("场合或节日（可自行补充）",occasion,{occasion=it;markFormEdited()},enabled=canMutateDraft)else Text("已选：$occasion",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                            if(canMutateDraft)ChoiceField("这餐的风格",style,listOf("清爽家常","省时省锅","丰盛待客").map{it to it}){style=it;markFormEdited()}else Text("这餐的风格：$style")
                            Text("场合与风格在这里设置，后面直接挑菜。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                        }
                    }
                    "CONSTRAINTS"->{
                        Text("已带入 ${meal.participants.size} 位人员与本餐安排，确认需要修改的条件即可。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
                        TextButton(onClick={onEditPeople?.invoke(occasionPeopleSuggestion(occasion))?:navigate("editPeople")},enabled=canMutateDraft){Text("查看或修改用餐人员")}
                        SoftSurface(Modifier.fillMaxWidth()){
                            InputField("预算（元，可不填）",budget,{budget=it;markFormEdited()},numeric=true,enabled=canMutateDraft)
                            if(canMutateDraft)DateTimeField(serveAt){serveAt=it;markFormEdited()}else Text("开饭时间：${displayTime(serveAt)}",color=FoodColors.Secondary)
                            TextButton(onClick={showExtraConditions=!showExtraConditions}){Text(if(showExtraConditions)"收起其他条件"else"时间、地区与其他期望")}
                            if(showExtraConditions){
                                InputField("最多可投入时间（分钟，可不填）",available,{available=it;markFormEdited()},numeric=true,enabled=canMutateDraft)
                                if(canMutateDraft)ChoiceField("本餐地区",regionCode,marketRegions){regionCode=it;markFormEdited()}else Text("本餐地区：${marketRegions.find{it.first==regionCode}?.second?:regionCode}",color=FoodColors.Secondary)
                                if(canMutateDraft)ChoiceField("采购渠道",channel,marketChannels){channel=it;markFormEdited()}else Text("采购渠道：${marketChannels.find{it.first==channel}?.second?:channel}",color=FoodColors.Secondary)
                                InputField("其他期望",notes,{notes=it;markFormEdited()},multiline=true,enabled=canMutateDraft)
                            }
                            Text("${marketRegions.find{it.first==regionCode}?.second?:regionCode} · ${marketChannels.find{it.first==channel}?.second?:channel}；厨具按默认厨房检查。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                        }
                    }
                    "ANCHORS"->{
                        TextButton(enabled=canMutateDraft,onClick={targetCount=(session.optJSONObject("answers")?.optInt("targetDishCount")?.takeIf{it>0}?:meal.targetDishCount?:3).toString();countEditor=true}){Text("计划 ${session.optJSONObject("answers")?.optInt("targetDishCount")?.takeIf{it>0}?:meal.targetDishCount?:3} 道菜 · 修改数量")}
                        val selected=session.list("items")
                        if(selected.isNotEmpty()){
                            Text("已选主菜 · ${selected.size} 道",style=MaterialTheme.typography.titleLarge)
                            MenuSelectionGrid(selected,canMutateDraft,
                                onRemove={item->if(item.optBoolean("locked"))lockedRemoval=item.optLong("recipeId")else turn("REMOVE",recipeId=item.optLong("recipeId"))},
                                onLock={item->turn("LOCK",recipeId=item.optLong("recipeId"),extra=JSONObject().put("locked",!item.optBoolean("locked")))},
                                onDetail={item->detailId=item.optLong("recipeId");portion=numberText(item.str("servings"))})
                        }
                        Text("可选主菜",style=MaterialTheme.typography.titleLarge)
                        Text("添加的主菜会锁定保留；未选的菜不会加入菜单。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                        InputField("搜索菜名",candidateSearch,{candidateSearch=it})
                        val availableCandidates=candidateItems.filter{candidate->selected.none{it.optLong("recipeId")==candidate.optLong("recipeId")}&&candidate.str("name").contains(candidateSearch)}
                        if(availableCandidates.isEmpty())Text("没有匹配的可选菜品",color=FoodColors.Secondary)
                        RecipeTileGrid(availableCandidates,{it.optLong("recipeId")}){item->RecipeTile(item.str("name"),listOf(
                            RecipeTileAction("加入",canMutateDraft){turn("SELECT_ANCHOR",recipeId=item.optLong("recipeId"))},
                            RecipeTileAction("详情"){detailId=item.optLong("recipeId")}),assetKey=item.str("assetKey"),warnings=item.list("warnings").map{it.restrictionIssueText()})}
                    }
                    "REFINE","REVIEW"->{
                        if(stage=="REVIEW")session.optJSONObject("review")?.let{MenuReview(it)}
                        val selected=session.list("items")
                        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("本餐菜单 · ${selected.size} 道",style=MaterialTheme.typography.titleLarge);TextButton(enabled=canMutateDraft,onClick={targetCount=selected.size.coerceAtLeast(1).toString();countEditor=true}){Text("修改菜数")}}
                        if(selected.isEmpty())Notice("当前菜单没有菜品，请添加喜欢的菜，或返回挑主菜后生成初案。")
                        MenuSelectionGrid(selected,canMutateDraft,
                            onRemove={item->if(item.optBoolean("locked"))lockedRemoval=item.optLong("recipeId")else turn("REMOVE",recipeId=item.optLong("recipeId"))},
                            onLock={item->turn("LOCK",recipeId=item.optLong("recipeId"),extra=JSONObject().put("locked",!item.optBoolean("locked")))},
                            onDetail={item->detailId=item.optLong("recipeId");portion=numberText(item.str("servings"))})
                        if(stage=="REFINE"){
                            ActionButton(if(showCandidates)"收起可选菜品"else"再加一道菜",{showCandidates=!showCandidates},primary=false,enabled=canMutateDraft,icon=Glyph.Plus)
                            if(showCandidates){
                                InputField("搜索菜名",candidateSearch,{candidateSearch=it})
                                val availableCandidates=candidateItems.filter{candidate->selected.none{it.optLong("recipeId")==candidate.optLong("recipeId")}&&candidate.str("name").contains(candidateSearch)}
                                if(availableCandidates.isEmpty())Text("没有匹配的可选菜品",color=FoodColors.Secondary)
                                RecipeTileGrid(availableCandidates,{it.optLong("recipeId")}){item->RecipeTile(item.str("name"),listOf(
                                    RecipeTileAction("加入",canMutateDraft){turn("SELECT_ANCHOR",recipeId=item.optLong("recipeId"))},
                                    RecipeTileAction("详情"){detailId=item.optLong("recipeId")}),assetKey=item.str("assetKey"),warnings=item.list("warnings").map{it.restrictionIssueText()})}
                            }
                            SoftSurface(Modifier.fillMaxWidth()){
                                TextButton(onClick={showAdjustments=!showAdjustments}){Text(if(showAdjustments)"收起助手调整"else"让助手帮我调整")}
                                if(showAdjustments){
                                    listOf("便宜些","少炒锅","补蔬菜","不辣","精简菜单").chunked(2).forEach{row->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                        row.forEach{label->TextButton(modifier=Modifier.weight(1f),onClick={turn("ANSWER",extra=JSONObject().put("text",if(label=="精简菜单")"精简"else label))},enabled=canMutateDraft){Text(label)}}
                                        if(row.size==1)Spacer(Modifier.weight(1f))
                                    }}
                                    InputField("告诉助手你的想法",request,{request=it;markRequestEdited()},multiline=true,enabled=canMutateDraft)
                                    ActionButton("按要求调整",{turn("ANSWER",extra=JSONObject().put("text",request))},primary=false,enabled=canMutateDraft&&request.isNotBlank())
                                    ActionButton("让 AI 理解并调整",{turn("ANSWER",extra=JSONObject().put("text",request).put("useAi",true))},primary=false,enabled=canMutateDraft&&request.isNotBlank(),icon=Glyph.Chef)
                                    Text("仅点击 AI 调整才请求已配置的模型；不可用时保留菜单，可继续手动调整。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                                }
                            }
                            session.optJSONObject("review")?.let{MenuReview(it)}
                        }
                    }
                }
                if(running){
                    Text("正在整理建议，你已选的菜会保留。",color=FoodColors.Secondary);BusyState()
                    ActionButton("停止等待，保留当前方案",{turn("CANCEL_RUN")},primary=false,enabled=canControlRun)
                }
                if(stageIndex>0)ActionButton("返回上一步",{turn("BACK")},primary=false,enabled=canMutateDraft&&pendingBody.isBlank())
            }
        }
        }
        if(session!=null&&stage!="APPLIED")Box(Modifier.fillMaxWidth().background(FoodColors.Surface).padding(horizontal=20.dp).padding(top=8.dp,bottom=12.dp)){
                when(stage){
                    "SCENE"->ActionButton("继续：本餐条件",{turn("ANSWER",JSONObject().put("occasion",occasion).put("style",style))},enabled=canMutateDraft&&occasion.isNotBlank()&&pendingBody.isBlank(),icon=Glyph.Arrow)
                    "CONSTRAINTS"->ActionButton("继续：挑主菜",{
                        try{
                            val answer=JSONObject().put("occasion",occasion).put("style",style).put("budgetAmount",nonNegativeNumber(budget,"预算")?:JSONObject.NULL).put("clearBudget",budget.isBlank()).put("serveAt",serveAt.ifBlank{null}?:JSONObject.NULL).put("clearServeAt",serveAt.isBlank()).put("clearAvailableMinutes",available.isBlank()).put("regionCode",regionCode).put("channel",channel).put("notes",notes)
                            if(available.isNotBlank())answer.put("availableMinutes",available.toIntOrNull()?.takeIf{it in 1..1440}?:throw IllegalArgumentException("可投入时间须为 1–1440 分钟"))
                            turn("ANSWER",answer)
                        }catch(e:Exception){error=readableError(e)}
                    },enabled=canMutateDraft&&pendingBody.isBlank(),icon=Glyph.Arrow)
                    "ANCHORS"->ActionButton("生成菜单初案",{turn("ANSWER") },enabled=canMutateDraft&&pendingBody.isBlank(),icon=Glyph.Arrow)
                    "REFINE"->ActionButton("回顾整份菜单",{turn("REVIEW")},enabled=canMutateDraft&&pendingBody.isBlank(),icon=Glyph.Arrow)
                    "REVIEW"->ActionButton("采用菜单，进入采购",{commit("$root/${session.optLong("id")}/apply",JSONObject().put("operationKey",UUID.randomUUID().toString()).put("expectedSessionVersion",session.optLong("version")).put("expectedMealVersion",session.optLong("mealVersion")))},enabled=canMutateDraft&&pendingBody.isBlank()&&session.optJSONObject("review")?.optBoolean("canApply")==true,icon=Glyph.Check)
                }
        }
    }
    if(countEditor)AlertDialog(onDismissRequest={countEditor=false},title={Text("计划菜品数量")},text={Column{InputField("菜品数量（1–12 道）",targetCount,{targetCount=it},numeric=true);Text("助手会按数量调整，并保留锁定的菜。",color=FoodColors.Secondary)}},confirmButton={TextButton(enabled=canMutateDraft&&targetCount.toIntOrNull()?.takeIf{it in 1..12}!=null,onClick={turn("SET_DISH_COUNT",JSONObject().put("targetDishCount",targetCount.toInt()));countEditor=false}){Text("调整数量")}},dismissButton={TextButton(onClick={countEditor=false}){Text("取消")}},containerColor=FoodColors.Surface)
    changeExplanation?.let{message->AlertDialog(onDismissRequest={changeExplanation=null},title={Text("菜单已调整")},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())){Text(message)}},confirmButton={TextButton(onClick={changeExplanation=null}){Text("知道了")}},containerColor=FoodColors.Surface)}
    lockedRemoval?.let{id->
        ConfirmDialog("先解锁这道菜？","锁定表示必须保留。解锁后你可以再次点击取消，将它移出菜单。","解锁这道菜",busy=submitting,onDismiss={lockedRemoval=null},onConfirm={if(canMutateDraft){turn("LOCK",recipeId=id,extra=JSONObject().put("locked",false));lockedRemoval=null}})
    }
    detailId?.let{id->
        val selected=session?.list("items")?.firstOrNull{it.optLong("recipeId")==id}
        RecipeReadDialog(id,menuActions=if(selected==null)null else ({
            error?.let{Notice(it)}
            if(awaitingConfirmation)Text("上次修改结果尚未确认，关闭详情后可查询并重试原操作。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            Text("本餐 ${numberText(selected.str("servings"))} 份${if(selected.optBoolean("locked"))" · 已锁定"else""}",style=MaterialTheme.typography.titleMedium)
            selected.str("reason").takeIf(String::isNotBlank)?.let{Text(it,color=FoodColors.Secondary)}
            if(stage in setOf("ANCHORS","REFINE","REVIEW")){
                if(selected.optBoolean("locked")){
                    Text("解锁后可以修改份量或替换这道菜。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    TextButton(enabled=canMutateDraft,onClick={turn("LOCK",recipeId=id,extra=JSONObject().put("locked",false));detailId=null}){Text("解锁")}
                }else{
                    InputField("本餐份量（份）",portion,{portion=it},numeric=true,enabled=canMutateDraft)
                    ActionButton("保存份量",{try{turn("ADJUST_PORTIONS",recipeId=id,extra=JSONObject().put("servings",positiveNumber(portion,"份量")));detailId=null}catch(e:Exception){error=readableError(e)}},primary=false,enabled=canMutateDraft)
                    if(stage=="REFINE")TextButton(enabled=canMutateDraft,onClick={turn("REPLACE",recipeId=id);detailId=null}){Text("换一道")}
                }
            }
            HorizontalDivider(color=FoodColors.Line)
        })){detailId=null}
    }
}

val marketChannels=listOf("FARMERS_RETAIL" to "农贸市场零售","SUPERMARKET_RETAIL" to "超市零售","WHOLESALE_REFERENCE" to "批发参考")

@Composable private fun MenuSelectionGrid(items:List<JSONObject>,enabled:Boolean,onRemove:(JSONObject)->Unit,onLock:(JSONObject)->Unit,onDetail:(JSONObject)->Unit){
    RecipeTileGrid(items,{it.optLong("recipeId")}){item->
        RecipeTile(item.str("name"),listOf(
            RecipeTileAction("取消",enabled){onRemove(item)},
            RecipeTileAction(if(item.optBoolean("locked"))"解锁"else"锁定",enabled){onLock(item)},
            RecipeTileAction("详情"){onDetail(item)}),locked=item.optBoolean("locked"),assetKey=item.str("assetKey"),warnings=item.list("warnings").map{it.restrictionIssueText()})
    }
}

@Composable private fun MenuReview(review:JSONObject){
    var expanded by rememberSaveable{mutableStateOf(false)}
    SoftSurface(Modifier.fillMaxWidth()){
        Text("这桌菜的回顾",style=MaterialTheme.typography.titleLarge)
        Text("${review.optInt("participantCount")} 人 · 已知采购 ${numberText(review.str("knownPurchaseCost")).ifBlank{"0"}} 元")
        val missingPurchase=review.optInt("missingPurchasePriceCount",review.optInt("missingPriceCount"))
        if(missingPurchase>0)Text("$missingPurchase 项待购食材缺价，当前金额不是完整预算。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        if(review.str("budgetAmount").isNotBlank())Text("预算 ${numberText(review.str("budgetAmount"))} 元${if(review.optBoolean("budgetExceeded"))" · 已知部分已超预算"else""}")
        val finish=review.optLong("estimatedFinishSeconds",-1)
        Text(if(finish>=0)"预计全餐 ${((finish+59)/60)} 分钟 · 动手 ${(review.optLong("activeCookSeconds")+59)/60} 分钟"else"当前尚无可行时间估计")
        if(review.optBoolean("timeExceeded"))Text("预计超过可投入时间，建议精简菜品或调整开饭安排。")
        review.textList("blockers").forEach{Notice(it)}
        // Non-blocking explanations belong to the expandable basis; blockers stay visible.
        TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起用料与价格依据"else"用料成本与价格依据")}
        if(expanded){
            review.textList("warnings").forEach{Text(it,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
            Text("用料已知成本 ${numberText(review.str("knownUsageCost")).ifBlank{"0"}} 元${if(review.optInt("missingPriceCount")>0)" · ${review.optInt("missingPriceCount")} 项用料缺价"else ""}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            review.textList("priceBasis").forEach{Text(it,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
        }
    }
}
