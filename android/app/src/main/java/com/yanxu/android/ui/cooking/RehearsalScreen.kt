package com.yanxu.android.ui.cooking

import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

private class RehearsalPlayback(val timeline: RehearsalTimeline, val prefs: SharedPreferences, val key: String) {
    private val bookmark = runCatching { JSONObject(prefs.getString(key, null).orEmpty()) }.getOrNull()
    private val matches = bookmark?.optString("plan") == timeline.plan.bookmarkKey
    var position by mutableLongStateOf(if (matches) bookmark!!.optLong("position").coerceIn(0, timeline.finishMs) else 0)
        private set
    var playing by mutableStateOf(false)
        private set
    var animateChange by mutableStateOf(false)
        private set
    var speed by mutableIntStateOf(if (matches) bookmark!!.optInt("speed", 1).takeIf { it in listOf(1, 2, 4) } ?: 1 else 1)
        private set

    fun cycleSpeed() {
        speed = when (speed) { 1 -> 2; 2 -> 4; else -> 1 }
        persist()
    }
    val openingNote = when {
        bookmark != null && !matches -> "已载入新计划，从起点开始"
        position > 0 -> "已恢复上次位置，当前暂停"
        else -> null
    }

    fun persist() {
        prefs.edit().putString(key, JSONObject().put("plan", timeline.plan.bookmarkKey)
            .put("position", position)
            .put("speed", speed).put("paused", true).toString()).apply()
    }

    fun play() {
        if (position < timeline.finishMs) playing = true
    }

    fun pause() {
        if (playing || animateChange) {
            playing = false
            animateChange = false
            persist()
        }
    }

    fun seek(target: Long) {
        playing = false
        animateChange = false
        position = target.coerceIn(0, timeline.finishMs)
        persist()
    }

    fun replay() {
        seek(0)
        play()
    }

    fun tick(target: Long) {
        if (!playing) return
        animateChange = true
        position = target
        if (target == timeline.finishMs) {
            playing = false
            persist()
        }
    }
}

private data class PreviewError(val message: String, val canRetry: Boolean)

@Composable
fun RehearsalScreen(repository: FoodRepository, mealId: Long, planId: Long, proposal: Boolean, onBack: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(com.yanxu.android.data.ApiEndpoint.scopedName("rehearsal-playback"), 0) }
    val key = "meal-$mealId-${if (proposal) "proposal" else "active"}"
    var playback by remember(mealId, planId) { mutableStateOf<RehearsalPlayback?>(null) }
    var pending by remember(mealId, planId) { mutableStateOf<RehearsalTimeline?>(null) }
    var issue by remember(mealId, planId) { mutableStateOf<PreviewError?>(null) }
    var checking by remember(mealId, planId) { mutableStateOf(true) }
    var request by remember(mealId, planId) { mutableIntStateOf(0) }
    val current by rememberUpdatedState(playback)

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                current?.pause()
                current?.persist()
                checking = true
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            current?.pause()
            current?.persist()
        }
    }
    LaunchedEffect(owner, repository, mealId, planId, proposal, request) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            checking = true
            issue = null
            pending = null
            try {
                val result = repository.rehearsal(mealId, planId)
                require(result.mealId == mealId && result.planId == planId)
                val expected = if (proposal) "PROPOSED" else "ACTIVE"
                if (result.state != expected) {
                    issue = PreviewError("这餐的安排变了，回去看看新计划吧", false)
                } else {
                    val next = RehearsalTimeline(result)
                    val previous = playback
                    if (previous == null) playback = RehearsalPlayback(next, prefs, key)
                    else if (previous.timeline.plan.bookmarkKey != result.bookmarkKey) pending = next
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                issue = if (e.code?.startsWith("REHEARSAL_") == true) {
                    val hint = when (e.code) {
                        "REHEARSAL_MEAL_STARTED" -> "这餐已经开工了，回到做饭空间接着做吧"
                        "REHEARSAL_PLAN_CHANGED" -> "这餐的安排变了，回去看看新计划吧"
                        "REHEARSAL_KITCHEN_CHANGED" -> "厨具换过了，按现在的厨房重新安排就能彩排"
                        else -> "这餐还没有可彩排的步骤，请回到本餐重新安排"
                    }
                    PreviewError(hint, false)
                } else PreviewError("暂时无法读取排程，请检查连接后重试", true)
            } catch (_: IllegalArgumentException) {
                issue = PreviewError("这份计划暂时无法彩排，请回到本餐重新安排", false)
            } catch (_: org.json.JSONException) {
                issue = PreviewError("有些步骤还没载入，请再试一次", true)
            } catch (_: Exception) {
                issue = PreviewError("暂时无法读取排程，请检查连接后重试", true)
            } finally {
                checking = false
            }
        }
    }
    val status: @Composable ColumnScope.() -> Unit = {
        if (checking) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在准备彩排…", color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
        }
        issue?.let { error ->
            Notice(error.message, if (error.canRetry) ({ request++ }) else null)
            if (!error.canRetry) FarmButton("返回本餐计划", onBack, primary = false, icon = Glyph.Back)
        }
        pending?.let { replacement ->
            Notice("这餐有了新安排，可以从头看一遍")
            FarmButton("载入更新计划", {
                playback?.pause()
                playback?.persist()
                playback = RehearsalPlayback(replacement, prefs, key)
                pending = null
            }, primary = false, icon = Glyph.Refresh)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val session = playback
        if (session == null) {
            FarmPage { status() }
        } else key(session.timeline.plan.bookmarkKey) {
            RehearsalContent(session, !checking && issue == null && pending == null,
                pinControls = maxHeight >= 615.dp && LocalDensity.current.fontScale <= 1.25f, status = status)
        }
    }
}

private sealed interface RehearsalSelection {
    data class Task(val id: Long) : RehearsalSelection
    data class Dish(val id: Long) : RehearsalSelection
    data class Station(val slot: RehearsalSlot) : RehearsalSelection
}

@Composable
private fun RehearsalContent(
    playback: RehearsalPlayback, enabled: Boolean, pinControls: Boolean, status: @Composable ColumnScope.() -> Unit,
) {
    val timeline = playback.timeline
    val reduced = rememberRehearsalReducedMotion()
    val started by remember(playback) { derivedStateOf { playback.position > 0L } }
    val initialFrame = remember(timeline) {
        val frame = timeline.frameAt(0)
        frame.copy(active = null, waiting = emptyList(), occupied = emptyList(),
            dishes = timeline.plan.dishes.associate { it.id to RehearsalDishState.UPCOMING })
    }
    val frame by remember(playback) {
        derivedStateOf {
            val position = playback.position
            if (position == 0L && !playback.playing) initialFrame else timeline.frameAt(position)
        }
    }
    var detail by remember { mutableStateOf<RehearsalSelection?>(null) }
    var note by remember { mutableStateOf(playback.openingNote) }
    val running = playback.playing
    LaunchedEffect(playback, enabled, running, playback.speed) {
        if (!enabled || !running) return@LaunchedEffect
        val start = playback.position
        val anchor = withFrameNanos { it }
        var saved = anchor
        while (playback.playing) {
            val now = withFrameNanos { it }
            playback.tick(timeline.advance(start, (now - anchor) / 1_000_000, playback.speed))
            if (now - saved >= 1_000_000_000) {
                playback.persist()
                saved = now
            }
        }
    }
    fun inspect(selection: RehearsalSelection) {
        playback.pause()
        detail = selection
    }
    val animate = enabled && playback.animateChange && !reduced
    val transport: @Composable () -> Unit = { RehearsalControls(playback, enabled, frame) { note = null } }
    val upcoming = timeline.orderedTasks.take(3)

    FarmPage(footer = transport.takeIf { pinControls }) {
        status()
        val source = if (timeline.plan.state == "PROPOSED") "排程提案" else "正式计划"
        FarmPanel(Modifier.fillMaxWidth(), padding = 12.dp) {
            Text(timeline.plan.title, style = MaterialTheme.typography.titleLarge)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = CircleShape, color = FarmColors.AmberLight) {
                    Text(source, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall, color = FarmColors.Ink)
                }
                Text("${timeline.plan.dishes.size} 道菜 · 约 ${(timeline.plan.finish.toLong() + 59) / 60} 分钟", color = FarmColors.Quiet,
                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"))
            }
        }
        note?.let { Text(it, color = FarmColors.OliveDark, style = MaterialTheme.typography.bodySmall) }
        RehearsalKitchen(timeline, frame, animate, enabled && running && !reduced,
            inspectStation = { inspect(RehearsalSelection.Station(it)) },
            inspectDish = { inspect(RehearsalSelection.Dish(it)) },
            inspectTask = { inspect(RehearsalSelection.Task(it)) },
        )
        if (!pinControls) transport()
        if (!started) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("从这里开始", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    upcoming.forEachIndexed { index, task ->
                        Column(Modifier.weight(1f).clickable { inspect(RehearsalSelection.Task(task.id)) }
                            .padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            RehearsalActionArt(task, Modifier.size(36.dp))
                            Text(task.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2,
                                overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                        if (index < upcoming.lastIndex) AppIcon(Glyph.Next,
                            Modifier.size(16.dp).align(Alignment.CenterVertically), FarmColors.Quiet)
                    }
                }
            }
        } else {
            RehearsalReadout(timeline, frame) { inspect(RehearsalSelection.Task(it)) }
        }
    }
    detail?.let { selection ->
        RehearsalDetails(timeline, frame, selection, dismiss = { detail = null }) { detail = RehearsalSelection.Task(it) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RehearsalControls(playback: RehearsalPlayback, enabled: Boolean, frame: RehearsalFrame, interact: () -> Unit) {
    val timeline = playback.timeline
    val position = playback.position
    val elapsed = clockText(position / 1000)
    val total = clockText(timeline.finishMs / 1000)
    val task = frame.featuredTask ?: if (position == 0L) timeline.orderedTasks.first() else null
    val stepLine = if (task != null) {
        val number = timeline.orderedTasks.indexOf(task) + 1
        "第 $number/${timeline.orderedTasks.size} 步 · ${task.title} · ${timeline.dishLabel(task.dishId)}"
    } else if (position == timeline.finishMs) "菜都上齐了" else "准备接着做下一步"
    val label = when {
        playback.playing -> "暂停"
        position >= timeline.finishMs -> "重播"
        position > 0 -> "继续"
        else -> "播放"
    }
    val playState = when {
        playback.playing -> "播放中"
        position >= timeline.finishMs -> "彩排完成"
        position > 0 -> "已暂停"
        else -> "未开始"
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stepLine, Modifier.fillMaxWidth().testTag("rehearsal-current-step"), color = FarmColors.Ink,
            style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(playState, Modifier.testTag("rehearsal-playback-time"), color = FarmColors.OliveDark,
                style = MaterialTheme.typography.labelMedium)
            Text("$elapsed / $total", Modifier.weight(1f).testTag("rehearsal-time"), color = FarmColors.Ink,
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"))
            Box(Modifier.heightIn(min = 40.dp).clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button,
                onClickLabel = "切换演示倍速") { interact(); playback.cycleSpeed() }
                .testTag("rehearsal-speed"), contentAlignment = Alignment.Center) {
                Text("${playback.speed}×", Modifier.background(FarmColors.Selected, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 3.dp), color = FarmColors.OliveDark,
                    style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = { interact(); playback.replay() }, enabled = enabled && position > 0L,
                contentPadding = PaddingValues(horizontal = 4.dp)) {
                Text("从头重播", style = MaterialTheme.typography.labelMedium)
            }
        }
        Slider(
            value = (position.toDouble() / timeline.finishMs).toFloat(),
            onValueChange = { interact(); playback.seek(timeline.positionFromFraction(it)) },
            onValueChangeFinished = playback::persist, enabled = enabled,
            thumb = {
                Box(Modifier.size(17.dp).background(FarmColors.Surface, CircleShape)
                    .border(3.dp, FarmColors.OliveDark, CircleShape))
            },
            track = {
                Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                    fun x(at: Long) = size.width * (at.toDouble() / timeline.finishMs).toFloat()
                    val y = center.y
                    timeline.nodes.zipWithNext().forEach { (start, end) ->
                        val interval = timeline.frameAt(start)
                        val handsOn = interval.active != null
                        val waiting = interval.waiting.isNotEmpty()
                        val color = if (handsOn) FarmColors.Olive else if (waiting) FarmColors.Amber else FarmColors.Border
                        drawLine(color, Offset(x(start), y), Offset(x(end), y), 5.dp.toPx(), StrokeCap.Round)
                        if (handsOn && waiting) drawLine(FarmColors.Amber, Offset(x(start), y + 2.dp.toPx()),
                            Offset(x(end), y + 2.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
                    }
                    timeline.nodes.forEach { drawCircle(FarmColors.Surface, 1.5.dp.toPx(), Offset(x(it), y)) }
                }
            },
            modifier = Modifier.fillMaxWidth().testTag("rehearsal-slider")
                .semantics { contentDescription = "计划时间轴"; stateDescription = "$elapsed / $total" }
                .pointerInput(playback, enabled) {
                    if (enabled) awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        playback.pause()
                    }
                },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NodeButton("上一节点", Glyph.Back, enabled && position > 0L) {
                interact()
                playback.seek(timeline.jump(position, false))
            }
            FarmButton(label, {
                interact()
                when {
                    playback.playing -> playback.pause()
                    position >= timeline.finishMs -> playback.replay()
                    else -> playback.play()
                }
            }, Modifier.weight(1f).testTag("rehearsal-play"), enabled = enabled, large = true)
            NodeButton("下一节点", Glyph.Next, enabled && position < timeline.finishMs) {
                interact()
                playback.seek(timeline.jump(position, true))
            }
        }
    }
}

@Composable
private fun NodeButton(label: String, icon: Glyph, enabled: Boolean, click: () -> Unit) {
    OutlinedIconButton(onClick = click, enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        AppIcon(icon, Modifier.size(20.dp), if (enabled) FarmColors.OliveDark else FarmColors.Quiet)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RehearsalDetails(
    timeline: RehearsalTimeline, frame: RehearsalFrame, selection: RehearsalSelection,
    dismiss: () -> Unit, taskDetails: (Long) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet, containerColor = FarmColors.Surface,
        properties = com.yanxu.android.theme.warmSheetProperties) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            when (selection) {
                is RehearsalSelection.Task -> {
                    val task = timeline.tasksById.getValue(selection.id)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        RehearsalActionArt(task, Modifier.size(92.dp))
                        Column(Modifier.weight(1f)) {
                            Text(task.title, style = MaterialTheme.typography.headlineSmall)
                            Text(timeline.dishLabel(task.dishId), color = FarmColors.Quiet, style = MaterialTheme.typography.bodyMedium)
                            Text("${if (task.active) "操作" else "等待"} · ${clockText(task.start.toLong())}–${clockText(task.end.toLong())}",
                                color = FarmColors.Quiet, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(task.instruction, style = MaterialTheme.typography.bodyLarge)
                    if (task.completion.isNotBlank()) Text("做到这样就好了 · ${task.completion}", style = MaterialTheme.typography.bodyMedium)
                    if (task.resources.isNotEmpty()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("占用", style = MaterialTheme.typography.bodyMedium)
                            task.resources.forEach { resource ->
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    KitchenAsset(resource.name, Modifier.size(46.dp))
                                    Text(resource.label, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    Text("这一步怎么衔接", style = MaterialTheme.typography.titleLarge)
                    RehearsalDependencyStrip(timeline, task, taskDetails)
                    if (task.technique.isNotBlank()) {
                        var expanded by remember(task.id) { mutableStateOf(false) }
                        FarmExpandable("操作技巧", Glyph.List, expanded, { expanded = !expanded }) {
                            Text(task.technique, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    val parallel = (listOfNotNull(frame.active) + frame.waiting).filter { it.id != task.id }
                    if (parallel.isNotEmpty()) {
                        Text("同时进行", style = MaterialTheme.typography.titleMedium)
                        parallel.forEach { step ->
                            RehearsalTaskRow(timeline, step, taskDetails)
                        }
                    }
                }
                is RehearsalSelection.Dish -> {
                    Text(timeline.dishLabel(selection.id), style = MaterialTheme.typography.headlineSmall)
                    val dish = timeline.dishesById.getValue(selection.id)
                    FarmDishArt(dish.assetKey, timeline.dishLabel(selection.id), Modifier.size(140.dp).align(Alignment.CenterHorizontally))
                    Text(frame.dishes.getValue(selection.id).label)
                    timeline.plan.tasks.filter { it.dishId == selection.id }.forEach { task ->
                        TextButton(onClick = { taskDetails(task.id) }) { Text("${task.order}. ${task.title}") }
                    }
                }
                is RehearsalSelection.Station -> {
                    val slot = selection.slot
                    Text(slot.label(), style = MaterialTheme.typography.headlineSmall)
                    val hold = frame.occupied.firstOrNull { it.slots[slot.resource] == slot }
                    if (hold == null) Text("这件厨具现在空着") else {
                        val reservation = hold.reservation
                        Text("使用时段  ${clockText(reservation.start.toLong())}–${clockText(reservation.end.toLong())}")
                        if (reservation.taskIds.size > 1) Text("这几步接着用同一套厨具")
                        reservation.taskIds.forEach { id ->
                            val task = timeline.tasksById.getValue(id)
                            val current = task.id == frame.active?.id || frame.waiting.any { it.id == id }
                            TextButton(onClick = { taskDetails(id) }) {
                                Text("${if (current) "当前 · " else ""}${timeline.dishLabel(task.dishId)} · ${task.title}")
                            }
                        }
                    }
                }
            }
            FarmButton("关闭详情", dismiss, primary = false)
        }
    }
}

@Composable
private fun RehearsalDependencyStrip(timeline: RehearsalTimeline, task: RehearsalTask, select: (Long) -> Unit) {
    val previous = task.dependencies.map(timeline.tasksById::getValue)
    val next = timeline.plan.tasks.filter { task.id in it.dependencies }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        DependencyGroup("前置步骤", previous, task.id, select)
        AppIcon(Glyph.Next, Modifier.size(20.dp), FarmColors.Quiet)
        DependencyGroup("当前动作", listOf(task), task.id, select)
        AppIcon(Glyph.Next, Modifier.size(20.dp), FarmColors.Quiet)
        DependencyGroup("下一步", next, task.id, select)
    }
}

@Composable
private fun DependencyGroup(label: String, tasks: List<RehearsalTask>, selected: Long, select: (Long) -> Unit) {
    Column(Modifier.width(128.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        if (tasks.isEmpty()) Text(if (label == "前置步骤") "可直接开始" else "本菜完成", style = MaterialTheme.typography.bodyMedium)
        tasks.forEach { step ->
            FarmPanel(Modifier.fillMaxWidth().clickable { select(step.id) }, selected = step.id == selected, padding = 8.dp) {
                RehearsalActionArt(step, Modifier.size(56.dp).align(Alignment.CenterHorizontally))
                Text(step.title, style = compactActionTextStyle(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun rememberRehearsalReducedMotion(): Boolean {
    val resolver = LocalContext.current.contentResolver
    fun reduced() = runCatching {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    var system by remember(resolver) { mutableStateOf(reduced()) }
    DisposableEffect(resolver) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) { system = reduced() }
        }
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
        onDispose { resolver.unregisterContentObserver(observer) }
    }
    return LocalReduceMotion.current || system
}
