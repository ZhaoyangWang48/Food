package com.yanxu.android.ui.phase

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.list
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class MenuDraft(val recipeId: Long, val name: String, val servings: String, val locked: Boolean)

@Composable
fun MealScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var meals by remember { mutableStateOf(emptyList<JSONObject>()) }
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var recipes by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var meal by remember { mutableStateOf<JSONObject?>(null) }
    var shopping by remember { mutableStateOf<JSONObject?>(null) }
    var message by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var occasion by remember { mutableStateOf("家庭聚餐") }
    var budget by remember { mutableStateOf("") }
    var guestName by remember { mutableStateOf("") }
    var guestAge by remember { mutableStateOf("") }
    var guestAllergies by remember { mutableStateOf("") }
    var guestRestrictions by remember { mutableStateOf("") }
    var restrictionsConfirmed by remember { mutableStateOf(false) }
    var unlockApproved by remember { mutableStateOf(false) }
    val selectedProfiles = remember { mutableStateListOf<Long>() }
    val menuDraft = remember { mutableStateListOf<MenuDraft>() }
    val checked = remember { mutableStateMapOf<Long, Boolean>() }
    val bought = remember { mutableStateMapOf<Long, String>() }
    val estimatedPrices = remember { mutableStateMapOf<Long, String>() }
    val actualPrices = remember { mutableStateMapOf<Long, String>() }
    var newMealExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(refresh, selectedId) {
        try {
            meals = LocalApi.arrayRequest("/meals").objects()
            profiles = LocalApi.arrayRequest("/profiles").objects()
            recipes = LocalApi.arrayRequest("/recipes").objects().filter { it.str("status") == "USABLE" }
            meal = selectedId?.let { LocalApi.objectRequest("GET", "/meals/$it") }
            shopping = selectedId?.let { LocalApi.objectRequest("GET", "/meals/$it/shopping") }
            menuDraft.clear()
            unlockApproved = false
            meal?.list("items")?.forEach { item -> menuDraft += MenuDraft(item.getLong("recipeId"), item.str("recipeName"), item.optString("servings"), item.optBoolean("locked")) }
            checked.clear(); bought.clear(); estimatedPrices.clear(); actualPrices.clear()
            shopping?.list("lines")?.forEach { line ->
                val id = line.getLong("id")
                checked[id] = line.optBoolean("checked")
                bought[id] = if (line.isNull("boughtQuantity")) line.optString("requestedQuantity") else line.optString("boughtQuantity")
                estimatedPrices[id] = if (line.isNull("estimatedUnitPrice")) "" else line.optString("estimatedUnitPrice")
                actualPrices[id] = if (line.isNull("actualUnitPrice")) "" else line.optString("actualUnitPrice")
            }
            message = ""
        } catch (error: Throwable) { message = errorText(error) }
    }

    PhaseColumn {
        Text("聚餐与采购")
        if (message.isNotBlank()) Text(message)
        OutlinedButton(onClick = { newMealExpanded = !newMealExpanded }) { Text(if (newMealExpanded) "收起新建聚餐" else "新建聚餐") }
        if (newMealExpanded) {
            Field("聚餐名称", title, { title = it }); Field("场景", occasion, { occasion = it }); Field("预算元，可不填", budget, { budget = it })
            Text("参加人员")
            profiles.forEach { profile ->
                val id = profile.getLong("id")
                Row { Checkbox(checked = id in selectedProfiles, onCheckedChange = { if (it) selectedProfiles += id else selectedProfiles.remove(id) }); Text(profile.str("displayName")) }
            }
            Field("临时客人称呼，可不填", guestName, { guestName = it }); Field("临时客人年龄段", guestAge, { guestAge = it })
            Field("临时客人过敏，逗号分隔", guestAllergies, { guestAllergies = it }); Field("临时客人禁食，逗号分隔", guestRestrictions, { guestRestrictions = it })
            Row { Checkbox(checked = restrictionsConfirmed, onCheckedChange = { restrictionsConfirmed = it }); Text("我已确认本餐人员的过敏与禁食信息") }
            Button(onClick = {
                scope.launch {
                    try {
                        val guests = JSONArray()
                        if (guestName.isNotBlank()) guests.put(JSONObject().put("displayName", guestName).put("ageGroup", guestAge).put("allergies", csv(guestAllergies)).put("dietaryRestrictions", csv(guestRestrictions)))
                        val body = JSONObject().put("title", title).put("occasion", occasion).put("profileIds", JSONArray(selectedProfiles)).put("guests", guests).put("restrictionsConfirmed", restrictionsConfirmed)
                        if (budget.isNotBlank()) body.put("budgetAmount", budget.toBigDecimal())
                        val created = LocalApi.objectRequest("POST", "/meals", body)
                        selectedId = created.getLong("id"); newMealExpanded = false; refresh++
                    } catch (error: Throwable) { message = errorText(error) }
                }
            }) { Text("保存聚餐草稿") }
        }
        Text("已有聚餐")
        meals.forEach { row ->
            OutlinedButton(onClick = { selectedId = row.getLong("id") }, modifier = Modifier.fillMaxWidth()) { Text("${row.str("title")} · ${row.str("status")}") }
        }
        meal?.let { current ->
            val id = current.getLong("id")
            Text("${current.str("title")} · ${current.str("status")}")
            Text("参与者：${current.list("participants").joinToString("、") { it.str("displayName") }}")
            if (current.str("status") !in listOf("COOKING", "COMPLETED", "CANCELLED")) {
                Text("本餐菜单")
                menuDraft.forEachIndexed { index, row ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(row.name)
                            Field("本餐份量", row.servings, { menuDraft[index] = row.copy(servings = it) })
                            Row { Checkbox(checked = row.locked, onCheckedChange = { menuDraft[index] = row.copy(locked = it) }); Text("锁定菜品") }
                            TextButton(onClick = { menuDraft.removeAt(index) }) { Text("移出菜单") }
                        }
                    }
                }
                Text("从已发布菜谱添加")
                recipes.filter { recipe -> menuDraft.none { it.recipeId == recipe.getLong("id") } }.forEach { recipe ->
                    OutlinedButton(onClick = { menuDraft += MenuDraft(recipe.getLong("id"), recipe.str("name"), recipe.optString("servings"), false) }) { Text("添加 ${recipe.str("name")}") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (current.list("items").any { it.optBoolean("locked") }) {
                        Row { Checkbox(checked = unlockApproved, onCheckedChange = { unlockApproved = it }); Text("允许解除或修改已锁定菜") }
                    }
                    Button(onClick = {
                        scope.launch {
                            try {
                                val items = JSONArray().apply { menuDraft.forEach { put(JSONObject().put("recipeId", it.recipeId).put("servings", it.servings.toBigDecimal()).put("locked", it.locked)) } }
                                LocalApi.objectRequest("PUT", "/meals/$id/menu", JSONObject().put("expectedVersion", current.getLong("version")).put("allowUnlock", unlockApproved).put("items", items))
                                refresh++
                            } catch (error: Throwable) { message = errorText(error) }
                        }
                    }) { Text("保存菜单") }
                    OutlinedButton(onClick = { scope.launch { try { LocalApi.objectRequest("POST", "/meals/$id/confirm"); refresh++ } catch (error: Throwable) { message = errorText(error) } } }) { Text("确认菜单") }
                }
            } else current.list("items").forEach { item -> Text("${item.str("recipeName")} · ${item.optString("servings")} 份") }
            shopping?.let { batch ->
                val lines = batch.list("lines")
                if (lines.isNotEmpty()) {
                    Text("采购清单 · ${batch.str("status")}")
                    if (batch.isNull("estimatedTotal")) Text("有 ${batch.optInt("unpricedCount")} 项未估价，不显示完整预算总额。")
                    else {
                        Text("预计采购额：${batch.optString("estimatedTotal")} 元")
                        if (batch.optBoolean("budgetExceeded")) Text("已超出预算上限；不会自动删除锁定菜品。")
                    }
                    lines.forEach { line ->
                        val lineId = line.getLong("id")
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(8.dp)) {
                                Text("${line.str("ingredientName")}：待购 ${line.optString("requestedQuantity")} ${line.str("unit")}")
                                if (line.isNull("estimatedUnitPrice")) Text("未估价")
                                else Text("参考单价：${line.optString("estimatedUnitPrice")} 元/${line.str("unit")} · ${line.str("priceSource")} · ${line.str("priceUpdatedAt")}")
                                if (batch.str("status") == "OPEN") {
                                    Field("本次估价（元/${line.str("unit")}）", estimatedPrices[lineId].orEmpty(), { estimatedPrices[lineId] = it })
                                    OutlinedButton(onClick = {
                                        scope.launch {
                                            try {
                                                val price = estimatedPrices[lineId].orEmpty()
                                                LocalApi.objectRequest("PUT", "/meals/$id/shopping/lines/$lineId/estimate", JSONObject()
                                                    .put("expectedMealVersion", current.getLong("version"))
                                                    .put("estimatedUnitPrice", if (price.isBlank()) JSONObject.NULL else price.toBigDecimal())
                                                    .put("source", if (price.isBlank()) JSONObject.NULL else "用户本次估价"))
                                                refresh++
                                            } catch (error: Throwable) { message = errorText(error) }
                                        }
                                    }) { Text("保存本次估价") }
                                }
                                Row { Checkbox(checked = checked[lineId] == true, onCheckedChange = { checked[lineId] = it }); Text("已买到") }
                                if (checked[lineId] == true) {
                                    Field("实际买到数量", bought[lineId].orEmpty(), { bought[lineId] = it })
                                    if (batch.str("status") == "OPEN") Field("实际单价（元/${line.str("unit")}），可不填", actualPrices[lineId].orEmpty(), { actualPrices[lineId] = it })
                                }
                            }
                        }
                    }
                    if (batch.str("status") == "OPEN") Button(onClick = {
                        scope.launch {
                            try {
                                val lineData = JSONArray().apply { lines.forEach { line ->
                                    val lineId = line.getLong("id")
                                    val item = JSONObject().put("lineId", lineId).put("checked", checked[lineId] == true)
                                    if (checked[lineId] == true) {
                                        item.put("boughtQuantity", bought[lineId].orEmpty().toBigDecimal())
                                        if (actualPrices[lineId].orEmpty().isNotBlank()) item.put("actualUnitPrice", actualPrices[lineId].orEmpty().toBigDecimal())
                                    }
                                    put(item)
                                } }
                                LocalApi.objectRequest("POST", "/meals/$id/purchases/complete", JSONObject().put("batchId", batch.getLong("batchId")).put("operationKey", "purchase-${batch.getLong("batchId")}").put("lines", lineData))
                                refresh++
                            } catch (error: Throwable) { message = errorText(error) }
                        }
                    }) { Text("采购完成并入库") }
                }
            }
            if (current.str("status") == "READY") Text("采购已完成。请到“烹饪”页生成并确认排程，再开始做饭。")
        }
    }
}
