package com.yanxu.android.ui.cooking

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import org.json.JSONObject

/** Scene inputs are snapshots: ownership uses task IDs, and dishes use menu-item IDs, never names. */
@Composable
internal fun KitchenScene(
    room: JSONObject, members: List<JSONObject>, assignments: Map<Long, Long>, tasks: List<JSONObject>,
    assets: Map<Long, String> = emptyMap(), fetchedAt: Long? = null,
    startExpanded: Boolean = false, showToggle: Boolean = true,
) {
    val completed = room.str("state") == "COMPLETED"
    var expanded by rememberSaveable(room.optLong("sessionId")) { mutableStateOf(startExpanded || completed) }
    var equipmentOpen by rememberSaveable(room.optLong("sessionId")) { mutableStateOf(false) }
    val done = completedKitchenDishes(tasks)
    Column(Modifier.fillMaxWidth().testTag("dual-scene"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showToggle) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("共同厨房", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.testTag("dual-shared-kitchen")) {
                Text(if (expanded) "收起" else "展开")
            }
        }
        if (expanded || !showToggle) {
            if (completed) {
                Text("上菜啦 · ${done.size} 道", style = MaterialTheme.typography.headlineSmall)
                DualServing(done, assets, large = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    members.forEach { member ->
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            DualAvatar(member, Modifier.size(76.dp))
                            Text(member.str("displayName"), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                FarmExpandable("查看厨房与分工", Glyph.Kitchen, equipmentOpen, { equipmentOpen = !equipmentOpen }) {
                    DualKitchenBoard(room, members, assignments, tasks, assets)
                }
            } else {
                DualKitchenBoard(room, members, assignments, tasks, assets)
                tasks.filter { it.str("state") == "RUNNING" && !it.optBoolean("activeCook") }.forEach { task ->
                    val owner = members.firstOrNull { it.optLong("id") == assignments[task.optLong("id")] }
                    key(task.optLong("id")) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Artwork(taskArt(task.toCookingTask()), Modifier.size(56.dp))
                            Column(Modifier.weight(1f)) {
                                Text("等待检查 · ${task.str("dishName")}" + (owner?.let { " · ${it.str("displayName")}" } ?: ""),
                                    style = MaterialTheme.typography.bodyMedium)
                                if (fetchedAt != null) TaskTimer(task.toCookingTask(), fetchedAt, solo = true)
                            }
                        }
                    }
                }
            }
            if (tasks.any { it.optLong("menuItemId") <= 0 }) Text("部分菜品状态待同步", color = FarmColors.Quiet)
        }
    }
}

@Composable
private fun DualKitchenBoard(
    room: JSONObject, members: List<JSONObject>, assignments: Map<Long, Long>, tasks: List<JSONObject>, assets: Map<Long, String>,
) {
    val equipment = room.list("equipment").filter { it.optInt("capacity") > 0 }
    val running = tasks.filter { it.str("state") == "RUNNING" }
    val done = completedKitchenDishes(tasks)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).honeyWood()
        .border(1.dp, FarmColors.HoneyEdge, RoundedCornerShape(8.dp)).testTag("dual-kitchen-board")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("厨具区", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("${equipment.sumOf { it.optInt("inUse") }} 处占用", style = MaterialTheme.typography.bodySmall)
        }
        if (equipment.isEmpty()) Text("暂无厨具记录", Modifier.padding(12.dp), color = FarmColors.Quiet)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)
            .testTag("dual-equipment"), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            equipment.forEach { slot ->
                key(slot.str("resource")) { DualEquipment(slot) }
            }
        }
        DualCounterEdge()
        Text("两人工作台", Modifier.padding(start = 12.dp, top = 7.dp), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            members.forEach { member ->
                val memberId = member.optLong("id")
                val owned = running.filter { assignments[it.optLong("id")] == memberId }
                val active = owned.firstOrNull { it.optBoolean("activeCook") } ?: owned.firstOrNull()
                key(memberId) {
                    Column(Modifier.weight(1f).testTag("dual-workbench-$memberId"), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth().height(92.dp), verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.Center) {
                            DualAvatar(member, Modifier.size(78.dp))
                            Box(Modifier.weight(1f).height(80.dp), contentAlignment = Alignment.Center) {
                                Artwork(active?.let { taskArt(it.toCookingTask()) } ?: Art.CutTools, Modifier.size(72.dp))
                            }
                        }
                        Text(member.str("displayName") + if (memberId == room.optLong("myMemberId")) " · 我" else "",
                            style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(when {
                            member.str("state") == "LEFT" -> "已离开"
                            active != null -> active.str("shortTitle").ifBlank { active.str("instruction") }
                            room.str("state") == "COMPLETED" -> "已完成"
                            else -> "等待下一步"
                        }, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (!member.optBoolean("connected") && member.str("state") == "ACTIVE")
                            Text("暂时离线", style = MaterialTheme.typography.bodySmall, color = FarmColors.Error)
                    }
                }
            }
        }
        DualCounterEdge()
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("上菜区", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text("已完成 ${done.size} 道", style = MaterialTheme.typography.bodySmall)
        }
        DualServing(done, assets, large = false)
        DualCounterEdge()
    }
}

@Composable
private fun DualEquipment(slot: JSONObject) {
    val resource = slot.str("resource")
    val occupied = slot.optInt("inUse").coerceAtLeast(0)
    val capacity = slot.optInt("capacity")
    Column(Modifier.width(88.dp).testTag("dual-equipment-$resource")
        .semantics { contentDescription = "${slot.str("label")}，占用 $occupied/$capacity" },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(82.dp), contentAlignment = Alignment.Center) {
            // The registry's burner bitmap includes fire. Draw an unlit recognizable support for idle burners.
            if (resource == "BURNER") DualBurner(occupied > 0, Modifier.size(80.dp))
            else KitchenAsset(resource, Modifier.size(78.dp))
        }
        Text(slot.str("label"), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        Text(if (occupied == 0) "空闲 · $capacity" else "占用 $occupied/$capacity", style = MaterialTheme.typography.bodySmall,
            color = if (occupied > 0) FarmColors.OliveDark else FarmColors.Quiet, textAlign = TextAlign.Center)
        Text(slot.textList("holders").joinToString("、").ifBlank { " " }, style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DualServing(dishes: List<JSONObject>, assets: Map<Long, String>, large: Boolean) {
    if (dishes.isEmpty()) Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.size(72.dp, 52.dp)) {
            drawOval(FarmColors.Border, Offset(0f, size.height * .25f), Size(size.width, size.height * .6f))
            drawOval(FarmColors.Surface, Offset(size.width * .03f, size.height * .20f), Size(size.width * .94f, size.height * .58f))
            drawOval(FarmColors.HoneyEdge, Offset(size.width * .12f, size.height * .30f), Size(size.width * .76f, size.height * .37f), style = Stroke(1.5.dp.toPx()))
        }
        Text("还没有完成的菜品", color = FarmColors.Quiet)
    } else if (large) dishes.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            row.forEach { dish -> DualServedDish(dish, assets, Modifier.weight(1f), large = true) }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    } else Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        dishes.forEach { dish -> DualServedDish(dish, assets, Modifier.width(112.dp), large = false) }
    }
}

@Composable
private fun DualServedDish(dish: JSONObject, assets: Map<Long, String>, modifier: Modifier, large: Boolean) {
    val id = dish.optLong("menuItemId")
    Column(modifier.testTag("dual-served-$id"), horizontalAlignment = Alignment.CenterHorizontally) {
        FarmDishArt(assets[id], dish.str("dishName"), Modifier.fillMaxWidth().height(if (large) 132.dp else 78.dp))
        Text("${dish.str("dishName")} · 已完成", style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center)
    }
}

@Composable
private fun DualCounterEdge() {
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        drawRect(FarmColors.HoneyEdge)
        drawLine(FarmColors.Ink.copy(alpha = .22f), Offset(0f, size.height * .8f), Offset(size.width, size.height * .8f), 2.dp.toPx())
        drawLine(FarmColors.Surface.copy(alpha = .65f), Offset.Zero, Offset(size.width, 0f), 2.dp.toPx())
    }
}

@Composable
private fun DualBurner(lit: Boolean, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = if (lit) "在用炉灶" else "无火炉灶" }) {
        drawRect(FarmColors.Quiet, Offset(size.width * .06f, size.height * .30f), Size(size.width * .88f, size.height * .55f))
        drawRect(FarmColors.Border, Offset(size.width * .09f, size.height * .27f), Size(size.width * .82f, size.height * .51f))
        drawOval(FarmColors.Ink, Offset(size.width * .23f, size.height * .32f), Size(size.width * .54f, size.height * .36f))
        drawOval(if (lit) FarmColors.HoneyEdge else FarmColors.Border,
            Offset(size.width * .33f, size.height * .39f), Size(size.width * .34f, size.height * .22f), style = Stroke(3.dp.toPx()))
        val center = Offset(size.width * .5f, size.height * .5f)
        listOf(.16f to .30f, .84f to .30f, .16f to .71f, .84f to .71f).forEach { (x, y) ->
            val end = Offset(size.width * x, size.height * y)
            drawLine(FarmColors.Ink, center + (end - center) * .4f, end, 5.dp.toPx())
        }
    }
}

@Composable
internal fun DualAvatar(member: JSONObject, modifier: Modifier) {
    PixelAsset(member.str("avatarKey").ifBlank { "avatar.adult.neutral" }, "${member.str("displayName")}的头像", modifier)
}

@Composable
internal fun DualEnrollmentArt(avatar: String, joining: Boolean) {
    Column(Modifier.fillMaxWidth().honeyWood().clip(RoundedCornerShape(8.dp)), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.height(156.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            PixelAsset(avatar, "我的头像", Modifier.size(126.dp))
            PixelAsset("avatar.adult.feminine", "搭档示意", Modifier.size(126.dp))
        }
        DualCounterEdge()
    }
    Text(if (joining) "和搭档一起做饭" else "邀请搭档来厨房", style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun DualAssignments(
    members: List<JSONObject>, assignments: Map<Long, Long>, tasks: List<JSONObject>,
    assets: Map<Long, String>, confirmations: List<Long>,
) {
    members.forEach { member ->
        val id = member.optLong("id")
        val dishes = tasks.filter { assignments[it.optLong("id")] == id }
            .groupBy { it.optLong("menuItemId").takeIf { key -> key > 0 } ?: -it.optLong("id") }
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.width(88.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                DualAvatar(member, Modifier.size(84.dp))
                Text(member.str("displayName"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text(if (id in confirmations) "已确认" else "待确认", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (dishes.isEmpty()) Text("暂无分配步骤", color = FarmColors.Quiet)
                dishes.values.forEach { steps ->
                    val dish = steps.first()
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FarmDishArt(assets[dish.optLong("menuItemId")], dish.str("dishName"), Modifier.size(64.dp))
                        Column(Modifier.weight(1f)) {
                            Text(dish.str("dishName"), style = MaterialTheme.typography.titleMedium)
                            Text("${steps.size} 步", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                        }
                    }
                }
            }
        }
        HorizontalDivider(color = FarmColors.Border)
    }
}

@Composable
internal fun DualHandoffArt(task: JSONObject, sender: JSONObject?, receiver: JSONObject?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        sender?.let { DualAvatar(it, Modifier.size(64.dp)) }
        AppIcon(Glyph.Arrow, Modifier.padding(horizontal = 16.dp).size(24.dp), FarmColors.OliveDark)
        receiver?.let { DualAvatar(it, Modifier.size(64.dp)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Artwork(taskArt(task.toCookingTask()), Modifier.size(124.dp))
        Column(Modifier.weight(1f)) {
            Text(task.str("shortTitle").ifBlank { task.str("instruction") }, style = MaterialTheme.typography.titleLarge)
            Text(task.str("dishName"), color = FarmColors.Quiet)
            task.str("equipmentType").takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
        }
    }
    task.str("completionCriteria").takeIf { it.isNotBlank() }?.let { Text("完成判断 · $it") }
}

@Composable
internal fun DualConnectionNotice(mine: Boolean, waiting: JSONObject?, pending: Boolean, retry: (() -> Unit)?, enabled: Boolean) {
    Column(Modifier.fillMaxWidth().testTag(if (mine) "dual-local-offline" else "dual-partner-offline"),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(if (mine) "正在重新连接" else "搭档暂时离线", style = MaterialTheme.typography.titleMedium, color = FarmColors.Error)
        Text(if (mine) {
            if (pending) "上次操作待核对，请先恢复结果。" else "任务已保留，可查看做法；联网后再核对操作结果。"
        } else "可继续自己的步骤；搭档的任务保持原负责人。", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
        waiting?.let { Text("${it.str("dishName")} · ${it.str("shortTitle").ifBlank { it.str("instruction") }}仍在进行", style = MaterialTheme.typography.bodySmall) }
        if (retry != null) TextButton(onClick = retry, enabled = enabled) { Text("重新连接并核对") }
    }
}
