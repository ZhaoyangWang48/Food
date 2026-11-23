package com.yanxu.android.ui.cooking

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import kotlinx.coroutines.CancellationException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private enum class SingleStrategy(val label: String, val summary: String) {
    SIMPLE("紧凑安排", "兼顾总时长，让可执行的步骤尽早开始。"),
    SPEED("省时优先", "优先尽快完成所有任务。"),
    QUALITY("品质优先", "优先安排出菜时序。"),
}

private fun ScheduleData.isFeasible() = solver in setOf("OPTIMAL", "FEASIBLE")

@Composable
fun ScheduleScreen(
    vm: FoodViewModel, preview: (Long) -> Unit, openPlan: () -> Unit, dual: () -> Unit, editKitchen: () -> Unit, enter: () -> Unit,
) {
    val state = vm.state
    val meal = state.meal ?: return
    val active = state.schedule?.takeIf { it.state == "ACTIVE" && !it.kitchenChanged }
    var mode by rememberSaveable(meal.id) { mutableStateOf<String?>(null) }
    var proposalId by rememberSaveable(meal.id) { mutableStateOf<Long?>(null) }
    var proposal by remember(meal.id) { mutableStateOf<ScheduleData?>(null) }
    var proposalError by remember(meal.id) { mutableStateOf<String?>(null) }
    var retry by remember(meal.id) { mutableIntStateOf(0) }
    var showSteps by rememberSaveable(meal.id, proposalId) { mutableStateOf(false) }
    var showStrategy by rememberSaveable(meal.id) { mutableStateOf<String?>(null) }
    var showOptions by rememberSaveable(meal.id) { mutableStateOf(false) }
    var arranging by remember(meal.id) { mutableStateOf(false) }

    LaunchedEffect(state.submitting) {
        if (!state.submitting) arranging = false
    }

    LaunchedEffect(meal.id, proposalId, retry, active?.planId) {
        val id = proposalId ?: return@LaunchedEffect
        if (active?.planId == id) {
            proposal = null
            proposalId = null
            proposalError = null
            mode = null
            return@LaunchedEffect
        }
        if (proposal?.planId == id) return@LaunchedEffect
        proposalError = null
        try {
            proposal = vm.repository.proposal(meal.id, id)
            if (proposal?.state == "ACTIVE") {
                proposal = null
                proposalId = null
                vm.refresh()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            proposalError = if (e.status == 404) "原提案已不可用，请重新生成。" else "提案读取失败，请重试。"
            if (e.status == 404) proposalId = null
        } catch (_: Exception) {
            proposalError = "提案读取失败，请重试。"
        }
    }

    val candidate = proposal
    val canPropose = meal.cookingMode != "DUAL" && meal.status in setOf("READY", "COOKING")
    val restoring = proposalId != null && candidate == null && proposalError == null
    val strategy = SingleStrategy.entries.find { it.name == (mode ?: active?.mode) }
    var prompted by rememberSaveable(meal.id) { mutableStateOf(false) }
    LaunchedEffect(meal.id, canPropose, active?.planId, state.loading) {
        if (canPropose && !state.loading && active == null && mode == null && !prompted) {
            prompted = true
            showStrategy = ""
        }
    }
    fun arrange() {
        val choice = strategy ?: return
        if (mode == null || state.submitting || arranging) return
        arranging = true
        vm.action("做饭安排已确认") {
            val generated = vm.repository.propose(meal, choice.name)
            proposal = generated
            proposalId = generated.planId
            proposalError = null
            showSteps = false
            if (!generated.isFeasible()) throw IllegalStateException(generated.blockedReason.ifBlank { "暂时排不开这一餐。可以换种安排，或调整菜单和厨具。" })
            vm.repository.adopt(generated)
            proposal = null
            proposalId = null
            mode = null
        }
    }

    val footer: (@Composable () -> Unit)? = when {
        meal.cookingMode == "DUAL" -> { { FarmButton("进入双人厨房", dual, icon = Glyph.People) } }
        !canPropose -> null
        active != null && mode == null -> { { FarmButton("进入做饭空间", enter, enabled = !state.submitting, icon = Glyph.Arrow) } }
        mode == null -> { { FarmButton("选择安排", { showStrategy = "" }, enabled = !state.submitting, icon = Glyph.Clock) } }
        else -> { {
            FarmButton(if (active == null) "安排这一餐" else "重新安排后续", ::arrange,
                Modifier.testTag("schedule-generate"), enabled = !restoring && !state.submitting,
                busy = arranging && state.submitting, icon = Glyph.Clock)
        } }
    }
    FarmPage(footer = footer) {
        Text(meal.title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        state.error?.let { Notice(it, vm::refresh) }
        if (meal.cookingMode == "DUAL") {
            return@FarmPage
        }
        if (state.schedule?.kitchenChanged == true) Notice("厨具数量已变化，请按当前厨房重新安排。")
        if (!canPropose) Notice("请先确认菜单并备齐食材，再制定排程。")
        val shown = candidate ?: active
        if (shown != null) {
            FarmPanel(Modifier.fillMaxWidth(), selected = shown.isFeasible(), padding = 16.dp) {
                PlanSummary(meal, shown)
            }
            if (shown.isFeasible()) {
                Text("先这样做", style = MaterialTheme.typography.titleLarge)
                shown.tasks.filter { it.state != "COMPLETED" }.sortedWith(compareBy({ it.start ?: Int.MAX_VALUE }, { it.id }))
                    .take(2).forEach { task ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Artwork(taskArt(task), Modifier.size(68.dp))
                            Column(Modifier.weight(1f)) {
                                Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${task.dish} · ${if (task.active) "动手" else "等待"}", style = MaterialTheme.typography.bodyMedium,
                                    color = FarmColors.Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
            }
            if (candidate != null) {
                when {
                    candidate.mealVersion != meal.version -> Notice("提案已过期，请重新生成并核对。")
                    !candidate.isFeasible() -> Text(
                        if (candidate.solver == "INFEASIBLE") candidate.blockedReason.ifBlank { "请检查菜谱依赖与厨具数量。" } else "尚未找到可采用的计划，可以重新生成。",
                        color = FarmColors.Quiet,
                    )
                    meal.status == "COOKING" -> Text("本次只调整未开始的步骤。", color = FarmColors.Quiet)
                }
                FarmExpandable("完整时间线", Glyph.List, showSteps, { showSteps = !showSteps }, "${shown.tasks.size} 步") {
                    ScheduleTimeline(shown)
                }
            }
            if (active != null) FarmRow("本餐完整计划", Glyph.List, openPlan, enabled = !state.submitting)
            if (meal.status == "READY") RehearsalEntry(meal, shown, preview, state.submitting)
        } else if (!restoring) {
            FarmPanel(Modifier.fillMaxWidth()) {
                Artwork(Art.PrepareTools, Modifier.size(144.dp).align(Alignment.CenterHorizontally))
                Text(if (meal.serveAt.isBlank()) "食材已备齐，来安排做饭" else "开饭目标 ${displayTime(meal.serveAt)}",
                    style = MaterialTheme.typography.titleLarge)
                Text("${meal.items.size} 道菜", color = FarmColors.Quiet, style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (restoring) BusyState()
        proposalError?.let { message ->
            if (proposalId != null) Notice(message) { retry++ } else Notice(message)
        }
        if (canPropose && (candidate?.solver == "INFEASIBLE" || state.error?.contains("厨房设备") == true)) {
            FarmRow("调整厨具数量", Glyph.Kitchen, editKitchen, enabled = !state.submitting)
        }
        if (canPropose) {
            if (strategy != null) Text("安排方式：" + strategy.label, style = MaterialTheme.typography.bodyLarge)
            if (strategy != null || active != null) FarmRow(
                if (active == null) "更换安排方式" else "重新选择安排方式", Glyph.Clock,
                { showStrategy = strategy?.name ?: "" }, enabled = !state.submitting,
            )
        }
        if (meal.status == "READY" || shown != null) {
            FarmRow("更多安排", Glyph.List, { showOptions = true })
            if (showOptions) FarmOptionsDialog("更多安排", { showOptions = false }) {
                if (meal.status == "READY") FarmRow("开启双人厨房", Glyph.People, { showOptions = false; dual() }, enabled = !state.submitting)
                if (active != null && mode != null) FarmRow("进入做饭空间", Glyph.Kitchen, { showOptions = false; enter() }, enabled = !state.submitting)
            }
        }
    }
    if (canPropose && showStrategy != null) {
        AlertDialog(
            onDismissRequest = { showStrategy = null },
            title = { Text("选择安排") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SingleStrategy.entries.forEach { choice ->
                        FarmChoice(choice.label, showStrategy == choice.name, { showStrategy = choice.name }, Modifier.fillMaxWidth())
                        if (showStrategy == choice.name) Text(choice.summary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !showStrategy.isNullOrBlank(), onClick = {
                    val selected = showStrategy
                    if (candidate?.mode != selected) {
                        proposal = null
                        proposalId = null
                        proposalError = null
                    }
                    mode = selected
                    showStrategy = null
                }) { Text("选好") }
            },
            dismissButton = { TextButton(onClick = { showStrategy = null }) { Text("取消") } },
            containerColor = FarmColors.Surface,
        )
    }
}

@Composable
fun PlanScreen(vm: FoodViewModel, preview: (Long) -> Unit) {
    val plan = vm.state.schedule?.takeIf { it.state == "ACTIVE" }
    val meal = vm.state.meal
    val canPreview = plan != null && meal != null && meal.status == "READY" && plan.isFeasible() && plan.tasks.all { it.state == "NOT_STARTED" }
    FarmPage(footer = if (canPreview) ({ RehearsalEntry(requireNotNull(meal), requireNotNull(plan), preview, vm.state.submitting) }) else null) {
        if (plan == null) {
            Notice("尚无正式计划")
        } else {
            meal?.let { FarmPanel(Modifier.fillMaxWidth()) { PlanSummary(it, plan) } }
            Text("${plan.tasks.count { it.state == "COMPLETED" }} / ${plan.tasks.size} 步已完成",
                style = MaterialTheme.typography.titleMedium)
            ScheduleTimeline(plan)
        }
    }
}

@Composable
private fun RehearsalEntry(meal: MealData, plan: ScheduleData, preview: (Long) -> Unit, busy: Boolean) {
    val id = plan.planId ?: return
    val reason = when {
        meal.status != "READY" || plan.tasks.any { it.state != "NOT_STARTED" } -> "完整计划彩排在开工前可用。"
        plan.state == "PROPOSED" && plan.mealVersion != meal.version -> "请重新生成提案后彩排。"
        plan.state !in setOf("PROPOSED", "ACTIVE") || !plan.isFeasible() ||
            (plan.finishSeconds ?: 0) <= 0 || plan.tasks.isEmpty() -> "本餐需要一份完整可行的计划。"
        else -> null
    }
    if (reason == null) FarmButton("开饭彩排", { preview(id) }, primary = false, enabled = !busy, icon = Glyph.Clock)
    else if (plan.state == "PROPOSED" && plan.mealVersion != meal.version) Text("请重新安排后再彩排。", color = FarmColors.Quiet)
}

@Composable
private fun PlanSummary(meal: MealData, plan: ScheduleData) {
    val duration = plan.finishSeconds?.let { "${(it.toLong() + 59) / 60} 分钟" }
    val finish = runCatching {
        val time=if(plan.finishAt.isNotBlank()) LocalDateTime.parse(plan.finishAt)
            else LocalDateTime.parse(plan.suggestedStart).plusSeconds(requireNotNull(plan.finishSeconds).toLong())
        time.format(DateTimeFormatter.ofPattern("HH:mm"))
    }.getOrNull()
    Text(when {
        finish != null -> "预计 $finish 开饭"
        duration != null -> "大约 $duration 做好"
        else -> "暂时排不开这一餐"
    }, style = MaterialTheme.typography.headlineSmall)
    if (duration != null && finish != null) Text("准备时间约 $duration", style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
    if (plan.suggestedStart.isNotBlank()) Text("建议 ${displayTime(plan.suggestedStart)} 开始", style = MaterialTheme.typography.bodyLarge)
    if ((plan.lateness ?: 0) > 0) Text("比目标开饭时间晚 ${((plan.lateness ?: 0) + 59) / 60} 分钟", color = FarmColors.Error)
    if (meal.status == "COOKING") {
        val blockers = (listOf(plan.blockedReason) +
            listOfNotNull(plan.currentAction?.takeIf { !it.canExecute }?.reason, plan.nextAction?.takeIf { !it.canExecute }?.reason))
            .filter(String::isNotBlank).distinct()
        blockers.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Error) }
    }
    val brokenTiming = plan.tasks.count { it.start != null && it.end != null && it.end < it.start }
    if (brokenTiming > 0) Text("$brokenTiming 个步骤时间有误，请重新安排。", color = FarmColors.Error)
}
