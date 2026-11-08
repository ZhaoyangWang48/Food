package com.yanxu.android.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.yanxu.android.BuildConfig
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import com.yanxu.android.ui.catalog.MarketPreferencesCard
import com.yanxu.android.ui.meal.marketChannels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONArray

/** The root lists destinations; forms and diagnostic output live on their own pages. */
@Composable fun SettingsScreen(vm:FoodViewModel,onNavigate:(String)->Unit={},onMarket:()->Unit){
    var defaults by remember{mutableStateOf<JSONObject?>(null)}
    var loadError by remember{mutableStateOf(false)}
    var refresh by remember{mutableIntStateOf(0)}
    LaunchedEffect(refresh){try{defaults=LocalApi.objectRequest("GET","/preferences");loadError=false}catch(e:CancellationException){throw e}catch(_:Exception){loadError=true}}
    PageColumn(spacing=20.dp){
        Text("我的",style=MaterialTheme.typography.headlineSmall,modifier=Modifier.padding(top=20.dp))
        SettingsGroup("用餐设置"){
            SettingRow("地区与用餐默认值",Glyph.Home,defaults?.let{"${it.str("regionName")} · ${marketChannels.find{c->c.first==it.str("channel")}?.second.orEmpty()}"}?:if(loadError)"暂未读取，点此重试或设置"else"地区、渠道与常用场合"){onNavigate("preferences")}
            HorizontalDivider(color=FoodColors.Line)
            SettingRow("交互偏好",Glyph.Settings,"动效、触感与步骤朗读"){onNavigate("interactionSettings")}
        }
        SettingsGroup("助手与数据"){
            SettingRow("AI 助手用量",Glyph.Chef,"仅在主动请求时调用"){onNavigate("aiUsage")}
            HorizontalDivider(color=FoodColors.Line)
            SettingRow("食材行情",Glyph.Leaf,"查看参考价与来源",onMarket)
        }
        SettingsGroup("帮助与关于"){
            SettingRow("使用帮助与隐私",Glyph.Info){onNavigate("help")}
            HorizontalDivider(color=FoodColors.Line)
            SettingRow("图片素材来源",Glyph.Camera){onNavigate("photoCredits")}
            HorizontalDivider(color=FoodColors.Line)
            SettingRow("连接与版本",Glyph.Refresh,"宴序 ${BuildConfig.VERSION_NAME}"){onNavigate("connectionSettings")}
        }
    }
}
@Composable private fun SettingsGroup(title:String,content:@Composable ColumnScope.()->Unit){
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title,Modifier.padding(start=6.dp),style=MaterialTheme.typography.labelLarge,color=FoodColors.Secondary)
        SoftSurface(Modifier.fillMaxWidth(),padding=8.dp,spacing=0.dp,content=content)
    }
}
@Composable private fun SettingRow(title:String,icon:Glyph,subtitle:String?=null,onClick:()->Unit){
    Row(Modifier.fillMaxWidth().heightIn(min=64.dp).clickable(role=Role.Button,onClick=onClick).padding(horizontal=10.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)){
        AppIcon(icon,Modifier.size(24.dp))
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){Text(title,style=MaterialTheme.typography.titleMedium);if(!subtitle.isNullOrBlank())Text(subtitle,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)}
        AppIcon(Glyph.Next,Modifier.size(18.dp))
    }
}
@Composable fun SettingsDetailScreen(page:String,vm:FoodViewModel){
    when(page){
        "preferences"->PageColumn{MarketPreferencesCard()}
        "interactionSettings"->PageColumn{
            SettingsGroup("操作反馈"){
                PreferenceSwitch("减少动态效果",if(vm.reduceMotion)"已开启"else"跟随系统",vm.reduceMotion){vm.preferences(reduce=it)}
                HorizontalDivider(color=FoodColors.Line)
                PreferenceSwitch("触感反馈",if(vm.haptics)"已开启，尊重系统设置"else"已关闭",vm.haptics){vm.preferences(touch=it)}
            }
            SettingsGroup("做饭提醒"){
                PreferenceSwitch("朗读做饭步骤","朗读当前、下一步及到时检查；退出做饭空间即停止。",vm.speech){vm.preferences(readSteps=it)}
            }
            Text("到时请检查食物并完成步骤。系统中文语音未安装时会提示；锁屏或进程结束后的精确提醒尚未提供。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        }
        "aiUsage"->AiUsageSettings()
        "connectionSettings"->ConnectionSettings(vm)
        "photoCredits"->PhotoCredits()
        else->PageColumn{
            SettingsGroup("使用流程"){
                Text("安排人员 → 选场合与风格 → 定菜单 → 按条采购 → 采用排程 → 做饭。",Modifier.padding(12.dp))
                Text("后续步骤沿用已确认条件；想修改时主动返回对应步骤。人员加入后自动检查限制；发现冲突时会指出具体人员与菜品。",Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium)
            }
            SettingsGroup("记录与隐私"){
                Text("照片经本地业务服务存储。仅主动选择照片分析时才调用模型；只有主动选择 AI 调整才发送菜单请求。",Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium)
                Text("营养与价格是依据已知资料的估算。未知项明确标记，不按零累计；菜品展示图片不等于本餐实拍。",Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium)
            }
            SettingsGroup("时间与历史"){
                Text("任务从服务端开始时间恢复。退出做饭空间保留进度，到时提示检查，不能仅凭倒计时认定做熟。已开始的任务和旧餐菜谱保留历史版本。",Modifier.padding(12.dp),style=MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
@Composable private fun PreferenceSwitch(title:String,summary:String,value:Boolean,onChange:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){Text(title,style=MaterialTheme.typography.titleMedium);Text(summary,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)}
        Switch(value,onChange,Modifier.semantics{contentDescription=title})
    }
}
@Composable private fun ConnectionSettings(vm:FoodViewModel){
    val context=LocalContext.current
    val scope=rememberCoroutineScope()
    var address by remember{mutableStateOf(ApiEndpoint.restBaseUrl)}
    var connection by remember{mutableStateOf("尚未检测")}
    var busy by remember{mutableStateOf(false)}
    var error by remember{mutableStateOf<String?>(null)}
    PageColumn{
        SoftSurface(Modifier.fillMaxWidth()){
            Text("宴序 ${BuildConfig.VERSION_NAME}",style=MaterialTheme.typography.titleLarge)
            Text("当前连接",style=MaterialTheme.typography.titleMedium)
            Text(ApiEndpoint.restBaseUrl,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            OutlinedTextField(value=address,onValueChange={address=it;connection="尚未检测";error=null},
                modifier=Modifier.fillMaxWidth(),label={Text("服务器地址")},singleLine=true,
                placeholder={Text("http://192.168.1.10:8087")})
            Text(connection,style=MaterialTheme.typography.bodyMedium)
            ActionButton("检测填写的地址",{if(!busy){busy=true;scope.launch{
                try{LocalApi.checkConnection(address);connection="连接正常";error=null}
                catch(e:CancellationException){throw e}
                catch(e:Exception){connection="连接失败";error=when(e){
                    is java.net.UnknownHostException->"无法找到服务器，请检查地址和网络。"
                    is java.net.ConnectException->"无法连接服务器，请检查地址、服务和防火墙。"
                    is java.net.SocketTimeoutException->"连接超时，请检查两台设备的网络和防火墙。"
                    is java.io.IOException->"连接中断，请检查服务、地址和网络后重试。"
                    else->e.message?:"无法连接服务器，请检查地址和网络。"
                }}finally{busy=false}
            }}},primary=false,busy=busy,icon=Glyph.Refresh)
            error?.let{Notice(it)}
            ActionButton("保存并退出",{
                try{
                    val normalized=ApiEndpoint.normalize(address)
                    if(normalized==ApiEndpoint.restBaseUrl){connection="地址未改变";error=null}
                    else if(vm.state.submitting){error="操作仍在进行，请等操作结束后再切换。"}
                    else if(!ApiEndpoint.saveForNextLaunch(context,normalized)){error="无法保存服务器地址，请重试。"}
                    else {
                        (context as? android.app.Activity)?.finishAffinity()
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                }catch(e:Exception){error=e.message?:"服务器地址无效"}
            },enabled=!busy)
            Text("保存后应用会退出，请重新打开。不同地址分别保留餐次、身份和待确认操作；切回原地址可继续恢复。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
            Text("局域网演示请填写电脑 A 显示的地址。地址变化后可在此重新设置。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
        }
    }
}
@Composable private fun AiUsageSettings(){
    val scope=rememberCoroutineScope();var busy by remember{mutableStateOf(false)};var provider by remember{mutableStateOf<JSONObject?>(null)};var usage by remember{mutableStateOf<JSONObject?>(null)};var error by remember{mutableStateOf<String?>(null)}
    PageColumn{
        SoftSurface(Modifier.fillMaxWidth()){
            Text("按实际请求记录",style=MaterialTheme.typography.titleLarge)
            Text("普通选项与规则建议无需模型；点击 AI 调整才发起请求。这里的参考费用不等于供应商账单。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            ActionButton("查看参考用量",{if(!busy){busy=true;scope.launch{try{provider=LocalApi.objectRequest("GET","/ai/provider-usage");usage=LocalApi.objectRequest("GET","/ai/usage");error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{busy=false}}}},primary=false,busy=busy)
            error?.let{Notice(it)}
        }
        provider?.let{u->SoftSurface(Modifier.fillMaxWidth()){
            Text("今日 ${u.optInt("attempts")} 次 · 剩余 ${u.optInt("remainingAttempts")} 次",style=MaterialTheme.typography.titleMedium)
            Text("${u.str("day")} · 输入 ${u.optLong("promptTokens")} / 输出 ${u.optLong("completionTokens")} token")
            if(u.optInt("unknownTokenAttempts")>0)Text("${u.optInt("unknownTokenAttempts")} 次未返回完整用量")
            Text(u.str("note"),color=FoodColors.Secondary,style=MaterialTheme.typography.bodySmall)
        }}
        usage?.let{u->SoftSurface(Modifier.fillMaxWidth()){
            Text("累计已记录 ${u.optInt("recordedRequests")} 次",style=MaterialTheme.typography.titleMedium)
            Text("已知费用估算 ${u.str("estimatedKnownCostCny").ifBlank{"未知"}} 元")
            if(u.optInt("unmeteredRequests")>0)Text("${u.optInt("unmeteredRequests")} 次缺少用量记录")
        }}
    }
}
@Composable private fun PhotoCredits(){
    val context=LocalContext.current;val uri=LocalUriHandler.current
    val rows=remember{runCatching{context.assets.open("recipe_photos/credits.json").bufferedReader().use{JSONArray(it.readText()).objects()}}.getOrDefault(emptyList())}
    PageColumn{
        Text("菜品图片用于展示摆盘，食材与做法以菜谱详情为准。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
        if(rows.isEmpty())Text("本期插画随应用提供；更多菜品素材正在整理。")
        rows.forEach{row->SoftSurface(Modifier.fillMaxWidth(),padding=16.dp){
            Text(row.str("recipeName"),style=MaterialTheme.typography.titleMedium);Text("${row.str("author")} · ${row.str("license")}",style=MaterialTheme.typography.bodySmall)
            if(row.str("sampleNote").isNotBlank())Text(row.str("sampleNote"),style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
            Row{TextButton(onClick={uri.openUri(row.str("sourceUrl"))}){Text("原始来源")};if(row.str("licenseUrl").isNotBlank())TextButton(onClick={uri.openUri(row.str("licenseUrl"))}){Text("许可说明")}}
        }}
    }
}
