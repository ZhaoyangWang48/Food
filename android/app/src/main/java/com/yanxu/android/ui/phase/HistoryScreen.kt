package com.yanxu.android.ui.phase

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
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.list
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun HistoryScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var history by remember { mutableStateOf(emptyList<JSONObject>()) }
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selected by remember { mutableStateOf<JSONObject?>(null) }
    var selectedItemId by remember { mutableStateOf("") }
    var satisfaction by remember { mutableStateOf("") }
    var actualMinutes by remember { mutableStateOf("") }
    var difficulty by remember { mutableStateOf("") }
    var participantId by remember { mutableStateOf("") }
    var sentiment by remember { mutableStateOf("LIKE") }
    var reason by remember { mutableStateOf("") }
    var targetMealId by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf<JSONObject?>(null) }
    var profileId by remember { mutableStateOf<Long?>(null) }
    var suggestions by remember { mutableStateOf(emptyList<JSONObject>()) }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(refresh) {
        try {
            history = LocalApi.arrayRequest("/history").objects()
            profiles = LocalApi.arrayRequest("/profiles").objects()
            selected = selected?.let { old -> history.firstOrNull { it.getJSONObject("meal").getLong("id") == old.getJSONObject("meal").getLong("id") } }
        } catch (error: Throwable) { message = errorText(error) }
    }

    PhaseColumn {
        Text("餐后历史与反馈（基础操作界面）")
        if (message.isNotBlank()) Text(message)
        OutlinedButton(onClick = { refresh++ }) { Text("刷新历史") }
        history.forEach { row ->
            val meal = row.getJSONObject("meal")
            OutlinedButton(onClick = { selected = row; duration = null }, modifier = Modifier.fillMaxWidth()) {
                Text("${meal.str("title")} · #${meal.getLong("id")}")
            }
        }
        selected?.let { record ->
            val meal = record.getJSONObject("meal")
            val mealId = meal.getLong("id")
            Text("${meal.str("title")} · 菜单和反馈快照")
            record.list("participants").forEach { person -> Text("参与者 #${person.getLong("id")}：${person.str("displayName")}") }
            record.list("menu").forEach { item ->
                Text("菜品项 #${item.getLong("id")}：${item.str("recipeName")} ${item.optString("servings")} 份")
                OutlinedButton(onClick = { selectedItemId = item.getLong("id").toString(); scope.launch { try {
                    duration = LocalApi.objectRequest("GET", "/recipes/${item.getLong("recipeId")}/duration-estimate")
                } catch (error: Throwable) { message = errorText(error) } } }) { Text("查看用时建议") }
            }
            duration?.let { Text("有效样本 ${it.optInt("sampleCount")}；历史中位数 ${it.str("historicalMedianMinutes")} 分；建议 ${it.str("recommendedMinutes")} 分") }
            Text("采购记录 ${record.list("purchases").size} 项；烹饪步骤 ${record.list("cooking").size} 项；库存流水 ${record.list("inventory").size} 项")
            record.list("dishFeedback").forEach { Text("菜品项 #${it.getLong("menuItemId")}：满意度 ${it.str("satisfaction")}，实际 ${it.str("actualMinutes")} 分") }
            record.list("personFeedback").forEach { Text("参与者 #${it.getLong("participantId")} 对菜品项 #${it.getLong("menuItemId")}：${it.str("sentiment")}") }
            Field("菜品项编号", selectedItemId, { selectedItemId = it })
            Field("满意度 1–5，可空", satisfaction, { satisfaction = it })
            Field("实际用时（分钟），可空", actualMinutes, { actualMinutes = it })
            Field("制作难点，可空", difficulty, { difficulty = it })
            Button(onClick = { scope.launch { try {
                LocalApi.objectRequest("PUT", "/meals/$mealId/menu-items/${selectedItemId.toLong()}/feedback", JSONObject()
                    .put("satisfaction", if (satisfaction.isBlank()) JSONObject.NULL else satisfaction.toInt())
                    .put("actualMinutes", if (actualMinutes.isBlank()) JSONObject.NULL else actualMinutes.toInt())
                    .put("difficultyNote", difficulty))
                message = "菜品反馈已保存"; refresh++
            } catch (error: Throwable) { message = errorText(error) } } }) { Text("保存菜品反馈") }
            Field("参与者编号", participantId, { participantId = it })
            Field("喜欢程度 LIKE / NEUTRAL / DISLIKE", sentiment, { sentiment = it })
            Field("原因，可空", reason, { reason = it })
            Button(onClick = { scope.launch { try {
                LocalApi.objectRequest("PUT", "/meals/$mealId/menu-items/${selectedItemId.toLong()}/participants/${participantId.toLong()}/feedback",
                    JSONObject().put("sentiment", sentiment).put("reason", reason))
                message = "参与者反馈已保存"; refresh++
            } catch (error: Throwable) { message = errorText(error) } } }) { Text("保存参与者反馈") }
            Field("复制到草稿聚餐编号", targetMealId, { targetMealId = it })
            Button(onClick = { scope.launch { try {
                val target = LocalApi.objectRequest("GET", "/meals/${targetMealId.toLong()}")
                LocalApi.objectRequest("POST", "/meals/${targetMealId.toLong()}/copy-from-history/$mealId",
                    JSONObject().put("expectedVersion", target.getLong("version")))
                message = "历史菜单已复制，请到聚餐页复核"; refresh++
            } catch (error: Throwable) { message = errorText(error) } } }) { Text("复制菜单并重新校验") }
        }
        Text("口味偏好建议（不会自动改变过敏或禁食信息）")
        profiles.forEach { profile ->
            OutlinedButton(onClick = { profileId = profile.getLong("id"); scope.launch { try {
                suggestions = LocalApi.arrayRequest("/profiles/${profile.getLong("id")}/flavor-suggestions").objects()
            } catch (error: Throwable) { message = errorText(error) } } }) { Text("查看 ${profile.str("displayName")} 的建议") }
        }
        suggestions.forEach { suggestion ->
            Text("${suggestion.str("flavor")}：${suggestion.str("sentiment")}（喜欢 ${suggestion.optInt("likes")} / 不喜欢 ${suggestion.optInt("dislikes")}）")
            if (suggestion.str("sentiment") == "LIKE") Button(onClick = { scope.launch { try {
                val id = requireNotNull(profileId)
                val profile = LocalApi.arrayRequest("/profiles").objects().first { it.getLong("id") == id }
                LocalApi.objectRequest("POST", "/profiles/$id/flavor-suggestions/confirm",
                    JSONObject().put("expectedVersion", profile.getLong("version")).put("flavor", suggestion.str("flavor")))
                message = "已确认口味偏好"; refresh++
            } catch (error: Throwable) { message = errorText(error) } } }) { Text("确认加入偏好") }
        }
    }
}
