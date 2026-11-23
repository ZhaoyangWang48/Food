package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@Composable
internal fun FoodLabelIngredientPicker(onClose: () -> Unit, onSelect: (Long, String) -> Unit) {
    var search by rememberSaveable { mutableStateOf("") }
    var catalog by remember { mutableStateOf<List<JSONObject>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        error = null
        try { catalog = loadPublishedFoodCatalog().filter { it.str("type") == "INGREDIENT" && it.str("compositionKind") != "ATOMIC" && it.optLong("ingredientId") > 0 } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { catalog = null; error = readableError(e) }
    }
    PersonPanel("选择要核对的食材", onClose) {
        FarmPage {
            Text("可提前核对本餐使用的油、酱料等商品配料。", style = MaterialTheme.typography.bodyLarge)
            InputField("搜索食材", search, { search = it })
            error?.let { Notice("无法读取食材库：$it") { reload++ } }
            if (catalog == null && error == null) BusyState()
            val shown = catalog.orEmpty().filter { search.isBlank() || it.str("name").contains(search.trim(), true) || it.textList("aliases").any { a -> a.contains(search.trim(), true) } }
            if (catalog != null && shown.isEmpty()) Text("没有找到需要核对的食材。", color = FarmColors.Quiet)
            shown.forEach { item -> FarmRow(item.str("name"), Glyph.Leaf, { onSelect(item.getLong("ingredientId"), item.str("name")) }, "核对本餐实际商品的配料") }
        }
    }
}

/** User-entered evidence is scoped to this meal and never changes global ingredient facts. */
@Composable
internal fun FoodLabelEditor(mealId: Long, mealVersion: Long, ingredientId: Long, ingredientName: String,
    onClose: () -> Unit, onSaved: () -> Unit, onRefresh: () -> Unit,
    loadCatalog: suspend () -> List<JSONObject> = { loadPublishedFoodCatalog() },
    loadExisting: suspend (Long) -> List<JSONObject> = { id -> LocalApi.arrayRequest("/meals/$id/food-labels").objects() },
    submitLabel: suspend (String, JSONObject) -> JSONObject = { path, body -> LocalApi.objectRequest("POST", path, body) }) {
    var product by rememberSaveable(ingredientId) { mutableStateOf("") }
    var labelText by rememberSaveable(ingredientId) { mutableStateOf("") }
    var search by rememberSaveable(ingredientId) { mutableStateOf("") }
    var selectedJson by rememberSaveable(ingredientId) { mutableStateOf("[]") }
    var pendingJson by rememberSaveable(ingredientId) { mutableStateOf("[]") }
    var unknownText by rememberSaveable(ingredientId) { mutableStateOf("") }
    var completeness by rememberSaveable(ingredientId) { mutableStateOf("UNKNOWN") }
    var sameProduct by rememberSaveable(ingredientId) { mutableStateOf(false) }
    val context = LocalContext.current
    val pendingPrefs = remember { context.getSharedPreferences(ApiEndpoint.scopedName("food-label-operations"), 0) }
    val pendingKey = remember(mealId, ingredientId) { ApiEndpoint.scopedName("label-$mealId-$ingredientId") }
    var pendingBody by rememberSaveable(mealId, ingredientId) { mutableStateOf(pendingPrefs.getString(pendingKey, "").orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var catalog by remember { mutableStateOf<List<JSONObject>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var existingError by remember { mutableStateOf<String?>(null) }
    var existingReady by remember { mutableStateOf(false) }
    var hydrated by rememberSaveable(ingredientId) { mutableStateOf(false) }
    var reloadExisting by remember { mutableIntStateOf(0) }
    var reload by remember { mutableIntStateOf(0) }
    var confirmComplete by remember { mutableStateOf(false) }
    var leavePending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val selected = JSONArray(selectedJson).let { a -> (0 until a.length()).map { a.getLong(it) } }
    val pending = JSONArray(pendingJson).let { a -> (0 until a.length()).map { a.getString(it) } }
    val locked = busy || pendingBody.isNotBlank() || !existingReady
    LaunchedEffect(reload) {
        loadError = null
        try { catalog = loadCatalog().filter { it.str("type") == "INGREDIENT" } }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { catalog = null; loadError = readableError(e) }
    }
    LaunchedEffect(mealId, ingredientId, reloadExisting) {
        existingError = null; existingReady = false
        try {
            val existing = loadExisting(mealId).firstOrNull { it.optLong("ingredientId") == ingredientId }
            if (!hydrated && pendingBody.isBlank()) {
                existing?.let {
                    product = it.str("productName"); labelText = it.str("labelText")
                    selectedJson = (it.optJSONArray("componentIds") ?: JSONArray()).toString()
                    pendingJson = (it.optJSONArray("unresolvedComponents") ?: JSONArray()).toString()
                    completeness = it.str("completeness").ifBlank { "UNKNOWN" }
                    sameProduct = it.optBoolean("allUsesSameProduct")
                }
                hydrated = true
            }
            existingReady = true
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { existingError = readableError(e) }
    }
    fun back() { if (busy) error = "正在保存，请稍候。" else if (pendingBody.isNotBlank()) leavePending = true else onClose() }
    fun send(body: JSONObject) {
        if (busy) return
        val serialized = body.toString()
        if (!pendingPrefs.edit().putString(pendingKey, serialized).commit()) { error = "无法保存本次操作记录，请稍后重试。"; return }
        busy = true; error = null; pendingBody = serialized
        scope.launch {
            try {
                submitLabel("/meals/$mealId/food-labels", body)
                if (!pendingPrefs.edit().remove(pendingKey).commit()) { error = "已收到保存结果，但本地记录尚未清除，请重试核对。"; return@launch }
                pendingBody = ""; onSaved()
            } catch (e: CancellationException) { throw e }
            catch (e: ApiException) {
                if (e.status in 400..499 && e.status !in listOf(408, 429) && pendingPrefs.edit().remove(pendingKey).commit()) pendingBody = ""
                if (e.status == 409) onRefresh()
                error = readableError(e)
            } catch (e: Exception) { error = readableError(e) }
            finally { busy = false }
        }
    }
    fun save() {
        if (pendingBody.isNotBlank()) { send(JSONObject(pendingBody)); return }
        if (!existingReady) { error = "请先读取本餐已有配料记录。"; return }
        if (product.isBlank() || labelText.isBlank()) { error = "请填写商品名称和包装上的配料表。"; return }
        if (product.length > 160 || labelText.length > 2000) { error = "商品名称或配料表过长，请精简。"; return }
        if (completeness == "COMPLETE" && (selected.isEmpty() || pending.isNotEmpty())) { error = "请逐项选择配料；有未找到的配料时不能选择已核对完整。"; return }
        if (catalog == null) { error = "请先读取食材库。"; return }
        val label = JSONObject().put("ingredientId", ingredientId).put("productName", product.trim())
            .put("sourceNote", "用户核对商品包装配料表").put("labelText", labelText.trim())
            .put("completeness", completeness).put("allUsesSameProduct", sameProduct)
            .put("componentIds", JSONArray(selected)).put("unresolvedComponents", JSONArray(pending))
        send(JSONObject().put("expectedMealVersion", mealVersion).put("operationKey", UUID.randomUUID().toString()).put("label", label))
    }
    PersonPanel("核对${ingredientName}配料", ::back) {
        FarmPage(footer = {
            FarmButton(if (pendingBody.isNotBlank()) "重试核对上次保存" else "保存配料依据", {
                if (pendingBody.isNotBlank()) save() else if (completeness == "COMPLETE") confirmComplete = true else save()
            }, enabled = !busy, busy = busy, icon = Glyph.Check)
        }) {
            Text("请对照本餐实际使用的商品包装，逐项选择配料。此记录只用于本餐。", style = MaterialTheme.typography.bodyLarge)
            Text("配料表和填写内容可能不包含交叉接触信息，请结合实际包装核对。", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            error?.let { Notice(it) }
            existingError?.let { Notice("无法读取本餐已有记录：$it") { reloadExisting++ } }
            if (pendingBody.isNotBlank()) Notice("上次保存结果尚未确认，请使用原请求重试。")
            InputField("商品名称", product, { product = it }, enabled = !locked)
            InputField("包装配料表原文", labelText, { labelText = it }, multiline = true, enabled = !locked)
            CheckRow("本餐此食材全部使用同一商品", sameProduct, { sameProduct = it }, description = "如果使用多种商品，不能用这一份配料表代表全部用量。", enabled = !locked)
            Text("逐项选择包装上的配料", style = MaterialTheme.typography.titleLarge)
            InputField("搜索标准食材", search, { search = it }, enabled = !locked)
            loadError?.let { Notice("无法读取食材库：$it") { reload++ } }
            if (catalog == null && loadError == null) BusyState()
            val shown = catalog.orEmpty().filter { search.isBlank() || it.str("name").contains(search.trim(), true) || it.textList("aliases").any { a -> a.contains(search.trim(), true) } }
            if (catalog != null && shown.isEmpty()) Text("没有找到匹配的标准食材。", color = FarmColors.Quiet)
            shown.forEach { item ->
                val id = item.getLong("id")
                CheckRow(item.str("name"), id in selected, { checked -> selectedJson = JSONArray(if (checked) (selected + id).distinct() else selected - id).toString() }, enabled = !locked)
            }
            Text("未找到的配料", style = MaterialTheme.typography.titleMedium)
            pending.forEach { value ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    TextButton(enabled = !locked, onClick = { pendingJson = JSONArray(pending - value).toString() }) { Text("移除") }
                }
            }
            InputField("未找到的配料名称", unknownText, { unknownText = it }, enabled = !locked)
            FarmButton("加入待核对", {
                val value = unknownText.trim()
                if (value.isEmpty() || value.length > 500) error = "请填写不超过 500 字的配料名称。"
                else { pendingJson = JSONArray((pending + value).distinct()).toString(); unknownText = ""; if (completeness == "COMPLETE") completeness = "PARTIAL" }
            }, primary = false, enabled = !locked && unknownText.isNotBlank())
            Text("配料核对状态", style = MaterialTheme.typography.titleMedium)
            listOf("COMPLETE" to "已逐项选择完整配料", "PARTIAL" to "还有配料待核对", "UNKNOWN" to "暂不确定").forEach { (value, title) ->
                if (locked) { if (completeness == value) Text(title, style = MaterialTheme.typography.bodyLarge) }
                else FarmChoice(title, completeness == value, { completeness = value }, Modifier.fillMaxWidth())
            }
        }
        if (confirmComplete) AlertDialog(onDismissRequest = { confirmComplete = false }, title = { Text("确认逐项核对？") },
            text = { Text("请确认已按照本餐实际商品包装选择全部配料。系统仍无法排除包装外的交叉接触。") },
            confirmButton = { TextButton(onClick = { confirmComplete = false; save() }) { Text("已核对，保存") } },
            dismissButton = { TextButton(onClick = { confirmComplete = false }) { Text("返回检查") } }, containerColor = FarmColors.Surface)
        if (leavePending) AlertDialog(onDismissRequest = { leavePending = false }, title = { Text("稍后核对保存结果？") },
            text = { Text("原请求会保留。重新打开此食材时，请先核对上次保存结果。") },
            confirmButton = { TextButton(onClick = { leavePending = false; onClose() }) { Text("稍后处理") } },
            dismissButton = { TextButton(onClick = { leavePending = false }) { Text("继续核对") } }, containerColor = FarmColors.Surface)
    }
}
