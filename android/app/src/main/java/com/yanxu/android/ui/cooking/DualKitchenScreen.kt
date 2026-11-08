package com.yanxu.android.ui.cooking

import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

private val kitchenGreen = Color(0xFF375A45)
private val kitchenCream = Color(0xFFFFF8EA)
private val kitchenMint = Color(0xFFD9E7D0)
private val avatars = listOf("avatar.adult.masculine" to "成人头像一", "avatar.adult.feminine" to "成人头像二", "avatar.adult.neutral" to "成人头像三", "avatar.child.masculine" to "儿童头像一", "avatar.child.feminine" to "儿童头像二", "avatar.child.neutral" to "儿童头像三", "avatar.elder.masculine" to "长者头像一", "avatar.elder.feminine" to "长者头像二", "avatar.elder.neutral" to "长者头像三", "avatar.unknown.neutral" to "通用头像")

@Composable fun DualKitchenScreen(vm: FoodViewModel, initialMealId: Long?, openHistory: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val client = remember(initialMealId) { DualKitchenClient(context, scope, initialMealId) }
    var name by rememberSaveable { mutableStateOf("") }
    var avatar by rememberSaveable { mutableStateOf("avatar.adult.neutral") }
    var code by rememberSaveable { mutableStateOf("") }
    var chosenProfile by rememberSaveable { mutableStateOf("") }
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var showLeave by remember { mutableStateOf(false) }
    var showAllTasks by remember { mutableStateOf(false) }
    val id = client.mealId
    val token = runCatching { client.secret() }.getOrNull()
    LaunchedEffect(Unit) { try { profiles = vm.repository.profiles() } catch (e: CancellationException) { throw e } catch (_: Exception) { profiles = emptyList() } }
    LaunchedEffect(id, token, lifecycleOwner) {
        if (id != null && token != null) lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try { client.recover(); client.refresh(); client.connect(); while (isActive) { delay(6000); if (!client.connected) client.connect(); client.refresh() } }
            finally { client.close() }
        }
    }
    DisposableEffect(client) { onDispose { client.close() } }
    val room = client.room
    LaunchedEffect(room?.optLong("mealId")) { room?.optLong("mealId")?.takeIf { it > 0 }?.let { if (vm.state.meal?.id != it) vm.select(it) else vm.refresh() } }
    PageColumn(spacing = 14.dp) {
        client.error?.let { Notice(it) }
        if (client.pending) {
            Notice("上次操作的结果待确认，已保留原请求。")
            ActionButton("核对并恢复操作", client::recover, primary = false, busy = client.busy)
        }
        if (room == null) {
            val selectedMeal = vm.state.meal?.takeIf { it.id == initialMealId }
            Text(if (initialMealId == null) "加入双人厨房" else "开启双人厨房", style = MaterialTheme.typography.headlineSmall)
            if (token != null && id != null) {
                Text("正在恢复本机成员身份。", color = FoodColors.Secondary)
                ActionButton("重新连接", client::refresh, primary = false)
            }
            if (initialMealId != null && selectedMeal?.cookingMode == "DUAL" && token == null) {
                Notice("此设备尚无本餐成员身份，请使用搭档提供的加入码。")
            } else {
                if (profiles.isNotEmpty()) ChoiceField("使用已有人员的称呼与头像", chosenProfile, listOf("" to "临时填写") + profiles.map { it.optLong("id").toString() to it.str("displayName") }) { selected ->
                    chosenProfile = selected
                    profiles.firstOrNull { it.optLong("id").toString() == selected }?.let { person ->
                        name = person.str("displayName")
                        avatar = personAvatarKey(person.str("ageGroup"), person.str("gender"), person.str("avatarMode"), person.str("avatarKey").ifBlank { null })
                    }
                }
                OutlinedTextField(name, { name = it.take(80) }, label = { Text("我的称呼") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                ChoiceField("选择头像", avatar, avatars) { avatar = it }
                PixelAsset(avatar, "所选头像", Modifier.size(70.dp))
                if (initialMealId == null) {
                    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, label = { Text("六位加入码") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    ActionButton(if (client.hasPendingJoin()) "恢复上次加入" else "加入厨房", { client.join(code, name.trim(), avatar) }, enabled = client.hasPendingJoin() || (name.isNotBlank() && code.length == 6), busy = client.busy)
                } else if (selectedMeal != null && selectedMeal.cookingMode != "DUAL") {
                    Text("厨房成员与用餐人员分别管理。", color = FoodColors.Secondary)
                    ActionButton("开启并生成加入码", { client.create(initialMealId, selectedMeal.version, name.trim(), avatar) }, enabled = name.isNotBlank() && selectedMeal.status == "READY", busy = client.busy)
                }
            }
        } else {
            val members = room.list("members")
            val me = room.optLong("myMemberId")
            val mine = members.firstOrNull { it.optLong("id") == me }
            val other = members.firstOrNull { it.optLong("id") != me && it.str("state") == "ACTIVE" }
            val host = mine?.str("role") == "HOST"
            val state = room.str("state")
            val revision = room.optLong("structureRevision")
            val schedule = room.optJSONObject("schedule")
            val tasks = schedule?.list("tasks").orEmpty()
            val assignments = room.list("assignments").associate { it.optLong("taskId") to it.optLong("memberId") }
            val confirmationIds = room.optJSONArray("confirmations")?.let { a -> (0 until a.length()).map { a.optLong(it) } }.orEmpty()
            val handoffs = room.list("handoffs")
            val blocked = client.busy || client.pending
            val names = members.associate { it.optLong("id") to it.str("displayName") }
            fun revisionBody() = JSONObject().put("expectedStructureRevision", revision)
            fun action(suffix: String, body: JSONObject = revisionBody()) = client.submit(suffix, body)
            Text("双人厨房", style = MaterialTheme.typography.headlineSmall)
            Text(if (client.connected) "本机已连接" else "连接中断或正在重连 · 已保留任务", color = if (client.connected) kitchenGreen else FoodColors.Secondary)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                members.forEach { person ->
                    Column(Modifier.weight(1f).background(kitchenMint, RoundedCornerShape(10.dp)).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        PixelAsset(person.str("avatarKey"), person.str("displayName"), Modifier.size(52.dp))
                        Text(person.str("displayName") + if (person.optLong("id") == me) " · 我" else " · 搭档", fontWeight = FontWeight.Bold)
                        val personStatus = if (person.str("state") == "LEFT") "已离开" else if (person.optLong("id") == me) { if (client.connected) "已连接" else "重连中" } else if (person.optBoolean("connected")) "已连接" else "未连接"
                        Text(personStatus, style = MaterialTheme.typography.labelMedium, color = FoodColors.Secondary)
                    }
                }
            }
            if (members.size == 1) Text("等待搭档加入。", color = FoodColors.Secondary)
            if (state == "LOBBY") {
                if (host && members.size == 1) {
                    client.inviteCode?.let { Text("加入码  ${it.chunked(3).joinToString(" ")}", style = MaterialTheme.typography.headlineSmall) }
                    Text("加入码有效 15 分钟。", color = FoodColors.Secondary)
                    ActionButton("生成加入码", {
                        val m = vm.state.meal
                        client.create(id!!, m?.version ?: 0, mine?.str("displayName").orEmpty(), mine?.str("avatarKey").orEmpty())
                    }, enabled = !blocked, primary = false)
                }
                if (members.count { it.str("state") == "ACTIVE" } == 2) ActionButton("生成分工建议", { action("proposals", revisionBody().put("mode", "SPEED")) }, enabled = !blocked)
            }
            if (state == "PROPOSED") {
                Text("分工建议", style = MaterialTheme.typography.titleLarge)
                Text("按菜品和连续步骤建议分工；调整后需双方重新确认。双人计划暂不支持开饭彩排。", color = FoodColors.Secondary)
                Text("计划状态：${statusLabel(schedule?.str("solverStatus").orEmpty())}")
                tasks.forEach { task ->
                    val taskId = task.optLong("id"); val assigned = assignments[taskId]
                    SoftSurface(Modifier.fillMaxWidth(), padding = 12.dp, spacing = 5.dp) {
                        Text("${task.str("dishName")} · ${task.str("shortTitle").ifBlank { task.str("instruction") }}", fontWeight = FontWeight.SemiBold)
                        Text("负责人：${names[assigned] ?: "待安排"}", color = FoodColors.Secondary)
                        if (other != null && assigned != null) TextButton(onClick = {
                            val next = JSONObject()
                            tasks.forEach { row ->
                                val sameGroup = sameKitchenStepGroup(task, row)
                                val owner = if (row.optLong("id") == taskId || sameGroup) { if (assigned == me) other.optLong("id") else me } else assignments[row.optLong("id")]
                                if (owner != null) next.put(row.optLong("id").toString(), owner)
                            }
                            action("proposals", revisionBody().put("mode", "SPEED").put("assignments", next))
                        }, enabled = !blocked && (task.str("continuousGroup").isBlank() || task.optLong("menuItemId", 0L) > 0)) { Text("调整这组负责人") }
                        if (task.str("continuousGroup").isNotBlank() && task.optLong("menuItemId", 0L) <= 0) Text("菜品标识未同步，请更新后端后调整连续步骤。", color = FoodColors.Secondary)
                    }
                }
                if (me !in confirmationIds) ActionButton("确认我的分工", { action("confirm") }, enabled = !blocked)
                else Text("我的分工已确认，等待双方确认。", color = kitchenGreen)
                if (host) ActionButton("采用双人计划", { action("adopt") }, enabled = !blocked && confirmationIds.size == 2)
            }
            if (state == "CONFIRMED") {
                Text("双方分工已确认。", style = MaterialTheme.typography.titleLarge)
                Text("由发起人统一开始；开工时按本餐用量扣减库存。", color = FoodColors.Secondary)
                if (host) ActionButton("开始本餐", { action("start") }, enabled = !blocked)
            }
            if (state in listOf("COOKING", "PAUSED", "COMPLETED")) {
                Text("本餐进度 ${schedule?.optInt("completedTaskCount") ?: 0} / ${schedule?.optInt("totalTaskCount") ?: 0}", style = MaterialTheme.typography.titleMedium)
                if (state == "COMPLETED") {
                    SoftSurface(Modifier.fillMaxWidth()) { Text("一起完成了这顿饭", style = MaterialTheme.typography.titleLarge); Text(members.joinToString("、") { it.str("displayName") } + "参与了制作。") }
                    ActionButton("查看餐后记录", openHistory, primary = false)
                    KitchenScene(room, members, assignments, tasks)
                } else {
                    handoffs.filter { it.str("state") == "PENDING" && it.optLong("fromMemberId") == me }.forEach { h ->
                        val task = tasks.firstOrNull { it.optLong("id") == h.optLong("taskId") }
                        var arrived by rememberSaveable(h.optLong("id")) { mutableStateOf(false) }
                        val reduced = LocalReduceMotion.current
                        LaunchedEffect(h.optLong("id"), reduced) { if (!arrived && !reduced) delay(80); arrived = true }
                        val travel by animateDpAsState(if (arrived) 70.dp else 0.dp, tween(if (reduced) 0 else 700), label = "handoff-tray")
                        SoftSurface(Modifier.fillMaxWidth(), padding = 14.dp) {
                            Text("已交给${names[h.optLong("toMemberId")] ?: "搭档"} · 等待接收", color = kitchenGreen, fontWeight = FontWeight.Bold)
                            Box(Modifier.fillMaxWidth().height(54.dp)) { PixelAsset(dishAsset(task?.str("dishName").orEmpty()), "交接菜品", Modifier.offset(x = travel).size(52.dp)) }
                            if (h.str("kind") == "REQUEST") ActionButton("撤回交接", { action("handoffs/${h.optLong("id")}/cancel", revisionBody().put("expectedHandoffVersion", h.optLong("version"))) }, primary = false, enabled = !blocked)
                        }
                    }
                    handoffs.filter { it.str("state") == "PENDING" && it.optLong("toMemberId") == me }.forEach { h ->
                        val task = tasks.firstOrNull { it.optLong("id") == h.optLong("taskId") }
                        SoftSurface(Modifier.fillMaxWidth(), padding = 14.dp) {
                            Text("${names[h.optLong("fromMemberId")] ?: "搭档"}交给你", color = kitchenGreen, fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PixelAsset(dishAsset(task?.str("dishName").orEmpty()), "交接菜品", Modifier.size(58.dp))
                                Text("${task?.str("dishName").orEmpty()} · ${task?.str("shortTitle").orEmpty()}")
                            }
                            ActionButton("接下并开始", { action("handoffs/${h.optLong("id")}/accept", revisionBody().put("expectedHandoffVersion", h.optLong("version")).put("expectedTaskVersion", task?.optLong("version") ?: 0).put("startNow", true)) }, enabled = !blocked && state == "COOKING")
                            if (h.str("kind") == "REQUEST") ActionButton("暂不接手", { action("handoffs/${h.optLong("id")}/reject", revisionBody().put("expectedHandoffVersion", h.optLong("version"))) }, primary = false, enabled = !blocked)
                        }
                    }
                    latestAcceptedByPartner(handoffs, tasks, assignments, me)?.let { accepted ->
                        val task = tasks.first { it.optLong("id") == accepted.optLong("taskId") }
                        val recipient = members.firstOrNull { it.optLong("id") == accepted.optLong("toMemberId") }
                        SoftSurface(Modifier.fillMaxWidth(), padding = 10.dp, spacing = 0.dp) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PixelAsset(recipient?.str("avatarKey"), "接手成员头像", Modifier.size(36.dp))
                                Text("${recipient?.str("displayName")?.ifBlank { null } ?: "搭档"}已接下 · ${task.str("dishName")} · ${task.str("shortTitle")}", color = kitchenGreen, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    handoffs.filter { it.str("state") == "ACCEPTED" && it.optLong("toMemberId") == me && assignments[it.optLong("taskId")] == me }.forEach { h ->
                        val task = tasks.firstOrNull { it.optLong("id") == h.optLong("taskId") && it.str("state") == "NOT_STARTED" }
                        if (task != null) Notice("已接下${task.str("dishName")}：${task.str("blockedReason").ifBlank { "可在下方开始，或先处理其他任务。" }}")
                    }
                    val current = schedule?.optJSONObject("currentAction")?.optJSONObject("task")
                    if (current != null) TaskCard(current, client, revision, mine?.str("state") == "ACTIVE" && (state == "COOKING" || (state == "PAUSED" && current.str("state") == "RUNNING")), handoffs.any { it.str("state") == "PENDING" && it.optLong("taskId") == current.optLong("id") && it.optLong("toMemberId") == me })
                    else if (state == "COOKING") Notice(schedule?.str("blockedReason")?.ifBlank { "暂时没有可开始的本人任务。" } ?: "等待新的任务。")
                    schedule?.optJSONObject("nextAction")?.optJSONObject("task")?.let { next -> Text("接下来：${next.str("dishName")} · ${next.str("shortTitle").ifBlank { next.str("instruction") }}", color = FoodColors.Secondary) }
                    KitchenScene(room, members, assignments, tasks)
                    val partner = tasks.firstOrNull { it.str("state") == "RUNNING" && assignments[it.optLong("id")] != me }
                    if (partner != null) SoftSurface(Modifier.fillMaxWidth(), padding = 12.dp) { Text("搭档正在做", style = MaterialTheme.typography.titleMedium); Text("${partner.str("dishName")} · ${partner.str("shortTitle").ifBlank { partner.str("instruction") }}") }
                    val waiting = tasks.filter { it.str("state") == "RUNNING" && !it.optBoolean("activeCook") }
                    if (waiting.isNotEmpty()) SoftSurface(Modifier.fillMaxWidth(), padding = 12.dp) { Text("共同等待", style = MaterialTheme.typography.titleMedium); waiting.forEach { Text("${it.str("dishName")} · ${it.str("shortTitle")} · ${names[assignments[it.optLong("id")]] ?: "负责人待核对"}检查") } }
                    if (state == "PAUSED") TakeoverPanel(room, tasks, assignments, me, client)
                    TextButton(onClick = { showAllTasks = !showAllTasks }) { Text(if (showAllTasks) "收起所有步骤" else "查看所有步骤") }
                    if (showAllTasks) tasks.forEach { task ->
                        val taskId = task.optLong("id"); val owner = assignments[taskId]
                        SoftSurface(Modifier.fillMaxWidth(), padding = 12.dp, spacing = 4.dp) {
                            Text("${task.str("dishName")} · ${task.str("shortTitle").ifBlank { task.str("instruction") }}")
                            Text("${names[owner] ?: "待安排"} · ${statusLabel(task.str("state"))}", color = FoodColors.Secondary)
                            if (task.str("state") == "NOT_STARTED" && task.str("blockedReason").isNotBlank()) Text(task.str("blockedReason"), color = FoodColors.Secondary)
                            if (state == "COOKING" && owner == me && task.str("state") == "NOT_STARTED" && other != null)
                                TextButton(onClick = { action("handoffs", revisionBody().put("taskId", taskId).put("toMemberId", other.optLong("id"))) }, enabled = !blocked) { Text("请搭档接手") }
                        }
                    }
                    if (mine?.str("state") == "ACTIVE" && other != null) TextButton(onClick = { showLeave = true }, enabled = !blocked) { Text("离开厨房") }
                    if (mine?.str("state") == "LEFT") ActionButton("重新加入本厨房", { action("rejoin") }, enabled = !blocked)
                }
            }
            if (initialMealId == null) TextButton(onClick = client::joinAnother) { Text("加入其他厨房") }
        }
    }
    if (showLeave) AlertDialog(onDismissRequest = { showLeave = false }, title = { Text("离开厨房？") }, text = { Text("本餐会暂停，搭档需核对你正在执行的步骤后再接管。") },
        confirmButton = { TextButton(onClick = { showLeave = false; room?.let { client.submit("leave", JSONObject().put("expectedStructureRevision", it.optLong("structureRevision"))) } }) { Text("确认离开") } },
        dismissButton = { TextButton(onClick = { showLeave = false }) { Text("继续做饭") } })
}

private fun dishAsset(name: String): String? = when {
    "宫保鸡丁" in name -> "dish.kung_pao_chicken"
    "黄瓜拌木耳" in name -> "dish.cucumber_wood_ear"
    "白米饭" in name -> "dish.white_rice"
    "番茄炒蛋" in name -> "dish.tomato_egg"
    "麻婆豆腐" in name -> "dish.mapo_tofu"
    "清蒸鲈鱼" in name -> "dish.steamed_bass"
    "冬瓜排骨汤" in name -> "dish.wintermelon_rib_soup"
    "烤南瓜" in name -> "dish.roasted_pumpkin"
    else -> null
}

internal fun sameKitchenStepGroup(task: JSONObject, row: JSONObject): Boolean {
    val itemId = task.optLong("menuItemId", 0L)
    val group = task.str("continuousGroup")
    return itemId > 0 && row.optLong("menuItemId", 0L) == itemId && group.isNotBlank() && row.str("continuousGroup") == group
}

internal fun completedKitchenDishes(tasks: List<JSONObject>): List<JSONObject> = tasks
    .filter { it.optLong("menuItemId", 0L) > 0 }
    .groupBy { it.optLong("menuItemId") }
    .values.filter { steps -> steps.all { it.str("state") == "COMPLETED" } }
    .map { it.first() }

/** A static receipt reflects only the latest accepted, still-owned unfinished task.
 * It derives from server state, so routine refreshes do not restart the transfer animation. */
internal fun latestAcceptedByPartner(handoffs: List<JSONObject>, tasks: List<JSONObject>, assignments: Map<Long, Long>, me: Long): JSONObject? {
    val pendingTasks = handoffs.filter { it.str("state") == "PENDING" }.map { it.optLong("taskId") }.toSet()
    return handoffs.filter { h ->
        val taskId = h.optLong("taskId")
        val task = tasks.firstOrNull { it.optLong("id") == taskId }
        h.str("state") == "ACCEPTED" && h.optLong("fromMemberId") == me &&
            h.optLong("toMemberId") != me && taskId !in pendingTasks &&
            assignments[taskId] == h.optLong("toMemberId") &&
            task?.str("state") in setOf("NOT_STARTED", "RUNNING")
    }.maxByOrNull { it.optLong("id") }
}

@Composable internal fun KitchenScene(room: JSONObject, members: List<JSONObject>, assignments: Map<Long, Long>, tasks: List<JSONObject>) {
    val myId = room.optLong("myMemberId")
    val running = tasks.filter { it.str("state") == "RUNNING" }
    val equipment = room.list("equipment").filter { it.optInt("capacity") > 0 }
    // The server supplies the authoritative reservations; task equipment is used only to place a working person.
    fun station(task: JSONObject): String = when (task.str("equipmentType")) {
        "炒锅", "WOK" -> "WOK"
        "灶台", "炉灶", "灶眼", "BURNER" -> "BURNER"
        "蒸锅", "STEAMER" -> "STEAMER"
        "电饭煲", "RICE_COOKER" -> "RICE_COOKER"
        "烤箱", "OVEN" -> "OVEN"
        else -> "PREP"
    }
    fun activeFor(member: JSONObject) = running.firstOrNull {
        it.optBoolean("activeCook") && assignments[it.optLong("id")] == member.optLong("id")
    }
    fun waitingFor(member: JSONObject) = running.firstOrNull {
        !it.optBoolean("activeCook") && assignments[it.optLong("id")] == member.optLong("id")
    }
    val completedDishes = completedKitchenDishes(tasks)
    val itemIdsAvailable = tasks.isEmpty() || tasks.all { it.optLong("menuItemId", 0L) > 0 }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(kitchenGreen, RoundedCornerShape(10.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("共同厨房", color = kitchenCream, fontWeight = FontWeight.Bold)
                Text("厨具占用 ${equipment.sumOf { it.optInt("inUse") }} · " + if (itemIdsAvailable) "已完成菜品 ${completedDishes.size}" else "菜品状态待同步", color = kitchenCream, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { expanded = !expanded }, colors = ButtonDefaults.textButtonColors(contentColor = kitchenCream)) { Text(if (expanded) "收起" else "展开", color = kitchenCream) }
        }
        if (expanded) {
        Text("备菜台", color = kitchenCream, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth().background(Color(0xFFF0DEBC), RoundedCornerShape(6.dp)).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val atPrep = members.filter { member -> activeFor(member)?.let { station(it) == "PREP" } != false }
            if (atPrep.isEmpty()) Text("两人都在使用厨具", color = Color(0xFF293F31), style = MaterialTheme.typography.bodySmall)
            atPrep.forEach { member -> KitchenPerson(member, activeFor(member), waitingFor(member), myId, Modifier.weight(1f)) }
        }
        Text("厨具与等待", color = kitchenCream, style = MaterialTheme.typography.labelLarge)
        equipment.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { e ->
                    val resource = e.str("resource")
                    val holders = e.optJSONArray("holders")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                    val holderIds = e.optJSONArray("holderMenuItemIds")?.let { a -> (0 until a.length()).map { a.optLong(it) }.filter { it > 0 } }?.toSet().orEmpty()
                    val waiting = running.filter { !it.optBoolean("activeCook") && it.optLong("menuItemId", 0L) in holderIds }
                    val workers = members.filter { member -> activeFor(member)?.let { station(it) == resource } == true }
                    Column(Modifier.weight(1f).background(Color(0xFFF0DEBC), RoundedCornerShape(6.dp)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (resource == "BURNER" && holders.isEmpty()) Canvas(Modifier.size(42.dp)) {
                                drawRect(Color(0xFF454A3E), androidx.compose.ui.geometry.Offset(size.width * .13f, size.height * .30f), androidx.compose.ui.geometry.Size(size.width * .74f, size.height * .40f))
                                drawRect(Color(0xFF868A76), androidx.compose.ui.geometry.Offset(size.width * .27f, size.height * .38f), androidx.compose.ui.geometry.Size(size.width * .46f, size.height * .24f))
                            } else KitchenAsset(resource, Modifier.size(42.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.str("label"), color = Color(0xFF293F31), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                Text("${e.optInt("inUse")}/${e.optInt("capacity")} · ${if (holders.isEmpty()) "空闲" else "占用"}", color = Color(0xFF405545), style = MaterialTheme.typography.labelMedium)
                            }
                        }
                        if (holders.isNotEmpty()) Text(holders.joinToString("、"), color = Color(0xFF293F31), style = MaterialTheme.typography.labelMedium)
                        waiting.forEach { task ->
                            val responsible = members.firstOrNull { it.optLong("id") == assignments[task.optLong("id")] }?.str("displayName")
                            Text("等待检查 · ${task.str("dishName")}" + (responsible?.let { " · $it" } ?: ""), color = Color(0xFF6D3D27), style = MaterialTheme.typography.labelMedium)
                        }
                        workers.forEach { member -> KitchenPerson(member, activeFor(member), waitingFor(member), myId, Modifier.fillMaxWidth(), compact = true) }
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Text("上菜区", color = kitchenCream, style = MaterialTheme.typography.labelLarge)
        if (!itemIdsAvailable) Text("菜品标识未同步，请更新后端。", color = kitchenCream, style = MaterialTheme.typography.bodySmall)
        else if (completedDishes.isEmpty()) Text("还没有完成的菜品", color = kitchenCream, style = MaterialTheme.typography.bodySmall)
        else completedDishes.forEach { dish -> Row(verticalAlignment = Alignment.CenterVertically) {
            val name = dish.str("dishName")
            PixelAsset(dishAsset(name), name, Modifier.size(42.dp))
            Text("$name · 已完成", color = kitchenCream, style = MaterialTheme.typography.labelLarge)
        } }
        }
    }
}

@Composable private fun KitchenPerson(member: JSONObject, active: JSONObject?, waiting: JSONObject?, myId: Long, modifier: Modifier = Modifier, compact: Boolean = false) {
    val left = member.str("state") == "LEFT"
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        PixelAsset(member.str("avatarKey"), "${member.str("displayName")}的头像", Modifier.size(if (compact) 40.dp else 54.dp))
        Column(Modifier.weight(1f)) {
            Text(member.str("displayName") + if (member.optLong("id") == myId) " · 我" else "", color = Color(0xFF293F31), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Text(if (left) "已离开" else active?.str("shortTitle")?.ifBlank { "操作中" } ?: waiting?.let { "等待检查 · ${it.str("dishName")}" } ?: "待命", color = Color(0xFF405545), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable private fun TaskCard(task: JSONObject, client: DualKitchenClient, revision: Long, enabled: Boolean, waitingHandoff: Boolean) {
    SoftSurface(Modifier.fillMaxWidth(), padding = 16.dp) {
        Text("我的任务", color = kitchenGreen, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(task.str("dishName"), style = MaterialTheme.typography.titleLarge); Text(task.str("shortTitle").ifBlank { task.str("instruction") }, style = MaterialTheme.typography.headlineSmall) }
            PixelAsset(dishAsset(task.str("dishName")), task.str("dishName"), Modifier.size(76.dp))
        }
        Text(task.str("instruction"))
        if (task.str("completionCriteria").isNotBlank()) Text("完成判断：${task.str("completionCriteria")}")
        if (task.str("safetyNote").isNotBlank()) Text("注意：${task.str("safetyNote")}", color = FoodColors.Secondary)
        if (task.str("state") == "RUNNING") TaskTimer(task.toCookingTask(), client.fetchedAt, large = false)
        val ending = task.str("state") == "RUNNING"
        ActionButton(if (ending) "完成这一步" else "开始这一步", {
            client.submit("tasks/${task.optLong("id")}/${if (ending) "complete" else "start"}", JSONObject().put("expectedStructureRevision", revision).put("expectedTaskVersion", task.optLong("version")))
        }, enabled = enabled && !client.busy && !client.pending && !waitingHandoff)
        if (waitingHandoff) Text("请先接收交接卡。", color = FoodColors.Secondary)
    }
}

@Composable private fun TakeoverPanel(room: JSONObject, tasks: List<JSONObject>, assignments: Map<Long, Long>, me: Long, client: DualKitchenClient) {
    val members = room.list("members")
    if (members.firstOrNull { it.optLong("id") == me }?.str("state") != "ACTIVE") return
    val departed = members.firstOrNull { it.str("state") == "LEFT" } ?: return
    val running = tasks.filter { it.str("state") == "RUNNING" && assignments[it.optLong("id")] == departed.optLong("id") }
    val decisions = remember(room.optLong("structureRevision")) { mutableStateMapOf<Long, String>() }
    SoftSurface(Modifier.fillMaxWidth()) {
        Text("搭档已离开", style = MaterialTheme.typography.titleLarge)
        Text("请先核对搭档正在执行的步骤；接管后重新安排剩余任务。")
        running.forEach { task -> ChoiceField("${task.str("dishName")} · ${task.str("shortTitle")}", decisions[task.optLong("id")].orEmpty(), listOf("COMPLETE" to "实际已完成", "RESET" to "已停止，之后重做")) { decisions[task.optLong("id")] = it } }
        ActionButton("确认接管剩余任务", {
            val choices = JSONObject(); decisions.forEach { (taskId, decision) -> choices.put(taskId.toString(), decision) }
            client.submit("takeover", JSONObject().put("expectedStructureRevision", room.optLong("structureRevision")).put("runningDecisions", choices))
        }, enabled = !client.busy && !client.pending && running.all { decisions[it.optLong("id")]?.isNotBlank() == true })
    }
}
