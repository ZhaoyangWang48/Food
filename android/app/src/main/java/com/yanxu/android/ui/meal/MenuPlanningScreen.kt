package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.WarmDialogSystemBars
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import com.yanxu.android.ui.catalog.marketRegions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.math.BigDecimal
import java.util.UUID

/** Server-backed draft; only the final review applies the official menu. */
@Composable fun MenuScreen(vm:FoodViewModel,onEditPeople:((Int?)->Unit)?=null,kitchenRevision:Int=0,requestInitialAi:Boolean=false,navigate:(String)->Unit) {
    val meal=vm.state.meal ?: return
    var initialAiPending by rememberSaveable(meal.id) { mutableStateOf(requestInitialAi) }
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
    var pollRevision by remember { mutableIntStateOf(0) }
    var pollingPaused by remember(meal.id) { mutableStateOf(false) }
    var hydrateRevision by remember{mutableIntStateOf(0)}
    var hydratedAnswers by rememberSaveable(meal.id){mutableStateOf("{}")}
    var formEdited by rememberSaveable(meal.id){mutableStateOf(false)}
    var requestEdited by rememberSaveable(meal.id){mutableStateOf(false)}
    var available by rememberSaveable(meal.id){mutableStateOf("")}
    var regionCode by rememberSaveable(meal.id){mutableStateOf("110000")}
    var channel by rememberSaveable(meal.id){mutableStateOf("FARMERS_RETAIL")}
    var notes by rememberSaveable(meal.id){mutableStateOf("")}
    var request by rememberSaveable(meal.id){mutableStateOf("")}
    var showCandidates by rememberSaveable(meal.id){mutableStateOf(false)}
    var candidateSearch by rememberSaveable(meal.id){mutableStateOf("")}
    var showAdjustments by rememberSaveable(meal.id){mutableStateOf(false)}
    var showExtraConditions by rememberSaveable(meal.id){mutableStateOf(false)}
    var changeExplanation by rememberSaveable(meal.id){mutableStateOf<String?>(null)}
    var replacementTarget by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var previewRequest by rememberSaveable(meal.id){mutableStateOf<String?>(null)}
    var portion by rememberSaveable(meal.id){mutableStateOf("")}
    var countEditor by rememberSaveable(meal.id){mutableStateOf(false)}
    var targetCount by rememberSaveable(meal.id){mutableStateOf(meal.targetDishCount?.toString().orEmpty())}
    var detailId by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var showCare by rememberSaveable(meal.id){mutableStateOf(false)}
    var showFoodLabelPicker by rememberSaveable(meal.id){mutableStateOf(false)}
    var labelIngredientId by rememberSaveable(meal.id){mutableLongStateOf(-1)}
    var labelIngredientName by rememberSaveable(meal.id){mutableStateOf("")}
    val session=sessionJson?.let(::JSONObject)
    val stage=session?.str("stage").orEmpty()
    val needsKitchen = session?.optJSONObject("context")?.isNull("kitchenVersion") == true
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
    // The server stages remain a protocol detail. Existing answers are never overwritten
    // while traversing the two setup stages; only the explicit final action applies a menu.
    val preparing = stage in setOf("SCENE", "CONSTRAINTS") || (stage == "ANCHORS" && session?.list("items").isNullOrEmpty())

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
                if(!showCare&&body.str("action") in setOf("REPLACE","SET_DISH_COUNT") && updated.str("runStatus")!="RUNNING" && updated.textList("changes").isNotEmpty())changeExplanation=updated.textList("changes").joinToString("\n")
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
    LaunchedEffect(meal.id,reload,kitchenRevision){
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
                    val body = JSONObject(newMenuSessionFields(UUID.randomUUID().toString(), meal.version))
                    if (meal.participants.size == 1) body.put("recipeScope", RecipeScope.ALL.name)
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
            available=merge(available,"availableMinutes");regionCode=merge(regionCode,"regionCode","110000")
            channel=merge(channel,"channel","FARMERS_RETAIL");notes=merge(notes,"notes")
            hydratedAnswers=a.toString()
        }
        scroll.scrollTo(0)
    }
    LaunchedEffect(session?.optLong("id"), session?.str("runId"), running, reload, pollRevision) {
        pollingPaused = false
        if (running && session != null) {
            val sessionId = session.getLong("id")
            scroll.scrollTo(0)
            pollingPaused = !pollMenuRun {
                val fresh = LocalApi.objectRequest("GET", "$root/$sessionId")
                val current = sessionJson?.let(::JSONObject)
                if (current != null && current.optLong("id") == sessionId &&
                    menuSessionResponseAccepted(sessionId, current.optLong("version"), fresh.optLong("id"), fresh.optLong("version"))) {
                    sessionJson = fresh.toString()
                }
                fresh.str("runStatus") == "RUNNING"
            }
        }
    }
    LaunchedEffect(stage, session?.optLong("version"), initialAiPending, canMutateDraft, error) {
        if (stage in setOf("REFINE", "REVIEW", "APPLIED")) initialAiPending = false
        val askAi = stage == "ANCHORS" && initialAiPending
        if ((preparing || askAi) && canMutateDraft && error == null) {
            turn("ANSWER", extra = if (askAi) JSONObject().put("useAi", true) else null)
        }
    }
    if(showCare&&session!=null&&stage in setOf("REFINE","REVIEW")){
        Dialog(onDismissRequest={showCare=false},properties=DialogProperties(usePlatformDefaultWidth=false,decorFitsSystemWindows=false)){
        WarmDialogSystemBars()
        MenuCareScreen(meal.title,meal.id,session.optLong("id"),session.optLong("version"),meal.version,
            canMutateDraft,submitting,awaitingConfirmation,error,
            onTurn={action,id,extra->turn(action,recipeId=id,extra=extra)},
            onRetryPending={if(pendingBody.isNotBlank())commit(pendingPath,JSONObject(pendingBody),false)},
            onRefresh={reload++;vm.refresh()},onBack={showCare=false},
            onEditPeople={showCare=false;onEditPeople?.invoke(null)?:navigate("editPeople")},
            onEditMenu={showCare=false},
            onReviewMenu={showCare=false;if(stage=="REFINE")turn("REVIEW")},
            onReviewIngredient={ingredientId,name->showCare=false;labelIngredientId=ingredientId;labelIngredientName=name})
        }
    }
    if(labelIngredientId>0) FoodLabelEditor(meal.id,meal.version,labelIngredientId,labelIngredientName,
        onClose={labelIngredientId=-1}, onSaved={labelIngredientId=-1;reload++;vm.refresh()}, onRefresh={vm.refresh()})
    if(showFoodLabelPicker) FoodLabelIngredientPicker(onClose={showFoodLabelPicker=false}, onSelect={ingredientId,name->
        showFoodLabelPicker=false;labelIngredientId=ingredientId;labelIngredientName=name
    })

    var checksOpen by rememberSaveable(meal.id) { mutableStateOf(false) }
    val selected = session?.list("items").orEmpty()
    val editingMenu = session != null && !preparing && stage in setOf("ANCHORS", "REFINE")
    fun openRecipe(item: JSONObject) {
        detailId = item.optLong("recipeId")
        portion = numberText(item.str("servings"))
    }
    val footer: (@Composable () -> Unit)? = if (session == null || preparing) null else ({
        when (stage) {
            "APPLIED" -> FarmButton("查看采购清单", { navigate("shopping") }, icon = Glyph.Arrow, large = true)
            "ANCHORS", "REFINE" -> Column {
                if (meal.canEditArrangement()) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        if (needsKitchen) {
                            TextButton(onClick = { navigate("kitchen") }, enabled = canMutateDraft) { Text("先布置厨房") }
                        } else {
                            TextButton(onClick = { showCandidates = true }, enabled = canMutateDraft) { Text("加一道菜") }
                            TextButton(onClick = { showAdjustments = true }, enabled = canMutateDraft) { Text("调整搭配") }
                        }
                        TextButton(onClick = { checksOpen = true }, enabled = !loading && !submitting && !running) { Text("本餐核对") }
                    }
                }
                FarmButton("就做这一桌", { turn("REVIEW") }, enabled = canMutateDraft && selected.isNotEmpty(), busy = submitting, icon = Glyph.Check, large = true)
            }
            "REVIEW" -> FarmButton("确认菜单，去采购", {
                commit("$root/${session.optLong("id")}/apply", JSONObject().put("operationKey", UUID.randomUUID().toString())
                    .put("expectedSessionVersion", session.optLong("version")).put("expectedMealVersion", session.optLong("mealVersion")))
            }, enabled = canMutateDraft && session.optJSONObject("review")?.optBoolean("canApply") == true,
                busy = submitting, icon = Glyph.Check, large = true)
        }
    })
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rowCount = ((selected.size + 1) / 2).coerceIn(1, 3)
        val dishArtHeight = ((maxHeight - 254.dp) / rowCount - 60.dp).coerceIn(84.dp, 150.dp)
        val fewDishHeight = (maxHeight - 320.dp).coerceIn(116.dp, 170.dp)
        FarmPage(state = scroll, footer = footer, header = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${meal.occasion} · ${meal.participants.size} 人", style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { navigate("editMeal") }, enabled = !submitting && !loading && !awaitingConfirmation) { Text("修改") }
            }
        }) {
            session?.let { current ->
                MenuAiResult(current.str("runStatus"), current.str("message"), paused = pollingPaused,
                    enabled = canControlRun, onCancel = { turn("CANCEL_RUN") }, onRefresh = { pollRevision++ },
                    onRetry = if (editingMenu && (current.optBoolean("aiRetryable") || current.str("runStatus") == "UNAVAILABLE") && canMutateDraft)
                        ({ turn("ANSWER", extra = JSONObject().put("useAi", true)) }) else null)
            }
            error?.let { Notice(it) { reload++ } }
            if (awaitingConfirmation && !submitting && !loading) {
                Notice("上次修改有待确认")
                FarmButton("确认上次修改", { commit(pendingPath, JSONObject(pendingBody), false) }, primary = false)
            }
            if (loading || preparing && error == null) {
                BusyState()
                Text("正在为这一餐搭配菜品", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            }
            if (!meal.canEditArrangement()) Notice(meal.capabilities?.editArrangementReason ?: "制作已开始，菜单仅供查看")
            if (!editingMenu && meal.canEditArrangement()) FarmRow("核对商品配料", Glyph.Leaf, { showFoodLabelPicker = true },
                enabled = !loading && !submitting && !running && !awaitingConfirmation)
            if (sessionStale) {
                Notice("本餐条件已变化，请同步后继续")
                FarmButton("同步本餐最新条件", { turn("REBASE") }, primary = false, enabled = canControlRun)
            }
            if (session != null && !preparing) {
                if (selected.isNotEmpty()) MenuSelectionGrid(selected, dishArtHeight, fewDishHeight, ::openRecipe)
                else if (!loading && !needsKitchen) Text("还没有菜，先加一道喜欢的", style = MaterialTheme.typography.bodyLarge)
                if (stage == "APPLIED") {
                    Text("已确认 · ${selected.size} 道菜", color = FarmColors.OliveDark)
                    if (meal.canEditArrangement()) FarmButton("调整这桌菜", {
                        commit(root, JSONObject(newMenuSessionFields(UUID.randomUUID().toString(), meal.version)))
                    }, primary = false, enabled = canMutateDraft)
                } else if (stage == "REVIEW") {
                    TextButton(onClick = { turn("BACK") }, enabled = canMutateDraft) { Text("继续挑选和更换") }
                    session.optJSONObject("review")?.let { MenuReview(it, true) }
                }
            }
        }
    }
    if (checksOpen) FarmOptionsDialog("本餐核对", { checksOpen = false }) {
        FarmRow("核对商品配料", Glyph.Leaf, { checksOpen = false; showFoodLabelPicker = true })
        FarmRow("看看每个人的饮食要求", Glyph.People, { checksOpen = false; showCare = true }, enabled = stage == "REFINE")
    }
    if (showCandidates && session != null && stage in setOf("ANCHORS", "REFINE")) {
        PersonPanel("加一道菜", { showCandidates = false }) {
            val candidates = candidateItems.filter { candidate -> selected.none { it.optLong("recipeId") == candidate.optLong("recipeId") } && candidate.str("name").contains(candidateSearch.trim()) }
            BoxWithConstraints(Modifier.fillMaxSize().widthIn(max = 640.dp).padding(horizontal = 16.dp)) {
                val columns = if (LocalDensity.current.fontScale > 1.7f && maxWidth < 360.dp) 1 else 2
                LazyColumn(Modifier.fillMaxSize().testTag("menu-candidate-list"), contentPadding = PaddingValues(vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item { InputField("搜索菜名", candidateSearch, { candidateSearch = it }) }
                    item { Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RecipeScope.entries.forEach { value ->
                            FarmButton(value.label, { turn("SET_RECIPE_SCOPE", extra = JSONObject().put("recipeScope", value.name)) },
                                Modifier.weight(1f), primary = value == recipeScope, enabled = canMutateDraft && value != recipeScope)
                        }
                    } }
                    if (candidates.isEmpty()) item { Text("当前条件下没有匹配的菜品", color = FarmColors.Quiet) }
                    items(candidates.chunked(columns), key = { row -> row.first().getLong("recipeId") }) { row ->
                        Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { candidate -> key(candidate.getLong("recipeId")) {
                                Box(Modifier.weight(1f)) {
                                    MenuDishTile(candidate.str("name"), candidate.str("assetKey"), candidate.str("role"), false, "加入", canMutateDraft,
                                        onClick = { turn("SELECT_ANCHOR", recipeId = candidate.optLong("recipeId"), extra = JSONObject().put("locked", false)); showCandidates = false },
                                        onDetails = { openRecipe(candidate) })
                                }
                            } }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
    if (showAdjustments && session != null && stage in setOf("ANCHORS", "REFINE")) {
        PersonPanel("调整这桌菜", { showAdjustments = false }) {
            FarmPage {
                Text("这次想怎么调整？", style = MaterialTheme.typography.titleLarge)
                if (stage == "ANCHORS") FarmButton("围绕已选重新搭配", { turn("ANSWER"); showAdjustments = false }, primary = false, enabled = canMutateDraft)
                if (stage == "REFINE") {
                    listOf("便宜些", "少炒锅", "补蔬菜", "不辣", "精简一道", "清淡一点").chunked(2).forEach { choices ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            choices.forEach { label -> FarmButton(label, { previewRequest = label }, Modifier.weight(1f), primary = false, enabled = canMutateDraft) }
                        }
                    }
                    InputField("告诉助手你的想法（可选）", request, { request = it; markRequestEdited() }, multiline = true, enabled = canMutateDraft)
                    FarmButton("预览调整建议", { previewRequest = request }, primary = false, enabled = canMutateDraft && request.isNotBlank() && request.length <= 500)
                    FarmButton("AI搭", {
                        showAdjustments = false
                        turn("ANSWER", extra = JSONObject().put("text", request.trim()).put("useAi", true))
                    }, primary = false, enabled = canMutateDraft && request.length <= 500, icon = Glyph.Chef)
                }
                FarmRow("调整菜数", Glyph.List, { targetCount = selected.size.coerceAtLeast(1).toString(); countEditor = true }, enabled = canMutateDraft)
                FarmExpandable("更多搭配条件", Glyph.Settings, showExtraConditions, { showExtraConditions = !showExtraConditions }) {
                    Text("场合、人员、日期与预算", style = MaterialTheme.typography.titleMedium)
                    FarmButton("修改本餐安排", { showAdjustments = false; navigate("editMeal") }, primary = false, enabled = canMutateDraft)
                    InputField("最多可投入时间（分钟，可不填）", available, { available = it; markFormEdited() }, numeric = true, enabled = canMutateDraft)
                    ChoiceField("本餐地区", regionCode, marketRegions) { regionCode = it; markFormEdited() }
                    ChoiceField("采购渠道", channel, marketChannels) { channel = it; markFormEdited() }
                    InputField("其他期望", notes, { notes = it; markFormEdited() }, multiline = true, enabled = canMutateDraft)
                    FarmButton("按这些条件重新搭配", {
                        try {
                            val answer = JSONObject().put("clearAvailableMinutes", available.isBlank()).put("regionCode", regionCode).put("channel", channel).put("notes", notes)
                            if (available.isNotBlank()) answer.put("availableMinutes", available.toIntOrNull()?.takeIf { it in 1..1440 } ?: throw IllegalArgumentException("可投入时间须为 1–1440 分钟"))
                            turn("ANSWER", answer); showAdjustments = false
                        } catch (e: Exception) { error = readableError(e); showAdjustments = false }
                    }, enabled = canMutateDraft)
                }
                session.optJSONObject("review")?.let { MenuReview(it, false) }
            }
        }
    }
    if(countEditor)AlertDialog(onDismissRequest={countEditor=false},title={Text("计划菜品数量")},text={Column{InputField("菜品数量（1–12 道）",targetCount,{targetCount=it},numeric=true);Text("调整菜数时会保留你指定的菜",color=FarmColors.Quiet)}},confirmButton={TextButton(enabled=canMutateDraft&&targetCount.toIntOrNull()?.takeIf{it in 1..12}!=null,onClick={turn("SET_DISH_COUNT",JSONObject().put("targetDishCount",targetCount.toInt()));countEditor=false}){Text("调整数量")}},dismissButton={TextButton(onClick={countEditor=false}){Text("取消")}},containerColor=FarmColors.Surface)
    changeExplanation?.let{message->AlertDialog(onDismissRequest={changeExplanation=null},title={Text("菜单已调整")},text={Column(Modifier.heightIn(max=420.dp).verticalScroll(rememberScrollState())){Text(message)}},confirmButton={TextButton(onClick={changeExplanation=null}){Text("知道了")}},containerColor=FarmColors.Surface)}
    if(previewRequest!=null&&session!=null&&stage=="REFINE"){
        val text=requireNotNull(previewRequest)
        val sessionId=session.getLong("id")
        val expected=session.getLong("version")
        MenuAdjustmentPreview("$root/$sessionId/adjustment-preview",expected,text,canMutateDraft,onDismiss={previewRequest=null},
            onApply={previewRequest=null;showAdjustments=false;turn("ANSWER",extra=JSONObject().put("text",text))},
            onAskAi={previewRequest=null;showAdjustments=false;turn("ANSWER",extra=JSONObject().put("text",text).put("useAi",true))})
    }
    detailId?.let{id->
        val selected=session?.list("items")?.firstOrNull{it.optLong("recipeId")==id}
        val candidate=candidateItems.firstOrNull{it.optLong("recipeId")==id}
        val canEditSelected=stage in setOf("ANCHORS","REFINE","REVIEW")
        val canAdd=candidate!=null&&stage in setOf("ANCHORS","REFINE")
        val menuActions:(@Composable ColumnScope.()->Unit)?=when{
            selected!=null&&canEditSelected -> ({
                var more by rememberSaveable(id){mutableStateOf(false)}
                val locked=selected.optBoolean("locked")
                Text("本餐用量",style=MaterialTheme.typography.titleLarge)
                if(locked)Text("${numberText(selected.str("servings"))} 份 · 已保留",style=MaterialTheme.typography.titleMedium)
                else MenuPortionControls(portion,{portion=it},canMutateDraft,onSave={
                    turn("ADJUST_PORTIONS",recipeId=id,extra=JSONObject().put("servings",positiveNumber(portion,"份量")))
                    detailId=null
                })
                if (!locked) FarmButton("换一道菜", { replacementTarget = id; detailId = null }, primary = false, enabled = canMutateDraft)
                FarmExpandable("更多操作",Glyph.Settings,more,{more=!more}){
                    TextButton(enabled=canMutateDraft,onClick={turn("LOCK",recipeId=id,extra=JSONObject().put("locked",!locked))}){
                        Text(if(locked)"取消保留" else "保留这道菜")
                    }
                    if(!locked){
                        TextButton(enabled=canMutateDraft,onClick={turn("REMOVE",recipeId=id);detailId=null}){Text("移出菜单")}
                    }
                }
            })
            canAdd -> ({
                FarmButton("加入本餐",{turn("SELECT_ANCHOR",recipeId=id,extra=JSONObject().put("locked",false));detailId=null},enabled=canMutateDraft,icon=Glyph.Plus)
            })
            else -> null
        }
        RecipeReadDialog(id,menuActions){detailId=null}
    }
    replacementTarget?.let{id->
        if(session!=null&&stage in setOf("ANCHORS","REFINE","REVIEW"))MenuReplacementDialog(
            "$root/${session.getLong("id")}/care?recipeId=$id",session.getLong("id"),session.getLong("version"),meal.version,
            canMutateDraft,onClose={replacementTarget=null},onReplace={replacementId->
                turn("REPLACE",recipeId=id,extra=JSONObject().put("replacementRecipeId",replacementId));replacementTarget=null
            }
        )
    }
}

@Composable
internal fun MenuAiResult(
    runStatus: String, message: String, paused: Boolean = false, enabled: Boolean = true,
    onCancel: (() -> Unit)? = null, onRefresh: (() -> Unit)? = null, onRetry: (() -> Unit)? = null,
) {
    if (runStatus !in setOf("RUNNING", "READY", "FAILED", "UNAVAILABLE")) return
    val running = runStatus == "RUNNING"
    val ready = runStatus == "READY"
    val statusText = when {
        running && paused -> "暂时还没收到搭配结果"
        running -> "正在为你搭配这一桌…"
        message.isNotBlank() && !ready -> message.replace("Kimi 搭配", "AI搭").replace("Kimi", "AI搭")
        message.isNotBlank() -> message
        runStatus == "UNAVAILABLE" -> "AI搭尚未开启，可以继续手动选菜"
        ready -> "AI搭已完成"
        else -> "AI搭暂未完成，可以继续调整菜单"
    }
    Surface(modifier = Modifier.fillMaxWidth().testTag("menu-kimi-status"),
        shape = MaterialTheme.shapes.medium, color = if (ready || running) FarmColors.Selected else FarmColors.Shade) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 38.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (running && !paused) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = FarmColors.Olive)
                else AppIcon(if (ready) Glyph.Chef else Glyph.Info, Modifier.size(20.dp), FarmColors.OliveDark)
                Column(Modifier.weight(1f)) {
                    if (ready && message.isNotBlank()) Text("AI搭", style = MaterialTheme.typography.labelSmall, color = FarmColors.Olive)
                    Text(statusText, style = MaterialTheme.typography.bodyMedium, color = FarmColors.OliveDark)
                }
                if (running && !paused && onCancel != null) TextButton(onClick = onCancel, enabled = enabled) { Text("先用本地菜单") }
                if ((runStatus == "FAILED" || runStatus == "UNAVAILABLE") && onRetry != null) TextButton(onClick = onRetry, enabled = enabled) { Text("重试") }
            }
            if (running && paused) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onRefresh != null) TextButton(onClick = onRefresh, enabled = enabled) { Text("刷新进度") }
                if (onCancel != null) TextButton(onClick = onCancel, enabled = enabled) { Text("先用本地菜单") }
            }
        }
    }
}

/** The server may make two 40-second attempts. A pause keeps both refresh and cancel available. */
internal suspend fun pollMenuRun(stillRunning: suspend () -> Boolean): Boolean = withTimeoutOrNull(110_000L) {
    var failures = 0
    var running = true
    while (running && failures < 4) {
        delay(1200L * (1 + failures))
        try {
            running = stillRunning()
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is ApiException && e.status in 400..499 && e.status !in setOf(408, 429)) return@withTimeoutOrNull false
            failures++
        }
    }
    !running
} ?: false

val marketChannels=listOf("FARMERS_RETAIL" to "农贸市场零售","SUPERMARKET_RETAIL" to "超市零售","WHOLESALE_REFERENCE" to "批发参考")


@Composable internal fun MenuSelectionGrid(items: List<JSONObject>, artHeight: Dp, fewDishHeight: Dp, onDetail: (JSONObject) -> Unit) {
    val largeType = LocalDensity.current.fontScale > 1.3f
    if (items.size == 1) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items.forEach { item -> key(item.optLong("recipeId")) {
                FarmPanel(Modifier.fillMaxWidth().clickable(role = Role.Button) { onDetail(item) }
                    .semantics { contentDescription = "${item.str("name")}，详情" }, padding = 12.dp) {
                    if (largeType) {
                        RecipePhoto(item.str("name"), Modifier.fillMaxWidth().height(fewDishHeight), item.str("assetKey"), trimTransparent = true)
                        Text(item.str("name"), style = MaterialTheme.typography.titleLarge)
                        Text("${numberText(item.str("servings"))} 份${if (item.optBoolean("locked")) " · 已保留" else ""}", color = FarmColors.Quiet)
                    } else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        RecipePhoto(item.str("name"), Modifier.weight(1.25f).height(fewDishHeight), item.str("assetKey"), trimTransparent = true)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(item.str("name"), style = MaterialTheme.typography.titleLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text("${numberText(item.str("servings"))} 份", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
                            if (item.optBoolean("locked")) Text("已保留", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                        }
                    }
                }
            } }
        }
    } else RecipeTileGrid(items, { it.optLong("recipeId") }) { item ->
        MenuDishTile(item.str("name"), item.str("assetKey"), "${numberText(item.str("servings"))} 份", item.optBoolean("locked"), "详情", true,
            { onDetail(item) }, artHeight = artHeight)
    }
}

/** One main action per tile; a separate recipe entry is only needed while choosing candidates. */
@Composable internal fun MenuDishTile(
    name:String,
    assetKey:String?,
    summary:String?,
    retained:Boolean,
    actionLabel:String,
    enabled:Boolean,
    onClick:()->Unit,
    onDetails:(()->Unit)?=null,
    artHeight: Dp? = null,
){
    FarmPanel(Modifier.fillMaxWidth(),padding=4.dp){
        Column(
            Modifier.fillMaxWidth().clickable(enabled=enabled,role=Role.Button,onClick=onClick)
                .semantics{contentDescription="$name，$actionLabel"},
            verticalArrangement=Arrangement.spacedBy(2.dp)
        ){
            Box(Modifier.fillMaxWidth().then(if (artHeight != null) Modifier.height(artHeight) else Modifier.aspectRatio(1.12f))){
                RecipePhoto(name,Modifier.fillMaxSize(),assetKey,trimTransparent=true)
                if(actionLabel=="加入")Surface(
                    color=FarmColors.Selected,shape=MaterialTheme.shapes.small,
                    modifier=Modifier.align(Alignment.TopEnd)
                ){
                    AppIcon(Glyph.Plus,Modifier.padding(4.dp).size(18.dp),FarmColors.Olive)
                }
            }
            Text(name,Modifier.fillMaxWidth(),style=MaterialTheme.typography.titleMedium,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
            val detail=listOfNotNull(summary?.takeIf(String::isNotBlank),"已保留".takeIf{retained}).joinToString(" · ")
            if(detail.isNotBlank())Text(detail,Modifier.fillMaxWidth(),style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet,textAlign=TextAlign.Center)
        }
        if(onDetails!=null)TextButton(onClick=onDetails,
            modifier=Modifier.heightIn(min=48.dp).semantics{contentDescription="$name，详情"}){Text("详情")}
    }
}

private val minMenuPortion=BigDecimal("0.01")
private val maxMenuPortion=BigDecimal("50")

internal fun validMenuPortion(portion:String,max:BigDecimal=maxMenuPortion):Boolean=portion.toBigDecimalOrNull()?.let{
    it in minMenuPortion..max&&it.stripTrailingZeros().scale()<=2
}==true

@Composable internal fun MenuPortionControls(portion:String,onChange:(String)->Unit,enabled:Boolean,max:BigDecimal=maxMenuPortion,onSave:(()->Unit)?=null){
    val amount=portion.toBigDecimalOrNull()
    val valid=validMenuPortion(portion,max)
    FarmStepper("份量","${numberText(portion).ifBlank{"—"}} 份",
        onDecrease=if(enabled&&valid&&amount!=null&&amount>minMenuPortion)({onChange(amount.subtract(BigDecimal.ONE).max(minMenuPortion).stripTrailingZeros().toPlainString())})else null,
        onIncrease=if(enabled&&valid&&amount!=null&&amount<max)({onChange(amount.add(BigDecimal.ONE).min(max).stripTrailingZeros().toPlainString())})else null)
    if(!valid)Text("份量须大于 0，最多 ${max.toPlainString()} 份，保留两位小数",color=FarmColors.Error,style=MaterialTheme.typography.bodySmall)
    if(onSave!=null)FarmButton("保存份量",onSave,primary=false,enabled=enabled&&valid)
}
@Composable internal fun MenuReplacementCandidate(
    candidate:CareDish,
    chosen:Boolean,
    enabled:Boolean,
    onClick:()->Unit,
    modifier:Modifier=Modifier,
    details:(@Composable ColumnScope.()->Unit)?=null,
){
    FarmPanel(modifier.fillMaxWidth().selectable(chosen,enabled=enabled,role=Role.RadioButton,onClick=onClick),
        selected=chosen,padding=8.dp){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
            RecipePhoto(candidate.card.name,Modifier.size(104.dp),candidate.card.assetKey)
            Column(Modifier.weight(1f)){
                Text(candidate.card.name,style=MaterialTheme.typography.titleMedium)
                if(candidate.card.role.isNotBlank())Text(candidate.card.role,style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
            }
            if(chosen)AppIcon(Glyph.Check,Modifier.size(20.dp),FarmColors.Olive)
        }
        details?.invoke(this)
    }
}

@Composable private fun MenuReplacementDialog(
    path:String,sessionId:Long,version:Long,mealVersion:Long,enabled:Boolean,onClose:()->Unit,onReplace:(Long)->Unit,
){
    var preview by remember(path,version,mealVersion){mutableStateOf<CarePreview?>(null)}
    var error by remember(path,version,mealVersion){mutableStateOf<String?>(null)}
    var chosen by rememberSaveable(path,version){mutableStateOf<Long?>(null)}
    var retry by remember{mutableIntStateOf(0)}
    LaunchedEffect(path,version,mealVersion,retry){
        error=null
        try{
            val data=parseCarePreview(LocalApi.objectRequest("GET",path))
            if(data.sessionId==sessionId&&data.version==version&&data.currentMealVersion==mealVersion)preview=data
            else error="菜单已更新，请返回后重新打开替换选择"
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error=readableError(e)}
    }
    val data=preview
    val canReplace=enabled&&data!=null&&!data.stale&&data.candidateBlockedReasons.isEmpty()
    AlertDialog(
        onDismissRequest=onClose,title={Text("替换选择")},
        text={
            Column(Modifier.heightIn(max=400.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                if(data==null&&error==null)BusyState()
                error?.let{Notice(it){retry++}}
                if(data!=null){
                    data.candidateBlockedReasons.forEach{Notice(it)}
                    if(data.candidates.isEmpty()&&data.candidateBlockedReasons.isEmpty())Text("当前条件下没有可替换的菜品")
                    data.candidates.forEach{candidate->
                        MenuReplacementCandidate(candidate,chosen==candidate.card.recipeId,canReplace,{chosen=candidate.card.recipeId}){
                            val warningCount=candidate.issues.count{it.recipeId==candidate.card.recipeId}
                            if(warningCount>0)Text("这道菜有 $warningCount 条用餐提醒 · 详见一桌照顾",style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
                        }
                    }
                }
            }
        },
        confirmButton={TextButton(enabled=canReplace&&data?.candidates?.any{it.card.recipeId==chosen}==true,onClick={chosen?.let(onReplace)}){Text("确认替换")}},
        dismissButton={TextButton(onClick=onClose){Text("取消")}},
        containerColor=FarmColors.Surface
    )
}

@Composable private fun MenuAdjustmentPreview(
    path:String,version:Long,request:String,enabled:Boolean,onDismiss:()->Unit,onApply:()->Unit,onAskAi:()->Unit,
){
    var preview by remember(path,version,request){mutableStateOf<JSONObject?>(null)}
    var error by remember(path,version,request){mutableStateOf<String?>(null)}
    var retry by remember{mutableIntStateOf(0)}
    LaunchedEffect(path,version,request,retry){
        error=null
        try{
            val result=LocalApi.objectRequest("POST",path,JSONObject().put("expectedSessionVersion",version).put("text",request))
            if(result.optLong("version")==version&&result.str("runStatus")!="STALE")preview=result
            else error="菜单条件已变化，请刷新后重新预览"
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error=readableError(e)}
    }
    AlertDialog(
        onDismissRequest=onDismiss,
        title={Text("调整建议预览")},
        text={
            Column(Modifier.heightIn(max=390.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                Text(request,style=MaterialTheme.typography.titleMedium)
                if(preview==null&&error==null)BusyState()
                error?.let{Notice(it){retry++}}
                preview?.let{result->
                    val changes=result.textList("changes")
                    if(changes.isEmpty())Text("这次建议保持当前菜品和份量")
                    else changes.forEach{Text(it,style=MaterialTheme.typography.bodyMedium)}
                    result.str("message").takeIf(String::isNotBlank)?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)}
                    Text("建议菜单 · ${result.list("items").size} 道",style=MaterialTheme.typography.titleMedium)
                    result.list("items").forEach{item->
                        Text("${item.str("name")} · ${numberText(item.str("servings"))} 份${if(item.optBoolean("locked"))" · 已保留"else""}",style=MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton={
            Row(horizontalArrangement = Arrangement.End) {
                TextButton(onClick=onApply,enabled=enabled&&preview!=null,modifier=Modifier.testTag("menu-apply-adjustment")){Text("应用调整")}
                TextButton(onClick=onAskAi, enabled=enabled && preview!=null){Text("AI搭")}
            }
        },
        dismissButton={TextButton(onClick=onDismiss){Text("取消")}},
        containerColor=FarmColors.Surface
    )
}

@Composable private fun MenuReview(review: JSONObject, finalReview: Boolean) {
    val missing = review.optInt("missingPurchasePriceCount", review.optInt("missingPriceCount"))
    val finish = review.optLong("estimatedFinishSeconds", -1)
    val purchase = review.str("knownPurchaseCost").toBigDecimalOrNull()
    val quoted = if (review.isNull("quotedPurchasePriceCount")) {
        if ((purchase?.signum() ?: 0) > 0) 1 else 0
    } else review.optInt("quotedPurchasePriceCount")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val blockers = review.textList("blockers")
        if (finalReview) blockers.forEach { blocker ->
            val prefix = "限制需要明确："
            val suffix = "（尚不能映射到标准食材，请进一步说明）"
            val message = if (blocker.startsWith(prefix) && blocker.endsWith(suffix)) {
                val detail = blocker.removePrefix(prefix).removeSuffix(suffix)
                "请核对用餐信息：$detail，核对后再确认菜单"
            } else if (blocker.startsWith(prefix)) "请核对：${blocker.removePrefix(prefix)}" else blocker
            Notice(message)
        }
        else if (blockers.isNotEmpty()) Text("${blockers.size} 项需要核对", color = FarmColors.Error)
        if (finish >= 0) Text("预计用时 " + ((finish + 59) / 60) + " 分钟", style = MaterialTheme.typography.bodyLarge)
        val price = if (blockers.isNotEmpty() && quoted == 0 && missing == 0) null
        else purchaseSummary(purchase, quoted, missing, "预计花费", "已报价")
        if (price != null) Text(price, style = MaterialTheme.typography.bodyLarge)
        if (review.optBoolean("budgetExceeded")) Text("预计超预算", color = FarmColors.Error)
        if (review.optBoolean("timeExceeded")) Text("预计超过可投入时间", color = FarmColors.Error)
    }
}
