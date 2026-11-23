package com.yanxu.android.ui.catalog

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.util.UUID

@Composable
fun CatalogHome(navigate: (String) -> Unit) {
    FarmPage {
        FarmRow("人员档案", Glyph.People, { navigate("profiles") }, "常用人员与禁食")
        FarmRow("默认厨房", Glyph.Kitchen, { navigate("kitchen") }, "灶眼与可用厨具")
        FarmRow("菜谱", Glyph.Book, { navigate("recipes") }, "食材用量与制作步骤")
        FarmRow("食材行情", Glyph.Leaf, { navigate("market") }, "地区、渠道与季节参考")
        FarmRow("食材与库存", Glyph.Box, { navigate("stockLibrary") }, "标准食材与现有数量")
    }
}

@Composable
fun CatalogGroup(food: Boolean, includeRecipes: Boolean = true, navigate: (String) -> Unit) {
    FarmPage {
        if (food) {
            if (includeRecipes) FarmRow("菜谱", Glyph.Book, { navigate("recipes") })
            FarmRow("标准食材", Glyph.Leaf, { navigate("ingredients") })
            FarmRow("食材库存", Glyph.Box, { navigate("inventory") })
        } else {
            FarmRow("人员档案", Glyph.People, { navigate("profiles") })
            FarmRow("默认厨房", Glyph.Kitchen, { navigate("kitchen") })
        }
    }
}

@Composable
fun CatalogScreen(page: String, vm: FoodViewModel) {
    when (page) {
        "profiles" -> ProfileScreen(vm)
        "kitchen" -> KitchenCatalog(vm)
        "ingredients" -> IngredientCatalog(vm)
        "inventory" -> InventoryCatalog(vm)
    }
}

private data class DeviceField(val field: String, val label: String, val assetKey: String)
private val devices = listOf(
    DeviceField("stoveBurners", "灶眼", "kitchen.burner"),
    DeviceField("woks", "炒锅", "kitchen.wok"),
    DeviceField("steamers", "蒸锅", "kitchen.steamer"),
    DeviceField("riceCookers", "电饭煲", "kitchen.rice_cooker"),
    DeviceField("ovens", "烤箱", "kitchen.oven"),
)

@Composable
private fun KitchenCatalog(vm: FoodViewModel) {
    var refresh by remember { mutableIntStateOf(0) }
    val load = catalogLoad("/kitchens", refresh)
    var draftJson by rememberSaveable { mutableStateOf<String?>(null) }
    var advanced by rememberSaveable { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val current = load.rows?.firstOrNull()
    val data = draftJson?.let(::JSONObject) ?: current ?: JSONObject().put("name", "默认厨房")
        .put("stoveBurners", 2).put("woks", 1).put("steamers", 1).put("riceCookers", 1).put("ovens", 0)
    val ready = load.rows != null
    val canCreate = ready && current == null
    val dirty = draftJson != null

    fun update(key: String, value: Any) {
        val changed = JSONObject(data.toString()).put(key, value)
        if (current != null && changed.toString() == current.toString()) draftJson = null
        else draftJson = changed.toString()
    }

    fun save() {
        val original = draftJson ?: if (canCreate) data.toString() else return
        vm.action("厨房配置已保存", onSuccess = { draftJson = null; refresh++ }) {
            val body = JSONObject(original)
            require(body.str("name").isNotBlank()) { "请填写厨房名称" }
            devices.forEach { body.put(it.field, body.optInt(it.field)) }
            val id = body.optLong("id").takeIf { it > 0 }
            if (id == null) LocalApi.objectRequest("POST", "/kitchens", body)
            else LocalApi.objectRequest("PUT", "/kitchens/$id", body.put("expectedVersion", body.getLong("version")))
        }
    }

    CatalogEditorState(dirty, ::save)
    FarmPage(
        footer = if (ready) { { FarmButton("保存厨房", ::save, enabled = dirty || canCreate, busy = vm.state.submitting) } } else null,
    ) {
        load.error?.let { Notice(it) { refresh++ } }
        vm.state.error?.let { Notice(it) }
        vm.state.receipt?.let { Text(it, color = FarmColors.OliveDark) }
        if (load.loading && !ready) BusyState()
        if (ready || dirty) {
            Column(Modifier.fillMaxWidth()) {
                devices.forEachIndexed { index, device ->
                    if (index > 0) HorizontalDivider(color = FarmColors.Border)
                    val count = data.optInt(device.field)
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PixelAsset(device.assetKey, device.label, Modifier.size(48.dp), trimTransparent = true) { AppIcon(Glyph.Kitchen, Modifier.fillMaxSize(), FarmColors.Quiet) }
                        Text(device.label, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                        FarmStepper(device.label, count.toString(),
                            if (count > 0 && !vm.state.submitting) ({ update(device.field, count - 1) }) else null,
                            if (count < 8 && !vm.state.submitting) ({ update(device.field, count + 1) }) else null,
                        )
                    }
                }
            }
            FarmRow("厨房名称与备注", Glyph.Info, { advanced = true }, data.str("name"))
            if (advanced) FarmOptionsDialog("厨房名称与备注", { advanced = false }) {
                InputField("厨房名称", data.str("name"), { update("name", it) }, enabled = !vm.state.submitting)
                InputField("说明", data.str("notes"), { update("notes", it) }, multiline = true, enabled = !vm.state.submitting)
            }
            if (dirty && !vm.state.submitting) FarmRow("放弃未保存的修改", Glyph.Close, { discard = true })
        }
    }
    if (discard) ConfirmDialog("放弃本次编辑？", "已保存的厨房配置会保留。", "放弃修改",
        onDismiss = { discard = false }, onConfirm = { discard = false; draftJson = null; refresh++ })
}

@Composable
private fun IngredientCatalog(vm: FoodViewModel) {
    var refresh by remember { mutableIntStateOf(0) }
    val load = catalogLoad("/ingredients", refresh)
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var editor by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var discard by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf("") }
    var unit by rememberSaveable { mutableStateOf("") }
    var aliases by rememberSaveable { mutableStateOf("") }
    var more by rememberSaveable { mutableStateOf(false) }
    val dirty = editor && listOf(name, kind, unit, aliases).any(String::isNotEmpty)
    val categories = load.rows.orEmpty().map { it.str("category") }.filter(String::isNotBlank).distinct().sorted()
    val canSave = name.isNotBlank() && kind.isNotBlank() && unit.isNotBlank()

    fun closeEditor() {
        editor = false
        name = ""
        kind = ""
        unit = ""
        aliases = ""
    }

    fun save() {
        vm.action("标准食材已新增", onSuccess = { closeEditor(); refresh++ }) {
            require(canSave) { "请填写食材名称、分类和基础单位" }
            val names = aliases.split(',', '，', '、').map(String::trim).filter(String::isNotBlank)
            LocalApi.objectRequest("POST", "/ingredients", JSONObject().put("name", name.trim())
                .put("category", kind.trim()).put("baseUnit", unit.trim()).put("aliases", JSONArray(names)))
        }
    }

    CatalogEditorState(dirty, ::save)
    FarmPage(
        footer = {
            if (editor) FarmButton("保存标准食材", ::save, enabled = canSave, busy = vm.state.submitting)
            else FarmButton("新增标准食材", { vm.clearReceipt(); editor = true }, icon = Glyph.Plus)
        },
    ) {
        load.error?.let { Notice(it) { refresh++ } }
        vm.state.error?.let { Notice(it) }
        vm.state.receipt?.let { Text(it, color = FarmColors.OliveDark) }
        if (editor) {
            FarmRow("返回食材库", Glyph.Back, { if (!vm.state.submitting) { if (dirty) discard = true else closeEditor() } })
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                AppIcon(Glyph.Leaf, Modifier.size(64.dp), FarmColors.OliveDark)
                Text(name.ifBlank { "新增食材" }, style = MaterialTheme.typography.titleLarge)
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                InputField("食材名称", name, { name = it }, enabled = !vm.state.submitting)
                InputField("分类", kind, { kind = it }, enabled = !vm.state.submitting)
                InputField("基础单位", unit, { unit = it }, enabled = !vm.state.submitting)
                FarmExpandable("别名（选填）", Glyph.List, more, { more = !more }) {
                    InputField("别名（逗号或顿号分隔）", aliases, { aliases = it }, enabled = !vm.state.submitting)
                }
            }
        } else {
            InputField("搜索名称或别名", query, { query = it })
            CatalogCategories(categories, category, { category = it })
            if (load.loading) BusyState()
            val visible = load.rows.orEmpty().filter { (category.isBlank() || it.str("category") == category) && ingredientMatches(it, query) }
            if (load.rows != null && visible.isEmpty()) Text("暂无匹配食材。", color = FarmColors.Quiet)
            visible.forEach { ingredient ->
                key(ingredient.getLong("id")) {
                    FarmIngredientLine(ingredient.str("name"), ingredient.str("assetKey"), ingredient.str("baseUnit"),
                        ingredient.str("category"), Modifier.clickable(role = Role.Button) { selectedId = ingredient.getLong("id") })
                    HorizontalDivider(color = FarmColors.Border)
                }
            }
        }
    }
    load.rows?.firstOrNull { it.optLong("id") == selectedId }?.let { ingredient ->
        val label = ingredient.str("name")
        PersonPanel(label, { selectedId = null }) {
            FarmPage {
                CatalogIngredientHero(ingredient.str("assetKey"), label, Modifier.fillMaxWidth().height(210.dp))
                FarmPanel(Modifier.fillMaxWidth()) {
                    Text("分类 · ${ingredient.str("category")}", style = MaterialTheme.typography.titleMedium)
                    Text("基础单位 · ${ingredient.str("baseUnit")}")
                    val knownAliases = ingredient.textList("aliases")
                    if (knownAliases.isNotEmpty()) Text("别名 · ${knownAliases.joinToString("、")}")
                }
            }
        }
    }
    if (discard) ConfirmDialog("放弃新增食材？", "本次填写会清除。", "放弃修改",
        onDismiss = { discard = false }, onConfirm = { discard = false; closeEditor() })
}

@Composable
private fun InventoryCatalog(vm: FoodViewModel) {
    var refresh by remember { mutableIntStateOf(0) }
    val load = catalogLoad("/inventory", refresh)
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("") }
    var selectedJson by rememberSaveable { mutableStateOf<String?>(null) }
    var delta by rememberSaveable { mutableStateOf("") }
    var decrease by rememberSaveable { mutableStateOf(false) }
    var reason by rememberSaveable { mutableStateOf("") }
    var submittedJson by rememberSaveable { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var discard by remember { mutableStateOf(false) }
    val selected = selectedJson?.let(::JSONObject)
    val dirty = selected != null && (delta.isNotEmpty() || reason.isNotEmpty() || decrease)
    val categories = load.rows.orEmpty().map { it.str("category") }.filter(String::isNotBlank).distinct().sorted()
    val current = selected?.str("quantity")?.toBigDecimalOrNull()
    val quantity = delta.toBigDecimalOrNull()?.takeIf {
        it > BigDecimal.ZERO && it <= BigDecimal("99999999999.999") && it.stripTrailingZeros().scale() <= 3
    }
    val result = if (current != null && quantity != null) if (decrease) current - quantity else current + quantity else null
    val canSubmit = result != null && result >= BigDecimal.ZERO && reason.isNotBlank()

    fun closeEditor() {
        selectedJson = null
        delta = ""
        decrease = false
        reason = ""
        submittedJson = null
        confirm = false
    }

    fun save() {
        val ingredient = selected ?: return
        val existing = submittedJson
        if (existing == null && !canSubmit) return
        val payload = existing ?: JSONObject().put("ingredientId", ingredient.getLong("ingredientId"))
            .put("deltaQuantity", if (decrease) requireNotNull(quantity).negate() else requireNotNull(quantity))
            .put("operationKey", UUID.randomUUID().toString()).put("note", reason.trim()).toString()
        submittedJson = payload
        vm.action("库存已调整", onSuccess = { closeEditor(); refresh++ }) {
            try {
                LocalApi.objectRequest("POST", "/inventory/adjust", JSONObject(payload))
            } catch (e: ApiException) {
                if (e.status in 400..499 && e.status != 408) submittedJson = null
                throw e
            }
        }
    }

    val canConfirm = canSubmit || submittedJson != null
    CatalogEditorState(dirty, if (canConfirm) ({ confirm = true }) else null)
    FarmPage(
        footer = if (selected != null) {
            { FarmButton("核对库存调整", { confirm = true }, enabled = canConfirm, busy = vm.state.submitting) }
        } else null,
    ) {
        load.error?.let { Notice(it) { refresh++ } }
        vm.state.error?.let { Notice(it) }
        vm.state.receipt?.let { Text(it, color = FarmColors.OliveDark) }
        if (selected == null) {
            InputField("搜索库存食材", query, { query = it })
            CatalogCategories(categories, category, { category = it })
            if (load.loading) BusyState()
            val visible = load.rows.orEmpty().filter {
                (category.isBlank() || it.str("category") == category) && it.str("ingredientName").contains(query.trim(), ignoreCase = true)
            }
            if (load.rows != null && visible.isEmpty()) Text("暂无匹配食材。", color = FarmColors.Quiet)
            visible.forEach { item ->
                key(item.getLong("ingredientId")) {
                    FarmIngredientLine(item.str("ingredientName"), item.str("assetKey"),
                        "${numberText(item.str("quantity"))} ${item.str("unit")}", item.str("category"),
                        Modifier.clickable(role = Role.Button, onClickLabel = "调整数量") {
                            vm.clearReceipt()
                            selectedJson = item.toString()
                        },
                    )
                    HorizontalDivider(color = FarmColors.Border)
                }
            }
        } else {
            val unit = selected.str("unit")
            val enabled = !vm.state.submitting && submittedJson == null
            FarmRow("返回库存", Glyph.Back, { if (!vm.state.submitting) { if (dirty) discard = true else closeEditor() } })
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CatalogIngredientHero(selected.str("assetKey"), selected.str("ingredientName"), Modifier.fillMaxWidth().height(160.dp))
                Text(selected.str("ingredientName"), style = MaterialTheme.typography.headlineSmall)
                Text("当前 ${numberText(selected.str("quantity"))} $unit", style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmChoice("增加库存", !decrease, { if (enabled) decrease = false }, Modifier.weight(1f))
                FarmChoice("减少库存", decrease, { if (enabled) decrease = true }, Modifier.weight(1f))
            }
            InputField("调整数量（$unit）", delta, { delta = it }, numeric = true, enabled = enabled)
            InputField("调整原因", reason, { reason = it }, enabled = enabled)
            if (delta.isNotBlank() && quantity == null) Text("请输入大于零、最多三位小数的数量。", color = FarmColors.Quiet)
            if (result != null) Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("更新后 ${numberText(result.toPlainString())} $unit", style = MaterialTheme.typography.titleLarge, color = FarmColors.OliveDark)
                if (result < BigDecimal.ZERO) Text("减少数量超过调整前库存。", color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (confirm && selected != null) ConfirmDialog(
        "确认库存调整？",
        "${if (decrease) "减少" else "增加"} ${numberText(delta)} ${selected.str("unit")}，预计库存 ${numberText(result?.toPlainString())} ${selected.str("unit")}。\n原因 · ${reason.trim()}",
        "确认调整", vm.state.submitting, { confirm = false }, ::save, error = vm.state.error,
    )
    if (discard) ConfirmDialog(
        "返回库存？",
        if (submittedJson == null) "本次未提交的填写会清除。" else "返回后将重新读取库存，请核实本次调整结果。",
        "返回库存", onDismiss = { discard = false }, onConfirm = { discard = false; closeEditor(); refresh++ },
    )
}

@Composable
private fun CatalogCategories(categories: List<String>, category: String, onSelect: (String) -> Unit) {
    if (categories.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (listOf("" to "全部") + categories.map { it to it }).forEach { (value, label) ->
            FarmChoice(label, category == value, { onSelect(value) }, Modifier.width(112.dp))
        }
    }
}

@Composable
private fun CatalogIngredientHero(assetKey: String?, name: String, modifier: Modifier) {
    PixelAsset(assetKey, name, modifier, trimTransparent = true) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { AppIcon(Glyph.Leaf, Modifier.size(64.dp), FarmColors.Quiet) }
    }
}

private data class CatalogLoad(val rows: List<JSONObject>? = null, val loading: Boolean = true, val error: String? = null)

@Composable
private fun catalogLoad(path: String, refresh: Int): CatalogLoad {
    var state by remember(path) { mutableStateOf(CatalogLoad()) }
    LaunchedEffect(path, refresh) {
        state = state.copy(loading = true, error = null)
        try {
            state = CatalogLoad(LocalApi.arrayRequest(path).objects(), loading = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            state = state.copy(loading = false, error = readableError(e))
        }
    }
    return state
}

@Composable
internal fun CatalogEditorState(dirty: Boolean, save: (() -> Unit)?) {
    val reportDirty = LocalEditorDirty.current
    val registerSave = LocalEditorSave.current
    val latestSave by rememberUpdatedState(save)
    LaunchedEffect(dirty) { reportDirty(dirty) }
    val canSave = dirty && save != null
    DisposableEffect(registerSave, canSave) {
        if (canSave) registerSave { latestSave?.invoke() }
        onDispose { if (canSave) registerSave(null) }
    }
}
