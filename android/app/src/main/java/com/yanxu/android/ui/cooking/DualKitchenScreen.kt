package com.yanxu.android.ui.cooking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.ui.records.CompletedMenuNutrition
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject

private val avatars = listOf(
    "avatar.adult.masculine" to "成人头像一", "avatar.adult.feminine" to "成人头像二",
    "avatar.adult.neutral" to "成人头像三", "avatar.child.masculine" to "儿童头像一",
    "avatar.child.feminine" to "儿童头像二", "avatar.child.neutral" to "儿童头像三",
    "avatar.elder.masculine" to "长者头像一", "avatar.elder.feminine" to "长者头像二",
    "avatar.elder.neutral" to "长者头像三", "avatar.unknown.neutral" to "通用头像",
)

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun DualKitchenScreen(
    vm: FoodViewModel,
    initialMealId: Long?,
    editKitchen: (() -> Unit)? = null,
    returnToSolo: (Long) -> Unit,
    leaveRoom: () -> Unit,
    openJournal: ((Long) -> Unit)? = null,
    openShopping: ((Long) -> Unit)? = null,
    openHistory: (Long) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val client = remember(initialMealId) { DualKitchenClient(context, scope, initialMealId) }
    val id = client.mealId
    val token = runCatching { client.secret() }.getOrNull()
    val room = client.room
    var joining by rememberSaveable(initialMealId) { mutableStateOf(initialMealId == null) }
    val selectedMeal = vm.state.meal?.takeIf { it.id == (room?.optLong("mealId") ?: initialMealId) }

    val closed = room?.str("state") == "SOLO"
    LaunchedEffect(id, token, lifecycle, closed) {
        if (id != null && token != null && !closed) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            try {
                client.recover()
                client.refresh()
                client.connect()
                while (isActive) {
                    delay(6000)
                    if (!client.connected) client.connect()
                    client.refresh()
                }
            } finally {
                client.close()
            }
        }
    }
    DisposableEffect(client) { onDispose { client.close() } }
    LaunchedEffect(closed, client.pending) {
        if (closed && !client.pending && room != null) {
            val closedMealId = room.getLong("mealId")
            runCatching { client.clearClosedRoom(closedMealId) }
            if (room.optBoolean("mealOwner")) returnToSolo(closedMealId) else leaveRoom()
        }
    }
    LaunchedEffect(room?.optLong("mealId")) {
        val roomMealId = room?.optLong("mealId") ?: return@LaunchedEffect
        if (vm.state.meal?.id == roomMealId) vm.refresh()
        else if (vm.state.meals.any { it.id == roomMealId }) vm.select(roomMealId)
    }
    Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
        if (closed) {
            if (client.pending) FarmPage {
                Text("本餐已改为单人做饭")
                FarmButton("核对上次操作", client::recover, primary = false, enabled = !client.busy)
            }
        } else if (room == null) {
            KitchenEnrollment(client, vm, selectedMeal, joining, token != null) {
                joining = true
                client.joinAnother()
            }
        } else {
            KitchenRoom(room, client, selectedMeal, joining, editKitchen, leaveRoom, openJournal, openShopping) { openHistory(room.getLong("mealId")) }
        }
    }
}

@Composable
private fun KitchenEnrollment(
    client: DualKitchenClient, vm: FoodViewModel, meal: MealData?, joining: Boolean,
    hasIdentity: Boolean, enterCode: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var avatar by rememberSaveable { mutableStateOf("avatar.adult.neutral") }
    var code by rememberSaveable { mutableStateOf("") }
    var chosenProfile by rememberSaveable { mutableStateOf("") }
    var settings by rememberSaveable { mutableStateOf(false) }
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var profileError by remember { mutableStateOf(false) }
    LaunchedEffect(settings) {
        if (settings && profiles.isEmpty()) {
            try {
                profiles = vm.repository.profiles()
                profileError = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                profileError = true
            }
        }
    }
    val hostCanCreate = meal?.status == "READY" && meal.cookingMode != "DUAL" && meal.capabilities?.stockShortage != true
    val recoverOnly = hasIdentity && !hostCanCreate
    val blocked = client.busy || client.pending
    val pendingJoin = joining && client.hasPendingJoin()
    FarmPage(footer = {
        when {
            recoverOnly -> FarmButton("重新连接", client::refresh, primary = false, icon = Glyph.Refresh)
            joining -> FarmButton(
                if (pendingJoin) "恢复上次加入" else "加入厨房", { client.join(code, name.trim(), avatar) },
                Modifier.testTag("dual-join"), enabled = !blocked && (pendingJoin || (name.isNotBlank() && code.length == 6)),
                busy = client.busy, icon = Glyph.People,
            )
            hostCanCreate && meal != null -> FarmButton(
                "生成邀请码并开启厨房", { client.create(meal.id, meal.version, name.trim(), avatar) },
                Modifier.testTag("dual-create"), enabled = !blocked && name.isNotBlank(), busy = client.busy, icon = Glyph.Kitchen,
            )
            else -> Unit
        }
    }) {
        DualEnrollmentArt(avatar, joining)
        client.error?.let { Notice(it) }
        when {
            recoverOnly -> {
                Text("正在恢复本机成员身份", color = FarmColors.Quiet)
                if (!client.pending) FarmRow("输入其他厨房的加入码", Glyph.People, enterCode)
            }
            !joining && !hostCanCreate -> {
                Text(
                    if (meal?.cookingMode == "DUAL") "请使用搭档提供的六位加入码"
                    else "菜单和采购完成后即可开启双人厨房",
                    color = FarmColors.Quiet,
                )
                FarmRow("输入加入码", Glyph.People, enterCode)
            }
            else -> {
                if (!joining && meal != null) FarmPanel(Modifier.fillMaxWidth()) {
                    Text(meal.title, style = MaterialTheme.typography.titleLarge)
                    Text("${meal.participants.size} 人用餐 · ${meal.items.size} 道菜", color = FarmColors.Quiet)
                }
                InputField("我的称呼", name, { name = it.take(80) }, enabled = !blocked && !pendingJoin)
                if (joining) InputField(
                    "六位加入码", code, { code = it.filter { char -> char in '0'..'9' }.take(6) },
                    numeric = true, enabled = !blocked && !pendingJoin,
                )
                if (pendingJoin && joining) Text("上次加入的结果待核对", color = FarmColors.Quiet)
                FarmRow("称呼和头像设置", Glyph.Person, { settings = true })
                if (settings) FarmOptionsDialog("称呼和头像设置", { settings = false }) {
                    if (profileError) Text("人员档案暂不可用，可以手动填写", color = FarmColors.Quiet)
                    if (profiles.isNotEmpty() && !blocked && !pendingJoin) {
                        ChoiceField("使用已有人员", chosenProfile, listOf("" to "临时填写") + profiles.map {
                            it.optLong("id").toString() to it.str("displayName")
                        }) { selected ->
                            chosenProfile = selected
                            profiles.firstOrNull { it.optLong("id").toString() == selected }?.let { person ->
                                name = person.str("displayName")
                                avatar = personAvatarKey(person.str("ageGroup"), person.str("gender"), person.str("avatarMode"), person.str("avatarKey").takeIf { it.isNotBlank() })
                            }
                        }
                    }
                    PixelAsset(avatar, "所选头像", Modifier.size(64.dp))
                    if (!blocked && !pendingJoin) ChoiceField("选择头像", avatar, avatars) { avatar = it }
                }
            }
        }
    }
}
@Composable
private fun KitchenRoom(
    room: JSONObject, client: DualKitchenClient, meal: MealData?, allowJoinAnother: Boolean,
    editKitchen: (() -> Unit)?, leaveRoom: () -> Unit, openJournal: ((Long) -> Unit)?, openShopping: ((Long) -> Unit)?, openHistory: () -> Unit,
) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var inviteExpired by remember(client.inviteCode) { mutableStateOf(client.inviteTimeRemaining() == 0L) }
    LaunchedEffect(client.inviteCode) {
        if (client.inviteCode != null) {
            delay(client.inviteTimeRemaining())
            inviteExpired = true
        }
    }
    val members = room.list("members")
    val me = room.optLong("myMemberId")
    val mine = members.firstOrNull { it.optLong("id") == me }
    val other = members.firstOrNull { it.optLong("id") != me && it.str("state") == "ACTIVE" }
    val host = mine?.str("role") == "HOST"
    val activeMember = mine?.str("state") == "ACTIVE"
    val state = room.str("state")
    val needsShopping = room.str("mealStatus") == "SHOPPING" ||
        (room.str("mealStatus").isBlank() && meal?.status == "SHOPPING") || meal?.capabilities?.stockShortage == true
    val revision = room.optLong("structureRevision")
    val schedule = room.optJSONObject("schedule")
    val tasks = schedule?.list("tasks").orEmpty()
    val assignments = room.list("assignments").associate { it.optLong("taskId") to it.optLong("memberId") }
    val confirmations = room.optJSONArray("confirmations")?.let { a -> (0 until a.length()).map { a.optLong(it) } }.orEmpty()
    val handoffs = room.list("handoffs")
    val pendingHandoffs = handoffs.filter { it.str("state") == "PENDING" }
    val incoming = pendingHandoffs.filter { it.optLong("toMemberId") == me }
    val outgoing = pendingHandoffs.filter { it.optLong("fromMemberId") == me }
    val blocked = client.busy || client.pending
    val names = members.associate { it.optLong("id") to it.str("displayName") }
    val assets = meal?.items.orEmpty().mapNotNull { item ->
        val id = item.menuItemId ?: return@mapNotNull null
        val key = item.assetKey ?: return@mapNotNull null
        id to key
    }.toMap()
    val feasible = schedule?.str("solverStatus") in setOf("FEASIBLE", "OPTIMAL")
    val kitchenChanged = schedule?.optBoolean("kitchenChanged") == true && state in setOf("PROPOSED", "CONFIRMED", "COOKING")
    val auto = !needsShopping && state == "LOBBY" && activeMember && host && other != null &&
        room.optLong("proposedPlanId", 0L) <= 0 && assignments.isEmpty()
    var attemptedRevision by rememberSaveable(room.optLong("sessionId")) { mutableLongStateOf(-1L) }
    var adjusting by rememberSaveable(room.optLong("sessionId")) { mutableStateOf(false) }
    var allTasks by rememberSaveable(room.optLong("sessionId")) { mutableStateOf(false) }
    var more by rememberSaveable(room.optLong("sessionId")) { mutableStateOf(false) }
    var nextOpen by rememberSaveable(room.optLong("sessionId")) { mutableStateOf(false) }
    var sharedOpen by rememberSaveable(room.optLong("sessionId")) { mutableStateOf(false) }
    // Only a tap in this live screen may request automatic continuation. Never restore this intent.
    var startRequested by remember(room.optLong("sessionId")) { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    var showLeave by remember { mutableStateOf(false) }
    var showSolo by remember { mutableStateOf(false) }
    BackHandler(sharedOpen && state != "COMPLETED") { sharedOpen = false }

    DisposableEffect(lifecycleOwner, room.optLong("sessionId")) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) startRequested = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { startRequested = false; lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun revisionBody() = JSONObject().put("expectedStructureRevision", revision)
    fun action(suffix: String, body: JSONObject = revisionBody()) = client.submit(suffix, body)
    fun automaticProposal() {
        attemptedRevision = revision
        action("proposals", revisionBody().put("mode", "SPEED"))
    }
    LaunchedEffect(auto, blocked, revision) {
        if (auto && !blocked && attemptedRevision != revision && client.error == null) automaticProposal()
    }
    LaunchedEffect(state, confirmations, blocked, startRequested, client.error, revision, kitchenChanged, needsShopping) {
        if (needsShopping || kitchenChanged || client.error != null || state !in setOf("PROPOSED", "CONFIRMED") || !activeMember) startRequested = false
        if (startRequested && host && !blocked && client.error == null &&
            (state == "CONFIRMED" || (state == "PROPOSED" && confirmations.size == 2))) {
            startRequested = false
            client.startCooking(revision)
        }
    }
    val currentAction = schedule?.optJSONObject("currentAction")
    val current = currentAction?.optJSONObject("task") ?: if (state == "PAUSED") tasks.firstOrNull {
        it.str("state") == "RUNNING" && assignments[it.optLong("id")] == me
    } else null
    val next = schedule?.optJSONObject("nextAction")?.optJSONObject("task")
    val currentEnding = current?.str("state") == "RUNNING"
    val currentHandoff = current?.let { task -> incoming.any { it.optLong("taskId") == task.optLong("id") } } == true
    val primaryHandoff = incoming.firstOrNull { handoff -> tasks.any { it.optLong("id") == handoff.optLong("taskId") } }
        ?.takeIf { state == "COOKING" && activeMember && (current == null || !currentEnding) }
    fun taskAction(task: JSONObject) {
        val verb = if (task.str("state") == "RUNNING") "complete" else "start"
        action("tasks/${task.optLong("id")}/$verb", revisionBody().put("expectedTaskVersion", task.optLong("version")))
    }
    fun accept(handoff: JSONObject, task: JSONObject) {
        action("handoffs/${handoff.optLong("id")}/accept", revisionBody()
            .put("expectedHandoffVersion", handoff.optLong("version"))
            .put("expectedTaskVersion", task.optLong("version")).put("startNow", true))
    }
    fun resolve(handoff: JSONObject, decision: String) {
        action("handoffs/${handoff.optLong("id")}/$decision", revisionBody().put("expectedHandoffVersion", handoff.optLong("version")))
    }
    fun handoffAllowed(task: JSONObject): Boolean {
        val id = task.optLong("id")
        val group = task.str("continuousGroup")
        return state == "COOKING" && other != null && assignments[id] == me && task.str("state") == "NOT_STARTED" &&
            pendingHandoffs.none { it.optLong("taskId") == id } &&
            (group.isBlank() || (task.optLong("menuItemId") > 0 && tasks.none {
                sameKitchenStepGroup(task, it) && it.str("state") != "NOT_STARTED"
            }))
    }
    fun requestHandoff(task: JSONObject) {
        other?.let {
            action("handoffs", revisionBody().put("taskId", task.optLong("id")).put("toMemberId", it.optLong("id")))
        }
    }

    FarmPage(modifier = Modifier.testTag("dual-room").semantics {
        stateDescription = "$state|${room.optLong("revision")}|${if (blocked) "pending" else "idle"}"
    }, footer = {
        when {
            state == "COMPLETED" -> FarmButton("查看餐后记录", openHistory, Modifier.testTag("dual-history"), icon = Glyph.Book)
            client.pending && !client.busy -> FarmButton("核对并恢复操作", client::recover, icon = Glyph.Refresh)
            needsShopping -> if (room.optBoolean("mealOwner") && openShopping != null) {
                FarmButton("查看采购清单", { openShopping(room.getLong("mealId")) }, icon = Glyph.Basket)
            }
            sharedOpen -> FarmButton("返回我的任务", { sharedOpen = false }, Modifier.testTag("dual-return-tasks"), icon = Glyph.Back)
            state == "LOBBY" && host && other == null -> FarmButton(
                if (client.inviteCode == null) "生成邀请码" else "重新生成邀请码", client::renewInvite,
                Modifier.testTag("dual-renew-invite"), enabled = !blocked, busy = client.busy, icon = Glyph.Refresh)
            state == "LOBBY" && auto -> FarmButton(
                if (attemptedRevision == revision) "重试自动分工" else "生成自动分工",
                ::automaticProposal, enabled = !blocked, busy = client.busy, icon = Glyph.Refresh,
            )
            kitchenChanged && !currentEnding -> FarmButton(
                if (host) "按当前厨具重排" else "等待发起人重排", { startRequested = false; action("refresh-equipment") },
                Modifier.testTag("dual-refresh-equipment"), enabled = host && activeMember && !blocked, icon = Glyph.Clock)
            state == "PROPOSED" && activeMember && me !in confirmations ->
                FarmButton(if (host) "开始做饭" else "确认我的分工", {
                    startRequested = host
                    action("confirm")
                }, Modifier.testTag("dual-confirm"),
                    enabled = !blocked && feasible, busy = client.busy, icon = Glyph.Check)
            host && activeMember && (state == "CONFIRMED" || (state == "PROPOSED" && confirmations.size == 2)) ->
                FarmButton("开始做饭", { client.startCooking(revision) }, Modifier.testTag("dual-start"),
                    enabled = !blocked, busy = client.busy, icon = Glyph.Arrow)
            state == "PROPOSED" && me in confirmations -> FarmButton(
                if (startRequested) "等待搭档确认" else "已确认，等待搭档", {}, enabled = false, icon = Glyph.People)
            primaryHandoff != null -> tasks.firstOrNull { it.optLong("id") == primaryHandoff.optLong("taskId") }?.let { task ->
                FarmButton("接下并开始", { accept(primaryHandoff, task) }, Modifier.testTag("dual-accept-${primaryHandoff.optLong("id")}"),
                    enabled = !blocked, busy = client.busy, icon = Glyph.Arrow)
            }
            current != null && state in setOf("COOKING", "PAUSED") ->
                FarmButton(if (currentEnding) "这步完成" else "开始这一步", { taskAction(current) },
                    Modifier.testTag("dual-task-${current.optLong("id")}"),
                    enabled = !blocked && activeMember && !currentHandoff && (currentAction?.optBoolean("canExecute") ?: currentEnding),
                    busy = client.busy, icon = if (currentEnding) Glyph.Check else Glyph.Arrow)
            else -> Unit
        }
    }) {
        Text(when (state) {
            "LOBBY" -> "等待搭档"
            "PROPOSED", "CONFIRMED" -> "自动分工"
            "COMPLETED" -> "一起做好了"
            else -> if (sharedOpen) "共同厨房" else "我的任务"
        }, style = MaterialTheme.typography.headlineSmall)
        meal?.let { Text(it.title, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet,
            maxLines = 1, overflow = TextOverflow.Ellipsis) }
        client.error?.let { Notice(it, client::refresh) }
        if (state != "COMPLETED") {
            if (room.optBoolean("mealOwner")) {
                FarmRow("改为单人做饭", Glyph.Back, { startRequested = false; showSolo = true }, enabled = !blocked)
            } else if (activeMember && other != null) {
                FarmRow("离开双人厨房", Glyph.Back, { startRequested = false; showLeave = true }, enabled = !blocked)
            } else {
                FarmRow("返回我的聚餐", Glyph.Back, leaveRoom, enabled = !blocked)
            }
        }
        if (kitchenChanged) Notice(if (host) "厨具数量已变化，请按当前厨房重新安排" else "厨具数量已变化，等待发起人重新安排")
        if (host && editKitchen != null && (kitchenChanged || schedule?.str("solverStatus") == "INFEASIBLE" || client.error?.contains("厨房") == true)) {
            FarmRow("调整厨具数量", Glyph.Kitchen, editKitchen, enabled = !blocked)
        }
        if (client.pending) Notice("上次操作的结果待确认，已保留原请求")
        if (!client.connected && state != "COMPLETED") DualConnectionNotice(
            mine = true, waiting = null, pending = client.pending,
            retry = { client.recover(); client.refresh(); client.connect() }, enabled = !client.busy)
        if (!sharedOpen && state != "COMPLETED") Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            members.forEach { member ->
                val memberId = member.optLong("id")
                key(memberId) {
                    FarmPanel(Modifier.weight(1f), selected = memberId == me, padding = 8.dp) {
                        val working = tasks.firstOrNull { it.str("state") == "RUNNING" && assignments[it.optLong("id")] == memberId }
                        KitchenMember(member, me, working?.let(::stepTitle), compact = true)
                    }
                }
            }
        }

        if (needsShopping) {
            Notice(if (room.optBoolean("mealOwner")) "食材库存有缺口，补齐后可以重新分工" else "等待本餐发起人补齐食材")
            return@FarmPage
        }
        when (state) {
            "LOBBY" -> {
                if (auto) {
                    Text(if (client.busy) "正在按菜品、连续步骤和厨具安排分工" else "搭档已加入", color = FarmColors.Quiet)
                } else if (other != null) {
                    Text("正在等待发起人安排分工", color = FarmColors.Quiet)
                } else if (host) {
                    FarmPanel(Modifier.fillMaxWidth(), selected = true) {
                        client.inviteCode?.let { code ->
                            if (inviteExpired) Text("邀请码已过期，请重新生成")
                            else {
                                androidx.compose.foundation.text.selection.SelectionContainer {
                                    Text("邀请码 $code", Modifier.testTag("dual-invite-code"),
                                        style = MaterialTheme.typography.headlineMedium.copy(fontFeatureSettings = "tnum"))
                                }
                                TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(code)) }) { Text("复制邀请码") }
                            }
                        }
                        Text("请搭档在另一台设备输入六位加入码，15 分钟内有效",
                            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)

                    }
                }
            }
            "PROPOSED", "CONFIRMED" -> {
                val automaticallyAssigned = room.list("assignments").all {
                    it.optLong("memberId") == it.optLong("suggestedMemberId")
                }
                Text(
                    when {
                        state == "CONFIRMED" -> "已采用双人计划"
                        automaticallyAssigned -> "已自动安排"
                        else -> "分工已调整"
                    },
                    Modifier.testTag("dual-assigned"), style = MaterialTheme.typography.titleLarge,
                )
                Text(when {
                    state == "CONFIRMED" -> "双方已确认，由发起人开始做饭"
                    !feasible -> schedule?.str("blockedReason").orEmpty().ifBlank { "当前分工暂不可采用。可以检查厨具或调整负责人" }
                    confirmations.size == 2 -> "两位成员已确认。发起人开始做饭时采用计划并扣减库存"
                    me in confirmations -> "我的分工已确认，等待搭档"
                    else -> "确认当前分工后，由发起人开始做饭"
                }, color = FarmColors.Quiet)
                DualAssignments(members, assignments, tasks, assets, confirmations)
                if (state == "PROPOSED") FarmExpandable("调整分工", Glyph.Edit, adjusting, { adjusting = !adjusting }) {
                    Text("调整一组连续步骤后，两位成员需要重新确认", color = FarmColors.Quiet)
                    tasks.forEach { task ->
                        val taskId = task.optLong("id")
                        val owner = assignments[taskId]
                        key(taskId) {
                            FarmPanel(Modifier.fillMaxWidth()) {
                                Text("${task.str("dishName")} · ${stepTitle(task)}")
                                Text(names[owner] ?: "待安排", color = FarmColors.Quiet)
                                if (other != null && owner != null && (task.str("continuousGroup").isBlank() || task.optLong("menuItemId") > 0)) {
                                    TextButton(enabled = !blocked, onClick = {
                                        startRequested = false
                                        val updated = JSONObject()
                                        val newOwner = if (owner == me) other.optLong("id") else me
                                        tasks.forEach { step ->
                                            val id = step.optLong("id")
                                            val assigned = if (id == taskId || sameKitchenStepGroup(task, step)) newOwner else assignments[id]
                                            if (assigned != null) updated.put(id.toString(), assigned)
                                        }
                                        action("proposals", revisionBody().put("mode", "SPEED").put("assignments", updated))
                                    }) { Text("调整这组负责人") }
                                }
                            }
                        }
                    }
                }
            }
            "COOKING", "PAUSED", "COMPLETED" -> {
                val finished = maxOf(schedule?.optInt("completedTaskCount") ?: 0, tasks.count { it.str("state") == "COMPLETED" })
                val total = maxOf(schedule?.optInt("totalTaskCount") ?: 0, tasks.size)
                val canOpenShared = state != "COMPLETED" && !sharedOpen
                if (canOpenShared && total > 0 && LocalDensity.current.fontScale <= 1.3f) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CookingProgress(finished, total, Modifier.weight(1f))
                        SharedKitchenButton { sharedOpen = true }
                    }
                } else {
                    CookingProgress(finished, total)
                    if (canOpenShared) SharedKitchenButton { sharedOpen = true }
                }
                if (state == "COMPLETED" || sharedOpen) {
                    if (state == "COMPLETED" && room.optBoolean("mealOwner") && openJournal != null) {
                        FarmButton("分享这一餐", { openJournal(room.getLong("mealId")) }, primary = false)
                    }
                    KitchenScene(room, members, assignments, tasks, assets, client.fetchedAt,
                        startExpanded = true, showToggle = false)
                    if (state == "COMPLETED" && room.optBoolean("mealOwner")) {
                        CompletedMenuNutrition(room.getLong("mealId"))
                    }
                } else {
                    if (state == "COOKING" && other?.optBoolean("connected") == false) {
                        DualConnectionNotice(mine = false,
                            waiting = tasks.firstOrNull { it.str("state") == "RUNNING" && assignments[it.optLong("id")] == other.optLong("id") },
                            pending = false, retry = null, enabled = true)
                    }
                    incoming.forEach { h ->
                        val task = tasks.firstOrNull { it.optLong("id") == h.optLong("taskId") }
                        if (task != null) key(h.optLong("id")) {
                            FarmPanel(Modifier.fillMaxWidth(), selected = true) {
                                Text("任务交接 · ${names[h.optLong("fromMemberId")] ?: "搭档"}", style = MaterialTheme.typography.titleMedium)
                                DualHandoffArt(task, members.firstOrNull { it.optLong("id") == h.optLong("fromMemberId") }, mine)
                                if (h != primaryHandoff) FarmButton("接下并开始", { accept(h, task) },
                                    Modifier.testTag("dual-accept-${h.optLong("id")}"), primary = false, enabled = !blocked && state == "COOKING")
                                if (h.str("kind") == "REQUEST") TextButton(onClick = { resolve(h, "reject") }, enabled = !blocked && state == "COOKING") {
                                    Text("暂不接手")
                                }
                            }
                        }
                    }
                    if (current != null) {
                        // The pending handoff above already shows this action; reveal its task after acceptance.
                        if (!currentHandoff) {
                            CurrentKitchenTask(current, client.fetchedAt)
                            if (handoffAllowed(current)) FarmButton("交给搭档", { requestHandoff(current) },
                                Modifier.testTag("dual-current-handoff"), primary = false, enabled = !blocked, icon = Glyph.People)
                        }
                    } else if (state == "COOKING") {
                        Text(schedule?.str("blockedReason")?.ifBlank { "暂时没有可开始的本人任务" } ?: "等待新的任务", color = FarmColors.Quiet)
                    }
                    if (state == "PAUSED") TakeoverPanel(room, tasks, assignments, me, client)
                    if (mine?.str("state") == "LEFT") FarmButton("重新加入本厨房", { action("rejoin") }, enabled = !blocked)
                    if (next != null) FarmExpandable("接下来", Glyph.Clock, nextOpen, { nextOpen = !nextOpen }, stepTitle(next)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Artwork(taskArt(next.toCookingTask()), Modifier.size(88.dp))
                            Text(next.str("dishName"), style = MaterialTheme.typography.titleMedium)
                        }
                        if (handoffAllowed(next)) FarmButton("请搭档接下一步", { requestHandoff(next) },
                            primary = false, enabled = !blocked, icon = Glyph.People)
                    }
                    schedule?.list("parallelWaiting").orEmpty().forEach { waiting ->
                        waiting.optJSONObject("task")?.let { task ->
                            key(task.optLong("id")) {
                                FarmPanel(Modifier.fillMaxWidth()) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Artwork(taskArt(task.toCookingTask()), Modifier.size(72.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(task.str("dishName"), style = MaterialTheme.typography.titleMedium)
                                            Text(stepTitle(task), color = FarmColors.Quiet)
                                        }
                                    }
                                    TaskTimer(task.toCookingTask(), client.fetchedAt, solo = true)
                                    FarmButton("检查完成", { taskAction(task) },
                                        Modifier.testTag("dual-wait-${task.optLong("id")}"), primary = false,
                                        enabled = !blocked && activeMember && waiting.optBoolean("canExecute"))
                                }
                            }
                        }
                    }
                }
                outgoing.forEach { h ->
                    val task = tasks.firstOrNull { it.optLong("id") == h.optLong("taskId") }
                    key(h.optLong("id")) {
                        FarmPanel(Modifier.fillMaxWidth()) {
                            Text("已交给${names[h.optLong("toMemberId")] ?: "搭档"} · 等待接收", color = FarmColors.OliveDark)
                            if (task != null) Text("${task.str("dishName")} · ${stepTitle(task)}")
                            if (h.str("kind") == "REQUEST") TextButton(onClick = { resolve(h, "cancel") }, enabled = !blocked && state == "COOKING") {
                                Text("撤回交接")
                            }
                        }
                    }
                }
                latestAcceptedByPartner(handoffs, tasks, assignments, me)?.let { accepted ->
                    val task = tasks.first { it.optLong("id") == accepted.optLong("taskId") }
                    Text("${names[accepted.optLong("toMemberId")] ?: "搭档"}已接下 · ${task.str("dishName")} · ${stepTitle(task)}", color = FarmColors.OliveDark)
                }
                if (state != "COMPLETED" && !sharedOpen) FarmExpandable("更多厨房操作", Glyph.Settings, more, { more = !more }) {
                    FarmExpandable("查看所有步骤", Glyph.List, allTasks, { allTasks = !allTasks }) {
                        tasks.forEach { task ->
                            val id = task.optLong("id")
                            key(id) {
                                FarmPanel(Modifier.fillMaxWidth()) {
                                    Text("${task.str("dishName")} · ${stepTitle(task)}")
                                    Text("${names[assignments[id]] ?: "待安排"} · ${statusLabel(task.str("state"))}", color = FarmColors.Quiet)
                                    if (task.str("state") == "NOT_STARTED" && task.str("blockedReason").isNotBlank()) {
                                        Text(task.str("blockedReason"), color = FarmColors.Quiet)
                                    }
                                    if (handoffAllowed(task)) TextButton(
                                        onClick = { requestHandoff(task) }, enabled = !blocked,
                                        modifier = Modifier.testTag("dual-handoff-$id"),
                                    ) { Text("请搭档接手") }
                                }
                            }
                        }
                    }
                }
            }
        }
        if (allowJoinAnother) FarmRow("加入其他厨房", Glyph.People, client::joinAnother, enabled = !blocked)
    }
    if (showLeave) ConfirmDialog(
        "离开厨房？", "本餐会暂停，搭档需核对你正在执行的步骤后再接管", "确认离开",
        onDismiss = { showLeave = false }, onConfirm = { showLeave = false; client.leaveKitchen(revision, leaveRoom) },
    )
    if (showSolo) {
        val running = tasks.filter { it.str("state") == "RUNNING" }
        val decisions = remember(revision, running.map { it.optLong("id") to it.optLong("version") }) {
            mutableStateMapOf<Long, String>()
        }
        FarmOptionsDialog("改为单人做饭", { showSolo = false }) {
            Text("已完成的步骤和库存记录会保留，原邀请码会失效")
            running.forEach { task ->
                val id = task.getLong("id")
                key(id) {
                    ChoiceField("${task.str("dishName")} · ${stepTitle(task)}", decisions[id].orEmpty(), listOf(
                        "CONTINUE" to "继续这一步",
                        "COMPLETE" to "实际已完成",
                        "RESET" to "已停止，稍后重做",
                    )) { decisions[id] = it }
                }
            }
            FarmButton("确认改为单人做饭", {
                val choices = JSONObject()
                decisions.forEach { (id, decision) -> choices.put(id.toString(), decision) }
                client.submit("solo", revisionBody().put("runningDecisions", choices))
                showSolo = false
            }, enabled = !blocked && running.all { decisions.containsKey(it.getLong("id")) }, icon = Glyph.Check)
        }
    }
}

@Composable
private fun SharedKitchenButton(open: () -> Unit) {
    TextButton(onClick = open, modifier = Modifier.testTag("dual-shared-kitchen")) {
        AppIcon(Glyph.Kitchen, Modifier.size(20.dp), FarmColors.Ink)
        Spacer(Modifier.width(6.dp))
        Text("共同厨房", style = MaterialTheme.typography.labelLarge)
    }
}

private fun stepTitle(task: JSONObject) = task.str("shortTitle").ifBlank { task.str("instruction") }

private fun kitchenStation(task: JSONObject) = when (task.str("equipmentType")) {
    "炒锅", "WOK" -> "WOK"
    "灶台", "炉灶", "灶眼", "BURNER" -> "BURNER"
    "蒸锅", "STEAMER" -> "STEAMER"
    "电饭煲", "RICE_COOKER" -> "RICE_COOKER"
    "烤箱", "OVEN" -> "OVEN"
    else -> ""
}

@Composable
private fun KitchenMember(member: JSONObject, me: Long, detail: String?, compact: Boolean = false) {
    val name = member.str("displayName")
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PixelAsset(member.str("avatarKey"), "${name}的头像", Modifier.size(if (compact) 58.dp else 76.dp))
        Column(Modifier.weight(1f)) {
            Text(name + if (member.optLong("id") == me) " · 我" else "", style = MaterialTheme.typography.titleMedium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(when {
                member.str("state") == "LEFT" -> "已离开"
                detail != null -> detail
                member.optBoolean("connected") -> "已连接"
                else -> "暂未连接"
            }, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CurrentKitchenTask(task: JSONObject, fetchedAt: Long) {
    val step = task.toCookingTask()
    var details by rememberSaveable(step.id) { mutableStateOf(false) }
    FarmPanel(Modifier.fillMaxWidth().testTag("dual-current-step"), padding = 12.dp) {
        HorizontalDivider(color = FarmColors.Border)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Artwork(taskArt(step), Modifier.size(106.dp))
            Column(Modifier.weight(1f)) {
                Text(step.title, style = MaterialTheme.typography.headlineSmall)
                Text(step.dish, color = FarmColors.Quiet)
                val heat = listOf(step.heatLevel, step.equipment).filter { it.isNotBlank() }.joinToString(" · ")
                if (heat.isNotBlank()) Text(heat, style = MaterialTheme.typography.bodyMedium, color = FarmColors.OliveDark)
                if (step.state != "RUNNING") Text("约 ${clockText(step.duration.toLong())}", style = MaterialTheme.typography.titleMedium)
            }
        }
        if (step.state == "RUNNING") TaskTimer(step, fetchedAt, large = true)
        if (step.title != step.instruction) Text(step.instruction, style = MaterialTheme.typography.bodyLarge)
        if (step.completionCriteria.isNotBlank()) Text("完成判断 · ${step.completionCriteria}", style = MaterialTheme.typography.bodyLarge,
            color = FarmColors.OliveDark)
        if (step.safetyNote.isNotBlank()) Text(step.safetyNote, color = FarmColors.Error)
        if (step.technique.isNotBlank() || step.troubleshooting.isNotBlank() || step.reminder.isNotBlank())
            TextButton(onClick = { details = true }) { Text("做法与提醒") }
        HorizontalDivider(color = FarmColors.Border)
    }
    if (details) PersonPanel(step.title, { details = false }) {
        FarmPage {
            Artwork(taskArt(step), Modifier.align(Alignment.CenterHorizontally).size(140.dp))
            Text(step.instruction, style = MaterialTheme.typography.bodyLarge)
            if (step.completionCriteria.isNotBlank()) Text("完成判断 · ${step.completionCriteria}")
            if (step.technique.isNotBlank()) Text("做法要点 · ${step.technique}")
            if (step.troubleshooting.isNotBlank()) Text("遇到问题 · ${step.troubleshooting}")
            if (step.reminder.isNotBlank()) Text(step.reminder)
        }
    }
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

/** Refreshes display the latest accepted handoff only while its assignee still owns the unfinished task. */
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

@Composable
private fun TakeoverPanel(room: JSONObject, tasks: List<JSONObject>, assignments: Map<Long, Long>, me: Long, client: DualKitchenClient) {
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var inviteExpired by remember(client.inviteCode) { mutableStateOf(client.inviteTimeRemaining() == 0L) }
    LaunchedEffect(client.inviteCode) {
        if (client.inviteCode != null) {
            delay(client.inviteTimeRemaining())
            inviteExpired = true
        }
    }
    val members = room.list("members")
    if (members.firstOrNull { it.optLong("id") == me }?.str("state") != "ACTIVE") return
    val departed = members.firstOrNull { it.str("state") == "LEFT" } ?: return
    val running = tasks.filter { it.str("state") == "RUNNING" && assignments[it.optLong("id")] == departed.optLong("id") }
    val decisions = remember(room.optLong("structureRevision")) { mutableStateMapOf<Long, String>() }
    FarmPanel(Modifier.fillMaxWidth()) {
        Text("搭档已离开", style = MaterialTheme.typography.titleLarge)
        Text("核对搭档正在执行的步骤，接管后会重新安排剩余任务")
        running.forEach { task ->
            val id = task.optLong("id")
            key(id) {
                ChoiceField("${task.str("dishName")} · ${stepTitle(task)}", decisions[id].orEmpty(),
                    listOf("COMPLETE" to "实际已完成", "RESET" to "已停止，之后重做")) { decisions[id] = it }
            }
        }
        FarmButton("确认接管剩余任务", {
            val choices = JSONObject()
            decisions.forEach { (taskId, decision) -> choices.put(taskId.toString(), decision) }
            client.submit("takeover", JSONObject().put("expectedStructureRevision", room.optLong("structureRevision")).put("runningDecisions", choices))
        }, enabled = !client.busy && !client.pending && running.all { decisions[it.optLong("id")]?.isNotBlank() == true }, icon = Glyph.Check)
    }
}
