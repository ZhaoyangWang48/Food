package com.yanxu.android.ui.cooking

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

internal data class ScheduleTrack(val identity: String, val name: String, val tasks: List<CookingTask>, val slots: Map<Long, Int>) {
    val rows: Int get() = (slots.values.maxOrNull() ?: 0) + 1
}

/** No name-based identity: older responses without a menu item keep each task on its own track. */
internal fun scheduleTracks(tasks: List<CookingTask>): List<ScheduleTrack> = tasks
    .filter { it.start != null && it.end != null && it.start >= 0 && it.end > it.start }
    .groupBy { it.menuItemId?.let { id -> "menu-$id" } ?: "task-${it.id}" }
    .map { (identity, members) ->
        val ends = mutableListOf<Int>()
        val slots = members.sortedWith(compareBy({ it.start }, { it.id })).associate { task ->
            val free = ends.indexOfFirst { it <= requireNotNull(task.start) }
            val slot = if (free < 0) ends.size.also { ends.add(requireNotNull(task.end)) }
            else free.also { ends[it] = requireNotNull(task.end) }
            task.id to slot
        }
        ScheduleTrack(identity, members.first().dish, members, slots)
    }

internal fun scheduleClock(plan: ScheduleData, seconds: Int): String {
    val start = runCatching { LocalDateTime.parse(plan.suggestedStart) }.getOrNull()
    return start?.plusSeconds(seconds.toLong())?.format(DateTimeFormatter.ofPattern("HH:mm"))
        ?: clockText(seconds.toLong())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleTimeline(plan: ScheduleData) {
    val tracks = remember(plan.tasks) { scheduleTracks(plan.tasks) }
    val end = tracks.flatMap { it.tasks }.maxOfOrNull { requireNotNull(it.end) } ?: 0
    val secondsPerTick = when {
        end <= 15 * 60 -> 60
        end <= 90 * 60 -> 5 * 60
        else -> 10 * 60
    }
    val tickCount = (end + secondsPerTick - 1) / secondsPerTick
    val scale = 120f / secondsPerTick
    val axisWidth = (tickCount * 120 + 24).dp
    val scroll = rememberScrollState()
    var selectedId by rememberSaveable(plan.planId) { mutableStateOf<Long?>(null) }
    if (tracks.isEmpty()) {
        Text("当前步骤尚未排好时间，请重新安排。", color = FarmColors.Quiet)
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            TimelineLegend("动手操作", FarmColors.Selected)
            TimelineLegend("等待，可同时做别的", FarmColors.Honey)
        }
        Text(if (plan.suggestedStart.isBlank()) "从开始计时 · 横滑看后续" else "预计时刻 · 横滑看后续",
            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        Column(Modifier.fillMaxWidth().testTag("schedule-timeline")) {
            Row {
                Spacer(Modifier.width(88.dp))
                Box(Modifier.weight(1f).horizontalScroll(scroll).width(axisWidth).height(32.dp)) {
                    repeat(tickCount + 1) { tick ->
                        Text(scheduleClock(plan, tick * secondsPerTick),
                            Modifier.offset(x = (tick * 120).dp), style = MaterialTheme.typography.bodySmall,
                            color = FarmColors.Quiet)
                    }
                }
            }
            tracks.forEach { track ->
                key(track.identity) {
                    val height = (track.rows * 52 + 16).dp
                    Row(Modifier.fillMaxWidth().height(height)) {
                        Column(Modifier.width(88.dp).fillMaxHeight().padding(end = 10.dp, top = 6.dp),
                            verticalArrangement = Arrangement.Center) {
                            Text(track.name, style = MaterialTheme.typography.titleSmall,
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        Box(Modifier.weight(1f).horizontalScroll(scroll).width(axisWidth).fillMaxHeight()) {
                            Canvas(Modifier.fillMaxSize()) {
                                repeat(tickCount + 1) { tick ->
                                    val x = (tick * 120).dp.toPx()
                                    drawLine(FarmColors.Border, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
                                }
                                track.tasks.forEach { task ->
                                    task.dependencies.forEach dependency@{ order ->
                                        val dependency = track.tasks.singleOrNull { it.order == order } ?: return@dependency
                                        val x1 = (requireNotNull(dependency.end) * scale).dp.toPx()
                                        val x2 = (requireNotNull(task.start) * scale).dp.toPx()
                                        val y1 = (track.slots.getValue(dependency.id) * 52 + 30).dp.toPx()
                                        val y2 = (track.slots.getValue(task.id) * 52 + 30).dp.toPx()
                                        val midpoint = (x1 + x2) / 2
                                        drawLine(FarmColors.Quiet, Offset(x1, y1), Offset(midpoint, y1), 1.5.dp.toPx())
                                        drawLine(FarmColors.Quiet, Offset(midpoint, y1), Offset(midpoint, y2), 1.5.dp.toPx())
                                        drawLine(FarmColors.Quiet, Offset(midpoint, y2), Offset(x2, y2), 1.5.dp.toPx())
                                        drawLine(FarmColors.Quiet, Offset(x2 - 4.dp.toPx(), y2 - 3.dp.toPx()), Offset(x2, y2), 1.5.dp.toPx())
                                        drawLine(FarmColors.Quiet, Offset(x2 - 4.dp.toPx(), y2 + 3.dp.toPx()), Offset(x2, y2), 1.5.dp.toPx())
                                    }
                                }
                            }
                            track.tasks.forEach { task ->
                                val width = ((requireNotNull(task.end) - requireNotNull(task.start)) * scale).dp
                                val shape = RoundedCornerShape(4.dp)
                                Box(Modifier.offset(x = (requireNotNull(task.start) * scale).dp,
                                    y = (track.slots.getValue(task.id) * 52 + 8).dp)
                                    .width(width).height(44.dp)
                                    .background(if (task.active) FarmColors.Selected else FarmColors.Honey, shape)
                                    .border(1.dp, if (task.state == "COMPLETED") FarmColors.Olive else FarmColors.HoneyEdge, shape)
                                    .then(if (width >= 48.dp) Modifier.clickable(role = Role.Button) { selectedId = task.id } else Modifier)
                                    .padding(horizontal = 4.dp), contentAlignment = Alignment.CenterStart) {
                                    if (width >= 48.dp) Text(task.title, style = MaterialTheme.typography.bodySmall,
                                        color = FarmColors.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = FarmColors.Border)
                }
            }
        }
    }
    var listOpen by rememberSaveable(plan.planId) { mutableStateOf(false) }
    FarmExpandable("逐步查看", Glyph.List, listOpen, { listOpen = !listOpen }, "${plan.tasks.size} 步") {
        plan.tasks.sortedWith(compareBy({ it.start ?: Int.MAX_VALUE }, { it.id })).forEach { task ->
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).clickable(role = Role.Button) { selectedId = task.id },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Artwork(taskArt(task), Modifier.size(58.dp))
                Column(Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleMedium)
                    Text("${task.dish} · ${if (task.active) "动手" else "等待"}", style = MaterialTheme.typography.bodyMedium,
                        color = FarmColors.Quiet)
                    Text(task.start?.let { scheduleClock(plan, it) }.orEmpty() + " · " + clockText(task.duration.toLong()),
                        style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                }
                AppIcon(Glyph.Next, Modifier.size(20.dp), FarmColors.Quiet)
            }
        }
    }
    selectedId?.let { id ->
        plan.tasks.firstOrNull { it.id == id }?.let { task ->
            ModalBottomSheet(onDismissRequest = { selectedId = null },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = FarmColors.Surface) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Artwork(taskArt(task), Modifier.size(108.dp))
                        Column(Modifier.weight(1f)) {
                            Text(task.title, style = MaterialTheme.typography.headlineSmall)
                            Text(task.dish, style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
                            Text(if (task.active) "动手操作" else "等待时可以做其他菜", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    if (task.start != null && task.end != null) Text(
                        "${scheduleClock(plan, task.start)}–${scheduleClock(plan, task.end)} · ${clockText((task.end - task.start).toLong())}",
                        style = MaterialTheme.typography.titleMedium)
                    Text(task.instruction, style = MaterialTheme.typography.bodyLarge)
                    if (task.completionCriteria.isNotBlank()) Text("完成判断：${task.completionCriteria}")
                    if (task.equipment.isNotBlank()) Text("使用 ${task.equipment}", color = FarmColors.Quiet)
                    if (task.dependencies.isNotEmpty()) {
                        Text("前置步骤", style = MaterialTheme.typography.titleMedium)
                        task.dependencies.forEach { order ->
                            val previous = plan.tasks.singleOrNull { task.menuItemId != null && it.menuItemId == task.menuItemId && it.order == order }
                            if (previous == null) Text("本菜第 $order 步", color = FarmColors.Quiet)
                            else FarmRow(previous.title, Glyph.Check, { selectedId = previous.id })
                        }
                    }
                    if (task.safetyNote.isNotBlank()) Text(task.safetyNote, color = FarmColors.Error)
                    FarmButton("关闭详情", { selectedId = null }, primary = false)
                }
            }
        }
    }
}

@Composable
private fun TimelineLegend(text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(16.dp).background(color, RoundedCornerShape(3.dp)).border(1.dp, FarmColors.Border, RoundedCornerShape(3.dp)))
        Text(text, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
    }
}
