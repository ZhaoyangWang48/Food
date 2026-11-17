package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

internal fun personRestrictionSummary(person: JSONObject, empty: String = "未填写"): String {
    val entries = diningRestrictionBadges(person.personTextValues("allergies"), person.personTextValues("dietaryRestrictions"), person.dislikedNameValues())
    return compactPersonList(entries.map { it.text }.distinct(), empty)
}

private enum class RestrictionView { OVERVIEW, ALLERGY, DIETARY, DISLIKE }
private val explicitNone = setOf("无", "没有", "无已知", "无过敏", "无禁忌", "无禁食", "无已知过敏")

/** Local draft only: unresolved legacy text is never silently converted or discarded. */
@Composable
internal fun PersonRestrictionsPicker(person: JSONObject, ingredients: List<JSONObject>?, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    var draftText by rememberSaveable { mutableStateOf(person.toString()) }
    var viewName by rememberSaveable { mutableStateOf(RestrictionView.OVERVIEW.name) }
    var search by rememberSaveable { mutableStateOf("") }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var catalog by remember { mutableStateOf<List<JSONObject>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var confirmState by remember { mutableStateOf<String?>(null) }
    var requesting by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val draft = remember(draftText) { JSONObject(draftText) }
    val view = RestrictionView.valueOf(viewName)
    val catalogItems = catalog.orEmpty()
    val byConcept = catalogItems.associateBy { it.optLong("id") }
    val byIngredient = catalogItems.filter { it.optLong("ingredientId") > 0 }.associateBy { it.optLong("ingredientId") }

    LaunchedEffect(ingredients, loadAttempt) {
        loadError = null
        if (ingredients != null) {
            catalog = ingredients.map { JSONObject(it.toString()).apply {
                if (!has("type")) put("type", "INGREDIENT")
                if (!has("ingredientId")) put("ingredientId", optLong("id"))
            } }
        } else try {
            catalog = loadPublishedFoodCatalog()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { catalog = null; loadError = readableError(e) }
    }

    fun fieldKey(v: RestrictionView) = if (v == RestrictionView.ALLERGY) "allergySelection" else "dietarySelection"
    fun legacyKey(v: RestrictionView) = if (v == RestrictionView.ALLERGY) "allergies" else "dietaryRestrictions"
    fun selection(v: RestrictionView): JSONObject {
        draft.optJSONObject(fieldKey(v))?.let { return JSONObject(it.toString()) }
        val old = draft.personTextValues(legacyKey(v))
        val state = when { old.isEmpty() -> "UNSPECIFIED"; old.all { it in explicitNone } -> "EXPLICIT_NONE"; else -> "HAS_RECORDS" }
        return JSONObject().put("state", state).put("conceptIds", JSONArray())
            .put("pendingText", JSONArray(if (state == "HAS_RECORDS") old else emptyList<String>()))
    }
    fun writeSelection(v: RestrictionView, ids: List<Long>, pending: List<String>, requestedState: String? = null) {
        val missing = ids.filter { it !in byConcept }
        if (missing.isNotEmpty()) { actionError = "部分已选食材已不可用，请先移除并重新选择。"; return }
        val state = requestedState ?: if (ids.isEmpty() && pending.isEmpty()) "UNSPECIFIED" else "HAS_RECORDS"
        val names = when (state) {
            "EXPLICIT_NONE" -> listOf("无")
            "HAS_RECORDS" -> ids.map { byConcept.getValue(it).str("name") } + pending
            else -> emptyList()
        }
        if (names.joinToString("|").length > 500) { actionError = "饮食信息过长，请精简后保存。"; return }
        actionError = null
        val next = JSONObject().put("state", state).put("conceptIds", JSONArray(ids)).put("pendingText", JSONArray(pending))
        draftText = JSONObject(draftText).put(fieldKey(v), next).put(legacyKey(v), JSONArray(names)).toString()
    }
    fun writeDislikes(ids: List<Long>) {
        val previous = draft.list("dislikedIngredients").associateBy { it.optLong("id") }
        val labels = ids.mapNotNull { id -> previous[id] ?: byIngredient[id]?.let { JSONObject().put("id", id).put("name", it.str("name")) } }
        draftText = JSONObject(draftText).put("dislikedIngredientIds", JSONArray(ids)).put("dislikedIngredients", JSONArray(labels)).toString()
    }
    fun open(next: RestrictionView) { viewName = next.name; search = ""; actionError = null }
    fun back() { if (view == RestrictionView.OVERVIEW) onClose() else open(RestrictionView.OVERVIEW) }
    val title = when (view) { RestrictionView.OVERVIEW -> "饮食要求"; RestrictionView.ALLERGY -> "过敏食材"; RestrictionView.DIETARY -> "明确禁食"; RestrictionView.DISLIKE -> "不喜欢的食材" }

    PersonPanel(title, ::back) {
        if (view == RestrictionView.OVERVIEW) {
            FarmPage(footer = { FarmButton("保存饮食要求", { onSave(draft) }, icon = Glyph.Check) }) {
                Text("过敏和禁食用于核对菜品；不喜欢只影响推荐。", style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
                FarmRow("过敏", Glyph.Info, { open(RestrictionView.ALLERGY) }, draft.personTextValues("allergies").joinToString("、").ifBlank { "未填写" })
                FarmRow("明确禁食", Glyph.Close, { open(RestrictionView.DIETARY) }, draft.personTextValues("dietaryRestrictions").joinToString("、").ifBlank { "未填写" })
                FarmRow("不喜欢", Glyph.Leaf, { open(RestrictionView.DISLIKE) }, draft.dislikedNames())
                Text("没有填写不等于没有过敏或禁食。", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            }
        } else {
            val isDislike = view == RestrictionView.DISLIKE
            val selected = if (isDislike) draft.longList("dislikedIngredientIds") else selection(view).longList("conceptIds")
            val pending = if (isDislike) emptyList() else selection(view).textList("pendingText")
                .flatMap { it.split('|', '、', ',', '，', ';', '；') }.map(String::trim).filter(String::isNotEmpty).distinct()
            val state = if (isDislike) "" else selection(view).str("state")
            val shown = catalogItems.filter { item ->
                (!isDislike || item.str("type") == "INGREDIENT") &&
                    (search.isBlank() || item.str("name").contains(search.trim(), true) || item.textList("aliases").any { it.contains(search.trim(), true) })
            }
            Column(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth().testTag("restriction-catalog"), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { PersonTextField("搜索食材", search, { search = it }) }
                    if (!isDislike) {
                        item { Text(when (state) { "EXPLICIT_NONE" -> "已明确填写无"; "UNSPECIFIED" -> "尚未确定"; else -> "已选择 ${selected.size} 项${if (pending.isNotEmpty()) "，${pending.size} 项待核对" else ""}" }, style = MaterialTheme.typography.titleMedium) }
                        item { FarmButton(if (view == RestrictionView.ALLERGY) "无已知过敏" else "没有明确禁食", { confirmState = "EXPLICIT_NONE" }, primary = false) }
                        item { FarmButton("暂不确定", { confirmState = "UNSPECIFIED" }, primary = false) }
                        pending.forEach { value -> item(key = "pending:$value") {
                            RestrictionRecord("待核对：$value") { writeSelection(view, selected, pending - value) }
                        } }
                        val unavailable = selected.filter { it !in byConcept }
                        if (unavailable.isNotEmpty()) item(key = "unavailable") {
                            Notice("${unavailable.size} 项已选食材暂不可用（${unavailable.joinToString("、") { "#$it" }}），请移除后重新选择。")
                            FarmButton("移除全部不可用食材", { writeSelection(view, selected.filter { it in byConcept }, pending) }, primary = false)
                        }
                    } else {
                        selected.filter { it !in byIngredient }.forEach { id -> item(key = "missing:$id") {
                            RestrictionRecord(draft.list("dislikedIngredients").firstOrNull { it.optLong("id") == id }?.str("name")?.ifBlank { null } ?: "标准食材 #$id") { writeDislikes(selected - id) }
                        } }
                    }
                    actionError?.let { message -> item { Notice(message) } }
                    when {
                        loadError != null -> item { Notice("无法读取食材库：$loadError") { loadAttempt++ } }
                        catalog == null -> item { BusyState() }
                        shown.isEmpty() -> item {
                            Text("没有找到这个食材。", style = MaterialTheme.typography.bodyLarge)
                            if (!isDislike && search.isNotBlank()) FarmButton("申请补充并保留待核对", {
                                val value = search.trim()
                                if (value.length > 120 || value.contains('|')) actionError = "食材名称不正确，请修改后重试。"
                                else if (value in explicitNone) actionError = "请使用上方的“无已知过敏”或“没有明确禁食”。"
                                else scope.launch {
                                    requesting = true; actionError = null
                                    try {
                                        if (ingredients == null) LocalApi.objectRequest("POST", "/food-catalog/requests", JSONObject().put("name", value).put("note", "人员饮食要求待补充"))
                                        writeSelection(view, selected, (pending + value).distinct()); search = ""
                                    } catch (e: CancellationException) { throw e }
                                    catch (e: Exception) { actionError = readableError(e) }
                                    finally { requesting = false }
                                }
                            }, primary = false, busy = requesting)
                        }
                    }
                    items(shown, key = { "food:${it.getLong("id")}" }) { item ->
                        val conceptId = item.getLong("id")
                        val valueId = if (isDislike) item.optLong("ingredientId") else conceptId
                        val checked = valueId in selected
                        RestrictionOption(item.str("name") + if (item.str("type") == "CATEGORY") " · 类别" else "", checked, {
                            if (isDislike) writeDislikes(if (checked) selected - valueId else selected + valueId)
                            else {
                                val aliases = item.textList("aliases") + item.str("name")
                                val remaining = if (checked) pending else pending.filterNot { old -> aliases.any { it.equals(old, true) } }
                                writeSelection(view, if (checked) selected - valueId else selected + valueId, remaining)
                            }
                        }, Modifier.fillMaxWidth().testTag("restriction-ingredient-$valueId"))
                    }
                }
                HorizontalDivider(color = FarmColors.Border)
                Box(Modifier.fillMaxWidth().padding(16.dp)) { FarmButton("完成", ::back, icon = Glyph.Check) }
            }
            confirmState?.let { choice ->
                AlertDialog(onDismissRequest = { confirmState = null }, title = { Text(if (choice == "EXPLICIT_NONE") "确认没有已知限制？" else "暂不确定？") },
                    text = { Text("这会替换此项已选择的食材和待核对记录。") },
                    confirmButton = { TextButton(onClick = { writeSelection(view, emptyList(), emptyList(), choice); confirmState = null }) { Text("确认") } },
                    dismissButton = { TextButton(onClick = { confirmState = null }) { Text("返回") } }, containerColor = FarmColors.Surface)
            }
        }
    }
}

@Composable
private fun RestrictionOption(label: String, checked: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    FarmPanel(modifier.toggleable(checked, role = Role.Checkbox, onValueChange = { onToggle() }), checked, padding = 0.dp) {
        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(label, style = compactActionTextStyle(), textAlign = TextAlign.Center, color = if (checked) FarmColors.OliveDark else FarmColors.Ink)
        }
    }
}

@Composable
private fun RestrictionRecord(label: String, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
        TextButton(onClick = onRemove, modifier = Modifier.semantics { contentDescription = "移除$label" }) { Text("移除") }
    }
}
