package com.yanxu.android.ui.cooking

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.ui.records.MealTicketActivity
import com.yanxu.android.ui.records.MealKeepsakeActions
import com.yanxu.android.ui.records.CompletedMenuNutrition
import kotlinx.coroutines.delay

@Composable
fun CookingSpace(vm: FoodViewModel, exit: () -> Unit, navigate: (String) -> Unit) {
    val state = vm.state
    val meal = state.meal ?: return
    val plan = state.schedule
    val activePlan = plan?.takeIf { it.state == "ACTIVE" }
    val tasks = plan?.tasks.orEmpty()
    val totalSteps = maxOf(activePlan?.totalTaskCount ?: 0, activePlan?.tasks?.size ?: 0)
    val completedSteps = maxOf(activePlan?.completedTaskCount ?: 0, tasks.count { it.state == "COMPLETED" })
    val current = activePlan?.currentAction
    val task = current?.task
    val owner = LocalLifecycleOwner.current
    val actions = remember(meal.id) { vm.cookingActions(meal.id) }
    val speechError = cookingSpeechStatus(meal.id, vm.speech, task, plan?.nextAction?.task, tasks.filter { it.state == "RUNNING" }, state.fetchedAt)
    val reduced = LocalReduceMotion.current
    val scroll = rememberScrollState()
    val completed = meal.status == "COMPLETED"
    val ready = meal.status == "READY"
    val needsShopping = meal.status == "SHOPPING" || (ready && (meal.capabilities?.stockShortage == true || actions.errorCode == "INSUFFICIENT_STOCK"))
    val context = androidx.compose.ui.platform.LocalContext.current
    var resetLocal by rememberSaveable { mutableStateOf(false) }
    var nextExpanded by rememberSaveable(task?.id) { mutableStateOf(false) }

    BackHandler(onBack = exit)
    LaunchedEffect(meal.id) { actions.recover() }
    LaunchedEffect(task?.id) { scroll.animateScrollTo(0, animationSpec = tween(if (reduced) 0 else 200)) }
    LaunchedEffect(meal.id, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val socket = CookingEvents.connect(meal.id, { vm.refresh() }, {})
            try { while (true) { vm.refresh(); delay(5000) } }
            finally { socket.close(1000, "cooking screen left") }
        }
    }

    fun perform(action: String, target: CookingTask? = null) {
        actions.submit(CookingCommand(meal.id, plan?.mealVersion ?: meal.version, action, target?.id, target?.version))
    }
    val waitingForRefresh = actions.confirmedCommand?.let { last ->
        if (last.action == "START_MEAL") ready else tasks.any { it.id == last.taskId && it.version == last.taskVersion }
    } == true
    val busy = actions.busy || waitingForRefresh
    val blocked = busy || actions.pending != null || actions.storageBlocked
    val footer: (@Composable () -> Unit)? = when {
        completed -> { { FarmButton("分享这一餐", { navigate("journal") }, icon = Glyph.Share) } }
        needsShopping -> { { FarmButton("查看采购清单", { actions.acknowledgeShortage(); navigate("shopping") }, icon = Glyph.Basket) } }
        activePlan == null -> { { FarmButton("制定排程计划", { navigate("schedule") }, icon = Glyph.Clock) } }
        activePlan.kitchenChanged && (ready || task?.state != "RUNNING") -> { { FarmButton("按当前厨具重新安排", { navigate("schedule") }, icon = Glyph.Clock) } }
        ready -> { { FarmButton("开始做饭", { perform("START_MEAL") }, Modifier.testTag("cook-start"),
            enabled = !blocked && meal.capabilities?.canStartCooking != false, busy = busy, icon = Glyph.Arrow) } }
        task != null -> { {
            val running = task.state == "RUNNING"
            FarmButton(
                if (!running) "开始这一步" else if (task.active) "这步完成" else "检查后继续",
                { perform(if (running) "ADVANCE" else "START", task) },
                Modifier.testTag("cook-current-${task.id}"),
                enabled = !blocked && current.canExecute, busy = busy, icon = if (running) Glyph.Check else Glyph.Arrow,
            )
        } }
        else -> null
    }
    Column(Modifier.fillMaxSize()) {
        FarmHeader(when { completed -> "聚餐已完成"; ready || needsShopping -> "准备做饭"; else -> "正在做饭" }, exit)
        FarmPage(state = scroll, footer = footer) {
            Text(meal.title, style = MaterialTheme.typography.titleLarge)
            if (!completed && !needsShopping) CookingProgress(completedSteps, totalSteps)
            state.error?.let { Notice(it, vm::refresh) }
            speechError?.let { Notice(it) }
            actions.error?.let { Notice(it) }
            if (actions.storageBlocked) {
                FarmRow("查看完整计划", Glyph.List, { navigate("plan") })
                FarmButton("已核对，恢复本机操作", { resetLocal = true }, primary = false)
            }
            if (actions.pending != null && !actions.busy) {
                FarmButton("核对并恢复这次操作", actions::recover, primary = false, icon = Glyph.Refresh)
            }
            if (needsShopping) {
                if (actions.errorCode != "INSUFFICIENT_STOCK") Notice("食材库存有缺口，补齐后可以重新安排做饭")
                return@FarmPage
            }
            if (completed) {
                FarmPanel(Modifier.fillMaxWidth()) {
                    if (meal.items.isEmpty()) {
                        Artwork(Art.Cloche, Modifier.size(126.dp).align(Alignment.CenterHorizontally))
                    } else {
                        DishStrip(meal.items, if (meal.items.size == 1) 132.dp else 94.dp)
                    }
                }
                MealKeepsakeActions("制作像素饭票", { navigate("photos") },
                    { MealTicketActivity.open(context, meal.id, MealTicketActivity.EntryPoint.COOKING) })
                FarmRow("查看餐后记录", Glyph.List, { navigate("history") })
                CompletedMenuNutrition(meal.id)
                return@FarmPage
            }
            if (activePlan == null) {
                Notice("请先生成并确认采用排程")
                return@FarmPage
            }
            if (ready) {
                if (meal.capabilities?.canStartCooking == false && !activePlan.kitchenChanged) {
                    meal.capabilities.startCookingReason.takeIf(String::isNotBlank)?.let { Notice(it) }
                }
                CookingPreparation(meal, activePlan)
                if (!actions.storageBlocked) FarmRow("查看完整计划", Glyph.List, { navigate("plan") })
                FarmRow("重新安排", Glyph.Refresh, { navigate("schedule") })
                return@FarmPage
            }
            AnimatedContent(
                targetState = current,
                transitionSpec = { fadeIn(tween(if (reduced) 0 else 180)) togetherWith fadeOut(tween(if (reduced) 0 else 100)) },
                contentKey = { it?.task?.id }, label = "current-task",
            ) { shown ->
                FarmPanel(Modifier.fillMaxWidth(), padding = 16.dp) {
                    val step = shown?.task
                    if (step == null) {
                        Text("等待下一项操作", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            activePlan.blockedReason.ifBlank { "检查并行等待，或查看完整计划" },
                            color = FarmColors.Quiet,
                        )
                    } else {
                        CurrentCookingStep(step, state.fetchedAt)
                        if (!shown.canExecute || !step.active) {
                            shown.reason.ifBlank { activePlan.blockedReason }.takeIf(String::isNotBlank)?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                            }
                        }
                    }
                }
            }
            if (activePlan.parallelWaiting.isNotEmpty()) {
                Text("并行等待", Modifier.testTag("cook-parallel-wait"), style = MaterialTheme.typography.titleLarge)
                activePlan.parallelWaiting.forEach { waiting ->
                    key(waiting.task.id) {
                        ParallelTaskRow(waiting, state.fetchedAt, blocked) { perform("COMPLETE", waiting.task) }
                    }
                }
            }
            activePlan.nextAction?.let { next ->
                FarmExpandable("接下来", Glyph.Clock, nextExpanded, { nextExpanded = !nextExpanded }, next.task.title) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Artwork(taskArt(next.task), Modifier.size(88.dp))
                        Column(Modifier.weight(1f)) {
                            Text(next.task.dish, style = MaterialTheme.typography.titleMedium)
                            if (next.task.instruction.isNotBlank()) Text(next.task.instruction.trimEnd('。'), style = MaterialTheme.typography.bodyMedium)
                            if (next.reason.isNotBlank()) Text(next.reason, color = FarmColors.Quiet)
                        }
                    }
                }
            }
            if (!actions.storageBlocked) FarmRow("查看完整计划", Glyph.List, { navigate("plan") })
            FarmRow("重新安排", Glyph.Refresh, { navigate("schedule") })
        }
    }
    if (resetLocal) {
        ConfirmDialog(
            "恢复本机操作？", "请先在完整计划核对进度。系统会备份无法读取的本机记录",
            "已核对并恢复", onDismiss = { resetLocal = false },
            onConfirm = { actions.clearCorruptAfterReview(); resetLocal = false },
        )
    }
}

@Composable
internal fun CookingProgress(completed: Int, total: Int, modifier: Modifier = Modifier) {
    if (total <= 0) return
    val finished = completed.coerceIn(0, total)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("做饭进度", style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
            Text("$finished / $total 步", style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
        }
        LinearProgressIndicator(progress = { finished.toFloat() / total }, modifier = Modifier.fillMaxWidth().height(4.dp),
            color = FarmColors.Amber, trackColor = FarmColors.AmberLight)
    }
}

@Composable
private fun CookingPreparation(meal: MealData, plan: ScheduleData) {
    FarmPanel(Modifier.fillMaxWidth(), padding = 14.dp) {
        Text(if (plan.kitchenChanged) "食材已备好" else "食材与计划已备好", style = MaterialTheme.typography.titleLarge)
        Surface(shape = CircleShape, color = FarmColors.AmberLight) {
            Row(Modifier.padding(horizontal = 9.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                AppIcon(Glyph.Kitchen, Modifier.size(16.dp), FarmColors.Ink)
                Text("单人厨房", style = MaterialTheme.typography.labelSmall, color = FarmColors.Ink)
            }
        }
        plan.finishSeconds?.takeIf { it > 0 && !plan.kitchenChanged }?.let { seconds ->
            Text("预计用时 ${plannedMinutes(seconds)}", style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
        }
        if (meal.items.isNotEmpty()) DishStrip(meal.items, 58.dp)
        Text(if (plan.kitchenChanged) "厨具数量已变化，请重新安排" else "开始后会按本餐用量扣减库存，并启动第一步",
            color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
    }
    if (!plan.kitchenChanged) FirstCookingSteps(plan)
}

@Composable
private fun DishStrip(items: List<MenuItem>, size: Dp) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = if (items.size == 1) Arrangement.Center else Arrangement.spacedBy(8.dp)) {
        items.forEach { item -> FarmDishArt(item.assetKey, item.name, Modifier.size(size)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrentCookingStep(task: CookingTask, fetchedAt: Long) {
    var details by rememberSaveable(task.id) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(task.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Text(task.dish, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            TextButton(onClick = { details = true }, contentPadding = PaddingValues(0.dp)) {
                Text("完整做法", style = MaterialTheme.typography.labelMedium)
            }
        }
        Artwork(taskArt(task), Modifier.size(106.dp))
    }
    val heat = listOf(task.heatLevel, task.equipment).filter(String::isNotBlank).joinToString(" · ")
    if (heat.isNotBlank()) Text(heat, style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
    if (task.state == "RUNNING") TaskTimer(task, fetchedAt, large = true)
    else if (task.duration > 0) Text("约 ${clockText(task.duration.toLong())}",
        style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"), color = FarmColors.OliveDark)
    val instruction = task.instruction.trimEnd('。')
    if (instruction.isNotBlank() && instruction != task.title.trimEnd('。')) {
        Text(instruction, style = MaterialTheme.typography.bodyLarge)
    }
    if (task.completionCriteria.isNotBlank()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            AppIcon(Glyph.Check, Modifier.size(24.dp), FarmColors.Olive)
            Text(task.completionCriteria.trimEnd('。'), style = MaterialTheme.typography.titleMedium)
        }
    }
    if (task.safetyNote.isNotBlank()) Text(task.safetyNote.trimEnd('。'), color = FarmColors.Error, style = MaterialTheme.typography.bodyMedium)
    if (task.timerSource == "LEGACY_LOCAL") Text("历史计时为估算，请以食物状态为准", color = FarmColors.Quiet,
        style = MaterialTheme.typography.bodySmall)
    if (details) {
        ModalBottomSheet(properties = warmSheetProperties, onDismissRequest = { details = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = FarmColors.Surface) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(task.title, style = MaterialTheme.typography.headlineSmall)
                Artwork(taskArt(task), Modifier.size(144.dp).align(Alignment.CenterHorizontally))
                Text(task.instruction.trimEnd('。'), style = MaterialTheme.typography.bodyLarge)
                if (task.completionCriteria.isNotBlank()) Text("完成判断：${task.completionCriteria.trimEnd('。')}", style = MaterialTheme.typography.titleMedium)
                listOf("操作技巧" to task.technique, "没做好怎么办" to task.troubleshooting, "提醒" to task.reminder)
                    .filter { it.second.isNotBlank() }.forEach { (title, body) ->
                        Text(title, style = MaterialTheme.typography.titleMedium)
                        Text(body, style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
                    }
                FarmButton("继续做饭", { details = false }, primary = false)
            }
        }
    }
}

@Composable
fun ParallelTaskRow(action: CookingAction, fetchedAt: Long, busy: Boolean, onAction: () -> Unit) {
    val task = action.task
    var expanded by rememberSaveable(task.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 82.dp).clickable { expanded = !expanded },
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Artwork(taskArt(task), Modifier.size(70.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(task.title, style = MaterialTheme.typography.titleMedium)
                Text(task.dish, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            }
            TaskTimer(task, fetchedAt, solo = true)
        }
        if (expanded || action.canExecute) {
            if (task.completionCriteria.isNotBlank()) Text(task.completionCriteria.trimEnd('。'), style = MaterialTheme.typography.bodyMedium)
            FarmButton("检查完成", onAction, Modifier.testTag("cook-wait-${task.id}"), primary = false,
                enabled = !busy && action.canExecute)
            if (!action.canExecute && action.reason.isNotBlank()) Text(action.reason, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        }
        HorizontalDivider(color = FarmColors.Border)
    }
}

@Composable
fun TaskTimer(task: CookingTask, fetchedAt: Long, large: Boolean = false, solo: Boolean = false) {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(task.id, task.state, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (task.state == "RUNNING") {
                now = SystemClock.elapsedRealtime()
                delay(1000)
            }
        }
    }
    val left = remainingSeconds(task.remaining, fetchedAt, now)
    val expired = left == 0L
    val view = LocalView.current
    val haptics = LocalHaptics.current
    var announced by rememberSaveable(task.id) { mutableStateOf(false) }
    LaunchedEffect(task.id, expired) {
        if (expired && !announced && task.state == "RUNNING") {
            announced = true
            if (haptics) view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        }
    }
    val accessibility = Modifier.semantics {
        if (expired) liveRegion = LiveRegionMode.Polite
        else contentDescription = "剩余 ${left / 60} 分 ${left % 60} 秒"
    }
    if (large && !expired) {
        Text("剩余时间", style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val digits = clockText(left)
            val fit = (maxWidth.value / (digits.length * .65f) / LocalDensity.current.fontScale).coerceAtMost(52f)
            Text(digits, accessibility, maxLines = 1, color = FarmColors.OliveDark,
                style = MaterialTheme.typography.displaySmall.copy(fontSize = fit.sp, lineHeight = (fit * 1.1f).sp, fontFeatureSettings = "tnum"))
        }
    } else {
        val style = when {
            large || solo -> MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
            else -> MaterialTheme.typography.bodyMedium
        }
        Text(if (expired) "到时检查" else clockText(left), accessibility,
            style = style.copy(fontFeatureSettings = "tnum"), color = FarmColors.OliveDark)
    }
}
