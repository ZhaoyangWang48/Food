package com.yanxu.android.ui.phase

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.list
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

@Composable
fun InsightsScreen() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    var meals by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var meal by remember { mutableStateOf<JSONObject?>(null) }
    var photos by remember { mutableStateOf(emptyList<JSONObject>()) }
    var nutrition by remember { mutableStateOf<JSONObject?>(null) }
    var draft by remember { mutableStateOf<JSONObject?>(null) }
    var analysis by remember { mutableStateOf<JSONObject?>(null) }
    var usage by remember { mutableStateOf<JSONObject?>(null) }
    var selectedPhotoId by remember { mutableStateOf<Long?>(null) }
    var prompt by remember { mutableStateOf("") }
    var occasion by remember { mutableStateOf("") }
    var serveAt by remember { mutableStateOf("") }
    var budget by remember { mutableStateOf("") }
    var recipeId by remember { mutableStateOf("") }
    var servings by remember { mutableStateOf("1") }
    var message by remember { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = selectedId
        if (uri != null && id != null) scope.launch {
            try { LocalApi.uploadPhoto(context, id, uri); message = "照片已上传"; refresh++ }
            catch (error: Throwable) { message = errorText(error) }
        }
    }

    LaunchedEffect(refresh, selectedId) {
        try {
            meals = LocalApi.arrayRequest("/meals").objects()
            val id = selectedId
            meal = id?.let { LocalApi.objectRequest("GET", "/meals/$it") }
            photos = id?.let { runCatching { LocalApi.arrayRequest("/meals/$it/photos").objects() }.getOrDefault(emptyList()) }.orEmpty()
            nutrition = id?.let { runCatching { LocalApi.objectRequest("GET", "/meals/$it/nutrition") }.getOrNull() }
        } catch (error: Throwable) { message = errorText(error) }
    }

    PhaseColumn {
        Text("AI 草稿、照片与营养（基础操作界面）")
        Text("模型建议仅供核对；食品安全不能仅凭照片判断。")
        if (message.isNotBlank()) Text(message)
        OutlinedButton(onClick = { refresh++ }) { Text("刷新") }
        OutlinedButton(onClick = { scope.launch { try { usage = LocalApi.objectRequest("GET", "/ai/usage") } catch (error: Throwable) { message = errorText(error) } } }) { Text("查看 AI 用量") }
        usage?.let { Text("已记录 ${it.optInt("recordedRequests")} 次；可计费 token 输入 ${it.optLong("promptTokens")} / 输出 ${it.optLong("completionTokens")}；已知费用估算 ${it.str("estimatedKnownCostCny")} 元（以供应商账单为准）") }
        meals.forEach { row ->
            OutlinedButton(onClick = { selectedId = row.getLong("id"); draft = null; analysis = null }, modifier = Modifier.fillMaxWidth()) {
                Text("${row.str("title")} · ${row.str("status")}")
            }
        }
        meal?.let { current ->
            val id = current.getLong("id")
            Text("已选：${current.str("title")}")
            if (current.str("status") == "DRAFT") {
                Field("自然语言要求", prompt, { prompt = it })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { scope.launch { try {
                        draft = LocalApi.objectRequest("POST", "/meals/$id/ai/scenario-drafts", JSONObject().put("operationKey", UUID.randomUUID().toString()).put("text", prompt))
                        message = "场景草稿已提交，请刷新状态"
                    } catch (error: Throwable) { message = errorText(error) } } }) { Text("解析场景") }
                    OutlinedButton(onClick = { scope.launch { try {
                        draft = LocalApi.objectRequest("POST", "/meals/$id/ai/menu-drafts", JSONObject().put("operationKey", UUID.randomUUID().toString()).put("text", prompt))
                        message = "菜单建议已提交，请刷新状态"
                    } catch (error: Throwable) { message = errorText(error) } } }) { Text("建议菜单") }
                }
                draft?.let { currentDraft ->
                    val draftId = currentDraft.getLong("id")
                    Text("草稿 #$draftId · ${currentDraft.str("status")}")
                    OutlinedButton(onClick = { scope.launch { try {
                        draft = LocalApi.objectRequest("GET", "/meals/$id/ai/drafts/$draftId")
                        val result = draft?.optJSONObject("result")
                        if (draft?.str("workflow") == "SCENARIO" && result != null) {
                            occasion = result.str("occasion"); serveAt = result.str("serveAt"); budget = result.str("budgetAmount")
                        }
                    } catch (error: Throwable) { message = errorText(error) } } }) { Text("刷新草稿") }
                    currentDraft.optJSONObject("result")?.let { Text(it.toString(2)) }
                    if (currentDraft.str("status") == "READY" && currentDraft.str("workflow") == "SCENARIO") {
                        Field("确认场景", occasion, { occasion = it })
                        Field("确认用餐时间，ISO 格式，可空", serveAt, { serveAt = it })
                        Field("确认预算，可空", budget, { budget = it })
                        Button(onClick = { scope.launch { try {
                            val body = JSONObject().put("expectedVersion", current.getLong("version")).put("occasion", occasion)
                                .put("serveAt", if (serveAt.isBlank()) JSONObject.NULL else serveAt)
                                .put("budgetAmount", if (budget.isBlank()) JSONObject.NULL else budget.toBigDecimal())
                            LocalApi.objectRequest("POST", "/meals/$id/ai/drafts/$draftId/apply-scenario", body)
                            message = "场景已确认"; refresh++
                        } catch (error: Throwable) { message = errorText(error) } } }) { Text("确认并应用场景") }
                    }
                    if (currentDraft.str("status") == "READY" && currentDraft.str("workflow") == "MENU") {
                        Button(onClick = { scope.launch { try {
                            LocalApi.objectRequest("POST", "/meals/$id/ai/drafts/$draftId/apply-menu", JSONObject().put("expectedVersion", current.getLong("version")))
                            message = "建议菜单已确认"; refresh++
                        } catch (error: Throwable) { message = errorText(error) } } }) { Text("确认并应用菜单") }
                    }
                }
            }
            Text("本餐菜谱：${current.list("items").joinToString("、") { "${it.getLong("recipeId")}:${it.str("recipeName")}" }}")
            Button(onClick = { picker.launch("image/*") }) { Text("选取照片上传") }
            photos.forEach { photo ->
                val photoId = photo.getLong("id")
                OutlinedButton(onClick = { selectedPhotoId = photoId; analysis = null }) { Text("照片 #$photoId · ${photo.str("mimeType")}") }
            }
            selectedPhotoId?.let { photoId ->
                Text("已选照片 #$photoId")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { scope.launch { try {
                        analysis = LocalApi.objectRequest("POST", "/meals/$id/photos/$photoId/analyze")
                    } catch (error: Throwable) { message = errorText(error) } } }) { Text("观察照片") }
                    OutlinedButton(onClick = { scope.launch { try {
                        analysis = LocalApi.objectRequest("GET", "/meals/$id/photos/$photoId/analysis")
                    } catch (error: Throwable) { message = errorText(error) } } }) { Text("查看结果") }
                }
                analysis?.let { result ->
                    Text("状态：${result.str("status")}；候选菜谱：${result.str("candidateRecipeId")}")
                    Text("可见线索：${result.optJSONArray("observations") ?: "无"}")
                    Text("需人工核对：${result.optJSONArray("needsReview") ?: "无"}")
                }
                Field("确认菜谱编号", recipeId, { recipeId = it })
                Field("实际食用份数", servings, { servings = it })
                Button(onClick = { scope.launch { try {
                    LocalApi.objectRequest("PUT", "/meals/$id/photos/$photoId/food-entry",
                        JSONObject().put("recipeId", recipeId.toLong()).put("consumedServings", servings.toBigDecimal()))
                    message = "已确认；缺失营养数据会显示未知"; refresh++
                } catch (error: Throwable) { message = errorText(error) } } }) { Text("确认菜品与份数") }
                OutlinedButton(onClick = { scope.launch { try {
                    LocalApi.objectRequest("DELETE", "/meals/$id/photos/$photoId")
                    selectedPhotoId = null; analysis = null; refresh++
                } catch (error: Throwable) { message = errorText(error) } } }) { Text("删除照片及分析") }
            }
            nutrition?.let { totals ->
                Text("已知热量小计：${totals.optString("knownKcalSubtotal")} kcal；未知项：${totals.optInt("unknownEntryCount")}")
                totals.list("entries").forEach { entry -> Text("照片 #${entry.getLong("photoId")}：${entry.getJSONObject("nutrition").str("status")}") }
            }
        }
    }
}
