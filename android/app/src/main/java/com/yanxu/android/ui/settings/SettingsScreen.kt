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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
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
    var accountOptions by rememberSaveable { mutableStateOf(false) }
    val itemTitle = MaterialTheme.typography.headlineSmall
    val sectionTitle = MaterialTheme.typography.headlineMedium
    FarmPage {
        FarmPanel(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PixelAsset("avatar.adult.neutral", "", Modifier.size(50.dp), fallback = { AppIcon(Glyph.Person) })
                Column(Modifier.weight(1f)) {
                    Text("个人工作区", style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
                    Text(accountName, style = sectionTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                TextButton(onClick = { accountOptions = true }) { Text("账号", style = itemTitle) }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("厨房与资料", style = sectionTitle)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmShortcut("人员档案", Glyph.People, { onNavigate("profiles") }, Modifier.weight(1f), titleStyle = itemTitle)
                FarmShortcut("我的厨房", Glyph.Kitchen, { onNavigate("kitchen") }, Modifier.weight(1f), titleStyle = itemTitle)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmShortcut("食材库存", Glyph.Box, { onNavigate("inventory") }, Modifier.weight(1f), titleStyle = itemTitle)
                FarmShortcut("菜谱管理", Glyph.Book, { onNavigate("recipes") }, Modifier.weight(1f), titleStyle = itemTitle)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmShortcut("标准食材", Glyph.Leaf, { onNavigate("ingredients") }, Modifier.weight(1f), titleStyle = itemTitle)
                FarmShortcut("食材行情", Glyph.Basket, onMarket, Modifier.weight(1f), titleStyle = itemTitle)
            }
        }
        SettingsGroup("应用设置", titleStyle = sectionTitle) {
            FarmRow("用餐偏好", Glyph.Home, { onNavigate("preferences") }, titleStyle = itemTitle)
            HorizontalDivider(thickness = .5.dp, color = FarmColors.Border)
            FarmRow("交互与朗读", Glyph.Settings, { onNavigate("interactionSettings") }, titleStyle = itemTitle)
            HorizontalDivider(thickness = .5.dp, color = FarmColors.Border)
            FarmRow("帮助与连接", Glyph.Info, { onNavigate("support") }, titleStyle = itemTitle)
        }
    }
    if (accountOptions) FarmOptionsDialog(accountName, { accountOptions = false }) {
        FarmRow("重新登录", Glyph.Person, { accountOptions = false; onExpired() })
        FarmRow("退出登录", Glyph.Info, { accountOptions = false; onLogout() })
    }
}
@Composable private fun SettingsGroup(title: String, titleStyle: TextStyle = MaterialTheme.typography.labelLarge,
    content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
        Text(title, Modifier.padding(start = 6.dp), style = titleStyle, color = FarmColors.Quiet)
        FarmPanel(Modifier.fillMaxWidth(),padding=4.dp,content=content)
    }
}
@Composable fun SettingsDetailScreen(page:String,vm:FoodViewModel,onNavigate:(String)->Unit={}){
    when(page){
        "support"->FarmPage {
            FarmRow("连接与版本",Glyph.Refresh,{onNavigate("connectionSettings")},"宴序 ${BuildConfig.VERSION_NAME}")
            FarmRow("识图与建议用量",Glyph.Chef,{onNavigate("aiUsage")})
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
                PreferenceSwitch("朗读做饭步骤","用系统语音朗读步骤和到时提醒",vm.speech){vm.preferences(readSteps=it)}
            }
        }
        "aiUsage"->AiUsageSettings()
        "connectionSettings"->ConnectionSettings(vm)
        "photoCredits"->PhotoCredits()
        else->FarmPage {
            HelpTopic("如何安排一顿聚餐", Glyph.Home,
                "确认人员与用餐安排，制定菜单，再按清单采购。采用排程后就可以开始做饭")
            HelpTopic("人员与饮食限制", Glyph.People,
                "加入人员后可核对这餐的限制。修改人员或菜品时，界面会提示相关冲突并指出具体人员")
            HelpTopic("照片与隐私", Glyph.Camera,
                "本餐照片由当前连接的服务存储。选择分析照片或生成 AI 建议时，服务会按当前配置处理你提交的内容")
            HelpTopic("等待步骤与历史记录", Glyph.Clock,
                "重新打开时按上次的开始时间恢复进度。计时结束后检查实际情况，再标记完成。历史聚餐保留当时的菜谱")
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
                error = "当前操作完成后可以切换连接"
            } else confirm = normalized
        } catch (e: IllegalArgumentException) {
            error = userMessage(e.message, "服务器地址无效")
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
                            is java.net.UnknownHostException -> "无法找到服务器，请检查地址和网络"
                            is java.net.ConnectException -> "无法连接服务器，请检查地址、服务和防火墙"
                            is java.net.SocketTimeoutException -> "连接超时，请检查设备网络和防火墙"
                            else -> userMessage(e.message, "无法连接服务器，请检查地址和网络")
                        }
                    }
                } finally {
                    busy = false
                }
            }
        }, primary = false, enabled = address.isNotBlank(), busy = busy, icon = Glyph.Refresh)
        error?.let { Notice(it) }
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
                    error = "无法保存服务器地址，请重试"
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
                Text("${u.optInt("recordedRequests")} 次",style=MaterialTheme.typography.displaySmall)
                val fee = u.str("estimatedKnownCostCny")
                Text(if (fee.isBlank()) "暂无法估算费用" else "参考费用 ¥$fee", style = MaterialTheme.typography.bodyLarge)
            }
        }
        val today = usage?.optJSONObject("today")
        (today ?: provider)?.let { u ->
            Text("今日使用",style=MaterialTheme.typography.titleLarge)
            Text("${u.optInt("recordedRequests", u.optInt("attempts"))} 次",style=MaterialTheme.typography.bodyLarge)
        }
        FarmExpandable("查看用量详情",Glyph.Info,explanation,{explanation=!explanation}) {
            Text("费用仅供参考", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
            provider?.let { Text("今日文字建议还可使用 ${it.optInt("remainingAttempts")} 次") }
            (today ?: provider)?.let { u ->
                Text("${u.str("day")} · 输入 ${u.optLong("promptTokens")} / 输出 ${u.optLong("completionTokens")} token")
                val unknown = u.optInt("unmeteredRequests", u.optInt("unknownTokenAttempts"))
                if(unknown>0)Text("${unknown} 次未返回完整用量")
            }
        }
        FarmButton("刷新用量",{refresh++},primary=false,enabled=!busy,icon=Glyph.Refresh)
    }
}
@Composable private fun PhotoCredits(){
    val context=LocalContext.current;val uri=LocalUriHandler.current
    val rows=remember{runCatching{context.assets.open("recipe_photos/credits.json").bufferedReader().use{JSONArray(it.readText()).objects()}}.getOrDefault(emptyList())}
    FarmPage {
        Text("菜品图片用于展示摆盘，食材与做法以菜谱详情为准",color=FarmColors.Quiet,style=MaterialTheme.typography.bodyMedium)
        if(rows.isEmpty())Text("本期插画随应用提供；更多菜品素材正在整理")
        rows.forEach{row->FarmPanel(Modifier.fillMaxWidth(),padding=16.dp){
            Text(row.str("recipeName"),style=MaterialTheme.typography.titleMedium);Text("${row.str("author")} · ${row.str("license")}",style=MaterialTheme.typography.bodySmall)
            if(row.str("sampleNote").isNotBlank())Text(row.str("sampleNote"),style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
            Row{TextButton(onClick={uri.openUri(row.str("sourceUrl"))}){Text("原始来源")};if(row.str("licenseUrl").isNotBlank())TextButton(onClick={uri.openUri(row.str("licenseUrl"))}){Text("许可说明")}}
        }}
    }
}
