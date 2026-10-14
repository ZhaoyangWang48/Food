package com.yanxu.android.ui.catalog

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import com.yanxu.android.ui.meal.marketChannels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

val marketRegions=listOf("110000" to "北京","120000" to "天津","310000" to "上海","500000" to "重庆","440100" to "广州","440300" to "深圳","320500" to "苏州","370200" to "青岛","330100" to "杭州","320100" to "南京","420100" to "武汉","510100" to "成都","610100" to "西安","430100" to "长沙","410100" to "郑州","340100" to "合肥","370100" to "济南","130100" to "石家庄","140100" to "太原","210100" to "沈阳","220100" to "长春","230100" to "哈尔滨","350100" to "福州","350200" to "厦门","360100" to "南昌","450100" to "南宁","460100" to "海口","520100" to "贵阳","530100" to "昆明","620100" to "兰州","630100" to "西宁","640100" to "银川","650100" to "乌鲁木齐","150100" to "呼和浩特","540100" to "拉萨")

@Composable fun MarketPreferencesCard(){
    val dirty=LocalEditorDirty.current
    val scope=rememberCoroutineScope()
    var original by remember{mutableStateOf<JSONObject?>(null)}
    var region by rememberSaveable{mutableStateOf("110000")}
    var channel by rememberSaveable{mutableStateOf("FARMERS_RETAIL")}
    var occasion by rememberSaveable{mutableStateOf("家常便饭")}
    var modified by rememberSaveable{mutableStateOf(false)}
    var loading by remember{mutableStateOf(true)}
    var saving by remember{mutableStateOf(false)}
    var refresh by remember{mutableIntStateOf(0)}
    var error by remember{mutableStateOf<String?>(null)}
    var saved by remember{mutableStateOf(false)}
    LaunchedEffect(modified){dirty(modified)}
    LaunchedEffect(refresh){
        loading=true
        try{val p=LocalApi.objectRequest("GET","/preferences");original=p;if(!modified){region=p.str("regionCode");channel=p.str("channel");occasion=p.str("defaultOccasion")};error=null}
        catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{loading=false}
    }
    SoftSurface(Modifier.fillMaxWidth()){
        Text("地区与用餐默认值",style=MaterialTheme.typography.titleLarge)
        error?.let{Notice(it){refresh++}}
        if(loading)BusyState()
        if(original!=null){
            ChoiceField("默认地区",region,marketRegions){region=it;modified=true;saved=false}
            ChoiceField("默认购买渠道",channel,marketChannels){channel=it;modified=true;saved=false}
            InputField("常用场合",occasion,{occasion=it;modified=true;saved=false})
            Text("每餐可单独调整。地区尚无行情时会显示缺价，已购买记录保留原价。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            if(region!="110000")Text("本期自动行情覆盖北京，所选地区的数据暂需补充。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            if(modified)Text("有未保存的默认值",style=MaterialTheme.typography.bodyMedium)
            ActionButton(if(saved)"默认值已保存"else"保存默认值",{
                if(!saving){saving=true;error=null;scope.launch{
                    try{
                        require(occasion.isNotBlank()){ "请填写常用场合" }
                        val old=original!!
                        original=LocalApi.objectRequest("PUT","/preferences",JSONObject().put("regionCode",region).put("regionName",marketRegions.find{it.first==region}?.second?:region).put("channel",channel).put("defaultOccasion",occasion).put("freshDays",old.optInt("freshDays",7)).put("staleDays",old.optInt("staleDays",14)).put("expectedVersion",old.optLong("version")))
                        modified=false;saved=true
                    }catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{saving=false}
                }}
            },primary=false,busy=saving,enabled=modified&&!loading)
        }
    }
}

@Composable fun MarketPricesScreen(vm:FoodViewModel){
    val uriHandler=LocalUriHandler.current
    var data by remember{mutableStateOf<JSONObject?>(null)}
    var region by rememberSaveable{mutableStateOf("")}
    var channel by rememberSaveable{mutableStateOf("")}
    var search by rememberSaveable{mutableStateOf("")}
    var refresh by remember{mutableIntStateOf(0)}
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    LaunchedEffect(region,channel,refresh){
        loading=true;error=null
        try{
            if(region.isBlank()||channel.isBlank()){
                val p=LocalApi.objectRequest("GET","/preferences");region=p.str("regionCode");channel=p.str("channel")
            }else data=LocalApi.objectRequest("GET","/market/prices?regionCode=$region&channel=$channel")
        }catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{loading=false}
    }
    PageColumn{
        SoftSurface(Modifier.fillMaxWidth()){
            Text("食材参考行情",style=MaterialTheme.typography.headlineLarge)
            ChoiceField("地区",region,marketRegions){region=it;data=null}
            ChoiceField("渠道",channel,marketChannels){channel=it;data=null}
            Text("行情按周更新，价格日期以来源发布为准。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            data?.optJSONObject("coverage")?.let{Text("${it.optInt("priced")} / ${it.optInt("total")} 项有参考价 · ${it.optInt("missing")} 项待补充")}
            data?.optJSONObject("latestRun")?.let{run->Text("最近更新：${displayTime(run.str("completedAt").ifBlank{run.str("startedAt")})} · ${when(run.str("status")){"SUCCEEDED"->"更新完成";"PARTIAL"->"部分更新";"FAILED"->"更新失败";"RUNNING"->"更新中";"INTERRUPTED"->"上次更新中断";else->"尚未更新"}}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
        }
        error?.let{Notice(it){refresh++}}
        if(loading)BusyState()
        InputField("搜索食材",search,{search=it})
        data?.list("items")?.filter{it.str("name").contains(search)}?.forEach{item->SoftSurface(Modifier.fillMaxWidth()){
            Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
                AppIcon(Glyph.Leaf,Modifier.size(28.dp));Text(item.str("name"),style=MaterialTheme.typography.titleLarge)
            }
            val price=item.str("displayPrice").ifBlank{item.str("unitPrice")}
            val displayUnit=item.str("displayUnit").ifBlank{item.str("baseUnit")}.removePrefix("元").trimStart('／','/',' ')
            Text(if(price.isBlank())"暂无适用参考价"else"${numberText(price)} 元 / $displayUnit",style=MaterialTheme.typography.titleMedium)
            if(item.str("status") in listOf("AGING","STALE"))Text(if(item.str("status")=="STALE")"过期参考，请以现场价格为准"else"行情较旧",style=MaterialTheme.typography.bodyMedium)
            item.str("specification").takeIf(String::isNotBlank)?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
            if(item.str("observedAt").isNotBlank())Text("行情日期 ${item.str("observedAt").take(10)} · ${item.str("sourceName")}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            item.str("sourceUrl").takeIf{it.startsWith("https://")}?.let{url->TextButton(onClick={runCatching{uriHandler.openUri(url)}}){Text("查看行情来源")}}
            item.str("qualityNote").takeIf(String::isNotBlank)?.let{Text(it,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
            item.str("seasonalityNote").takeIf(String::isNotBlank)?.let{Text("季节参考：$it",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
        }}
        ActionButton("刷新已同步行情",{refresh++},primary=false,icon=Glyph.Refresh,enabled=!loading)
    }
}

@Composable fun ProfileTemplatePicker(vm:FoodViewModel,onCopied:()->Unit){
    var templates by remember{mutableStateOf(emptyList<JSONObject>())}
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var refresh by remember{mutableIntStateOf(0)}
    var operationKeys by rememberSaveable{mutableStateOf("{}")}
    LaunchedEffect(refresh){try{loading=true;templates=LocalApi.objectRequest("GET","/catalog/templates").list("profiles");error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{loading=false}}
    SoftSurface(Modifier.fillMaxWidth()){
        Text("从示例开始",style=MaterialTheme.typography.titleLarge)
        Text("这些是可编辑的示例。复制到人员档案后，请核对实际口味、过敏与禁食。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        error?.let{Notice(it){refresh++}}
        if(loading)BusyState()
        templates.forEach{template->
            HorizontalDivider(color=FoodColors.Line)
            Text(template.str("title"),style=MaterialTheme.typography.titleMedium)
            Text(template.str("description"),style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            ActionButton("复制这份示例",{
                val id=template.str("id")
                val keys=JSONObject(operationKeys)
                val key=keys.str(id).ifBlank{UUID.randomUUID().toString().also{keys.put(id,it);operationKeys=keys.toString()}}
                vm.action("示例已复制，可在人员档案中编辑",onSuccess={onCopied()}){
                    LocalApi.objectRequest("POST","/catalog/profile-templates/$id/copy",JSONObject().put("operationKey",key))
                }
            },primary=false,busy=vm.state.submitting)
        }
    }
}
