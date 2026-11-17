package com.yanxu.android.ui.cooking

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.yanxu.android.R
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import kotlin.math.roundToInt

private val tileShape = RoundedCornerShape(6.dp)

internal fun RehearsalSlot.label() =
    if (resource == RehearsalResource.BURNER || number > 1) "${resource.label} $number" else resource.label

/** One continuous kitchen, with equipment against the back and a shared preparation / serving counter. */
@Composable
internal fun RehearsalKitchen(
    timeline: RehearsalTimeline,
    frame: RehearsalFrame,
    animate: Boolean,
    moving: Boolean,
    inspectStation: (RehearsalSlot) -> Unit,
    inspectDish: (Long) -> Unit,
    inspectTask: (Long) -> Unit,
) {
    val prep = frame.active?.takeUnless { task ->
        task.resources.any { it == RehearsalResource.BURNER || it == RehearsalResource.RICE_COOKER || it == RehearsalResource.OVEN }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("rehearsal-kitchen")
        .semantics { contentDescription = "彩排厨房场景" }) {
        val largeText = LocalDensity.current.fontScale > 1.25f
        val cols = if (maxWidth < 340.dp || largeText) 2 else 4
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .honeyWood().border(2.dp, FarmColors.HoneyEdge, RoundedCornerShape(8.dp)),
        ) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("厨具区", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                val count = frame.occupied.size
                Text(if (count == 0) "尚未占用" else "$count 处正在使用", style = MaterialTheme.typography.bodySmall,
                    color = FarmColors.Ink)
            }
            Column(Modifier.fillMaxWidth().testTag("rehearsal-equipment").padding(horizontal = 8.dp)) {
                EquipmentGrid(timeline, frame, moving, cols, inspectStation)
            }
            KitchenCounterEdge()
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f).testTag("rehearsal-prep"), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("备菜台", style = MaterialTheme.typography.titleMedium)
                    Row(Modifier.fillMaxWidth().height(105.dp), verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.Center) {
                        RehearsalCook(prep != null, moving, Modifier.size(54.dp, 94.dp))
                        Box(Modifier.weight(1f).height(88.dp)
                            .clickable(enabled = prep != null, role = Role.Button) { prep?.let { inspectTask(it.id) } },
                            contentAlignment = Alignment.Center) {
                            if (prep == null) Artwork(Art.CutTools, Modifier.size(78.dp))
                            else RehearsalActionArt(prep, Modifier.size(82.dp))
                        }
                    }
                }
                Column(Modifier.weight(1f).testTag("rehearsal-serving"), horizontalAlignment = Alignment.CenterHorizontally) {
                    val done = frame.dishes.values.count { it == RehearsalDishState.SERVED }
                    Text("上菜区", style = MaterialTheme.typography.titleMedium)
                    // Scroll the serving counter itself; extra dishes never change scene or control height.
                    Row(Modifier.fillMaxWidth().heightIn(min = 105.dp).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        timeline.plan.dishes.forEach { dish ->
                            key(dish.id) {
                                ServingDish(dish, timeline.dishLabel(dish.id), frame.dishes.getValue(dish.id), animate,
                                    Modifier.width(if (largeText) 132.dp else 104.dp)) { inspectDish(dish.id) }
                            }
                        }
                    }
                    Text("已完成 $done / ${frame.dishes.size}", color = FarmColors.Ink,
                        style = MaterialTheme.typography.bodySmall)
                }
            }
            KitchenCounterEdge()
        }
    }
}

@Composable
private fun KitchenCounterEdge() {
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        drawRect(FarmColors.HoneyEdge)
        drawLine(FarmColors.Ink.copy(alpha = .20f), Offset(0f, size.height * .7f),
            Offset(size.width, size.height * .7f), 2.dp.toPx())
        drawLine(FarmColors.Surface.copy(alpha = .6f), Offset(0f, 1.dp.toPx()),
            Offset(size.width, 1.dp.toPx()), 2.dp.toPx())
    }
}

@Composable
private fun EquipmentGrid(
    timeline: RehearsalTimeline, frame: RehearsalFrame, moving: Boolean, cols: Int, inspect: (RehearsalSlot) -> Unit,
) {
    val stations = timeline.stations
    if (stations.isEmpty()) {
        Text("厨房没有需显示的设备。", color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
        return
    }
    val current = listOfNotNull(frame.active) + frame.waiting
    RehearsalPages(stations, cols, "厨具") { shown ->
        shown.chunked(cols).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEach { slot ->
                    val hold = frame.occupied.firstOrNull { it.slots[slot.resource] == slot }
                    val task = current.firstOrNull { hold != null && it.id in hold.reservation.taskIds && slot.resource in it.resources }
                    val reserved = hold?.reservation?.taskIds?.map(timeline.tasksById::getValue)
                        ?.lastOrNull { it.start <= timeline.nodes[frame.node] / 1000 && slot.resource in it.resources }
                    key(slot) {
                        Station(slot, hold, task, reserved, moving, Modifier.weight(1f)) { inspect(slot) }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun <T> RehearsalPages(
    items: List<T>, pageSize: Int, label: String, content: @Composable (List<T>) -> Unit,
) {
    val pages = (items.size + pageSize - 1) / pageSize
    var index by rememberSaveable(pageSize) { mutableIntStateOf(0) }
    val visible = index.coerceIn(0, (pages - 1).coerceAtLeast(0))
    content(items.drop(visible * pageSize).take(pageSize))
    if (pages > 1) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center) {
            IconButton(onClick = { index = visible - 1 }, enabled = visible > 0,
                modifier = Modifier.size(48.dp).semantics { contentDescription = "${label}上一页" }) {
                AppIcon(Glyph.Back, Modifier.size(16.dp), FarmColors.Ink)
            }
            Text("${visible + 1}/$pages", color = FarmColors.Ink, style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = { index = visible + 1 }, enabled = visible < pages - 1,
                modifier = Modifier.size(48.dp).semantics { contentDescription = "${label}下一页" }) {
                AppIcon(Glyph.Next, Modifier.size(16.dp), FarmColors.Ink)
            }
        }
    }
}

@Composable
private fun Station(
    slot: RehearsalSlot, hold: RehearsalHold?, current: RehearsalTask?, reserved: RehearsalTask?,
    moving: Boolean, modifier: Modifier, click: () -> Unit,
) {
    val burner = slot.resource == RehearsalResource.BURNER
    val waiting = current?.active == false
    val resources = (current ?: reserved)?.resources ?: hold?.slots?.keys.orEmpty()
    val vessel = when {
        !burner -> slot.resource.name
        RehearsalResource.WOK in resources -> "WOK"
        RehearsalResource.STEAMER in resources -> "STEAMER"
        else -> null
    }
    val status = when {
        hold == null -> "空闲"
        current == null -> "占用中"
        waiting -> "等待中"
        else -> "操作中"
    }
    val statusColor = when {
        waiting -> FarmColors.Error
        current != null -> FarmColors.OliveDark
        else -> FarmColors.Quiet
    }
    val label = slot.label()
    Column(
        modifier.heightIn(min = 48.dp).testTag("rehearsal-station-${slot.resource}-${slot.number}")
            .background(if (hold == null) Color.Transparent else FarmColors.Surface.copy(alpha = .48f), tileShape)
            .clickable(role = Role.Button, onClickLabel = "查看${label}详情", onClick = click)
            .padding(horizontal = 3.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().height(78.dp), contentAlignment = Alignment.Center) {
            if (burner) {
                Canvas(Modifier.size(72.dp, 58.dp).align(Alignment.BottomCenter)) {
                    gasBurner(current != null)
                }
            }
            if (vessel != null) KitchenAsset(vessel, Modifier.size(70.dp).offset(y = (-4).dp))
            else if (hold != null) Artwork(Art.BoilTools, Modifier.size(70.dp).offset(y = (-4).dp))
            // kitchen.burner contains a baked-in flame. Idle burners use the unlit geometry above.
            if (waiting) {
                val drift = if (moving) rememberInfiniteTransition(label = "steam").animateFloat(
                    0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "steam-rise",
                ).value else .25f
                Canvas(Modifier.align(Alignment.TopCenter).width(60.dp).height(25.dp)) {
                    for (index in 0..2) {
                        val phase = (drift + index / 3f) % 1f
                        tile(FarmColors.Surface.copy(alpha = 1f - phase * .35f), .22f + index * .22f,
                            .70f - phase * .53f, .10f, .18f)
                    }
                }
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        Text(status, color = statusColor, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ServingDish(
    dish: RehearsalDish, label: String, state: RehearsalDishState, animate: Boolean,
    modifier: Modifier, click: () -> Unit,
) {
    val landing = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(state) }
    LaunchedEffect(state, animate) {
        val arrived = previous != state && state == RehearsalDishState.SERVED
        previous = state
        if (animate && arrived) {
            landing.snapTo(0f)
            landing.animateTo(1f, tween(330, easing = FastOutSlowInEasing))
        } else landing.snapTo(1f)
    }
    Column(
        modifier.testTag("rehearsal-dish-${dish.id}")
            .clickable(role = Role.Button, onClickLabel = "查看菜品步骤", onClick = click).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (state == RehearsalDishState.SERVED) {
            val artModifier = if (dish.assetKey.isNullOrBlank()) {
                Modifier.testTag("rehearsal-dish-art-fallback-${dish.id}")
            } else Modifier
            FarmDishArt(dish.assetKey, label, artModifier.size(68.dp).graphicsLayer {
                val fraction = if (animate) landing.value else 1f
                translationY = (1 - fraction) * -6.dp.toPx()
            })
        } else {
            Canvas(Modifier.width(64.dp).height(60.dp)) {
                // An empty oval plate, not a rectangular placeholder for a missing image.
                drawOval(FarmColors.Ink.copy(alpha = .16f),
                    Offset(size.width * .07f, size.height * .57f), Size(size.width * .86f, size.height * .26f))
                drawOval(FarmColors.Border,
                    Offset(size.width * .03f, size.height * .36f), Size(size.width * .94f, size.height * .43f))
                drawOval(FarmColors.Surface,
                    Offset(size.width * .05f, size.height * .32f), Size(size.width * .90f, size.height * .40f))
                drawOval(FarmColors.HoneyEdge,
                    Offset(size.width * .05f, size.height * .32f), Size(size.width * .90f, size.height * .40f),
                    style = Stroke(1.5.dp.toPx()))
                drawOval(FarmColors.Border,
                    Offset(size.width * .17f, size.height * .40f), Size(size.width * .66f, size.height * .23f),
                    style = Stroke(1.dp.toPx()))
            }
        }
        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        // The shared counter summary carries completion state; the detail sheet shows each full name.

    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RehearsalReadout(timeline: RehearsalTimeline, frame: RehearsalFrame, inspect: (Long) -> Unit) {
    val finished = frame.dishes.values.all { it == RehearsalDishState.SERVED }
    val task = frame.active ?: frame.waiting.firstOrNull()
    if (task == null) {
        Text(if (finished) "全部菜品已上齐" else "等待下一步", style = MaterialTheme.typography.titleLarge)
    } else {
        FarmPanel(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().testTag("rehearsal-step-${task.id}")
                .clickable(role = Role.Button) { inspect(task.id) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RehearsalActionArt(task, Modifier.size(76.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(task.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(timeline.dishLabel(task.dishId), style = MaterialTheme.typography.bodyMedium,
                        color = FarmColors.Quiet, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AppIcon(Glyph.Next, Modifier.size(18.dp), FarmColors.Quiet)
            }
        }
    }
    val parallel = frame.waiting.filter { it.id != task?.id }
    if (parallel.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            parallel.forEach { waiting ->
                TextButton(onClick = { inspect(waiting.id) }) {
                    AppIcon(Glyph.Clock, Modifier.size(18.dp), FarmColors.Quiet)
                    Spacer(Modifier.width(6.dp))
                    Text(waiting.title, style = compactActionTextStyle())
                }
            }
        }
    }
}

@Composable
internal fun RehearsalTaskRow(timeline: RehearsalTimeline, task: RehearsalTask, inspect: (Long) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("rehearsal-step-${task.id}")
            .clickable(role = Role.Button, onClickLabel = "查看步骤详情") { inspect(task.id) },
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        RehearsalActionArt(task, Modifier.size(48.dp))
        Text("${timeline.dishLabel(task.dishId)} · ${task.title}", Modifier.weight(1f),
            style = compactActionTextStyle())
        AppIcon(Glyph.Next, Modifier.size(18.dp), FarmColors.Quiet)
    }
}

@Composable
internal fun RehearsalActionArt(task: RehearsalTask, modifier: Modifier = Modifier) {
    val title = task.title
    val art = when {
        !task.active -> Art.WaitTools
        listOf("装盘", "摆盘", "上菜").any(title::contains) -> Art.Cloche
        listOf("切", "剁").any(title::contains) -> Art.CutTools
        listOf("洗", "冲", "淘").any(title::contains) -> Art.WashTools
        listOf("打散", "拌", "称", "搅", "备料").any(title::contains) -> Art.PrepareTools
        "炸" in title -> Art.FryTools
        "煎" in title -> Art.PanTools
        "炒" in title -> Art.WokTools
        "烤" in title || RehearsalResource.OVEN in task.resources -> Art.OvenTools
        "蒸" in title || RehearsalResource.STEAMER in task.resources -> Art.SteamTools
        listOf("炖", "煮", "焯", "烧开").any(title::contains) -> Art.BoilTools
        else -> null
    }
    if (art == null) Box(modifier.testTag("rehearsal-action-fallback-${task.id}"), contentAlignment = Alignment.Center) {
        AppIcon(Glyph.List, Modifier.fillMaxSize().padding(12.dp), FarmColors.Quiet)
    } else Artwork(art, modifier)
}

private fun DrawScope.tile(color: Color, x: Float, y: Float, width: Float, height: Float) {
    val left = (size.width * x).roundToInt()
    val top = (size.height * y).roundToInt()
    val right = (size.width * (x + width)).roundToInt()
    val bottom = (size.height * (y + height)).roundToInt()
    drawRect(color, Offset(left.toFloat(), top.toFloat()), Size((right - left).toFloat(), (bottom - top).toFloat()))
}

/** Geometric unlit gas hob; the registered burner bitmap includes an immutable blue flame. */
private fun DrawScope.gasBurner(lit: Boolean) {
    val iron = Color(0xFF433F39)
    val steel = Color(0xFF8D8679)
    tile(iron, .05f, .32f, .90f, .56f)
    tile(steel, .08f, .26f, .84f, .54f)
    tile(Color(0xFFC5BCAB), .10f, .26f, .80f, .04f)
    drawOval(iron, Offset(size.width * .23f, size.height * .30f), Size(size.width * .54f, size.height * .40f))
    drawOval(Color(0xFFAEA391), Offset(size.width * .31f, size.height * .36f), Size(size.width * .38f, size.height * .27f),
        style = Stroke(2.dp.toPx()))
    if (lit) {
        drawOval(Color(0xFFDE852F), Offset(size.width * .30f, size.height * .35f), Size(size.width * .40f, size.height * .29f),
            style = Stroke(4.dp.toPx()))
    }
    val center = Offset(size.width * .50f, size.height * .49f)
    listOf(.16f to .27f, .84f to .27f, .16f to .73f, .84f to .73f).forEach { (x, y) ->
        val end = Offset(size.width * x, size.height * y)
        val start = Offset(center.x + (end.x - center.x) * .35f, center.y + (end.y - center.y) * .35f)
        drawLine(iron, start, end, 5.dp.toPx())
        drawLine(Color(0xFFBFB5A5), start + Offset(0f, -1.dp.toPx()), end + Offset(0f, -1.dp.toPx()), 1.dp.toPx())
    }
    drawCircle(iron, 3.dp.toPx(), Offset(size.width * .76f, size.height * .79f))
}

// Crop around the same body anchor and shoe baseline in each atlas pose.
private val cookPoseSize = IntSize(440, 672)
private val cookPoseOrigins = listOf(IntOffset(186, 26), IntOffset(865, 26), IntOffset(1544, 26))

@Composable
internal fun RehearsalCook(working: Boolean, animated: Boolean, modifier: Modifier, facingLeft: Boolean = false) {
    val poses = ImageBitmap.imageResource(R.drawable.rehearsal_cook_poses)
    val action = if (working && animated) {
        rememberInfiniteTransition(label = "cook-action").animateFloat(0f, 1f,
            infiniteRepeatable(tween(240, easing = LinearEasing), RepeatMode.Reverse), label = "cook-arm").value
    } else 0f
    Canvas(modifier.graphicsLayer { scaleX = if (facingLeft) -1f else 1f }) {
        val pose = if (!working) 0 else if (action > .5f) 2 else 1
        val width = (size.height * cookPoseSize.width / cookPoseSize.height).roundToInt()
        tile(Color(0xFFBBA178), .26f, .95f, .42f, .05f)
        drawImage(
            poses, srcOffset = cookPoseOrigins[pose], srcSize = cookPoseSize,
            dstOffset = IntOffset(((size.width - width) / 2).roundToInt(), 0),
            dstSize = IntSize(width, size.height.roundToInt()), filterQuality = FilterQuality.None,
        )
    }
}
