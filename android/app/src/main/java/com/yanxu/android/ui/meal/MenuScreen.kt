package com.yanxu.android.ui.meal
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import org.json.*
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal
import java.util.UUID

private val maxDirectMenuPortion=BigDecimal("999999.99")

private fun encodeMenu(items:List<MenuItem>)=JSONArray().apply{items.forEach{put(JSONObject().put("recipeId",it.recipeId).put("name",it.name).put("servings",it.servings).put("locked",it.locked).put("assetKey",it.assetKey?:JSONObject.NULL).put("menuItemId",it.menuItemId?:JSONObject.NULL))}}.toString()
@Composable fun ManualMenuScreen(vm:FoodViewModel,navigate:(String)->Unit){
    val meal=vm.state.meal?:return
    val markDirty=LocalEditorDirty.current
    var draftJson by rememberSaveable(meal.id){mutableStateOf(encodeMenu(meal.items))}
    var version by rememberSaveable(meal.id){mutableLongStateOf(meal.version)}
    var recipes by remember(meal.id){mutableStateOf(emptyList<JSONObject>())}
    var recipeFamilies by remember(meal.id){mutableStateOf(emptyMap<Long,Long>())}
    var catalogReady by remember(meal.id){mutableStateOf(false)}
    var catalogLoading by remember(meal.id){mutableStateOf(true)}
    var catalogReload by remember(meal.id){mutableIntStateOf(0)}
    var sessionJson by rememberSaveable(meal.id){mutableStateOf<String?>(null)}
    var pendingPath by rememberSaveable(meal.id){mutableStateOf("")}
    var pendingBody by rememberSaveable(meal.id){mutableStateOf("")}
    var search by rememberSaveable{mutableStateOf("")}
    var showPicker by rememberSaveable{mutableStateOf(false)}
    var replaceTarget by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var showSettings by rememberSaveable(meal.id){mutableStateOf(false)}
    var unlock by rememberSaveable{mutableStateOf(false)}
    var unlockTarget by rememberSaveable{mutableStateOf<Long?>(null)}
    var detail by remember{mutableStateOf<Long?>(null)}
    var error by remember{mutableStateOf<String?>(null)}
    val rows=JSONArray(draftJson).objects().map{MenuItem(it.getLong("recipeId"),it.str("name"),it.str("servings"),it.optBoolean("locked"),it.str("assetKey"),it.optLong("menuItemId").takeIf{it>0})}
    val editable=meal.canEditArrangement()
    val canChange=editable&&!vm.state.submitting
    val session=sessionJson?.let(::JSONObject)
    val recipeScope=RecipeScope.fromSession(session?.str("recipeScope"))
    val sessionApplied=session?.str("stage")=="APPLIED"
    val sessionRunning=session?.str("runStatus")=="RUNNING"
    val sessionStale=session!=null&&!sessionApplied&&(session.str("runStatus")=="STALE"||session.optLong("mealVersion")!=meal.version||session.optLong("currentMealVersion",meal.version)!=session.optLong("mealVersion"))
    val canChoose=canChange&&!catalogLoading&&pendingBody.isBlank()&&session!=null&&canUseSessionCandidates(session.str("stage"),session.str("runStatus"),session.optLong("mealVersion"),session.optLong("currentMealVersion",meal.version),meal.version)
    val familiesResolved=catalogReady&&rows.all{it.recipeId in recipeFamilies}
    val selectedFamilies=rows.mapNotNull{recipeFamilies[it.recipeId]}.toSet()
    LaunchedEffect(meal.id,catalogReload){
        catalogLoading=true;catalogReady=false;recipes=emptyList();error=null
        try{
            val root="/meals/${meal.id}/menu-sessions"
            if(pendingBody.isNotBlank()){
                LocalApi.objectRequest("POST",pendingPath,JSONObject(pendingBody))
                pendingPath="";pendingBody=""
            }
            var active=try{LocalApi.objectRequest("GET","$root/latest")}catch(e:ApiException){if(e.status==404)null else throw e}
            if(active==null&&editable){
                pendingPath=root;pendingBody=JSONObject(newMenuSessionFields(UUID.randomUUID().toString(),meal.version)).toString()
                active=LocalApi.objectRequest("POST",pendingPath,JSONObject(pendingBody))
                pendingPath="";pendingBody=""
            }
            sessionJson=active?.toString()
            fun familyId(recipe:JSONObject):Long=recipe.optLong("familyId").takeIf{it>0}
                ?:throw IllegalArgumentException("菜谱暂时打不开，请重试")
            // Session candidates are authoritative: the catalog endpoint does not apply meal constraints.
            val listed=active?.list("candidates").orEmpty().map{candidate->
                val id=candidate.getLong("recipeId")
                val recipe=LocalApi.objectRequest("GET","/recipes/$id")
                JSONObject(candidate.toString()).put("id",id).put("familyId",familyId(recipe))
            }
            val resolved=listed.associate{it.getLong("id") to familyId(it)}.toMutableMap()
            // Retained, locked and out-of-scope versions are resolved independently of candidates.
            rows.map{it.recipeId}.distinct().filter{it !in resolved}.forEach{id->
                val historical=LocalApi.objectRequest("GET","/recipes/$id")
                require(historical.getLong("id")==id){"菜谱已更新，请重新打开"}
                resolved[id]=familyId(historical)
            }
            recipes=listed;recipeFamilies=resolved;catalogReady=true
        }catch(e:CancellationException){throw e}
        catch(e:ApiException){
            if(e.status in 400..499&&e.status !in listOf(408,429)){pendingPath="";pendingBody=""}
            error=readableError(e)
        }
        catch(e:Exception){error=readableError(e)}
        finally{catalogLoading=false}
    }
    fun update(items:List<MenuItem>){draftJson=encodeMenu(items);markDirty(true)}
    fun sessionOperation(path:String,body:JSONObject){
        if(catalogLoading||pendingBody.isNotBlank()||!canChange)return
        pendingPath=path;pendingBody=body.toString();recipes=emptyList();catalogLoading=true;catalogReady=false;catalogReload++
    }
    fun save(confirm:Boolean){vm.action(if(confirm)"菜单已确认"else"菜单草稿已保存",onSuccess={version=vm.state.meal?.version?:version;markDirty(false);if(confirm)navigate("shopping")}){vm.repository.saveMenu(meal.copy(version=version),rows,unlock);if(confirm)LocalApi.objectRequest("POST","/meals/${meal.id}/confirm")}}

    val saveEnabled=rows.isNotEmpty()&&!catalogLoading&&pendingBody.isBlank()&&rows.all{validMenuPortion(it.servings,maxDirectMenuPortion)}
    val footer:(@Composable ()->Unit)?=if(editable)({
        FarmButton("确认菜单",{save(true)},enabled=saveEnabled,busy=vm.state.submitting,icon=Glyph.Check,large=true)
    })else null
    FarmPage(footer=footer){
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(meal.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            FarmTag("${rows.size} 道菜")
        }
        MealRestrictionNotices(meal)
        error?.let { Notice("菜谱暂未读完 · $it") { catalogReload++ } }
        vm.state.error?.let{Notice(it,vm::refresh)}
        if(meal.version!=version&&vm.state.error!=null)Notice("本餐已更新，你选的菜还在")
        if(rows.isEmpty())FarmPanel(Modifier.fillMaxWidth()){Text("从菜谱库为这一餐选菜")}
        RecipeTileGrid(rows,{it.menuItemId?.let{id->"item-$id"}?:"recipe-${it.recipeId}"}){item->
            MenuDishTile(item.name,item.assetKey,"${numberText(item.servings).ifBlank{"—"}} 份",item.locked,"详情",true,{detail=item.recipeId})
        }
        if(editable){
            if(sessionApplied)FarmButton("重新搭配这一桌",{
                sessionOperation("/meals/${meal.id}/menu-sessions",JSONObject(newMenuSessionFields(UUID.randomUUID().toString(),meal.version)))
            },primary=false,enabled=canChange&&!catalogLoading&&pendingBody.isBlank())
            if(sessionStale){
                Notice("本餐条件已变化，请同步菜单草稿")
                FarmButton("同步本餐最新条件",{
                    sessionOperation("/meals/${meal.id}/menu-sessions/${session.getLong("id")}/turns",JSONObject()
                        .put("operationKey",UUID.randomUUID().toString()).put("expectedSessionVersion",session.getLong("version")).put("action","REBASE"))
                },primary=false,enabled=canChange&&!catalogLoading&&!sessionRunning&&pendingBody.isBlank())
            }
            if(sessionRunning)Notice("菜单草稿正在整理建议，可在菜单查看进度")
            if(pendingBody.isNotBlank()&&!catalogLoading)Notice("上次范围操作结果尚未确认"){catalogReload++}
            if(catalogLoading)Text("正在整理菜谱",color=FarmColors.Quiet)
            else if(!familiesResolved&&error==null)Notice("请刷新菜谱后再添加"){catalogReload++}
            if(familiesResolved&&canChoose){
                FarmExpandable("从菜谱添加",Glyph.Plus,showPicker,{showPicker=!showPicker}){
                    InputField("搜索已加载的菜谱",search,{search=it})
                    val available=recipes.filter{r->recipeFamilies.getValue(r.getLong("id")) !in selectedFamilies&&r.str("name").contains(search.trim())}
                    if(available.isEmpty())Text("没有匹配的可用菜谱",color=FarmColors.Quiet)
                    RecipeTileGrid(available,{it.getLong("id")}){r->
                        MenuDishTile(r.str("name"),r.str("assetKey"),r.str("role"),false,"加入",canChoose,
                            {update(rows+MenuItem(r.getLong("id"),r.str("name"),r.str("servings"),false,r.str("assetKey")))},
                            onDetails={detail=r.getLong("id")})
                    }
                }
            }
            FarmExpandable("更多选菜设置",Glyph.Settings,showSettings,{showSettings=!showSettings},recipeScope.label){
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    RecipeScope.entries.forEach{value->
                        FarmButton(value.label,{
                            session?.let{active->sessionOperation("/meals/${meal.id}/menu-sessions/${active.getLong("id")}/turns",
                                JSONObject(recipeScopeTurnFields(UUID.randomUUID().toString(),active.getLong("version"),value)))}
                        },Modifier.weight(1f),primary=recipeScope==value,enabled=canChoose&&recipeScope!=value)
                    }
                }
                session?.optJSONObject("review")?.textList("warnings")?.forEach{Text(it,color=FarmColors.Quiet,style=MaterialTheme.typography.bodySmall)}
                FarmButton("保存菜单草稿",{save(false)},primary=false,enabled=saveEnabled,busy=vm.state.submitting)
                FarmButton("继续搭配菜单",{navigate("menu")},primary=false)
                if(vm.state.error!=null&&version!=meal.version)FarmButton("重新载入直接编辑菜单",{draftJson=encodeMenu(meal.items);version=meal.version;markDirty(false);catalogReload++},primary=false)
            }
        }else FarmButton("查看采购记录",{navigate("shopping")},primary=false)
    }
    unlockTarget?.let{id->ConfirmDialog("取消保留这道菜？","取消保留后可以修改份量、替换或移出菜单","取消保留",busy=vm.state.submitting,onDismiss={unlockTarget=null},onConfirm={
        if(canChange){unlock=true;update(rows.map{if(it.recipeId==id)it.copy(locked=false)else it});unlockTarget=null}
    })}
    detail?.let{id->
        val item=rows.firstOrNull{it.recipeId==id}
        val candidate=recipes.firstOrNull{it.getLong("id")==id&&recipeFamilies[it.getLong("id")] !in selectedFamilies}
        val actions:(@Composable ColumnScope.()->Unit)?=when{
            item!=null&&editable -> ({
                var more by rememberSaveable(id){mutableStateOf(false)}
                Text("本餐用量",style=MaterialTheme.typography.titleLarge)
                if(item.locked)Text("${numberText(item.servings)} 份 · 已保留")
                else MenuPortionControls(item.servings,{value->update(rows.map{if(it.recipeId==id)it.copy(servings=value)else it})},canChange,maxDirectMenuPortion)
                FarmExpandable("更多操作",Glyph.Settings,more,{more=!more}){
                    TextButton(enabled=canChange,onClick={
                        if(item.locked&&!unlock){detail=null;unlockTarget=id}
                        else update(rows.map{if(it.recipeId==id)it.copy(locked=!item.locked)else it})
                    }){Text(if(item.locked)"取消保留"else"保留这道菜")}
                    if(!item.locked){
                        TextButton(enabled=canChoose&&familiesResolved,onClick={replaceTarget=id;detail=null}){Text("换一道")}
                        TextButton(enabled=canChange,onClick={update(rows.filter{it.recipeId!=id});detail=null}){Text("移出菜单")}
                    }
                }
            })
            candidate!=null -> ({
                FarmButton("加入本餐",{
                    update(rows+MenuItem(id,candidate.str("name"),candidate.str("servings"),false,candidate.str("assetKey")));detail=null
                },enabled=canChoose&&familiesResolved,icon=Glyph.Plus)
            })
            else -> null
        }
        RecipeReadDialog(id,actions){detail=null}
    }
    replaceTarget?.let{id->
        val item=rows.firstOrNull{it.recipeId==id}
        if(item!=null&&!item.locked){
            var selected by rememberSaveable(id){mutableStateOf<Long?>(null)}
            val alternatives=recipes.filter{r->recipeFamilies[r.getLong("id")] !in selectedFamilies}
            val replacement=alternatives.firstOrNull{it.getLong("id")==selected}
            AlertDialog(onDismissRequest={replaceTarget=null},title={Text("替换 ${item.name}")},text={
                Column(Modifier.heightIn(max=390.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    if(alternatives.isEmpty())Text("当前条件下没有可替换的菜品")
                    alternatives.forEach{r->
                        val key=r.getLong("id")
                        MenuReplacementCandidate(CareDish(CareCard(key,r.str("name"),r.str("assetKey"),item.servings,false,r.str("role")),emptyList()),
                            selected==key,canChoose&&familiesResolved,{selected=key})
                    }
                }
            },confirmButton={
                TextButton(enabled=canChoose&&familiesResolved&&replacement!=null,onClick={
                    replacement?.let{r->
                        update(rows.map{if(it.recipeId==id)MenuItem(r.getLong("id"),r.str("name"),item.servings,false,r.str("assetKey"))else it})
                        replaceTarget=null
                    }
                }){Text("确认替换")}
            },dismissButton={TextButton(onClick={replaceTarget=null}){Text("取消")}},containerColor=FarmColors.Surface)
        }
    }
}
