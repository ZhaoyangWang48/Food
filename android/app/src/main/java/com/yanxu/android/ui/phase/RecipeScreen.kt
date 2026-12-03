package com.yanxu.android.ui.phase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.list
import com.yanxu.android.data.objects
import com.yanxu.android.data.statusLabel
import com.yanxu.android.data.str
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class IngredientLine(val ingredientId: Long? = null, val name: String = "", val quantity: String = "", val unit: String = "克", val specification: String = "", val optional: Boolean = false)
private data class StepLine(val instruction: String = "", val duration: String = "60", val active: Boolean = true, val equipment: String = "", val dependencies: String = "", val reminder: String = "")

@Composable
fun RecipeScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var recipes by remember { mutableStateOf(emptyList<JSONObject>()) }
    var catalog by remember { mutableStateOf(emptyList<JSONObject>()) }
    var message by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var recipeId by remember { mutableStateOf<Long?>(null) }
    var version by remember { mutableStateOf<Long?>(null) }
    var status by remember { mutableStateOf("DRAFT") }
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("热菜") }
    var cuisine by remember { mutableStateOf("家常菜") }
    var flavors by remember { mutableStateOf("") }
    var difficulty by remember { mutableStateOf("初级") }
    var servings by remember { mutableStateOf("2") }
    var sourceNote by remember { mutableStateOf("") }
    val ingredients = remember { mutableStateListOf<IngredientLine>() }
    val steps = remember { mutableStateListOf<StepLine>() }

    LaunchedEffect(refresh) {
        try { recipes = LocalApi.arrayRequest("/recipes").objects(); catalog = LocalApi.arrayRequest("/ingredients").objects(); message = "" }
        catch (error: Throwable) { message = errorText(error) }
    }

    fun load(item: JSONObject?) {
        recipeId = item?.getLong("id"); version = item?.optLong("version"); status = item?.str("status") ?: "DRAFT"
        name = item?.str("name").orEmpty(); category = item?.str("category") ?: "热菜"; cuisine = item?.str("cuisine") ?: "家常菜"
        flavors = item?.let { strings(it, "flavorTags") }.orEmpty(); difficulty = item?.str("difficulty") ?: "初级"
        servings = item?.optString("servings") ?: "2"; sourceNote = item?.str("sourceNote").orEmpty()
        ingredients.clear(); item?.list("ingredients")?.forEach { row ->
            ingredients += IngredientLine(
                ingredientId = row.optLong("ingredientId").takeUnless { row.isNull("ingredientId") },
                name = row.str("displayName"), quantity = row.optString("quantity"), unit = row.str("unit"),
                specification = row.str("specification"), optional = row.optBoolean("optionalItem"),
            )
        }
        steps.clear(); item?.list("steps")?.forEach { row ->
            steps += StepLine(row.str("instructionText"), row.optString("durationSeconds"), row.optBoolean("activeCook"), row.str("equipmentType"), strings(row, "dependsOnOrders"), row.str("reminderNote"))
        }
        editing = true
    }

    PhaseColumn {
        Text("详细菜谱")
        Text("菜谱发布后，复制为草稿即可修改")
        if (message.isNotBlank()) Text(message)
        Button(onClick = { load(null) }) { Text("新建菜谱草稿") }
        recipes.forEach { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${item.str("name")} · ${statusLabel(item.str("status"))}")
                    Text("食材 ${item.list("ingredients").size} 项，步骤 ${item.list("steps").size} 项")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { load(item) }) { Text("查看/编辑") }
                        if (item.str("status") == "DRAFT") {
                            TextButton(onClick = { scope.launch { try { LocalApi.objectRequest("POST", "/recipes/${item.getLong("id")}/publish"); refresh++ } catch (error: Throwable) { message = errorText(error) } } }) { Text("发布") }
                        } else {
                            TextButton(onClick = { scope.launch { try { load(LocalApi.objectRequest("POST", "/recipes/${item.getLong("id")}/versions")); refresh++ } catch (error: Throwable) { message = errorText(error) } } }) { Text("复制为草稿") }
                        }
                    }
                }
            }
        }
        if (editing) {
            Text(if (recipeId == null) "新建菜谱" else "菜谱 #$recipeId · $status")
            Field("菜名", name, { name = it }); Field("分类", category, { category = it }); Field("菜系", cuisine, { cuisine = it })
            Field("口味标签，逗号分隔", flavors, { flavors = it }); Field("难度", difficulty, { difficulty = it })
            Field("基准份量", servings, { servings = it }); Field("来源说明", sourceNote, { sourceNote = it })
            Text("食材")
            ingredients.forEachIndexed { index, row ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        IngredientPicker(row.ingredientId, catalog) { selected ->
                            ingredients[index] = row.copy(ingredientId = selected.getLong("id"), name = selected.str("name"), unit = selected.str("baseUnit"))
                        }
                        Field("显示名称", row.name, { ingredients[index] = row.copy(name = it) })
                        Field("数量", row.quantity, { ingredients[index] = row.copy(quantity = it) })
                        Field("单位", row.unit, { ingredients[index] = row.copy(unit = it) })
                        Field("规格或处理状态", row.specification, { ingredients[index] = row.copy(specification = it) })
                        Row { Checkbox(checked = row.optional, onCheckedChange = { ingredients[index] = row.copy(optional = it) }); Text("可选食材") }
                        TextButton(onClick = { ingredients.removeAt(index) }) { Text("删除食材行") }
                    }
                }
            }
            OutlinedButton(onClick = { ingredients += IngredientLine() }) { Text("添加食材行") }
            Text("制作步骤")
            steps.forEachIndexed { index, row ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("步骤 ${index + 1}")
                        Field("具体操作与完成标准", row.instruction, { steps[index] = row.copy(instruction = it) })
                        Field("预计秒数", row.duration, { steps[index] = row.copy(duration = it) })
                        Row { Checkbox(checked = row.active, onCheckedChange = { steps[index] = row.copy(active = it) }); Text("持续占用做饭者") }
                        Field("占用厨具，如炒锅", row.equipment, { steps[index] = row.copy(equipment = it) })
                        Field("前置步骤编号，逗号分隔", row.dependencies, { steps[index] = row.copy(dependencies = it) })
                        Field("提醒或检查点", row.reminder, { steps[index] = row.copy(reminder = it) })
                        TextButton(onClick = { steps.removeAt(index) }) { Text("删除步骤") }
                    }
                }
            }
            OutlinedButton(onClick = { steps += StepLine() }) { Text("添加步骤") }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = status == "DRAFT", onClick = {
                    scope.launch {
                        try {
                            val ingredientJson = JSONArray()
                            ingredients.forEach { row ->
                                ingredientJson.put(JSONObject().put("ingredientId", row.ingredientId).put("displayName", row.name)
                                    .put("quantity", row.quantity.toBigDecimal()).put("unit", row.unit)
                                    .put("specification", row.specification).put("optionalItem", row.optional))
                            }
                            val stepJson = JSONArray()
                            steps.forEachIndexed { index, row ->
                                val dependencies = JSONArray().apply { row.dependencies.split(',', '，').map(String::trim).filter(String::isNotBlank).forEach { put(it.toInt()) } }
                                stepJson.put(JSONObject().put("stepOrder", index + 1).put("instructionText", row.instruction)
                                    .put("durationSeconds", row.duration.toInt()).put("activeCook", row.active)
                                    .put("equipmentType", row.equipment.ifBlank { JSONObject.NULL })
                                    .put("dependsOnOrders", dependencies).put("reminderNote", row.reminder.ifBlank { JSONObject.NULL }))
                            }
                            val body = JSONObject().put("name", name).put("category", category).put("cuisine", cuisine)
                                .put("flavorTags", csv(flavors)).put("difficulty", difficulty).put("servings", servings.toBigDecimal())
                                .put("sourceNote", sourceNote).put("ingredients", ingredientJson).put("steps", stepJson)
                            if (recipeId != null) body.put("expectedVersion", version)
                            load(LocalApi.objectRequest(if (recipeId == null) "POST" else "PUT", if (recipeId == null) "/recipes" else "/recipes/$recipeId", body))
                            refresh++
                        } catch (error: Throwable) { message = errorText(error) }
                    }
                }) { Text("保存草稿") }
                OutlinedButton(onClick = { editing = false }) { Text("关闭") }
            }
        }
    }
}

@Composable
private fun IngredientPicker(selectedId: Long?, catalog: List<JSONObject>, onSelect: (JSONObject) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selected = catalog.firstOrNull { it.getLong("id") == selectedId }
    Column {
        OutlinedButton(onClick = { expanded = true }) { Text(selected?.str("name") ?: "选择标准食材") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            catalog.forEach { item -> DropdownMenuItem(text = { Text(item.str("name")) }, onClick = { expanded = false; onSelect(item) }) }
        }
    }
}
