package com.yanxu.android.ui.cooking

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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

internal fun RehearsalSlot.label() =
    if (resource == RehearsalResource.BURNER || number > 1) "${resource.label} $number" else resource.label

@Composable
internal fun RehearsalKitchen(
    timeline: RehearsalTimeline, frame: RehearsalFrame, animate: Boolean, moving: Boolean,
    inspectStation: (RehearsalSlot) -> Unit, inspectDish: (Long) -> Unit, inspectTask: (Long) -> Unit,
) {
    val task = frame.featuredTask
    val station = frame.cookStation(timeline.stations)
    val served = frame.dishes.values.count { it == RehearsalDishState.SERVED }
    BoxWithConstraints(Modifier.fillMaxWidth().kitchenSurface().testTag("rehearsal-kitchen")
        .semantics { contentDescription = "彩排厨房场景" }) {
        val columns = if (maxWidth < 330.dp || LocalDensity.current.fontScale > 1.25f) 2 else 3
        val stations = timeline.stations
        val pages = ((stations.size + columns - 1) / columns).coerceAtLeast(1)
        val focusPage = station?.let { stations.indexOf(it) / columns } ?: 0
        var page by rememberSaveable(columns, station) { mutableIntStateOf(focusPage) }
        val visiblePage = page.coerceIn(0, pages - 1)
        val shown = stations.drop(visiblePage * columns).take(columns)
        Column {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("厨具区", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (pages > 1) {
                    IconButton({ page-- }, Modifier.size(48.dp).semantics { contentDescription = "厨具上一页" },
                        enabled = visiblePage > 0) { AppIcon(Glyph.Back, Modifier.size(14.dp), FarmColors.Quiet) }
                    Text("${visiblePage + 1}/$pages", color = FarmColors.Quiet, style = MaterialTheme.typography.labelSmall)
                    IconButton({ page++ }, Modifier.size(48.dp).semantics { contentDescription = "厨具下一页" },
                        enabled = visiblePage < pages - 1) { AppIcon(Glyph.Next, Modifier.size(14.dp), FarmColors.Quiet) }
                } else Spacer(Modifier.height(36.dp))
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                Row(Modifier.fillMaxWidth().testTag("rehearsal-equipment"),
                    verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f).testTag("rehearsal-prep")
                        .clickable(enabled = task != null && station == null, role = Role.Button) { task?.let { inspectTask(it.id) } },
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        if (task != null && station == null) RehearsalActionArt(task, Modifier.size(52.dp))
                        else Artwork(Art.CutTools, Modifier.size(52.dp))
                        Text("备菜台", style = MaterialTheme.typography.labelMedium)
                    }
                    shown.forEach { slot ->
                        key(slot) {
                            val current = frame.taskAt(slot)
                            Station(slot, current, frame.occupied.firstOrNull { it.slots[slot.resource] == slot }
                                ?.reservation?.resources ?: timeline.firstVessels[slot].orEmpty(),
                                current?.let { timeline.dishLabel(it.dishId) }, station == slot, moving,
                                Modifier.weight(1f)) { inspectStation(slot) }
                        }
                    }
                }
                val column = if (station == null) 0 else shown.indexOf(station).let { if (it < 0) -1 else it + 1 }
                if (column >= 0) {
                    CookLane(column, shown.size + 1, task, station, served == frame.dishes.size, moving)
                } else {
                    Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
                        Text("厨师在${station?.label()} · ${task?.title.orEmpty()}", color = FarmColors.Quiet,
                            style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            CounterLip()
            Column(Modifier.fillMaxWidth().background(FarmColors.Paper.copy(alpha = .63f)).testTag("rehearsal-serving")) {
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("上菜区", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Text("已完成 $served / ${frame.dishes.size}", style = MaterialTheme.typography.labelSmall,
                        color = FarmColors.Quiet)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
                    val tile = (maxWidth / timeline.plan.dishes.size.coerceAtMost(3)).coerceIn(90.dp, 118.dp)
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).widthIn(min = maxWidth),
                        horizontalArrangement = Arrangement.Center) {
                        timeline.plan.dishes.forEach { dish ->
                            key(dish.id) {
                                ServingDish(dish, timeline.dishLabel(dish.id), frame.dishes.getValue(dish.id),
                                    animate, Modifier.width(tile)) { inspectDish(dish.id) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CookLane(
    column: Int, count: Int, task: RehearsalTask?, station: RehearsalSlot?, finished: Boolean, moving: Boolean,
) {
    val target = (column + .5f) / count
    val animatedCenter by androidx.compose.animation.core.animateFloatAsState(target,
        if (moving) tween(340, easing = FastOutSlowInEasing) else androidx.compose.animation.core.snap(), label = "厨师工位")
    val center = if (moving) animatedCenter else target
    val action = when {
        finished -> "可以上菜啦"
        task == null -> "准备开工"
        task.active -> task.title
        station != null -> if ("蒸" in task.title) "看火等蒸好" else "静候${task.title.take(5)}"
        else -> task.title
    }
    BoxWithConstraints(Modifier.fillMaxWidth().height(60.dp)) {
        val width = maxWidth
        val faceLeft = center > .5f
        val x = (width * center - 18.dp).coerceIn(0.dp, (width - 36.dp).coerceAtLeast(0.dp))
        RehearsalCook(task?.active == true, moving, Modifier.align(Alignment.BottomStart)
            .offset(x = x).size(36.dp, 58.dp).testTag("rehearsal-cook")
            .semantics { contentDescription = "${station?.label() ?: "备菜台"}，$action" }, facingLeft = faceLeft)
        val bubbleWidth = (width * .42f).coerceAtMost(112.dp)
        val left = if (faceLeft) x - bubbleWidth - 3.dp else x + 39.dp
        Box(Modifier.offset(x = left.coerceIn(0.dp, (width - bubbleWidth).coerceAtLeast(0.dp)), y = 6.dp)
            .width(bubbleWidth), contentAlignment = if (faceLeft) Alignment.CenterEnd else Alignment.CenterStart) {
            val bubble = RoundedCornerShape(11.dp, 11.dp, if (faceLeft) 2.dp else 11.dp, if (faceLeft) 11.dp else 2.dp)
            Text(action, Modifier.background(FarmColors.Selected, bubble).padding(horizontal = 8.dp, vertical = 4.dp),
                color = FarmColors.OliveDark, style = MaterialTheme.typography.labelSmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Station(
    slot: RehearsalSlot, task: RehearsalTask?, resources: Set<RehearsalResource>, dish: String?, focus: Boolean,
    moving: Boolean, modifier: Modifier, click: () -> Unit,
) {
    val burner = slot.resource == RehearsalResource.BURNER
    val vessel = when {
        !burner -> slot.resource
        RehearsalResource.WOK in resources -> RehearsalResource.WOK
        RehearsalResource.STEAMER in resources -> RehearsalResource.STEAMER
        else -> null
    }
    val status = when (task?.active) { true -> "操作中"; false -> "等待中"; null -> "空闲" }
    Column(modifier.testTag("rehearsal-station-${slot.resource}-${slot.number}")
        .background(if (focus) FarmColors.AmberLight else Color.Transparent, RoundedCornerShape(10.dp))
        .clickable(role = Role.Button, onClickLabel = "查看${slot.label()}详情", onClick = click),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(52.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (burner) {
                KitchenHob(task != null, moving, Modifier.align(Alignment.BottomCenter)
                    .size(55.dp, if (vessel != null) 26.dp else 43.dp))
            }
            if (vessel != null) KitchenAsset(vessel.name, Modifier.size(if (burner) 43.dp else 50.dp))
            if (task != null && !task.active) KitchenSteam(moving, Modifier.align(Alignment.TopCenter).size(36.dp, 20.dp))
        }
        Text(if (burner && vessel != null) "${vessel.label}·${slot.number}号灶" else slot.label(),
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (dish != null) {
            Text(dish, Modifier.background(FarmColors.Selected, RoundedCornerShape(10.dp))
                .padding(horizontal = 5.dp).semantics { contentDescription = status },
                style = MaterialTheme.typography.labelSmall, color = FarmColors.OliveDark,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        } else Text(status, color = FarmColors.Quiet, style = MaterialTheme.typography.labelSmall)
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
            landing.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        } else landing.snapTo(1f)
    }
    Column(modifier.testTag("rehearsal-dish-${dish.id}").clickable(role = Role.Button,
        onClickLabel = "查看菜品步骤", onClick = click), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp, 45.dp), contentAlignment = Alignment.Center) {
            if (state == RehearsalDishState.SERVED) {
                val artModifier = if (dish.assetKey.isNullOrBlank()) Modifier.testTag("rehearsal-dish-art-fallback-${dish.id}") else Modifier
                FarmDishArt(dish.assetKey, label, artModifier.size(54.dp, 45.dp).graphicsLayer {
                    alpha = landing.value
                    translationY = (1f - landing.value) * -5.dp.toPx()
                })
                Box(Modifier.align(Alignment.TopEnd).padding(top = 3.dp)
                    .background(FarmColors.Selected, RoundedCornerShape(8.dp)).padding(2.dp)) {
                    AppIcon(Glyph.Check, Modifier.size(12.dp), FarmColors.OliveDark)
                }
            } else ServingPlate(Modifier.size(58.dp, 42.dp))
        }
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RehearsalReadout(timeline: RehearsalTimeline, frame: RehearsalFrame, inspect: (Long) -> Unit) {
    val finished = frame.dishes.values.all { it == RehearsalDishState.SERVED }
    val task = frame.featuredTask
    if (task == null) {
        Text(if (finished) "全部菜品已上齐" else "等待下一步", style = MaterialTheme.typography.titleLarge)
    } else {
        FarmPanel(Modifier.fillMaxWidth(), padding = 8.dp) {
            Row(Modifier.fillMaxWidth().testTag("rehearsal-step-${task.id}")
                .clickable(role = Role.Button) { inspect(task.id) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RehearsalActionArt(task, Modifier.size(46.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (task.active) "正在动手" else "等候中", style = MaterialTheme.typography.labelSmall, color = FarmColors.Quiet)
                    Text(task.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                AppIcon(Glyph.Next, Modifier.size(16.dp), FarmColors.Quiet)
            }
            val next = timeline.orderedTasks.firstOrNull { it.start * 1000L > timeline.nodes[frame.node] }
            if (next != null) {
                HorizontalDivider(color = FarmColors.Border)
                Row(Modifier.fillMaxWidth().heightIn(min = 38.dp).clickable(role = Role.Button) { inspect(next.id) },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("接下来", style = MaterialTheme.typography.labelSmall, color = FarmColors.Quiet)
                    Text("${next.title} · ${timeline.dishLabel(next.dishId)}", style = MaterialTheme.typography.bodySmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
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
        listOf("打散", "打匀", "拌", "称", "搅", "备料").any(title::contains) -> Art.PrepareTools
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

// Crop around the same body anchor and shoe baseline in each atlas pose.
private val cookPoseSize = IntSize(440, 672)
private val cookPoseOrigins = listOf(IntOffset(186, 26), IntOffset(865, 26), IntOffset(1544, 26))

@Composable
internal fun RehearsalCook(working: Boolean, animated: Boolean, modifier: Modifier, facingLeft: Boolean = false) {
    val poses = ImageBitmap.imageResource(R.drawable.rehearsal_cook_poses)
    val action = if (working && animated) {
        rememberInfiniteTransition(label = "cook-action").animateFloat(0f, 1f,
            infiniteRepeatable(tween(900, easing = LinearEasing)), label = "cook-arm").value
    } else 0f
    Canvas(modifier.graphicsLayer { scaleX = if (facingLeft) -1f else 1f }) {
        val pose = if (!working) 0 else when { !animated -> 1; action < .16f -> 0; action < .48f -> 1; action < .73f -> 2; else -> 1 }
        val width = (size.height * cookPoseSize.width / cookPoseSize.height).roundToInt()
        drawOval(FarmColors.Quiet.copy(alpha = .17f), Offset(size.width * .18f, size.height * .91f), Size(size.width * .62f, size.height * .08f))
        drawImage(
            poses, srcOffset = cookPoseOrigins[pose], srcSize = cookPoseSize,
            dstOffset = IntOffset(((size.width - width) / 2).roundToInt(), 0),
            dstSize = IntSize(width, size.height.roundToInt()), filterQuality = FilterQuality.None,
        )
    }
}
