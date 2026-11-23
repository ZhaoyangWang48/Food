package com.yanxu.android.ui.cooking

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.style.TextOverflow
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.ui.records.MealTicketActivity
import kotlinx.coroutines.delay

@Composable
fun CookingSpace(vm: FoodViewModel, exit: () -> Unit, navigate: (String) -> Unit) {
    val state = vm.state
    val meal = state.meal ?: return
    val plan = state.schedule
    val activePlan = plan?.takeIf { it.state == "ACTIVE" }
    val tasks = plan?.tasks.orEmpty()
    val current = activePlan?.currentAction
    val task = current?.task
    val owner = LocalLifecycleOwner.current
    val actions = remember(meal.id) { vm.cookingActions(meal.id) }
    val speechError = cookingSpeechStatus(meal.id, vm.speech, task, plan?.nextAction?.task, tasks.filter { it.state == "RUNNING" }, state.fetchedAt)
    val reduced = LocalReduceMotion.current
    val scroll = rememberScrollState()
    val completed = meal.status == "COMPLETED"
    val ready = meal.status == "READY"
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
        completed -> { { FarmButton("查看餐后记录", { navigate("history") }, icon = Glyph.Book) } }
        activePlan == null -> { { FarmButton("制定排程计划", { navigate("schedule") }, icon = Glyph.Clock) } }
        activePlan.kitchenChanged && (ready || task?.state != "RUNNING") -> { { FarmButton("按当前厨具重新安排", { navigate("schedule") }, icon = Glyph.Clock) } }
        ready -> { { FarmButton("开始做饭", { perform("START_MEAL") }, Modifier.testTag("cook-start"), enabled = !blocked, busy = busy, icon = Glyph.Arrow) } }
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
        FarmHeader(when { completed -> "聚餐已完成"; ready -> "准备做饭"; else -> "正在做饭" }, exit)
        FarmPage(state = scroll, footer = footer) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(meal.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (activePlan != null) Text("${tasks.count { it.state == "COMPLETED" }} / ${tasks.size} 步",
                    style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            }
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
            actions.receipt?.let {
                Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
            }
            if (completed) {
                Artwork(Art.Cloche, Modifier.size(136.dp).align(Alignment.CenterHorizontally))
                FarmRow("制作像素饭票", Glyph.Book, { MealTicketActivity.open(context, meal.id) })
                FarmRow("照片与营养", Glyph.Camera, { navigate("photos") })
                return@FarmPage
            }
            if (activePlan == null) {
                Notice("请先生成并确认采用排程。")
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
                        Artwork(Art.PrepareTools, Modifier.size(156.dp).align(Alignment.CenterHorizontally))
                        Text(if (ready) "食材与计划已备好" else "等待下一项操作", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            if (ready) "开始后会按本餐用量扣减库存，并启动第一步。"
                            else activePlan.blockedReason.ifBlank { "检查并行等待，或查看完整计划。" },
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
                FarmExpandable("接下来", Glyph.Next, nextExpanded, { nextExpanded = !nextExpanded }, next.task.title) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Artwork(taskArt(next.task), Modifier.size(88.dp))
                        Column(Modifier.weight(1f)) {
                            Text(next.task.dish, style = MaterialTheme.typography.titleMedium)
                            if (next.task.instruction.isNotBlank()) Text(next.task.instruction, style = MaterialTheme.typography.bodyMedium)
                            if (next.reason.isNotBlank()) Text(next.reason, color = FarmColors.Quiet)
                        }
                    }
                }
            }
            if (!actions.storageBlocked) FarmRow("查看完整计划", Glyph.List, { navigate("plan") })
            FarmRow("申请重排", Glyph.Refresh, { navigate("schedule") })
        }
    }
    if (resetLocal) {
        ConfirmDialog(
            "恢复本机操作？", "请先在完整计划核对进度。系统会备份无法读取的本机记录。",
            "已核对并恢复", onDismiss = { resetLocal = false },
            onConfirm = { actions.clearCorruptAfterReview(); resetLocal = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CurrentCookingStep(task: CookingTask, fetchedAt: Long) {
    var details by rememberSaveable(task.id) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(task.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(task.dish, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            TextButton(onClick = { details = true }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                Text("完整做法", style = compactActionTextStyle())
                Spacer(Modifier.width(4.dp))
                AppIcon(Glyph.Next, Modifier.size(18.dp), FarmColors.Olive)
            }
        }
        Artwork(taskArt(task), Modifier.size(148.dp))
    }
    val heat = listOf(task.heatLevel, task.equipment).filter(String::isNotBlank).joinToString(" · ")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (heat.isNotBlank()) Text(heat, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        if (task.state == "RUNNING") TaskTimer(task, fetchedAt, solo = true)
        else Text("约 ${clockText(task.duration.toLong())}", style = MaterialTheme.typography.titleMedium, color = FarmColors.OliveDark)
    }
    if (task.shortTitle.isNotBlank() && task.instruction.isNotBlank()) Text(task.instruction, style = MaterialTheme.typography.bodyLarge)
    if (task.completionCriteria.isNotBlank()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            AppIcon(Glyph.Check, Modifier.size(24.dp), FarmColors.Olive)
            Text(task.completionCriteria, style = MaterialTheme.typography.titleMedium)
        }
    }
    if (task.safetyNote.isNotBlank()) Text(task.safetyNote, color = FarmColors.Error, style = MaterialTheme.typography.bodyMedium)
    if (task.timerSource == "LEGACY_LOCAL") Text("历史计时为估算，请以食物状态为准。", color = FarmColors.Quiet,
        style = MaterialTheme.typography.bodySmall)
    if (details) {
        ModalBottomSheet(onDismissRequest = { details = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = FarmColors.Surface) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(task.title, style = MaterialTheme.typography.headlineSmall)
                Artwork(taskArt(task), Modifier.size(144.dp).align(Alignment.CenterHorizontally))
                Text(task.instruction, style = MaterialTheme.typography.bodyLarge)
                if (task.completionCriteria.isNotBlank()) Text("完成判断：${task.completionCriteria}", style = MaterialTheme.typography.titleMedium)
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
                Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(task.dish, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            TaskTimer(task, fetchedAt, solo = true)
        }
        if (expanded || action.canExecute) {
            if (task.completionCriteria.isNotBlank()) Text(task.completionCriteria, style = MaterialTheme.typography.bodyMedium)
            FarmButton("检查完成", onAction, Modifier.testTag("cook-wait-${task.id}"), primary = false,
                enabled = !busy && action.canExecute)
            if (!action.canExecute && action.reason.isNotBlank()) Text(action.reason, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        }
        HorizontalDivider(color = FarmColors.Border)
    }
}

@Composable fun TaskTimer(task:CookingTask,fetchedAt:Long,large:Boolean=false,solo:Boolean=false){
    var now by remember{mutableLongStateOf(SystemClock.elapsedRealtime())}
    val owner=LocalLifecycleOwner.current
    LaunchedEffect(task.id,task.state,owner){owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){while(task.state=="RUNNING"){now=SystemClock.elapsedRealtime();delay(1000)}}}
    val left=remainingSeconds(task.remaining,fetchedAt,now)
    val view=LocalView.current;val haptics=LocalHaptics.current
    var announced by rememberSaveable(task.id){mutableStateOf(false)}
    LaunchedEffect(task.id,left==0L){if(left==0L&&!announced&&task.state=="RUNNING"){announced=true;if(haptics)view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)}}
    if(solo){
        Text(if(left==0L)"到时检查"else clockText(left),
            Modifier.semantics{liveRegion=LiveRegionMode.Polite},
            style=MaterialTheme.typography.titleLarge.copy(fontWeight=FontWeight.Bold,fontFeatureSettings="tnum"),
            color=FarmColors.OliveDark)
    }else if(large){
        Text(if(left==0L)"到时检查 · 以完成判断为准"else"剩余时间",Modifier.semantics{liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
            SoftSurface(Modifier.weight(1f),inset=true,radius=24.dp,padding=12.dp){
                BoxWithConstraints {val fontScale=LocalDensity.current.fontScale;val digits=clockText(left);val fitted=(maxWidth.value/(digits.length*.6f)/fontScale).coerceAtMost(64f);Text(digits,maxLines=1,style=TextStyle(fontSize=fitted.sp,fontWeight=FontWeight.Bold,fontFeatureSettings="tnum",letterSpacing=(-1).sp,color=FoodColors.Ink))}
            }
            if(LocalDensity.current.fontScale<=1.3f)SoftSurface(Modifier.size(68.dp),radius=34.dp,padding=20.dp){AppIcon(Glyph.Clock,Modifier.size(28.dp),FoodColors.Muted)}
        }
    }else Text(if(left==0L)"到时检查"else clockText(left),style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
}
