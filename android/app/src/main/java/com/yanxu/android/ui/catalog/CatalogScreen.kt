package com.yanxu.android.ui.catalog
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import org.json.*
import java.util.UUID

@Composable fun CatalogHome(navigate:(String)->Unit){Box(Modifier.fillMaxSize()){
    Decoration(Modifier.align(Alignment.TopEnd));PageColumn{
        Text("资料库",style=MaterialTheme.typography.headlineSmall,modifier=Modifier.padding(top=20.dp,bottom=8.dp))
        EntryRow("人员档案",Glyph.People,"口味、过敏与禁食"){navigate("profiles")}
        EntryRow("默认厨房",Glyph.Kitchen,"灶眼与可用厨具"){navigate("kitchen")}
        EntryRow("菜谱",Glyph.Book,"食材用量与制作步骤"){navigate("recipes")}
        EntryRow("食材行情",Glyph.Leaf,"地区、渠道与季节参考"){navigate("market")}
        EntryRow("食材与库存",Glyph.Box,"标准食材与现有数量"){navigate("stockLibrary")}
    }
}}
@Composable fun CatalogGroup(food:Boolean,includeRecipes:Boolean=true,navigate:(String)->Unit){PageColumn{
    if(food){if(includeRecipes)EntryRow("菜谱",Glyph.Book){navigate("recipes")};EntryRow("标准食材",Glyph.Leaf){navigate("ingredients")};EntryRow("食材库存",Glyph.Box){navigate("inventory")}}
    else{EntryRow("人员档案",Glyph.People){navigate("profiles")};EntryRow("默认厨房",Glyph.Kitchen){navigate("kitchen")}}
}}
private data class CatalogField(val key:String,val label:String,val kind:String="text",val required:Boolean=false)
private fun fields(page:String)=when(page){
    "profiles"->listOf(CatalogField("displayName","称呼",required=true),CatalogField("ageGroup","年龄段",required=true),CatalogField("hometown","籍贯"),CatalogField("allergies","过敏食材（逗号分隔）","array"),CatalogField("dietaryRestrictions","明确禁食（逗号分隔）","array"),CatalogField("cuisinePreferences","菜系偏好（逗号分隔）","array"),CatalogField("flavorPreferences","口味偏好（逗号分隔）","array"),CatalogField("notes","备注","multiline"))
    "kitchen"->listOf(CatalogField("name","厨房名称",required=true),CatalogField("stoveBurners","灶眼数量","int"),CatalogField("woks","炒锅数量","int"),CatalogField("steamers","蒸锅数量","int"),CatalogField("riceCookers","电饭煲数量","int"),CatalogField("ovens","烤箱数量","int"),CatalogField("notes","说明","multiline"))
    else->listOf(CatalogField("name","食材名称",required=true),CatalogField("category","分类",required=true),CatalogField("baseUnit","基础单位",required=true),CatalogField("aliases","别名（逗号分隔）","array"))
}
@Composable fun CatalogScreen(page:String,vm:FoodViewModel){
    val dirty=LocalEditorDirty.current
    val pageScroll=rememberScrollState()
    var rows by remember{mutableStateOf(emptyList<JSONObject>())}
    var showTemplates by rememberSaveable{mutableStateOf(false)}
    var search by rememberSaveable{mutableStateOf("")}
    var refresh by remember{mutableIntStateOf(0)}
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var editing by rememberSaveable{mutableStateOf<String?>(null)}
    var archive by remember{mutableStateOf<Long?>(null)}
    var profileReading by rememberSaveable{mutableStateOf<String?>(null)}
    var discard by remember{mutableStateOf(false)}
    var delta by rememberSaveable{mutableStateOf("")}
    var decrease by rememberSaveable{mutableStateOf(false)}
    var note by rememberSaveable{mutableStateOf("")}
    var adjustmentKey by rememberSaveable{mutableStateOf(UUID.randomUUID().toString())}
    var confirmAdjustment by remember{mutableStateOf(false)}
    val path=if(page=="kitchen")"/kitchens"else"/$page"
    val visibleError=error?:vm.state.error
    LaunchedEffect(visibleError){if(visibleError!=null)pageScroll.scrollTo(0)}
    LaunchedEffect(refresh){try{loading=true;rows=LocalApi.arrayRequest(path).objects();error=null}catch(e:Exception){error=readableError(e)}finally{loading=false}}
    fun open(row:JSONObject?){editing=(row?:JSONObject().apply{if(page=="profiles"){put("ageGroup","未指定");put("gender","UNSPECIFIED");put("avatarMode","AUTO")};if(page=="kitchen"){put("name","默认厨房");listOf("stoveBurners","woks","steamers","riceCookers","ovens").forEach{put(it,0)}}}).toString();delta="";note="";adjustmentKey=UUID.randomUUID().toString()}
    PageColumn(state=pageScroll) {
        (error?:vm.state.error)?.let{Notice(it){refresh++}}
        if(editing!=null&&visibleError?.contains("版本")==true)Text("当前填写内容已保留。核对后取消编辑，再重新打开最新资料。",style=MaterialTheme.typography.bodyMedium)
        vm.state.receipt?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
        if(loading)BusyState()
        if(editing==null){
            if(page=="profiles"){
                ActionButton(if(showTemplates)"收起示例人员"else"从 12 份示例人员开始",{showTemplates=!showTemplates},primary=false,icon=Glyph.People)
                if(showTemplates)ProfileTemplatePicker(vm){showTemplates=false;refresh++}
            }
            if(page!="inventory")ActionButton(if(page=="profiles")"新增人员"else if(page=="kitchen")"编辑默认厨房"else"新增标准食材",{open(if(page=="kitchen")rows.firstOrNull()else null)},icon=if(page=="kitchen")Glyph.Edit else Glyph.Plus)
            if(page!="kitchen")InputField("搜索已加载的资料",search,{search=it})
            val found=rows.filter{(it.str("displayName")+it.str("name")+it.str("ingredientName")).contains(search)}
            if(found.isEmpty()&&!loading)Text("暂无符合条件的资料",color=FoodColors.Secondary)
            if(found.isNotEmpty()&&page=="profiles")CompactPeopleGrid(found){index->profileReading=found[index].toString()}
            if(found.isNotEmpty()&&page!="profiles")SoftSurface(Modifier.fillMaxWidth()){
                found.forEachIndexed{i,row->
                    if(i>0)HorizontalDivider(color=FoodColors.Line)
                    if(page=="ingredients"||page=="inventory")PixelAsset(row.str("assetKey"),row.str("name").ifBlank{row.str("ingredientName")},Modifier.size(64.dp))
                    Text(when(page){"profiles"->row.str("displayName");"inventory"->row.str("ingredientName");else->row.str("name")},style=MaterialTheme.typography.titleLarge)
                    when(page){
                        "profiles"->{Text("${row.str("ageGroup")} · ${row.str("hometown")}",style=MaterialTheme.typography.bodyMedium);Text("过敏：${row.textList("allergies").joinToString("、").ifBlank{"未填写"}}",style=MaterialTheme.typography.bodyMedium);Text("禁食：${row.textList("dietaryRestrictions").joinToString("、").ifBlank{"未填写"}}",style=MaterialTheme.typography.bodyMedium)}
                        "kitchen"->{
                            listOf("stoveBurners" to "灶眼","woks" to "炒锅","steamers" to "蒸锅","riceCookers" to "电饭煲","ovens" to "烤箱").forEach{(field,label)->
                                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                                    KitchenAsset(label,Modifier.size(48.dp));Text("$label ${row.optInt(field)}")
                                }
                            }
                            }
                        "inventory"->Text("${numberText(row.str("quantity"))} ${row.str("unit")}",style=MaterialTheme.typography.headlineSmall)
                        else->Text("${row.str("category")} · ${row.str("baseUnit")}\n${row.textList("aliases").joinToString("、")}",style=MaterialTheme.typography.bodyMedium)
                    }
                    if(page!="ingredients")Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                        TextButton(onClick={open(row)}){Text(if(page=="inventory")"调整数量"else"编辑")}
                        if(page=="profiles")TextButton(onClick={archive=row.getLong("id")}){Text("归档")}
                    }
                }
            }
        }else{
            val data=JSONObject(editing!!)
            SoftSurface(Modifier.fillMaxWidth()){
                Text(if(page=="inventory")data.str("ingredientName")else if(data.has("id"))"编辑资料"else"新增资料",style=MaterialTheme.typography.headlineSmall)
                if(page=="inventory"){
                    Text("现有 ${numberText(data.str("quantity"))} ${data.str("unit")}")
                    Segments(listOf("增加库存","减少库存"),if(decrease)1 else 0,{decrease=it==1;dirty(true)})
                    InputField("调整数量（${data.str("unit")}）",delta,{delta=it;dirty(true)},numeric=true)
                    InputField("调整原因",note,{note=it;dirty(true)},multiline=true)
                }else if(page=="profiles")PersonEditorFields(data,{editing=it.toString();dirty(true)})
                else fields(page).forEach{field->
                    val value=if(data.opt(field.key) is JSONArray)data.textList(field.key).joinToString(",")else data.str(field.key)
                    InputField(field.label,value,{editing=JSONObject(editing!!).put(field.key,it).toString();dirty(true)},numeric=field.kind=="int",multiline=field.kind=="multiline")
                }
            }
            ActionButton(if(page=="inventory")"核对库存调整"else"保存资料",{
                if(page=="inventory")confirmAdjustment=true
                else vm.action("资料已保存",onSuccess={editing=null;dirty(false);refresh++}){
                    val body=JSONObject(editing!!)
                    fields(page).forEach{f->val value=if(body.opt(f.key) is JSONArray)body.textList(f.key).joinToString(",")else body.str(f.key);if(f.required)require(value.isNotBlank()){ "请填写${f.label}" };when(f.kind){"array"->body.put(f.key,JSONArray(value.split(',', '，','、').map(String::trim).filter(String::isNotBlank)));"int"->body.put(f.key,value.toIntOrNull()?.takeIf{it in 0..8}?:throw IllegalArgumentException("${f.label}须为 0–8 的整数"));else->body.put(f.key,value)}}
                    val id=if(body.has("id"))body.getLong("id")else null
                    if(id!=null)body.put("expectedVersion",body.getLong("version"))
                    LocalApi.objectRequest(if(id==null)"POST"else"PUT",path+if(id==null)""else"/$id",body)
                }
            },busy=vm.state.submitting)
            ActionButton("取消编辑",{discard=true},primary=false)
        }
    }
    profileReading?.let{json->val row=JSONObject(json);PersonReadDetails(row,onEdit={profileReading=null;open(row)},onArchive={profileReading=null;archive=row.getLong("id")}){profileReading=null}}
    if(discard)ConfirmDialog("放弃本次编辑？","已保存的资料不受影响。","放弃修改",onDismiss={discard=false},onConfirm={discard=false;editing=null;dirty(false)})
    archive?.let{id->ConfirmDialog("归档人员档案？","此人不再显示在新餐的人员选择中，历史快照会保留。","归档",vm.state.submitting,{archive=null},{vm.action("档案已归档",onSuccess={archive=null;refresh++}){LocalApi.objectRequest("DELETE","/profiles/$id")}},error=vm.state.error)}
    if(confirmAdjustment&&editing!=null)ConfirmDialog("确认库存调整？","${if(decrease)"减少"else"增加"} $delta ${JSONObject(editing!!).str("unit")}。原因：$note","确认调整",vm.state.submitting,{confirmAdjustment=false},{vm.action("库存已调整",onSuccess={confirmAdjustment=false;editing=null;dirty(false);refresh++}){
        val quantity=positiveNumber(delta,"调整数量");val amount=if(decrease)quantity.negate()else quantity;require(note.isNotBlank()){ "请填写调整原因" }
        LocalApi.objectRequest("POST","/inventory/adjust",JSONObject().put("ingredientId",JSONObject(editing!!).getLong("ingredientId")).put("deltaQuantity",amount).put("operationKey",adjustmentKey).put("note",note))
    }},error=vm.state.error)
}
