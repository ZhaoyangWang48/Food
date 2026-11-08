package com.yanxu.android.ui.cooking

import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.ui.components.Notice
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
    val openingNote = when {
        bookmark != null && !matches -> "已载入新计划，从起点开始。"
        position > 0 -> "已恢复上次位置，当前暂停。"
        else -> null
    }

    fun persist() {
        prefs.edit().putString(key, JSONObject().put("plan", timeline.plan.bookmarkKey)
            .put("position", position)
            .put("paused", true).toString()).apply()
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
                    issue = PreviewError("计划采用状态已变化，请返回本餐查看最新计划。", false)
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
                    PreviewError(e.message.orEmpty(), false)
                } else PreviewError("暂时无法读取排程，请检查连接后重试。", true)
            } catch (_: IllegalArgumentException) {
                issue = PreviewError("排程数据异常，请返回本餐重新生成。", false)
            } catch (_: org.json.JSONException) {
                issue = PreviewError("服务返回的排程数据不完整，请重新读取。", true)
            } catch (_: Exception) {
                issue = PreviewError("暂时无法读取排程，请检查连接后重试。", true)
            } finally {
                checking = false
            }
        }
    }
    val status: @Composable ColumnScope.() -> Unit = {
        if (checking) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text("正在核对计划版本…", color = rehearsalMuted, style = MaterialTheme.typography.bodySmall)
        }
        issue?.let { error ->
            Notice(error.message, if (error.canRetry) ({ request++ }) else null)
            if (!error.canRetry) OutlinedButton(onClick = onBack) { Text("返回本餐计划") }
        }
        pending?.let { replacement ->
            Notice("计划内容已更新。载入后将从起点开始。")
            OutlinedButton(onClick = {
                playback?.pause()
                playback?.persist()
                playback = RehearsalPlayback(replacement, prefs, key)
                pending = null
            }) { Text("载入更新计划") }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(rehearsalPaper).padding(horizontal = 16.dp, vertical = 10.dp)) {
        val session = playback
        if (session == null) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp), content = status)
        } else key(session.timeline.plan.bookmarkKey) {
            RehearsalContent(session, !checking && issue == null && pending == null,
                pinControls = maxHeight >= 640.dp && LocalDensity.current.fontScale <= 1.25f, status = status)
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
    val frame by remember(playback) { derivedStateOf { timeline.frameAt(playback.position) } }
    var detail by remember { mutableStateOf<RehearsalSelection?>(null) }
    var note by remember { mutableStateOf(playback.openingNote) }
    val running = playback.playing
    LaunchedEffect(playback, enabled, running) {
        if (!enabled || !running) return@LaunchedEffect
        val start = playback.position
        val anchor = withFrameNanos { it }
        var saved = anchor
        while (playback.playing) {
            val now = withFrameNanos { it }
            playback.tick(timeline.advance(start, (now - anchor) / 1_000_000))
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
    val scene: @Composable ColumnScope.(Dp) -> Unit = { extraHeight ->
        status()
        note?.let { Text(it, color = rehearsalOlive, style = MaterialTheme.typography.bodySmall) }
        RehearsalKitchen(timeline, frame, animate, running && animate, extraHeight * .45f) {
            inspect(RehearsalSelection.Station(it))
        }
        RehearsalReadout(timeline, frame) { inspect(RehearsalSelection.Task(it)) }
        RehearsalServing(timeline, frame, animate, extraHeight * .55f) { inspect(RehearsalSelection.Dish(it)) }
    }
    val scroll = rememberScrollState()
    Column(Modifier.fillMaxSize().then(if (pinControls) Modifier else Modifier.verticalScroll(scroll)),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (pinControls) BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val stationsPerRow = if (maxWidth >= 310.dp) 4 else 3
            val stationRows = (timeline.stations.size + stationsPerRow - 1) / stationsPerRow
            val dishRows = (timeline.plan.dishes.size + 2) / 3
            // Budget for the base kitchen, two readout rows and the serving grid before scaling artwork.
            val baseHeight = 489.dp + 95.dp * (stationRows - 1) + 76.dp * (dishRows - 2)
            val extraHeight = (maxHeight - baseHeight).coerceIn(0.dp, 130.dp)
            Column(Modifier.fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                scene(extraHeight)
            }
        } else scene(0.dp)
        RehearsalControls(playback, enabled) { note = null }
    }
    detail?.let { selection ->
        RehearsalDetails(timeline, frame, selection, dismiss = { detail = null }) { detail = RehearsalSelection.Task(it) }
    }
}

@Composable
private fun RehearsalControls(playback: RehearsalPlayback, enabled: Boolean, interact: () -> Unit) {
    val timeline = playback.timeline
    val position = playback.position
    val elapsed = clockText(position / 1000)
    val total = clockText(timeline.finishMs / 1000)
    val largeText = LocalDensity.current.fontScale > 1.2f
    val restart: @Composable (Modifier) -> Unit = { modifier ->
        if (position < timeline.finishMs) {
            val canRestart = enabled && position > 0
            TextButton(
                onClick = { interact(); playback.replay() }, modifier = modifier,
                enabled = canRestart, contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
            ) {
                Text("从头重播", color = if (canRestart) rehearsalMint else rehearsalMint.copy(alpha = .55f),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
    Column(Modifier.fillMaxWidth().background(rehearsalOlive, rehearsalPanel).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val inlineRestart = maxWidth >= 300.dp && !largeText
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().heightIn(min = if (inlineRestart) 48.dp else 28.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("计划时间", color = rehearsalMint, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.weight(1f))
                    if (inlineRestart) {
                        restart(Modifier)
                        Spacer(Modifier.weight(1f))
                    }
                    Text("$elapsed / $total", Modifier.testTag("rehearsal-time"), color = rehearsalCream,
                        style = MaterialTheme.typography.labelLarge)
                }
                if (!inlineRestart) restart(Modifier.align(Alignment.End))
            }
        }
        Slider(value = (position.toDouble() / timeline.finishMs).toFloat(),
            onValueChange = { interact(); playback.seek(timeline.positionFromFraction(it)) },
            onValueChangeFinished = playback::persist, enabled = enabled,
            colors = SliderDefaults.colors(thumbColor = rehearsalCream, activeTrackColor = rehearsalAmber, inactiveTrackColor = rehearsalTrack),
            modifier = Modifier.fillMaxWidth().testTag("rehearsal-slider")
                .semantics { contentDescription = "计划时间轴"; stateDescription = "$elapsed / $total" }
                .pointerInput(playback, enabled) {
                    if (enabled) awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        playback.pause()
                    }
                })
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Control("上一节点", Modifier.weight(1f), enabled && position > 0) {
                interact(); playback.seek(timeline.jump(position, false))
            }
            val label = when {
                playback.playing -> "暂停"
                position >= timeline.finishMs -> "重播"
                position > 0 -> "继续"
                else -> "播放"
            }
            Control(label, Modifier.weight(if (largeText) 1f else 1.4f), enabled, primary = true) {
                interact()
                when {
                    playback.playing -> playback.pause()
                    position >= timeline.finishMs -> playback.replay()
                    else -> playback.play()
                }
            }
            Control("下一节点", Modifier.weight(1f), enabled && position < timeline.finishMs) {
                interact(); playback.seek(timeline.jump(position, true))
            }
        }
    }
}

@Composable
private fun Control(label: String, modifier: Modifier, enabled: Boolean, primary: Boolean = false, click: () -> Unit) {
    Button(onClick = click, enabled = enabled, modifier = modifier.heightIn(min = 54.dp),
        contentPadding = PaddingValues(horizontal = 3.dp, vertical = 5.dp), shape = rehearsalPanel,
        colors = ButtonDefaults.buttonColors(containerColor = if (primary) rehearsalAmber else rehearsalTrack,
            contentColor = if (primary) rehearsalInk else rehearsalCream,
            disabledContainerColor = rehearsalTrack.copy(alpha = .45f), disabledContentColor = rehearsalMint.copy(alpha = .65f))) {
        Text(label, color = when {
            !enabled -> rehearsalMint.copy(alpha = .65f)
            primary -> rehearsalInk
            else -> rehearsalCream
        }, style = if (primary) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RehearsalDetails(
    timeline: RehearsalTimeline, frame: RehearsalFrame, selection: RehearsalSelection,
    dismiss: () -> Unit, taskDetails: (Long) -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = sheet, containerColor = rehearsalCream) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            when (selection) {
                is RehearsalSelection.Task -> {
                    val task = timeline.tasksById.getValue(selection.id)
                    Text(timeline.dishLabel(task.dishId), style = MaterialTheme.typography.titleMedium)
                    Text(task.title, style = MaterialTheme.typography.headlineSmall)
                    Text("${if (task.active) "人工操作" else "等待"} · ${clockText(task.start.toLong())}–${clockText(task.end.toLong())}")
                    Text(task.instruction)
                    if (task.technique.isNotBlank()) Text("关键技巧  ${task.technique}")
                    if (task.completion.isNotBlank()) Text("完成标准  ${task.completion}")
                    Text("前置步骤", fontWeight = FontWeight.Bold)
                    if (task.dependencies.isEmpty()) Text("此步骤可以独立开始。")
                    task.dependencies.forEach { id ->
                        TextButton(onClick = { taskDetails(id) }) { Text(timeline.tasksById.getValue(id).title) }
                    }
                    Text("此刻同时进行", fontWeight = FontWeight.Bold)
                    val parallel = (listOfNotNull(frame.active) + frame.waiting).filter { it.id != task.id }
                    if (parallel.isEmpty()) Text("此刻没有其他步骤。")
                    parallel.forEach { step ->
                        TextButton(onClick = { taskDetails(step.id) }) { Text("${timeline.dishLabel(step.dishId)} · ${step.title}") }
                    }
                }
                is RehearsalSelection.Dish -> {
                    Text(timeline.dishLabel(selection.id), style = MaterialTheme.typography.headlineSmall)
                    Text(frame.dishes.getValue(selection.id).label)
                    timeline.plan.tasks.filter { it.dishId == selection.id }.forEach { task ->
                        TextButton(onClick = { taskDetails(task.id) }) { Text("${task.order}. ${task.title}") }
                    }
                }
                is RehearsalSelection.Station -> {
                    val slot = selection.slot
                    Text(slot.label(), style = MaterialTheme.typography.headlineSmall)
                    val hold = frame.occupied.firstOrNull { it.slots[slot.resource] == slot }
                    if (hold == null) Text("此刻设备空闲。") else {
                        val reservation = hold.reservation
                        Text("占用区间  ${clockText(reservation.start.toLong())}–${clockText(reservation.end.toLong())}")
                        if (reservation.taskIds.size > 1) Text("连续步骤共用同一套设备。")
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
            OutlinedButton(onClick = dismiss) { Text("关闭详情") }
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
