package com.yanxu.android.ui.phase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

@Composable
internal fun PhaseColumn(content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() }
}

@Composable
internal fun Field(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(value = value, onValueChange = onChange, label = { Text(label) }, modifier = modifier, singleLine = true)
}

internal fun csv(value: String): JSONArray = JSONArray().apply { value.split('，', ',').map(String::trim).filter(String::isNotBlank).forEach(::put) }
internal fun strings(item: JSONObject, name: String): String = item.optJSONArray(name)?.let { array -> (0 until array.length()).joinToString("、") { array.getString(it) } }.orEmpty()
internal fun errorText(error: Throwable): String = com.yanxu.android.ui.main.readableError(error)

@Composable
fun ProfileScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var entries by remember { mutableStateOf(emptyList<JSONObject>()) }
    var message by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var editId by remember { mutableStateOf<Long?>(null) }
    var editVersion by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("") }
    var age by remember { mutableStateOf("") }
    var cuisine by remember { mutableStateOf("") }
    var flavor by remember { mutableStateOf("") }
    var allergies by remember { mutableStateOf("") }
    var restrictions by remember { mutableStateOf("") }
    var archiveId by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(refresh) { try { entries = LocalApi.arrayRequest("/profiles").objects(); message = "" } catch (error: Throwable) { message = errorText(error) } }
    fun edit(item: JSONObject?) {
        editId = item?.getLong("id"); editVersion = item?.optLong("version")
        name = item?.str("displayName").orEmpty(); age = item?.str("ageGroup").orEmpty()
        cuisine = item?.let { strings(it, "cuisinePreferences") }.orEmpty(); flavor = item?.let { strings(it, "flavorPreferences") }.orEmpty()
        allergies = item?.let { strings(it, "allergies") }.orEmpty(); restrictions = item?.let { strings(it, "dietaryRestrictions") }.orEmpty()
        editing = true
    }
    PhaseColumn {
        Text("人员档案")
        if (message.isNotBlank()) Text(message)
        Button(onClick = { edit(null) }) { Text("新增人员") }
        entries.forEach { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${item.str("displayName")} · ${item.str("ageGroup")}")
                    Text("过敏：${strings(item, "allergies").ifBlank { "未填写，使用前需确认" }}")
                    Text("禁食：${strings(item, "dietaryRestrictions").ifBlank { "未填写，使用前需确认" }}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { edit(item) }) { Text("编辑") }
                        TextButton(onClick = { archiveId = item.getLong("id") }) { Text("归档") }
                    }
                }
            }
        }
        if (editing) {
            Text(if (editId == null) "新增人员" else "编辑人员")
            Field("称呼", name, { name = it }); Field("年龄段", age, { age = it })
            Field("菜系偏好，逗号分隔", cuisine, { cuisine = it }); Field("口味偏好，逗号分隔", flavor, { flavor = it })
            Field("过敏食材，逗号分隔", allergies, { allergies = it }); Field("明确禁食，逗号分隔", restrictions, { restrictions = it })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        try {
                            val body = JSONObject().put("displayName", name).put("ageGroup", age)
                                .put("cuisinePreferences", csv(cuisine)).put("flavorPreferences", csv(flavor))
                                .put("allergies", csv(allergies)).put("dietaryRestrictions", csv(restrictions))
                            if (editId != null) body.put("expectedVersion", editVersion)
                            LocalApi.objectRequest(if (editId == null) "POST" else "PUT", if (editId == null) "/profiles" else "/profiles/$editId", body)
                            editing = false; refresh++
                        } catch (error: Throwable) { message = errorText(error) }
                    }
                }) { Text("保存") }
                OutlinedButton(onClick = { editing = false }) { Text("取消") }
            }
        }
    }
    archiveId?.let { id ->
        AlertDialog(onDismissRequest = { archiveId = null }, title = { Text("归档人员档案？") }, text = { Text("历史记录仍可保留当前信息") }, confirmButton = {
            TextButton(onClick = { scope.launch { try { LocalApi.objectRequest("DELETE", "/profiles/$id"); refresh++ } catch (error: Throwable) { message = errorText(error) }; archiveId = null } }) { Text("归档") }
        }, dismissButton = { TextButton(onClick = { archiveId = null }) { Text("取消") } })
    }
}

@Composable
fun KitchenScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var id by remember { mutableStateOf<Long?>(null) }
    var version by remember { mutableStateOf<Long?>(null) }
    var name by remember { mutableStateOf("默认厨房") }
    var burners by remember { mutableStateOf("2") }
    var woks by remember { mutableStateOf("1") }
    var steamers by remember { mutableStateOf("1") }
    var riceCookers by remember { mutableStateOf("1") }
    var ovens by remember { mutableStateOf("0") }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(refresh) {
        try {
            val item = LocalApi.arrayRequest("/kitchens").objects().firstOrNull()
            if (item != null) {
                id = item.getLong("id"); version = item.getLong("version"); name = item.str("name")
                burners = item.getInt("stoveBurners").toString(); woks = item.getInt("woks").toString()
                steamers = item.getInt("steamers").toString(); riceCookers = item.getInt("riceCookers").toString(); ovens = item.getInt("ovens").toString()
            }
            message = ""
        } catch (error: Throwable) { message = errorText(error) }
    }
    PhaseColumn {
        Text("默认厨房配置")
        if (message.isNotBlank()) Text(message)
        Field("名称", name, { name = it }); Field("灶眼数", burners, { burners = it }); Field("炒锅数", woks, { woks = it })
        Field("蒸锅数", steamers, { steamers = it }); Field("电饭煲数", riceCookers, { riceCookers = it }); Field("烤箱数", ovens, { ovens = it })
        Button(onClick = {
            scope.launch {
                try {
                    val body = JSONObject().put("name", name).put("stoveBurners", burners.toInt()).put("woks", woks.toInt())
                        .put("steamers", steamers.toInt()).put("riceCookers", riceCookers.toInt()).put("ovens", ovens.toInt())
                    if (id != null) body.put("expectedVersion", version)
                    LocalApi.objectRequest(if (id == null) "POST" else "PUT", if (id == null) "/kitchens" else "/kitchens/$id", body)
                    refresh++
                } catch (error: Throwable) { message = errorText(error) }
            }
        }) { Text("保存配置") }
    }
}

@Composable
fun IngredientScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var items by remember { mutableStateOf(emptyList<JSONObject>()) }
    var name by remember { mutableStateOf("") }
    var aliases by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("蔬果") }
    var unit by remember { mutableStateOf("克") }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(refresh) { try { items = LocalApi.arrayRequest("/ingredients").objects(); message = "" } catch (error: Throwable) { message = errorText(error) } }
    PhaseColumn {
        Text("标准食材")
        if (message.isNotBlank()) Text(message)
        items.forEach { item -> Text("${item.str("name")} · ${item.str("category")} · ${item.str("baseUnit")}") }
        Text("新增标准食材")
        Field("名称", name, { name = it }); Field("别名，逗号分隔", aliases, { aliases = it })
        Field("分类", category, { category = it }); Field("基础单位", unit, { unit = it })
        Button(onClick = {
            scope.launch {
                try { LocalApi.objectRequest("POST", "/ingredients", JSONObject().put("name", name).put("aliases", csv(aliases)).put("category", category).put("baseUnit", unit)); name = ""; aliases = ""; refresh++ }
                catch (error: Throwable) { message = errorText(error) }
            }
        }) { Text("保存食材") }
    }
}

@Composable
fun InventoryScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var delta by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    LaunchedEffect(refresh) { try { rows = LocalApi.arrayRequest("/inventory").objects(); message = "" } catch (error: Throwable) { message = errorText(error) } }
    PhaseColumn {
        Text("家庭库存")
        Text("按食材基础单位登记；负数表示人工扣减")
        if (message.isNotBlank()) Text(message)
        rows.forEach { item ->
            val itemId = item.getLong("ingredientId")
            OutlinedButton(onClick = { selectedId = itemId }) { Text("${item.str("ingredientName")}：${item.get("quantity")} ${item.str("unit")}") }
        }
        if (selectedId != null) {
            Text("调整：${rows.firstOrNull { it.getLong("ingredientId") == selectedId }?.str("ingredientName")}")
            Field("增减数量", delta, { delta = it }); Field("调整原因", note, { note = it })
            Button(onClick = {
                scope.launch {
                    try {
                        LocalApi.objectRequest("POST", "/inventory/adjust", JSONObject().put("ingredientId", selectedId).put("deltaQuantity", delta.toBigDecimal()).put("operationKey", UUID.randomUUID().toString()).put("note", note))
                        delta = ""; note = ""; selectedId = null; refresh++
                    } catch (error: Throwable) { message = errorText(error) }
                }
            }) { Text("确认调整") }
        }
    }
}
