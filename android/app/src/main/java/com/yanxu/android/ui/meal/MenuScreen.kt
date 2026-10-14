package com.yanxu.android.ui.meal
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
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
import org.json.*
import kotlinx.coroutines.CancellationException

private fun encodeMenu(items:List<MenuItem>)=JSONArray().apply{items.forEach{put(JSONObject().put("recipeId",it.recipeId).put("name",it.name).put("servings",it.servings).put("locked",it.locked))}}.toString()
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
    var search by rememberSaveable{mutableStateOf("")}
    var showPicker by rememberSaveable{mutableStateOf(false)}
    var unlock by rememberSaveable{mutableStateOf(false)}
    var unlockTarget by rememberSaveable{mutableStateOf<Long?>(null)}
    var detail by remember{mutableStateOf<Long?>(null)}
    var error by remember{mutableStateOf<String?>(null)}
    val rows=JSONArray(draftJson).objects().map{MenuItem(it.getLong("recipeId"),it.str("name"),it.str("servings"),it.optBoolean("locked"))}
    val editable=meal.canEditArrangement()
    val canChange=editable&&!vm.state.submitting
    val familiesResolved=catalogReady&&rows.all{it.recipeId in recipeFamilies}
    val selectedFamilies=rows.mapNotNull{recipeFamilies[it.recipeId]}.toSet()
    LaunchedEffect(meal.id,catalogReload){
        catalogLoading=true;catalogReady=false;error=null
        try{
            val listed=LocalApi.arrayRequest("/recipes").objects().filter{it.str("status")=="USABLE"}
            fun familyId(recipe:JSONObject):Long=recipe.optLong("familyId").takeIf{it>0}
                ?:throw IllegalArgumentException("菜谱版本资料不完整，请重新读取")
            val resolved=listed.associate{it.getLong("id") to familyId(it)}.toMutableMap()
            // The default list deliberately omits old versions. Resolve retained IDs explicitly.
            rows.map{it.recipeId}.distinct().filter{it !in resolved}.forEach{id->
                val historical=LocalApi.objectRequest("GET","/recipes/$id")
                require(historical.getLong("id")==id){"菜谱版本资料不一致，请重新读取"}
                resolved[id]=familyId(historical)
            }
            recipes=listed;recipeFamilies=resolved;catalogReady=true
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error=readableError(e)}
        finally{catalogLoading=false}
    }
    fun update(items:List<MenuItem>){draftJson=encodeMenu(items);markDirty(true)}
    fun save(confirm:Boolean){vm.action(if(confirm)"菜单已确认"else"菜单草稿已保存",onSuccess={version=vm.state.meal?.version?:version;markDirty(false);if(confirm)navigate("shopping")}){vm.repository.saveMenu(meal.copy(version=version),rows,unlock);if(confirm)LocalApi.objectRequest("POST","/meals/${meal.id}/confirm")}}
    PageColumn {
        Text(meal.title,style=MaterialTheme.typography.headlineLarge)
        Text("人员限制自动检查 · ${rows.size} 道菜",color=FoodColors.Secondary)
        error?.let{Notice("菜谱版本读取未完成，原菜单已保留：$it"){catalogReload++}}
        vm.state.error?.let{Notice(it,vm::refresh)}
        if(meal.version!=version&&vm.state.error!=null)Notice("服务端版本已变化，本地编辑仍保留。请重新核对后再保存。")
        if(rows.isEmpty())SoftSurface(Modifier.fillMaxWidth()){Artwork(Art.Prep,Modifier.size(120.dp));Text("从菜谱库为这一餐选菜")}
        if(rows.isNotEmpty()){
            Text("直接编辑菜单 · ${rows.size} 道",style=MaterialTheme.typography.titleLarge)
            RecipeTileGrid(rows,{it.recipeId}){item->
                RecipeTile(item.name,if(editable)listOf(
                    RecipeTileAction("取消",canChange){if(item.locked)unlockTarget=item.recipeId else update(rows.filter{it.recipeId!=item.recipeId})},
                    RecipeTileAction(if(item.locked)"解锁"else"锁定",canChange){if(item.locked&&!unlock)unlockTarget=item.recipeId else update(rows.map{if(it.recipeId==item.recipeId)it.copy(locked=!item.locked)else it})},
                    RecipeTileAction("详情"){detail=item.recipeId})else listOf(RecipeTileAction("详情"){detail=item.recipeId}),locked=item.locked)
            }
            if(editable)Text("修改本餐已保存的菜品；保存后生效，锁定的菜需先解锁。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        }
        if(editable){
            if(catalogLoading)Text("正在读取菜谱版本，完成后可添加菜品。",color=FoodColors.Secondary)
            else if(!familiesResolved&&error==null)Notice("尚未核对原菜单的菜谱版本，原菜单已保留，请重新读取后添加。"){catalogReload++}
            ActionButton("从菜谱添加",{showPicker=!showPicker},primary=false,enabled=familiesResolved&&!catalogLoading,icon=Glyph.Plus)
            if(showPicker&&familiesResolved&&!catalogLoading){
                Text("可添加的菜",style=MaterialTheme.typography.titleLarge)
                InputField("搜索已加载的菜谱",search,{search=it})
                val available=recipes.filter{r->recipeFamilies.getValue(r.getLong("id")) !in selectedFamilies&&r.str("name").contains(search)}
                if(available.isEmpty())Text("没有匹配的可用菜谱")
                RecipeTileGrid(available,{it.getLong("id")}){r->RecipeTile(r.str("name"),listOf(
                    RecipeTileAction("加入",canChange){update(rows+MenuItem(r.getLong("id"),r.str("name"),r.str("servings"),false))},
                    RecipeTileAction("详情"){detail=r.getLong("id")}))}
            }
            ActionButton("确认菜单",{save(true)},enabled=rows.isNotEmpty(),busy=vm.state.submitting,icon=Glyph.Check)
            ActionButton("保存菜单草稿",{save(false)},primary=false,enabled=rows.isNotEmpty(),busy=vm.state.submitting)
            ActionButton("进入菜单向导",{navigate("menu")},primary=false)
            if(vm.state.error!=null&&version!=meal.version)ActionButton("重新载入直接编辑菜单",{draftJson=encodeMenu(meal.items);version=meal.version;markDirty(false);catalogReload++},primary=false)
        }else ActionButton("查看采购记录",{navigate("shopping")},primary=false)
    }
    unlockTarget?.let{id->ConfirmDialog("先解锁这道菜？","锁定菜不会直接移出菜单。允许解锁后，可以调整份量或再次点击取消。","解锁这道菜",busy=vm.state.submitting,onDismiss={unlockTarget=null},onConfirm={if(canChange){unlock=true;update(rows.map{if(it.recipeId==id)it.copy(locked=false)else it});unlockTarget=null}})}
    detail?.let{id->
        val item=rows.firstOrNull{it.recipeId==id}
        RecipeReadDialog(id,menuActions=if(item==null)null else ({
            Text("本餐 ${numberText(item.servings)} 份${if(item.locked)" · 已锁定"else""}",style=MaterialTheme.typography.titleMedium)
            if(editable){
                if(item.locked){
                    Text("解锁后可以调整本餐份量。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    TextButton(onClick={detail=null;unlockTarget=id},enabled=canChange){Text("解锁")}
                }else InputField("本餐份量（份）",item.servings,{value->update(rows.map{if(it.recipeId==id)it.copy(servings=value)else it})},numeric=true,enabled=canChange)
                Text("改动暂存本地，返回菜单保存后生效。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }
            HorizontalDivider(color=FoodColors.Line)
        })){detail=null}
    }
}
