package com.yanxu.android.ui.catalog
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
import com.yanxu.android.ui.meal.RecipeDetailsContent
import com.yanxu.android.ui.meal.RecipeReadDialog
import org.json.*
import kotlinx.coroutines.CancellationException

@Composable fun RecipeLibrary(vm:FoodViewModel){
    val reportDirty=LocalEditorDirty.current
    var modified by rememberSaveable{mutableStateOf(false)}
    fun dirty(value:Boolean){modified=value;reportDirty(value)}
    LaunchedEffect(modified){reportDirty(modified)}
    var recipes by remember{mutableStateOf(emptyList<JSONObject>())}
    var ingredients by remember{mutableStateOf(emptyList<JSONObject>())}
    var json by rememberSaveable{mutableStateOf<String?>(null)}
    var search by rememberSaveable{mutableStateOf("")}
    var recipeScopeName by rememberSaveable{mutableStateOf(RecipeScope.FEATURED.name)}
    val recipeScope=RecipeScope.valueOf(recipeScopeName)
    var step by rememberSaveable{mutableIntStateOf(0)}
    var refresh by remember{mutableIntStateOf(0)}
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var detailId by rememberSaveable{mutableStateOf<Long?>(null)}
    var archive by remember{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    LaunchedEffect(refresh,recipeScope){
        loading=true;recipes=emptyList();error=null
        try{
            val loaded=LocalApi.arrayRequest(recipeScope.catalogPath).objects()
            val loadedIngredients=LocalApi.arrayRequest("/ingredients").objects()
            recipes=loaded;ingredients=loadedIngredients
        }catch(e:CancellationException){throw e}
        catch(e:Exception){error=readableError(e)}finally{loading=false}
    }
    fun set(key:String,value:Any){json=JSONObject(json!!).put(key,value).toString();dirty(true)}
    fun rowSet(group:String,index:Int,key:String,value:Any){val root=JSONObject(json!!);root.getJSONArray(group).getJSONObject(index).put(key,value);json=root.toString();dirty(true)}
    fun newRecipe(){json=JSONObject().put("name","").put("category","热菜").put("cuisine","家常").put("difficulty","普通").put("servings","1").put("status","DRAFT").put("ingredients",JSONArray()).put("steps",JSONArray()).toString();step=0}
    PageColumn {
        (error?:vm.state.error)?.let{Notice(it){refresh++}}
        if(json==null){
            ActionButton("新建菜谱草稿",::newRecipe,icon=Glyph.Plus)
            Segments(RecipeScope.entries.map{it.label},recipeScope.ordinal,{index->
                if(index!=recipeScope.ordinal){recipes=emptyList();loading=true;recipeScopeName=RecipeScope.entries[index].name}
            })
            Text("${recipeScope.label}菜谱 · 搜索仅在当前范围内进行",color=FoodColors.Secondary)
            InputField("搜索已加载的菜谱",search,{search=it})
            if(loading)BusyState()
            val shown=recipes.filter{it.str("name").contains(search)}
            if(shown.isEmpty()&&!loading)Text("暂无匹配菜谱")
            RecipeTileGrid(shown,{it.optLong("id")}){r->
                RecipeTile(r.str("name"),listOf(
                    RecipeTileAction("详情"){detailId=r.optLong("id")},
                    RecipeTileAction(if(r.str("status")=="DRAFT")"编辑"else"管理"){json=r.toString();step=0;dirty(false)}),assetKey=r.str("assetKey"))
            }

        }else{
            val r=JSONObject(json!!);val editable=r.str("status")=="DRAFT"
            Text(r.str("name").ifBlank{"新建菜谱"},style=MaterialTheme.typography.headlineLarge)
            if(!editable){
                Text("${statusLabel(r.str("status"))} · 基准 ${numberText(r.str("servings"))} 份",color=FoodColors.Secondary)
                SoftSurface(Modifier.fillMaxWidth()){
                    RecipeDetailsContent(r)
                }
                ActionButton("创建新版本",{vm.action("新版本草稿已创建"){json=LocalApi.objectRequest("POST","/recipes/${r.getLong("id")}/versions").toString();refresh++}},busy=vm.state.submitting)
            }else{
                Segments(listOf("基础","食材","步骤","核对"),step,{step=it})
                SoftSurface(Modifier.fillMaxWidth()){
                    when(step){
                        0->{
                            listOf("name" to "菜名","category" to "分类","cuisine" to "菜系","difficulty" to "难度").forEach{(key,label)->InputField(label,r.str(key),{set(key,it)})}
                            InputField("口味标签（逗号分隔）",if(r.opt("flavorTags") is JSONArray)r.textList("flavorTags").joinToString(",")else r.str("flavorTags"),{set("flavorTags",it)})
                            InputField("基准份量（份）",r.str("servings"),{set("servings",it)},numeric=true)
                            InputField("来源说明",r.str("sourceNote"),{set("sourceNote",it)},multiline=true)
                        }
                        1->{
                            r.list("ingredients").forEachIndexed{i,row->
                                Text("食材 ${i+1}",style=MaterialTheme.typography.titleMedium)
                                ChoiceField("标准食材",row.str("ingredientId"),ingredients.map{it.getLong("id").toString() to it.str("name")}){value->val selected=ingredients.first{it.getLong("id").toString()==value};rowSet("ingredients",i,"ingredientId",value.toLong());rowSet("ingredients",i,"displayName",selected.str("name"));rowSet("ingredients",i,"unit",selected.str("baseUnit"))}
                                InputField("显示名称",row.str("displayName"),{rowSet("ingredients",i,"displayName",it)})
                                InputField("数量（${row.str("unit")}）",row.str("quantity"),{rowSet("ingredients",i,"quantity",it)},numeric=true)
                                InputField("单位",row.str("unit"),{rowSet("ingredients",i,"unit",it)})
                                InputField("规格或处理状态",row.str("specification"),{rowSet("ingredients",i,"specification",it)})
                                CheckRow("可选食材",row.optBoolean("optionalItem"),{rowSet("ingredients",i,"optionalItem",it)})
                                TextButton(onClick={set("ingredients",JSONArray(r.list("ingredients").filterIndexed{index,_->index!=i}))}){Text("删除食材行")}
                                HorizontalDivider(color=FoodColors.Line)
                            }
                            ActionButton("添加食材",{set("ingredients",r.getJSONArray("ingredients").put(JSONObject().put("quantity","1").put("unit","g")))},primary=false,icon=Glyph.Plus)
                        }
                        2->{
                            r.list("steps").forEachIndexed{i,row->
                                Text("步骤 ${i+1}",style=MaterialTheme.typography.titleLarge)
                                InputField("步骤短标题",row.str("shortTitle"),{rowSet("steps",i,"shortTitle",it)})
                                InputField("操作与完成标准",row.str("instructionText"),{rowSet("steps",i,"instructionText",it)},multiline=true)
                                InputField("预计时长（秒）",row.str("durationSeconds"),{rowSet("steps",i,"durationSeconds",it)},numeric=true)
                                CheckRow("持续占用做饭者",row.optBoolean("activeCook",true),{rowSet("steps",i,"activeCook",it)})
                                ChoiceField("占用厨具",row.str("equipmentType"),listOf("" to "不占用厨具","炒锅" to "炒锅与灶眼","蒸锅" to "蒸锅与灶眼","灶台" to "灶眼","电饭煲" to "电饭煲","烤箱" to "烤箱")){rowSet("steps",i,"equipmentType",it)}
                                Text("前置步骤",style=MaterialTheme.typography.bodyMedium)
                                val deps=row.optJSONArray("dependsOnOrders")?:JSONArray()
                                val selected=(0 until deps.length()).map{deps.getInt(it)}
                                r.list("steps").forEachIndexed{index,other->if(index!=i)CheckRow("${index+1}. ${other.str("instructionText")}",index+1 in selected,{checked->rowSet("steps",i,"dependsOnOrders",JSONArray(if(checked)selected+(index+1)else selected-(index+1)))})}
                                listOf("heatLevel" to "火候","technique" to "关键技巧","completionCriteria" to "完成判断","troubleshooting" to "常见错误与补救","safetyNote" to "安全检查").forEach{(field,label)->InputField(label,row.str(field),{rowSet("steps",i,field,it)},multiline=true)}
                                InputField("连续操作组（可不填）",row.str("continuousGroup"),{rowSet("steps",i,"continuousGroup",it)})
                                InputField("提醒或检查点",row.str("reminderNote"),{rowSet("steps",i,"reminderNote",it)},multiline=true)
                                TextButton(onClick={
                                    val others=r.list("steps").filterIndexed{index,_->index!=i}
                                    val remapped=JSONArray().apply{others.forEachIndexed{index,item->val copy=JSONObject(item.toString());copy.put("stepOrder",index+1);val old=copy.optJSONArray("dependsOnOrders")?:JSONArray();copy.put("dependsOnOrders",JSONArray((0 until old.length()).map{old.getInt(it)}.filter{it!=i+1}.map{if(it>i+1)it-1 else it}));put(copy)}}
                                    set("steps",remapped)
                                }){Text("删除步骤并移除其依赖引用")}
                                HorizontalDivider(color=FoodColors.Line)
                            }
                            ActionButton("添加步骤",{set("steps",r.getJSONArray("steps").put(JSONObject().put("stepOrder",r.list("steps").size+1).put("durationSeconds","60").put("activeCook",true).put("dependsOnOrders",JSONArray())))},primary=false,icon=Glyph.Plus)
                        }
                        else->{Text("发布前核对",style=MaterialTheme.typography.titleLarge);Text("${r.str("name")} · 基准 ${r.str("servings")} 份");Text("${r.list("ingredients").size} 项食材 · ${r.list("steps").size} 个步骤");Text("请检查数量、单位、依赖与必要时长。发布后的修改需要新建版本。",color=FoodColors.Secondary)}
                    }
                }
                ActionButton("保存菜谱草稿",{vm.action("草稿已保存",onSuccess={dirty(false);refresh++}){
                    val body=JSONObject(json!!)
                    require(body.str("name").isNotBlank()){ "请填写菜名" };body.put("servings",positiveNumber(body.str("servings"),"基准份量"))
                    if(body.opt("flavorTags") !is JSONArray)body.put("flavorTags",JSONArray(body.str("flavorTags").split(',', '，','、').map(String::trim).filter(String::isNotBlank)))
                    body.list("ingredients").forEach{it.put("quantity",positiveNumber(it.str("quantity"),"食材数量"))}
                    body.list("steps").forEach{it.put("durationSeconds",it.str("durationSeconds").toIntOrNull()?.takeIf{n->n>0}?:throw IllegalArgumentException("步骤时长须为正整数"));listOf("equipmentType","continuousGroup","reminderNote").forEach{k->if(it.str(k).isBlank())it.put(k,JSONObject.NULL)}}
                    val id=if(body.has("id"))body.getLong("id")else null
                    if(id!=null)body.put("expectedVersion",body.getLong("version"))
                    json=LocalApi.objectRequest(if(id==null)"POST"else"PUT",if(id==null)"/recipes"else"/recipes/$id",body).toString()
                }},busy=vm.state.submitting)
                if(step==3&&modified)Text("请先保存修改，再发布这份菜谱。",color=FoodColors.Secondary)
                if(step==3&&r.has("id"))ActionButton("发布已保存的菜谱",{vm.action("菜谱已发布",onSuccess={dirty(false);refresh++}){json=LocalApi.objectRequest("POST","/recipes/${r.getLong("id")}/publish").toString()}},primary=false,busy=vm.state.submitting,enabled=!modified)
            }
            if(r.has("id")&&r.str("status")!="ARCHIVED")TextButton(onClick={archive=true}){Text("归档菜谱")}
            ActionButton("返回菜谱列表",{if(modified)discard=true else{json=null;dirty(false)}},primary=false)
        }
    }
    detailId?.let{id->RecipeReadDialog(id){detailId=null}}
    if(discard)ConfirmDialog("返回菜谱列表？","未保存的编辑将丢弃，已保存的草稿会保留。","返回列表",onDismiss={discard=false},onConfirm={discard=false;json=null;dirty(false)})
    if(archive&&json!=null)ConfirmDialog("归档这份菜谱？","归档后不能加入新菜单。历史记录保留原版本。","归档菜谱",vm.state.submitting,{archive=false},{vm.action("菜谱已归档",onSuccess={archive=false;json=null;dirty(false);refresh++}){LocalApi.objectRequest("DELETE","/recipes/${JSONObject(json!!).getLong("id")}")}},error=vm.state.error)
}
