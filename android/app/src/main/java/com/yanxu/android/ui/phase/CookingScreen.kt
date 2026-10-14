package com.yanxu.android.ui.phase

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.CookingEvents
import com.yanxu.android.data.list
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Intentionally plain controls: scheduling decisions live in the backend, not the UI. */
@Composable
fun CookingScreen() {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var meals by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selectedId by remember { mutableStateOf<Long?>(null) }
    var selectedMeal by remember { mutableStateOf<JSONObject?>(null) }
    var schedule by remember { mutableStateOf<JSONObject?>(null) }
    var scheduleFetchedAt by remember { mutableStateOf(0L) }
    var timerTick by remember { mutableIntStateOf(0) }
    var proposal by remember { mutableStateOf<JSONObject?>(null) }
    var mode by remember { mutableStateOf("SPEED") }
    var message by remember { mutableStateOf("") }

    LaunchedEffect(refresh, selectedId) {
        try {
            meals = LocalApi.arrayRequest("/meals").objects()
            selectedId?.let { id ->
                selectedMeal = LocalApi.objectRequest("GET", "/meals/$id")
                schedule = LocalApi.objectRequest("GET", "/meals/$id/schedule")
                scheduleFetchedAt = SystemClock.elapsedRealtime()
            }
            message = ""
        } catch (error: Throwable) { message = errorText(error) }
    }
    // The server remains the timer authority; polling also reflects changes from another device.
    LaunchedEffect(selectedId) {
        while (selectedId != null) { delay(5_000); refresh++ }
    }
    LaunchedEffect(Unit) { while (true) { delay(1_000); timerTick++ } }
    LaunchedEffect(selectedId) {
        val id = selectedId ?: return@LaunchedEffect
        while (true) {
            val changed = Channel<Unit>(Channel.CONFLATED)
            val socket = CookingEvents.connect(id, { changed.trySend(Unit) }, { changed.close() })
            try { for (ignored in changed) refresh++ }
            finally { socket.close(1000, "screen closed"); changed.close() }
            delay(3_000)
        }
    }
    PhaseColumn {
        Text("烹饪排程")
        if (message.isNotBlank()) Text(message)
        OutlinedButton(onClick = { refresh++ }) { Text("刷新") }
        meals.forEach { meal ->
            OutlinedButton(onClick = { selectedId = meal.getLong("id"); proposal = null }, modifier = Modifier.fillMaxWidth()) {
                Text("${meal.str("title")} · ${meal.str("status")}")
            }
        }
        selectedId?.let { id ->
            val meal = selectedMeal
            val current = schedule
            Text("当前聚餐：${meal?.str("title").orEmpty()}")
            if (meal?.str("status") in listOf("READY", "COOKING")) {
                Text("选择排程模式")
                listOf("SPEED" to "速度优先", "SIMPLE" to "操作紧凑", "QUALITY" to "集中出菜").forEach { (key, label) ->
                    OutlinedButton(onClick = { mode = key }) { Text("${if (mode == key) "✓ " else ""}$label") }
                }
                Button(onClick = {
                    scope.launch {
                        try {
                            val fresh = LocalApi.objectRequest("GET", "/meals/$id")
                            proposal = LocalApi.objectRequest("POST", "/meals/$id/schedule/proposals", JSONObject().put("expectedMealVersion", fresh.getLong("version")).put("mode", mode))
                            message = ""
                        } catch (error: Throwable) { message = errorText(error) }
                    }
                }) { Text(if (meal?.str("status") == "COOKING") "生成重排提案" else "生成排程提案") }
            }
            proposal?.let { next ->
                Text("提案 v${next.optInt("planVersion")} · ${next.str("solverStatus")}")
                if (next.str("solverStatus") in listOf("OPTIMAL", "FEASIBLE")) {
                    Text("预计用时 ${next.optInt("estimatedFinishSeconds")} 秒，请确认后采用。")
                    if (next.str("suggestedStartAt").isNotBlank()) Text("建议开始：${next.str("suggestedStartAt")}")
                    if (next.optLong("latenessSeconds") > 0) Text("预计迟到 ${next.optLong("latenessSeconds")} 秒；不会缩短必要步骤。")
                    Button(onClick = {
                        scope.launch {
                            try {
                                LocalApi.objectRequest("POST", "/meals/$id/schedule/proposals/${next.getLong("planId")}/adopt", JSONObject().put("expectedMealVersion", next.getLong("mealVersion")))
                                proposal = null; refresh++
                            } catch (error: Throwable) { message = errorText(error) }
                        }
                    }) { Text("确认采用此排程") }
                } else Text("没有可行方案，请检查厨房设备和菜谱步骤。")
            }
            if (meal?.str("status") == "READY" && current?.str("planState") == "ACTIVE") {
                Button(onClick = {
                    scope.launch {
                        try {
                            LocalApi.objectRequest("POST", "/meals/$id/start", JSONObject().put("operationKey", "start-$id"))
                            refresh++
                        } catch (error: Throwable) { message = errorText(error) }
                    }
                }) { Text("开始做饭并扣减库存") }
            }
            current?.let { plan ->
                Text("当前排程 v${plan.optInt("planVersion")} · ${plan.str("mode")} · ${plan.str("planState")}")
                if (plan.str("suggestedStartAt").isNotBlank()) Text("建议开始：${plan.str("suggestedStartAt")}")
                if (plan.str("estimatedFinishAt").isNotBlank()) Text("预计完成：${plan.str("estimatedFinishAt")}")
                plan.list("tasks").forEach { task ->
                    val elapsedSinceFetch = (SystemClock.elapsedRealtime() - scheduleFetchedAt).coerceAtLeast(0) / 1_000
                    val secondsLeft = if (task.str("state") == "RUNNING") (task.optInt("remainingSeconds") - elapsedSinceFetch).coerceAtLeast(0) else task.optInt("remainingSeconds").toLong()
                    @Suppress("UNUSED_VARIABLE") val recomposeTimer = timerTick
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Text("${task.str("dishName")} · 步骤 ${task.optInt("stepOrder")} · ${task.str("state")}")
                            Text(task.str("instruction"))
                            Text("计划 ${task.optInt("plannedStartSeconds")}–${task.optInt("plannedEndSeconds")} 秒；剩余 $secondsLeft 秒")
                            if (task.str("state") == "RUNNING" && secondsLeft == 0L) Text("计时已到，请确认步骤完成；系统不会自动标记完成。")
                            if (task.str("reminderNote").isNotBlank()) Text("提醒：${task.str("reminderNote")}")
                            if (meal?.str("status") == "COOKING" && task.str("state") in listOf("NOT_STARTED", "RUNNING")) {
                                val action = if (task.str("state") == "RUNNING") "complete" else "start"
                                Button(onClick = {
                                    scope.launch {
                                        try {
                                            LocalApi.objectRequest("POST", "/meals/$id/tasks/${task.getLong("id")}/$action", JSONObject().put("expectedVersion", task.getLong("version")))
                                            refresh++
                                        } catch (error: Throwable) { message = errorText(error) }
                                    }
                                }) { Text(if (action == "start") "开始步骤" else "完成步骤") }
                            }
                        }
                    }
                }
            }
        }
    }
}
