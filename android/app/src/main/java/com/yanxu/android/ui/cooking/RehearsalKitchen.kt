package com.yanxu.android.ui.cooking

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.R
import com.yanxu.android.data.*
import com.yanxu.android.ui.components.Art
import com.yanxu.android.ui.components.Artwork
import com.yanxu.android.ui.components.KitchenAsset
import com.yanxu.android.ui.components.PixelAsset
import kotlin.math.roundToInt

internal val rehearsalPaper = Color(0xFFF8F0DD)
internal val rehearsalCream = Color(0xFFFFFAEC)
internal val rehearsalInk = Color(0xFF292B20)
internal val rehearsalMuted = Color(0xFF615D4B)
private val rehearsalLine = Color(0xFFD9C9A7)
internal val rehearsalOlive = Color(0xFF354D3E)
internal val rehearsalMint = Color(0xFFDDEAD7)
private val rehearsalRust = Color(0xFF88452E)
internal val rehearsalAmber = Color(0xFFF3DCAC)
internal val rehearsalTrack = Color(0xFF526D57)
internal val rehearsalPanel = RoundedCornerShape(8.dp)

internal fun RehearsalSlot.label() =
    if (resource == RehearsalResource.BURNER || number > 1) "${resource.label} $number" else resource.label

@Composable
internal fun RehearsalKitchen(
    timeline: RehearsalTimeline, frame: RehearsalFrame, animate: Boolean, animatedSteam: Boolean, extraHeight: Dp,
    inspect: (RehearsalSlot) -> Unit,
) {
    val cookSlot = frame.active?.let { task ->
        frame.occupied.firstOrNull { task.id in it.reservation.taskIds }?.slots?.let { slots ->
            val resource = when {
                RehearsalResource.BURNER in task.resources -> RehearsalResource.BURNER
                RehearsalResource.OVEN in task.resources -> RehearsalResource.OVEN
                RehearsalResource.RICE_COOKER in task.resources -> RehearsalResource.RICE_COOKER
                else -> null
            }
            resource?.let(slots::get)
        }
    }
    val atPrep = cookSlot == null && frame.active != null
    Column(Modifier.fillMaxWidth().semantics { contentDescription = "彩排厨房场景" }
        .background(rehearsalOlive, rehearsalPanel).padding(5.dp)) {
        BoxWithConstraints {
            val cols = if (maxWidth >= 300.dp && LocalDensity.current.fontScale <= 1.25f) 4 else 3
            val stationRows = timeline.stations.chunked(cols)
            val stationExtra = if (stationRows.isEmpty()) 0.dp else extraHeight * .45f / stationRows.size
            val prepExtra = extraHeight - stationExtra * stationRows.size
            val anchors = remember { mutableStateMapOf<RehearsalSlot, Offset>() }
            var origin by remember { mutableStateOf(Offset.Zero) }
            var prep by remember { mutableStateOf<Offset?>(null) }
            fun LayoutCoordinates.anchor(x: Float, y: Float) =
                positionInRoot() + Offset(size.width * x, size.height * y)

            Box(Modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() }) {
                Canvas(Modifier.matchParentSize()) { kitchenFloor() }
                Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    stationRows.forEach { row ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            row.forEach { slot ->
                                val hold = frame.occupied.firstOrNull { it.slots[slot.resource] == slot }
                                val waiting = hold?.reservation?.taskIds?.any { id -> frame.waiting.any { it.id == id } } == true
                                val vesselTask = hold?.reservation?.taskIds?.asReversed()?.map { timeline.tasksById.getValue(it) }
                                    ?.firstOrNull { it.start <= timeline.nodes[frame.node] / 1000 && slot.resource in it.resources }
                                key(slot) {
                                    Station(slot, hold, vesselTask, cookSlot == slot, waiting, animatedSteam, stationExtra,
                                        Modifier.weight(1f), anchor = { anchors[slot] = it.anchor(.77f, .55f) }) { inspect(slot) }
                                }
                            }
                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                    val finished = frame.dishes.values.all { it == RehearsalDishState.SERVED }
                    Row(Modifier.fillMaxWidth().heightIn(min = 69.dp + prepExtra), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center) {
                        Spacer(Modifier.width(53.dp).height(60.dp).onGloballyPositioned { prep = it.anchor(.58f, .43f) })
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.width(107.dp + prepExtra * .6f).height(44.dp + prepExtra * .4f),
                                contentAlignment = Alignment.Center) {
                                Canvas(Modifier.matchParentSize()) { cuttingCounter() }
                                if (atPrep) PixelAsset(prepArt(frame.active), "备菜工具",
                                    Modifier.size(46.dp + prepExtra * .35f).offset(y = (-5).dp))
                            }
                            Text(if (finished) "备菜台 · 已收工" else "备菜台", color = rehearsalInk,
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                val target = (cookSlot?.let(anchors::get) ?: prep)?.minus(origin)
                if (target != null) {
                    val point = remember { Animatable(target, Offset.VectorConverter) }
                    LaunchedEffect(target, animate) {
                        if (animate) point.animateTo(target, tween(340, easing = FastOutSlowInEasing))
                        else point.snapTo(target)
                    }
                    val width = if (cookSlot == null) 54.dp else 35.dp
                    val height = if (cookSlot == null) 70.dp else 46.dp
                    val density = LocalDensity.current
                    val inset = with(density) { Offset(width.toPx() / 2, height.toPx() / 2) }
                    RehearsalCook(atPrep || cookSlot != null, animatedSteam, Modifier.offset {
                        val xy = (if (animate) point.value else target) - inset
                        IntOffset(xy.x.roundToInt(), xy.y.roundToInt())
                    }.size(width, height), facingLeft = cookSlot != null)
                }
            }
        }
    }
}

@Composable
private fun Station(
    slot: RehearsalSlot, hold: RehearsalHold?, task: RehearsalTask?, working: Boolean, waiting: Boolean, animatedSteam: Boolean,
    extraHeight: Dp, modifier: Modifier, anchor: (LayoutCoordinates) -> Unit, click: () -> Unit,
) {
    val burner = slot.resource == RehearsalResource.BURNER
    val vesselResources = task?.resources ?: hold?.slots?.keys.orEmpty()
    val vessel = when {
        hold == null || !burner -> slot.resource.name
        RehearsalResource.WOK in vesselResources -> "WOK"
        RehearsalResource.STEAMER in vesselResources -> "STEAMER"
        task != null && listOf("炖", "煮", "焯", "汆", "汤").any { it in task.title || it in task.technique } -> "POT"
        else -> "BURNER"
    }
    val status = when {
        hold == null -> "空闲"
        working -> "操作中"
        waiting -> "等待中"
        else -> "占用中"
    }
    val statusColor = when {
        hold == null -> rehearsalInk
        working -> rehearsalOlive
        else -> rehearsalRust
    }
    val label = slot.label()
    Column(modifier.testTag("rehearsal-station-${slot.resource}-${slot.number}")
        .clickable(role = Role.Button, onClickLabel = "查看${label}详情", onClick = click),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val vapor = if (waiting && animatedSteam) {
            val transition = rememberInfiniteTransition(label = "vapor")
            transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing)),
                label = "vapor-rise").value
        } else 0f
        val artExtra = extraHeight * .55f
        Box(Modifier.fillMaxWidth().height(53.dp + extraHeight).onGloballyPositioned(anchor), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val edge = if (hold == null) Color(0xFF8B856C) else Color(0xFFD29D54)
                tile(edge, .04f, .20f, .92f, .76f)
                tile(Color(0xFF44493E), .09f, .26f, .82f, .54f)
                tile(Color(0xFF5F604E), .09f, .80f, .82f, .10f)
                if (waiting) for (index in 0..2) {
                    val phase = (vapor + index / 3f) % 1f
                    val x = .29f + index * .19f
                    val y = .15f - phase * .10f
                    val oven = slot.resource == RehearsalResource.OVEN
                    val color = (if (oven) rehearsalAmber else rehearsalCream).copy(alpha = 1f - phase * .55f)
                    tile(color, x, y, .045f, if (oven) .035f else .065f)
                    if (!oven) tile(color, x + .04f, y - .03f, .035f, .04f)
                }
            }
            if (burner && hold != null) KitchenAsset("BURNER", Modifier.size(43.dp + artExtra).offset(y = 6.dp))
            when {
                vessel == "POT" -> PixelAsset("action.boil", "汤锅", Modifier.size(45.dp + artExtra))
                burner && hold == null -> Canvas(Modifier.size(34.dp + artExtra)) {
                    tile(Color(0xFF242A23), .13f, .29f, .74f, .42f)
                    tile(Color(0xFF7F816E), .24f, .36f, .52f, .28f)
                    tile(Color(0xFF393F36), .35f, .43f, .30f, .14f)
                }
                !burner || vessel != "BURNER" -> KitchenAsset(vessel, Modifier.size(45.dp + artExtra))
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(start = 3.dp, end = 3.dp, top = 1.dp)
                .background(rehearsalCream, RoundedCornerShape(4.dp)).padding(horizontal = 2.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(label, color = rehearsalInk, style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            Text(status, color = statusColor, style = MaterialTheme.typography.labelMedium,
                fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
        }
    }
}

@Composable
internal fun RehearsalServing(timeline: RehearsalTimeline, frame: RehearsalFrame, animate: Boolean, extraHeight: Dp,
    inspect: (Long) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("上菜区", Modifier.weight(1f), color = rehearsalInk, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            val done = frame.dishes.values.count { it == RehearsalDishState.SERVED }
            Text("已完成 $done / ${frame.dishes.size}", color = rehearsalOlive, style = MaterialTheme.typography.labelMedium)
        }
        val cols = if (LocalDensity.current.fontScale > 1.25f) 2 else 3
        val rows = timeline.plan.dishes.chunked(cols)
        val cardExtra = extraHeight / rows.size.coerceAtLeast(1)
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                row.forEach { dish ->
                    key(dish.id) {
                        ServingDish(dish, timeline.dishLabel(dish.id), frame.dishes.getValue(dish.id), animate, cardExtra,
                            Modifier.weight(1f)) { inspect(dish.id) }
                    }
                }
                repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun ServingDish(
    dish: RehearsalDish, label: String, state: RehearsalDishState, animate: Boolean, extraHeight: Dp,
    modifier: Modifier, click: () -> Unit,
) {
    val background = when (state) {
        RehearsalDishState.UPCOMING -> rehearsalCream
        RehearsalDishState.IN_PROGRESS -> rehearsalAmber
        RehearsalDishState.SERVED -> rehearsalMint
    }
    val landing = remember { Animatable(1f) }
    var previous by remember { mutableStateOf(state) }
    LaunchedEffect(state, animate) {
        val arrived = previous != state && state == RehearsalDishState.SERVED
        previous = state
        if (animate && arrived) {
            landing.snapTo(0f)
            landing.animateTo(1f, tween(360, easing = FastOutSlowInEasing))
        } else landing.snapTo(1f)
    }
    Column(modifier.background(background, rehearsalPanel).border(1.dp, rehearsalLine, rehearsalPanel)
        .testTag("rehearsal-dish-${dish.id}").clickable(role = Role.Button, onClickLabel = "查看菜品步骤", onClick = click)
        .padding(horizontal = 4.dp, vertical = 4.dp + extraHeight * .175f),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(29.dp + extraHeight * .65f), contentAlignment = Alignment.Center) {
            if (state == RehearsalDishState.SERVED) {
                PixelAsset(dish.assetKey, label, Modifier.size(32.dp + extraHeight * .55f).graphicsLayer {
                    val fraction = if (animate) landing.value else 1f
                    alpha = .45f + fraction * .55f
                    translationY = (1 - fraction) * -9.dp.toPx()
                    scaleX = .85f + fraction * .15f
                    scaleY = scaleX
                }) { Artwork(Art.Cloche, Modifier.fillMaxSize()) }
            } else {
                Canvas(Modifier.width(31.dp).height(16.dp)) {
                    tile(rehearsalLine, .05f, .25f, .90f, .50f)
                    tile(rehearsalCream, .16f, .12f, .68f, .52f)
                    if (state == RehearsalDishState.IN_PROGRESS) tile(rehearsalRust, .38f, .34f, .24f, .14f)
                }
            }
        }
        Text(label, color = rehearsalInk, style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(state.label, color = if (state == RehearsalDishState.IN_PROGRESS) rehearsalRust else rehearsalMuted,
            style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
internal fun RehearsalReadout(timeline: RehearsalTimeline, frame: RehearsalFrame, inspect: (Long) -> Unit) {
    var showAllWaiting by rememberSaveable { mutableStateOf(false) }
    BoxWithConstraints(Modifier.fillMaxWidth().background(rehearsalCream, rehearsalPanel)
        .border(1.dp, rehearsalLine, rehearsalPanel).padding(8.dp)) {
        val stacked = maxWidth < 325.dp || LocalDensity.current.fontScale > 1.15f
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val finished = frame.dishes.values.all { it == RehearsalDishState.SERVED }
            ReadoutRow("人工操作", rehearsalMint, rehearsalOlive, timeline, listOfNotNull(frame.active),
                if (finished) "彩排结束，全部菜品已上齐" else "当前无人工操作", stacked, inspect)
            ReadoutRow("并行等待", rehearsalAmber, rehearsalRust, timeline,
                if (showAllWaiting) frame.waiting else frame.waiting.take(1), "当前无等待步骤", stacked, inspect)
            if (frame.waiting.size > 1) {
                val label = if (showAllWaiting) "收起等待步骤" else "另有 ${frame.waiting.size - 1} 个等待步骤"
                Text(label, Modifier.align(Alignment.End)
                    .clickable(role = Role.Button) { showAllWaiting = !showAllWaiting }
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                    color = rehearsalRust, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun ReadoutRow(
    label: String, color: Color, ink: Color, timeline: RehearsalTimeline,
    tasks: List<RehearsalTask>, empty: String, stacked: Boolean, inspect: (Long) -> Unit,
) {
    val badge: @Composable () -> Unit = {
        Text(label, Modifier.background(color, RoundedCornerShape(4.dp)).padding(horizontal = 7.dp, vertical = 5.dp),
            color = ink, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
    }
    val steps: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            if (tasks.isEmpty()) Text(empty, Modifier.padding(vertical = 6.dp), color = rehearsalMuted,
                style = MaterialTheme.typography.bodyLarge)
            tasks.forEach { task ->
                Row(Modifier.fillMaxWidth().heightIn(min = 34.dp).testTag("rehearsal-step-${task.id}")
                        .clickable(role = Role.Button, onClickLabel = "查看步骤详情") { inspect(task.id) }
                        .padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${timeline.dishLabel(task.dishId)} · ${task.title}", Modifier.weight(1f),
                        color = rehearsalInk, style = MaterialTheme.typography.bodyLarge,
                        fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
                    Text("›", Modifier.padding(end = 3.dp).clearAndSetSemantics { },
                        color = ink, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
    if (stacked) {
        Column(Modifier.fillMaxWidth()) {
            badge()
            steps(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.Top) {
            badge()
            steps(Modifier.weight(1f))
        }
    }
}

private fun prepArt(task: RehearsalTask): String = when {
    listOf("切", "剁").any(task.title::contains) -> "action.cut"
    listOf("洗", "冲", "淘").any(task.title::contains) -> "action.wash"
    else -> "action.prepare"
}

private fun DrawScope.tile(color: Color, x: Float, y: Float, width: Float, height: Float) {
    val left = (size.width * x).roundToInt()
    val top = (size.height * y).roundToInt()
    val right = (size.width * (x + width)).roundToInt()
    val bottom = (size.height * (y + height)).roundToInt()
    drawRect(color, Offset(left.toFloat(), top.toFloat()), Size((right - left).toFloat(), (bottom - top).toFloat()))
}

private fun DrawScope.kitchenFloor() {
    tile(Color(0xFFF1DBB3), 0f, 0f, 1f, 1f)
    val count = (size.height / (size.width / 12)).roundToInt().coerceAtLeast(1)
    for (row in 0 until count) {
        for (column in 0..11) {
            if ((row + column) % 2 == 0) tile(Color(0xFFE8CEA4), column / 12f, row.toFloat() / count, 1f / 12, 1f / count)
        }
    }
    tile(Color(0xFFC7A978), 0f, .97f, 1f, .03f)
}

private fun DrawScope.cuttingCounter() {
    tile(Color(0xFF75513A), .08f, .44f, .84f, .47f)
    tile(Color(0xFFAD784E), .14f, .58f, .33f, .23f)
    tile(Color(0xFFAD784E), .51f, .58f, .34f, .23f)
    tile(Color(0xFF553E31), .43f, .66f, .14f, .07f)
    tile(Color(0xFF684632), .03f, .23f, .94f, .30f)
    tile(Color(0xFFD39B61), .06f, .13f, .88f, .31f)
    tile(Color(0xFFF1C28D), .11f, .16f, .77f, .07f)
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
    Canvas(modifier) {
        val pose = if (!working) 0 else if (action > .5f) 2 else 1
        val width = (size.height * cookPoseSize.width / cookPoseSize.height).roundToInt()
        tile(Color(0xFFBBA178), .26f, .95f, .42f, .05f)
        scale(scaleX = if (facingLeft) -1f else 1f, scaleY = 1f) {
            drawImage(
                poses, srcOffset = cookPoseOrigins[pose], srcSize = cookPoseSize,
                dstOffset = IntOffset(((size.width - width) / 2).roundToInt(), 0),
                dstSize = IntSize(width, size.height.roundToInt()), filterQuality = FilterQuality.None,
            )
        }
    }
}
