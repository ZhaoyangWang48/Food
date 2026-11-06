package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Server UUID and temporary UI UUID are distinct: a new profile must omit the server key. */
fun personDraftFromJson(person: JSONObject): PeopleDraftPerson {
    val copy = JSONObject(person.toString())
    val profileId = if (!copy.isNull("profileId")) copy.optLong("profileId") else if (!copy.isNull("id")) copy.optLong("id") else null
    profileId?.let { copy.put("profileId", it) }
    val serverKey = copy.str("participantKey").ifBlank { null }
    val key = serverKey ?: copy.str("uiDraftKey").ifBlank { UUID.randomUUID().toString() }
    copy.put("uiDraftKey", key)
    return PeopleDraftPerson(key, profileId, copy.toString())
}

fun peopleFlowFromJson(value: String): OrderedPeopleDraft {
    val json = JSONObject(value)
    return OrderedPeopleDraft(json.list("people").map(::personDraftFromJson), json.list("removed").map(::personDraftFromJson))
}
fun OrderedPeopleDraft.savedJson(): String = JSONObject().put("people", JSONArray(people.map { JSONObject(it.snapshot) }))
    .put("removed", JSONArray(removed.map { JSONObject(it.snapshot) })).toString()

fun OrderedPeopleDraft.requestParticipants(): JSONArray = JSONArray(people.map { item ->
    normalizedPersonSnapshot(JSONObject(item.snapshot)).apply {
        remove("uiDraftKey"); remove("id"); remove("retained")
        require(str("displayName").isNotBlank() && str("ageGroup").isNotBlank()) { "请填写人员称呼和年龄描述" }
    }
})

@Composable fun PeopleEditor(
    flow: OrderedPeopleDraft, onChange: (OrderedPeopleDraft) -> Unit,
    profiles: List<JSONObject>, profilesLoading: Boolean = false, profileError: String? = null,
    onReloadProfiles: () -> Unit = {}, ingredients: List<JSONObject>? = null,
    occasion: String = "家庭聚餐", suggestedPeople: Int? = occasionPeopleSuggestion(occasion),
) {
    var addPicker by rememberSaveable { mutableStateOf(false) }
    var detailKey by rememberSaveable { mutableStateOf<String?>(null) }
    var editorKey by rememberSaveable { mutableStateOf<String?>(null) }
    var countText by rememberSaveable { mutableStateOf(flow.people.size.takeIf { it > 0 }?.toString().orEmpty()) }
    var targetToRemove by rememberSaveable { mutableStateOf<Int?>(null) }
    var removeKeys by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var undo by rememberSaveable { mutableStateOf<String?>(null) }
    val rows = flow.people.map { JSONObject(it.snapshot) }
    fun change(next: OrderedPeopleDraft) { undo = flow.savedJson(); onChange(next); error = null }
    fun requestCount(target: Int) {
        try {
            val plan = PeopleCountPlan(flow.people.size, target)
            countText = target.toString()
            when {
                plan.addCount > 0 -> addPicker = true
                plan.removeCount > 0 -> { targetToRemove = target; removeKeys = "" }
            }
            error = null
        } catch (e: IllegalArgumentException) { error = e.message }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("实际用餐人员 · ${flow.people.size} 人", style = MaterialTheme.typography.titleLarge)
        ParticipantDiningTables(rows, onPerson = { detailKey = it }, onAdd = { addPicker = true }, onRemovePerson = { key ->
            targetToRemove = (flow.people.size - 1).takeIf { it > 0 }
            if (flow.people.size == 1) { undo = flow.savedJson(); onChange(flow.remove(setOf(key))) }
            else removeKeys = key
        }, occasion = occasion)
        if (flow.people.isEmpty()) Text("还没有人员。请选择档案或明确添加临时人员；不会用空座位代替人。", color = FoodColors.Secondary)
        suggestedPeople?.takeIf { it != flow.people.size }?.let { count ->
            SoftSurface(Modifier.fillMaxWidth()) {
                Text("双人晚餐建议 $count 人，当前 ${flow.people.size} 人。建议不会自动改变本餐人员。")
                TextButton(onClick = { requestCount(count) }) { Text("主动按 $count 人调整") }
            }
        }
        InputField("目标用餐人数", countText, { countText = it }, numeric = true)
        TextButton(onClick = { countText.toIntOrNull()?.let(::requestCount) ?: run { error = "请输入正整数人数" } }) { Text("选择人员并调整人数") }
        if (countText.toIntOrNull()?.let { it > flow.people.size } == true) Text("还需明确选择或添加 ${countText.toInt() - flow.people.size} 位；当前仍按实际 ${flow.people.size} 人保存。", color = FoodColors.Secondary)
        error?.let { Notice(it) }
        ActionButton("选择或添加用餐人员", { addPicker = true }, primary = false, icon = Glyph.Plus)
        Text("点击人物查看详情；下面可按明确对象编辑、调整顺序或移除。同名人员仍以各自稳定标识区分。", color = FoodColors.Secondary, style = MaterialTheme.typography.bodySmall)
        flow.people.forEachIndexed { index, item ->
            key(item.key) {
            val person = JSONObject(item.snapshot)
            SoftSurface(Modifier.fillMaxWidth(), padding = 12.dp) {
                Text("${index + 1}. ${person.str("displayName")} · ${person.str("ageGroup")}", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(modifier = Modifier.weight(1f), onClick = { editorKey = item.key }) { Text("编辑") }
                    TextButton(onClick = { targetToRemove = (flow.people.size - 1).takeIf { it > 0 }; removeKeys = item.key
                        if (flow.people.size == 1) change(flow.remove(setOf(item.key))) }, modifier = Modifier.weight(1f)) { Text("移除") }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(modifier = Modifier.weight(1f), onClick = { change(flow.move(item.key, -1)) }, enabled = index > 0) { Text("上移") }
                    TextButton(modifier = Modifier.weight(1f), onClick = { change(flow.move(item.key, 1)) }, enabled = index < flow.people.lastIndex) { Text("下移") }
                }
            }
            }
        }
        undo?.let { saved -> TextButton(onClick = { onChange(peopleFlowFromJson(saved)); undo = null }) { Text("撤回上次人员修改") } }
        Text("过敏、明确禁食及不喜欢分别保留；未填写仍是待核对，不代表没有限制。", color = FoodColors.Secondary, style = MaterialTheme.typography.bodyMedium)
    }
    if (addPicker) AlertDialog(onDismissRequest = { addPicker = false }, title = { Text("明确选择或添加人员") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (profilesLoading) BusyState()
            profileError?.let { Notice("档案暂不可用，已选快照保留。$it", onReloadProfiles) }
            val cachedProfiles = flow.removed.filter { it.profileId != null }.map { JSONObject(it.snapshot).put("id", it.profileId) }
            val available = (profiles + cachedProfiles).distinctBy { it.optLong("id") }.filter { profile -> flow.people.none { it.profileId == profile.optLong("id") } }
            available.forEach { profile -> TextButton(onClick = { change(flow.add(personDraftFromJson(profile))); countText = maxOf(flow.people.size + 1, countText.toIntOrNull() ?: 0).toString() }) { Text("添加档案 · ${profile.str("displayName")}") } }
            if (!profilesLoading && available.isEmpty()) Text("没有更多可选档案，可以添加临时人员。")
            ActionButton("添加临时人员并填写详情", {
                val added = personDraftFromJson(newGuestPerson("临时人员 ${flow.people.size + 1}"))
                change(flow.add(added)); countText = maxOf(flow.people.size + 1, countText.toIntOrNull() ?: 0).toString(); addPicker = false; editorKey = added.key
            }, primary = false, icon = Glyph.Plus)
            Text("每次点击都明确加入一人；不会按目标人数批量创建未知人物。", color = FoodColors.Secondary)
        }
    }, confirmButton = { TextButton(onClick = { addPicker = false }) { Text("完成选择") } }, containerColor = FoodColors.Surface)
    targetToRemove?.let { target ->
        val selected = removeKeys.split(',').filter(String::isNotBlank).toSet()
        val count = flow.people.size - target
        AlertDialog(onDismissRequest = { targetToRemove = null; removeKeys = "" }, title = { Text("请选择要移除的 $count 位") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("不会默认移除末尾人员，请核对具体对象。")
                flow.people.forEachIndexed { index, item ->
                    val p = JSONObject(item.snapshot)
                    CheckRow("${index + 1}. ${p.str("displayName")} · ${p.str("ageGroup")}${p.str("notes").takeIf { it.isNotBlank() }?.take(40)?.let { " · $it" }.orEmpty()}", item.key in selected, { checked ->
                        removeKeys = (if (checked) selected + item.key else selected - item.key).joinToString(",")
                    })
                }
            }
        }, confirmButton = { TextButton(enabled = selected.size == count && count > 0, onClick = {
            change(flow.applyReduction(target, selected)); countText = target.toString(); targetToRemove = null; removeKeys = ""
        }) { Text("移除已选 $count 位") } }, dismissButton = { TextButton(onClick = { targetToRemove = null; removeKeys = "" }) { Text("取消") } })
    }
    detailKey?.let { key -> flow.people.firstOrNull { it.key == key }?.let { item ->
        PersonReadDetails(JSONObject(item.snapshot), onEdit = { detailKey = null; editorKey = key }) { detailKey = null }
    } }
    editorKey?.let { key -> flow.people.firstOrNull { it.key == key }?.let { item ->
        AlertDialog(onDismissRequest = { editorKey = null }, title = { Text("本餐人员详情") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("仅编辑本餐快照，不会改动长期档案。", color = FoodColors.Secondary)
                PersonEditorFields(JSONObject(item.snapshot), { updated -> change(flow.update(key, updated.toString())) }, ingredients)
            }
        }, confirmButton = { TextButton(onClick = { editorKey = null }) { Text("完成") } }, containerColor = FoodColors.Surface)
    } }
}
