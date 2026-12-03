package com.yanxu.android.ui.catalog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import com.yanxu.android.ui.meal.marketChannels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

val marketRegions=listOf("110000" to "北京","120000" to "天津","310000" to "上海","500000" to "重庆","440100" to "广州","440300" to "深圳","320500" to "苏州","370200" to "青岛","330100" to "杭州","320100" to "南京","420100" to "武汉","510100" to "成都","610100" to "西安","430100" to "长沙","410100" to "郑州","340100" to "合肥","370100" to "济南","130100" to "石家庄","140100" to "太原","210100" to "沈阳","220100" to "长春","230100" to "哈尔滨","350100" to "福州","350200" to "厦门","360100" to "南昌","450100" to "南宁","460100" to "海口","520100" to "贵阳","530100" to "昆明","620100" to "兰州","630100" to "西宁","640100" to "银川","650100" to "乌鲁木齐","150100" to "呼和浩特","540100" to "拉萨")

@Composable
fun MarketPreferencesCard() {
    val scope = rememberCoroutineScope()
    var originalJson by rememberSaveable { mutableStateOf<String?>(null) }
    var region by rememberSaveable { mutableStateOf("110000") }
    var channel by rememberSaveable { mutableStateOf("FARMERS_RETAIL") }
    var occasion by rememberSaveable { mutableStateOf("家常便饭") }
    var modified by rememberSaveable { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf(false) }
    val enabled = !loading && !saving

    fun setFrom(preferences: JSONObject) {
        originalJson = preferences.toString()
        region = preferences.str("regionCode")
        channel = preferences.str("channel")
        occasion = preferences.str("defaultOccasion")
    }

    fun save() {
        if (!enabled || !modified) return
        saving = true
        error = null
        scope.launch {
            try {
                val old = JSONObject(requireNotNull(originalJson))
                require(occasion.isNotBlank()) { "请填写常用场合" }
                val next = LocalApi.objectRequest("PUT", "/preferences", JSONObject()
                    .put("regionCode", region).put("regionName", marketRegions.firstOrNull { it.first == region }?.second ?: region)
                    .put("channel", channel).put("defaultOccasion", occasion.trim())
                    .put("freshDays", old.optInt("freshDays", 7)).put("staleDays", old.optInt("staleDays", 14))
                    .put("expectedVersion", old.getLong("version")))
                setFrom(next)
                modified = false
                saved = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = readableError(e)
            } finally {
                saving = false
            }
        }
    }

    CatalogEditorState(modified, ::save)
    LaunchedEffect(refresh) {
        loading = true
        error = null
        try {
            val preferences = LocalApi.objectRequest("GET", "/preferences")
            if (!modified || originalJson == null) setFrom(preferences)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        } finally {
            loading = false
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        error?.let { Notice(it) { refresh++ } }
        if (loading) BusyState()
        if (originalJson != null) {
            Text("默认场合", style = MaterialTheme.typography.titleLarge)
            InputField("常用场合", occasion, { occasion = it; modified = true; saved = false }, enabled = enabled)
            HorizontalDivider(color = FarmColors.Border)
            if (enabled) {
                ChoiceField("默认地区", region, marketRegions) { region = it; modified = true; saved = false }
                ChoiceField("默认购买渠道", channel, marketChannels) { channel = it; modified = true; saved = false }
            } else {
                Text("默认地区 · ${marketRegions.firstOrNull { it.first == region }?.second ?: region}")
                Text("默认购买渠道 · ${marketChannels.firstOrNull { it.first == channel }?.second ?: channel}")
            }
            Text("默认值用于新建聚餐，每餐可单独设置", color = FarmColors.Quiet)
            FarmButton(if (saved) "默认值已保存" else "保存默认值", ::save, enabled = modified && !loading, busy = saving)
        }
    }
}

@Composable
fun MarketPricesScreen(vm: FoodViewModel) {
    var data by remember { mutableStateOf<JSONObject?>(null) }
    var region by rememberSaveable { mutableStateOf("") }
    var channel by rememberSaveable { mutableStateOf("") }
    var search by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable(region, channel) { mutableStateOf<Long?>(null) }
    var coverageOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val matchingPrices = remember(data, search) {
        val query = search.trim()
        data?.list("items").orEmpty().filter { it.str("name").contains(query, ignoreCase = true) }
    }

    LaunchedEffect(region, channel, refresh) {
        loading = true
        error = null
        try {
            if (region.isBlank() || channel.isBlank()) {
                val preferences = LocalApi.objectRequest("GET", "/preferences")
                if (region.isBlank()) region = preferences.str("regionCode")
                if (channel.isBlank()) channel = preferences.str("channel")
            } else {
                data = LocalApi.objectRequest("GET", "/market/prices?regionCode=$region&channel=$channel")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        } finally {
            loading = false
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MarketFilter("地区", region, marketRegions, Modifier.weight(1f)) { selected ->
                    if (region != selected) {
                        data = null
                        region = selected
                        listState.requestScrollToItem(0)
                    }
                }
                MarketFilter("渠道", channel, marketChannels, Modifier.weight(1f)) { selected ->
                    if (channel != selected) {
                        data = null
                        channel = selected
                        listState.requestScrollToItem(0)
                    }
                }
            }
            CatalogSearchField("搜索食材", search, { value ->
                search = value
                listState.requestScrollToItem(0)
            })
        }
        LazyColumn(
            Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth(),
            state = listState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            error?.let { message -> item("error") { Notice(message) { refresh++ } } }
            if (loading) item("loading") { BusyState() }
            item("coverage") {
                val coverage = data?.optJSONObject("coverage")
                val run = data?.optJSONObject("latestRun")
                FarmExpandable("覆盖与更新时间", Glyph.Info, coverageOpen, { coverageOpen = !coverageOpen },
                    coverage?.let { "${it.optInt("priced")} / ${it.optInt("total")} 项有参考价 · ${it.optInt("missing")} 项待补充" },
                ) {
                    Text("行情按周更新，价格日期以来源发布为准", color = FarmColors.Quiet)
                    if (run != null) {
                        val time = displayTime(run.str("completedAt").ifBlank { run.str("startedAt") })
                        Text("最近更新 · $time · ${refreshStatus(run.str("status"))}", color = FarmColors.Quiet)
                    }
                    FarmButton("刷新已同步行情", { refresh++ }, primary = false, icon = Glyph.Refresh, enabled = !loading)
                }
            }
            if (!loading && data != null && matchingPrices.isEmpty()) {
                item("empty") { Text("暂无匹配食材", color = FarmColors.Quiet) }
            }
            items(matchingPrices, key = { it.getLong("ingredientId") }) { price ->
                val id = price.getLong("ingredientId")
                MarketPriceRow(price, expanded == id) { expanded = if (expanded == id) null else id }
            }
        }
    }
}

@Composable
internal fun CatalogSearchField(label: String, query: String, onQuery: (String) -> Unit) {
    val focusManager = LocalFocusManager.current
    OutlinedTextField(
        query, onQuery, Modifier.fillMaxWidth().semantics { contentDescription = label },
        singleLine = true,
        placeholder = { Text(label) },
        leadingIcon = { AppIcon(Glyph.Search, Modifier.size(20.dp), FarmColors.Quiet) },
        trailingIcon = if (query.isEmpty()) null else {
            { IconAction(Glyph.Close, "清空搜索", { onQuery("") }) }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, hintLocales = LocaleList("zh-CN")),
        keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        shape = RoundedCornerShape(8.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = FarmColors.Surface, unfocusedContainerColor = FarmColors.Surface,
            focusedBorderColor = FarmColors.Olive, unfocusedBorderColor = FarmColors.Border,
        ),
    )
}

@Composable
private fun MarketFilter(
    label: String, value: String, options: List<Pair<String, String>>, modifier: Modifier, onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val current = options.firstOrNull { it.first == value }?.second ?: value.ifBlank { "请选择" }
    Box(modifier) {
        OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .semantics { stateDescription = if (open) "已展开" else "已收起" },
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, FarmColors.Border),
            colors = ButtonDefaults.outlinedButtonColors(containerColor = FarmColors.Surface, contentColor = FarmColors.Ink),
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = FarmColors.Quiet)
                Text(current, style = MaterialTheme.typography.bodyMedium)
            }
            AppIcon(Glyph.Next, Modifier.size(16.dp).rotate(if (open) -90f else 90f), FarmColors.Quiet)
        }
        DropdownMenu(
            expanded = open, onDismissRequest = { open = false },
            modifier = Modifier.heightIn(max = 320.dp), containerColor = FarmColors.Surface,
        ) {
            for ((key, title) in options) {
                DropdownMenuItem(
                    text = { Text(title) },
                    onClick = { open = false; onSelect(key) },
                    trailingIcon = if (key == value) { { AppIcon(Glyph.Check, Modifier.size(18.dp), FarmColors.Olive) } } else null,
                )
            }
        }
    }
}

@Composable
private fun MarketPriceRow(item: JSONObject, expanded: Boolean, toggle: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    val price = item.str("displayPrice").ifBlank { item.str("unitPrice") }
    val unit = item.str("displayUnit").ifBlank { item.str("baseUnit") }.removePrefix("元").trimStart('／', '/', ' ')
    val date = item.str("observedAt").take(10)
    val freshness = when (item.str("status")) {
        "BUDGET" -> "备餐估价"
        "AGING" -> "行情较旧"
        "STALE" -> "过期参考"
        "MISSING" -> if (price.isNotBlank()) "来源规格价" else "待补充"
        else -> null
    }
    val amount = if (price.isBlank()) "暂无参考价" else "${numberText(price)} 元 / $unit"
    FarmPanel(Modifier.fillMaxWidth(), padding = 8.dp) {
        FarmIngredientLine(item.str("name"), item.str("assetKey"), amount, freshness,
            Modifier.clickable(role = Role.Button, onClickLabel = "查看来源与规格", onClick = toggle)
                .semantics { stateDescription = if (expanded) "已展开" else "已收起" },
            action = { AppIcon(Glyph.Next, Modifier.size(24.dp).rotate(if (expanded) -90f else 90f), FarmColors.Quiet) })
        if (expanded) {
            listOf(
                "来源" to item.str("sourceName"),
                "规格" to item.str("specification"),
                "行情日期" to date,
                "同步时间" to item.str("fetchedAt").takeIf(String::isNotBlank)?.let(::displayTime).orEmpty(),
                "季节参考" to item.str("seasonalityNote"),
            ).filter { (_, value) -> value.isNotBlank() }.forEach { (label, value) ->
                Text("$label · $value", style = MaterialTheme.typography.bodyMedium)
            }
            item.str("qualityNote").takeIf(String::isNotBlank)?.let { Text(it, color = FarmColors.Quiet) }
            item.str("sourceUrl").takeIf { it.startsWith("https://") }?.let { url ->
                FarmRow("查看行情来源", Glyph.Next, { runCatching { uriHandler.openUri(url) } })
            }
        }
    }
}

private fun refreshStatus(value: String): String = when (value) {
    "SUCCEEDED" -> "更新完成"
    "PARTIAL" -> "部分更新"
    "FAILED" -> "更新失败"
    "RUNNING" -> "更新中"
    "INTERRUPTED" -> "上次更新中断"
    else -> "尚未更新"
}


@Composable fun ProfileTemplatePicker(vm:FoodViewModel,onCopied:()->Unit){
    var templates by remember{mutableStateOf(emptyList<JSONObject>())}
    var loading by remember{mutableStateOf(true)}
    var error by remember{mutableStateOf<String?>(null)}
    var refresh by remember{mutableIntStateOf(0)}
    var operationKeys by rememberSaveable{mutableStateOf("{}")}
    LaunchedEffect(refresh){try{loading=true;templates=LocalApi.objectRequest("GET","/catalog/templates").list("profiles");error=null}catch(e:CancellationException){throw e}catch(e:Exception){error=readableError(e)}finally{loading=false}}
    Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(16.dp)){
        Text("复制后可编辑，请核对实际禁食与偏好",style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
        error?.let{Notice(it){refresh++}}
        if(loading)BusyState()
        templates.forEach{template->
            HorizontalDivider(color=FarmColors.Border)
            Text(template.str("title"),style=MaterialTheme.typography.titleMedium)
            Text(template.str("description"),style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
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
