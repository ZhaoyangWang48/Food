package com.yanxu.android.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.yanxu.android.BuildConfig
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import com.yanxu.android.ui.catalog.MarketPreferencesCard
import com.yanxu.android.ui.meal.marketChannels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONArray

/** The root lists destinations; forms and diagnostic output live on their own pages. */
@Composable fun SettingsScreen(vm:FoodViewModel,accountName:String="本地账号",onLogout:()->Unit={},onExpired:()->Unit={},onNavigate:(String)->Unit={},onMarket:()->Unit={}){
    val sections = listOf("常用资料", "管理", "设置", "账号")
    var section by rememberSaveable { mutableStateOf("常用资料") }
    FarmPage(header = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            sections.forEach { label ->
                FarmChoice(if (label == "常用资料") "资料" else label, label == section, { section = label }, Modifier.weight(1f))
            }
        }
    }) {
        if (section == "账号") SettingsGroup("账号") {
            FarmRow("当前账号：$accountName", Glyph.People, onExpired, "会话无效时重新验证")
            HorizontalDivider(color=FarmColors.Border)
            FarmRow("退出登录", Glyph.Info, onLogout, "清除本机登录状态")
        }
        if (section == "常用资料") SettingsGroup("常用资料") {
            FarmRow("人员档案", Glyph.People, { onNavigate("profiles") })
            HorizontalDivider(color=FarmColors.Border)
            FarmRow("我的厨房", Glyph.Kitchen, { onNavigate("kitchen") })
            HorizontalDivider(color=FarmColors.Border)
            FarmRow("食材库存", Glyph.Box, { onNavigate("inventory") })
        }
        if (section == "管理") SettingsGroup("管理") {
            FarmRow("菜谱管理", Glyph.Book, { onNavigate("recipes") })
            HorizontalDivider(color=FarmColors.Border)
            FarmRow("标准食材", Glyph.Leaf, { onNavigate("ingredients") })
            HorizontalDivider(color=FarmColors.Border)
            FarmRow("食材行情", Glyph.Basket, onMarket)
        }
        if (section == "设置") SettingsGroup("设置") {
            FarmRow("用餐偏好", Glyph.Home, { onNavigate("preferences") })
            HorizontalDivider(color=FarmColors.Border)
            FarmRow("交互设置", Glyph.Settings, { onNavigate("interactionSettings") })
            HorizontalDivider(color=FarmColors.Border)
            FarmRow("帮助与连接", Glyph.Info, { onNavigate("support") })
        }
    }
}
@Composable private fun SettingsGroup(title:String,content:@Composable ColumnScope.()->Unit){
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title,Modifier.padding(start=6.dp),style=MaterialTheme.typography.labelLarge,color=FarmColors.Quiet)
        FarmPanel(Modifier.fillMaxWidth(),padding=4.dp,content=content)
    }
}
@Composable private fun SettingRow(title:String,icon:Glyph,subtitle:String?=null,onClick:()->Unit){
    FarmRow(title, icon, onClick, subtitle)
}
@Composable fun SettingsDetailScreen(page:String,vm:FoodViewModel,onNavigate:(String)->Unit={}){
    when(page){
        "support"->FarmPage {
            FarmRow("连接与版本",Glyph.Refresh,{onNavigate("connectionSettings")},"宴序 ${BuildConfig.VERSION_NAME}")
            FarmRow("AI 助手用量",Glyph.Chef,{onNavigate("aiUsage")})
            FarmRow("使用帮助与隐私",Glyph.Info,{onNavigate("help")})
            FarmRow("图片素材来源",Glyph.Camera,{onNavigate("photoCredits")})
        }
        "preferences"->FarmPage{MarketPreferencesCard()}
        "interactionSettings"->FarmPage{
            SettingsGroup("操作反馈"){
                PreferenceSwitch("减少动态效果",if(vm.reduceMotion)"已开启"else"跟随系统",vm.reduceMotion){vm.preferences(reduce=it)}
                HorizontalDivider(color=FarmColors.Border)
                PreferenceSwitch("触感反馈",if(vm.haptics)"已开启，尊重系统设置"else"已关闭",vm.haptics){vm.preferences(touch=it)}
            }
            SettingsGroup("做饭提醒"){
                PreferenceSwitch("朗读做饭步骤","朗读当前、下一步及到时检查；退出做饭空间即停止。",vm.speech){vm.preferences(readSteps=it)}
            }
            Text("到时请检查食物并完成步骤。朗读使用系统中文语音，提醒适用于做饭页处于前台时。",style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
        }
        "aiUsage"->AiUsageSettings()
        "connectionSettings"->ConnectionSettings(vm)
        "photoCredits"->PhotoCredits()
        else->FarmPage {
            HelpTopic("如何安排一顿聚餐", Glyph.Home,
                "确认人员与用餐安排，制定菜单，再按清单采购。采用排程后就可以开始做饭。")
            HelpTopic("人员与饮食限制", Glyph.People,
                "加入人员后可核对这餐的限制。修改人员或菜品时，界面会提示相关冲突并指出具体人员。")
            HelpTopic("照片与隐私", Glyph.Camera,
                "本餐照片由当前连接的服务存储。选择分析照片或生成 AI 建议时，服务会按当前配置处理你提交的内容。")
            HelpTopic("等待步骤与历史记录", Glyph.Clock,
                "重新打开时按服务端开始时间恢复进度。计时结束后检查实际状态，再标记完成。历史聚餐保留该餐采用的菜谱版本。")
        }
    }
}
@Composable private fun HelpTopic(title: String, glyph: Glyph, explanation: String) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    FarmExpandable(title, glyph, expanded, { expanded = !expanded }) {
        Text(explanation, style = MaterialTheme.typography.bodyMedium)
    }
}
@Composable private fun PreferenceSwitch(title:String,summary:String,value:Boolean,onChange:(Boolean)->Unit){
    Row(Modifier.fillMaxWidth().padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){Text(title,style=MaterialTheme.typography.labelLarge);Text(summary,style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)}
        Switch(value,onChange,Modifier.semantics{contentDescription=title})
    }
}
@Composable private fun ConnectionSettings(vm: FoodViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = ApiEndpoint.restBaseUrl
    var address by rememberSaveable { mutableStateOf(current) }
    var connection by rememberSaveable { mutableStateOf("尚未检测") }
    var busy by remember { mutableStateOf(false) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by rememberSaveable { mutableStateOf<String?>(null) }
    val dirty = address.trim() != current
    val markDirty = LocalEditorDirty.current
    val registerSave = LocalEditorSave.current

    fun prepareSave() {
        error = null
        try {
            val normalized = ApiEndpoint.normalize(address)
            if (normalized == current) {
                address = current
                connection = "地址未改变"
            } else if (vm.state.submitting) {
                error = "当前操作完成后可以切换连接。"
            } else confirm = normalized
        } catch (e: IllegalArgumentException) {
            error = e.message ?: "服务器地址无效"
        }
    }
    val latestSave by rememberUpdatedState(newValue = { prepareSave() })
    LaunchedEffect(dirty) { markDirty(dirty) }
    DisposableEffect(dirty, busy) {
        if (dirty && !busy) registerSave { latestSave() }
        onDispose { if (dirty && !busy) registerSave(null) }
    }

    FarmPage(footer = {
        FarmButton("保存并退出", ::prepareSave, enabled = dirty && !busy)
    }) {
        FarmPanel(Modifier.fillMaxWidth()) {
            Text("当前连接", style = MaterialTheme.typography.titleMedium)
            Text(current, color = FarmColors.Quiet)
            Text("宴序 ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        }
        OutlinedTextField(
            value = address,
            onValueChange = { address = it; connection = "尚未检测"; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("服务器地址") },
            singleLine = true,
        )
        Text(connection, color = FarmColors.Quiet)
        FarmButton("检测填写的地址", {
            val submitted = address
            busy = true
            error = null
            scope.launch {
                try {
                    LocalApi.checkConnection(submitted)
                    if (address == submitted) connection = "连接正常"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (address == submitted) {
                        connection = "连接失败"
                        error = when (e) {
                            is java.net.UnknownHostException -> "无法找到服务器，请检查地址和网络。"
                            is java.net.ConnectException -> "无法连接服务器，请检查地址、服务和防火墙。"
                            is java.net.SocketTimeoutException -> "连接超时，请检查设备网络和防火墙。"
                            else -> e.message ?: "无法连接服务器，请检查地址和网络。"
                        }
                    }
                } finally {
                    busy = false
                }
            }
        }, primary = false, enabled = address.isNotBlank(), busy = busy, icon = Glyph.Refresh)
        error?.let { Notice(it) }
        Text("切换地址后重新打开应用。每个地址分别保留选中的聚餐、身份与待确认操作。", color = FarmColors.Quiet)
    }
    confirm?.let { normalized ->
        ConfirmDialog(
            "切换连接并退出？", "下次打开将连接到 $normalized", "保存并退出",
            onDismiss = { confirm = null },
            onConfirm = {
                if (ApiEndpoint.saveForNextLaunch(context, normalized)) {
                    markDirty(false)
                    (context as? android.app.Activity)?.finishAffinity()
                    android.os.Process.killProcess(android.os.Process.myPid())
                } else {
                    confirm = null
                    error = "无法保存服务器地址，请重试。"
                }
            },
        )
    }
}
@Composable private fun AiUsageSettings(){
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(true) }
    var provider by remember { mutableStateOf<JSONObject?>(null) }
    var usage by remember { mutableStateOf<JSONObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var explanation by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        busy=true
        try {
            provider=LocalApi.objectRequest("GET","/ai/provider-usage")
            usage=LocalApi.objectRequest("GET","/ai/usage")
            error=null
        } catch(e:CancellationException){throw e}
        catch(e:Exception){error=readableError(e)}
        finally {busy=false}
    }
    FarmPage {
        if(busy && usage==null) BusyState()
        error?.let { Notice(it) { refresh++ } }
        usage?.let { u ->
            FarmPanel(Modifier.fillMaxWidth()) {
                Text("累计使用",style=MaterialTheme.typography.titleLarge)
                Text("${u.optInt("recordedRequests")} 次请求",style=MaterialTheme.typography.headlineMedium)
                Text("已知参考费用 ${u.str("estimatedKnownCostCny").ifBlank{"未知"}} 元",style=MaterialTheme.typography.bodyLarge)
                if(u.optInt("unmeteredRequests")>0)Text("${u.optInt("unmeteredRequests")} 次未计量，费用尚不完整",color=FarmColors.Quiet)
            }
        }
        provider?.let { u ->
            Text("今日使用",style=MaterialTheme.typography.titleLarge)
            Text("${u.optInt("attempts")} 次 · 剩余 ${u.optInt("remainingAttempts")} 次",style=MaterialTheme.typography.bodyLarge)
        }
        FarmExpandable("费用与统计说明",Glyph.Info,explanation,{explanation=!explanation}) {
            Text("普通选项与规则建议无需模型；主动请求 AI 时才记录。参考费用不等于供应商账单。")
            provider?.let { u ->
                Text("${u.str("day")} · 输入 ${u.optLong("promptTokens")} / 输出 ${u.optLong("completionTokens")} token")
                if(u.optInt("unknownTokenAttempts")>0)Text("${u.optInt("unknownTokenAttempts")} 次未返回完整用量")
                if(u.str("note").isNotBlank())Text(u.str("note"),color=FarmColors.Quiet)
            }
        }
        FarmButton("刷新用量",{refresh++},primary=false,enabled=!busy,icon=Glyph.Refresh)
    }
}
@Composable private fun PhotoCredits(){
    val context=LocalContext.current;val uri=LocalUriHandler.current
    val rows=remember{runCatching{context.assets.open("recipe_photos/credits.json").bufferedReader().use{JSONArray(it.readText()).objects()}}.getOrDefault(emptyList())}
    FarmPage {
        Text("菜品图片用于展示摆盘，食材与做法以菜谱详情为准。",color=FarmColors.Quiet,style=MaterialTheme.typography.bodyMedium)
        if(rows.isEmpty())Text("本期插画随应用提供；更多菜品素材正在整理。")
        rows.forEach{row->FarmPanel(Modifier.fillMaxWidth(),padding=16.dp){
            Text(row.str("recipeName"),style=MaterialTheme.typography.titleMedium);Text("${row.str("author")} · ${row.str("license")}",style=MaterialTheme.typography.bodySmall)
            if(row.str("sampleNote").isNotBlank())Text(row.str("sampleNote"),style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
            Row{TextButton(onClick={uri.openUri(row.str("sourceUrl"))}){Text("原始来源")};if(row.str("licenseUrl").isNotBlank())TextButton(onClick={uri.openUri(row.str("licenseUrl"))}){Text("许可说明")}}
        }}
    }
}
