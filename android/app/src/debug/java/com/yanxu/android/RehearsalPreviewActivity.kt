package com.yanxu.android

import com.yanxu.android.theme.useWarmSystemBars
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.KitchenAsset
import com.yanxu.android.ui.components.PixelAsset
import com.yanxu.android.ui.cooking.RehearsalCook
import org.json.JSONObject
import java.util.Locale

/** Debug-only Activity. Reads the captured proposal from assets and has no business entry point. */
class RehearsalPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useWarmSystemBars()
        val data = assets.open("rehearsal-stage1.json").bufferedReader().use {
            RehearsalPreviewData(JSONObject(it.readText()))
        }
        val startAt = intent.getIntExtra("frame", 0).coerceIn(data.points.indices)
        val longNames = intent.getBooleanExtra("longNames", false)
        setContent { FarmhouseTheme { RehearsalPreview(data, startAt, longNames) } }
    }
}

private val paper = Color(0xFFF8F0DD)
private val cream = Color(0xFFFFFAEC)
private val ink = Color(0xFF292B20)
private val muted = Color(0xFF615D4B)
private val line = Color(0xFFD9C9A7)
private val olive = Color(0xFF354D3E)
private val mint = Color(0xFFDDEAD7)
private val rust = Color(0xFF88452E)
private val amber = Color(0xFFF3DCAC)
private val panel = RoundedCornerShape(8.dp)
private val labels = listOf("开始制作", "并行等待", "全部完成")

@Composable
private fun RehearsalPreview(data: RehearsalPreviewData, startAt: Int, longNames: Boolean) {
    var selection by rememberSaveable { mutableIntStateOf(startAt) }
    val at = data.points[selection]
    val frame = remember(at) { data.frame(at) }
    val done = frame.dishes.count { it.second == RehearsalDishState.SERVED }
    Column(
        Modifier.fillMaxSize().background(paper).safeDrawingPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("开饭彩排", Modifier.weight(1f), color = ink, fontSize = 29.sp,
                lineHeight = 34.sp, fontWeight = FontWeight.Bold)
            Tag("调试样板", mint, olive)
        }
        Text(data.title, color = muted, style = MaterialTheme.typography.bodyMedium)
        Text("排程提案 V${data.planVersion} · 紧凑安排 · 预计 ${time(data.finish)}",
            color = muted, style = MaterialTheme.typography.bodySmall)
        Kitchen(frame, data.stations, data.stoveLabel)
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("上菜区", Modifier.weight(1f), color = ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text("已完成 $done / ${frame.dishes.size}", color = olive, style = MaterialTheme.typography.labelMedium)
            }
            frame.dishes.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    row.forEach { (dish, state) ->
                        DishCard(dish, state, longNames, Modifier.weight(1f))
                    }
                }
            }
        }
        Readout(frame, longNames)
        Timeline(at, data.finish, selection) { selection = it }
    }
}

@Composable
private fun Tag(text: String, background: Color, foreground: Color) {
    Text(text, Modifier.background(background, RoundedCornerShape(4.dp)).padding(horizontal = 7.dp, vertical = 3.dp),
        color = foreground, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
}

@Composable
private fun Kitchen(frame: RehearsalFrame, stations: List<RehearsalSlot>, stoveLabel: String) {
    Column(Modifier.fillMaxWidth().background(olive, panel).padding(5.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("像素厨房", Modifier.weight(1f), color = cream, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            Text(stoveLabel, color = mint, style = MaterialTheme.typography.labelSmall)
        }
        Box {
            Canvas(Modifier.matchParentSize()) { kitchenBackdrop() }
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    stations.forEach { slot ->
                        val hold = frame.occupied.firstOrNull { it.slots[slot.resource] == slot }
                        val working = hold?.steps?.any { it.id == frame.active?.id } == true
                        Station(slot, hold, working, Modifier.weight(1f))
                    }
                }
                val atCounter = frame.active?.demand?.isEmpty() == true
                val complete = frame.dishes.all { it.second == RehearsalDishState.SERVED }
                Row(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center) {
                    val cookSize = Modifier.width(54.dp).height(72.dp)
                    if (frame.active == null || atCounter) RehearsalCook(atCounter, false, cookSize) else Spacer(cookSize)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.width(109.dp).height(47.dp), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.matchParentSize()) { cuttingCounter() }
                            if (atCounter) {
                                val asset = when {
                                    "切" in frame.active.title -> "action.cut"
                                    listOf("洗", "冲", "淘").any(frame.active.title::contains) -> "action.wash"
                                    else -> "action.prepare"
                                }
                                PixelAsset(asset, "备菜工具", Modifier.size(49.dp).offset(y = (-6).dp))
                            }
                        }
                        Text(if (complete) "备菜台 · 已收工" else "备菜台",
                            color = ink, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun Station(slot: RehearsalSlot, hold: RehearsalHold?, working: Boolean, modifier: Modifier) {
    val burner = slot.resource == RehearsalResource.BURNER
    val vessel = when {
        hold == null -> slot.resource.name
        !burner -> slot.resource.name
        RehearsalResource.WOK in hold.slots -> "WOK"
        RehearsalResource.STEAMER in hold.slots -> "STEAMER"
        else -> "POT"
    }
    val label = if (burner) "灶眼 ${slot.number}" else slot.resource.label
    val shortState = when {
        hold == null -> "空闲"
        working -> "操作中"
        else -> "占用中"
    }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(57.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val edge = if (hold == null) Color(0xFF8B856C) else Color(0xFFD29D54)
                tile(edge, 0.04f, .20f, .92f, .76f)
                tile(Color(0xFF44493E), .09f, .26f, .82f, .54f)
                tile(Color(0xFF5F604E), .09f, .80f, .82f, .10f)
                if (hold != null && !working) {
                    for (x in listOf(.26f, .52f, .72f)) {
                        tile(cream.copy(alpha = .8f), x, .05f, .045f, .12f)
                        tile(cream.copy(alpha = .8f), x + .045f, .0f, .04f, .06f)
                    }
                }
            }
            if (burner && hold != null) {
                KitchenAsset("BURNER", Modifier.size(44.dp).offset(y = 7.dp))
            }
            if (vessel == "POT") {
                PixelAsset("action.boil", "汤锅", Modifier.size(46.dp).offset(y = (-2).dp))
            } else if (burner && hold == null) {
                Canvas(Modifier.size(36.dp)) {
                    tile(Color(0xFF242A23), .13f, .29f, .74f, .42f)
                    tile(Color(0xFF7F816E), .24f, .36f, .52f, .28f)
                    tile(Color(0xFF393F36), .35f, .43f, .30f, .14f)
                }
            } else {
                KitchenAsset(vessel, Modifier.size(48.dp).offset(y = (-2).dp))
            }
            if (working) RehearsalCook(true, false, Modifier.align(Alignment.BottomEnd).width(25.dp).height(37.dp),
                facingLeft = true)
        }
        Text(label, color = ink, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Text(shortState, color = if (hold == null) muted else rust, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun DishCard(dish: RehearsalDish, state: RehearsalDishState, longNames: Boolean, modifier: Modifier) {
    val background = when (state) {
        RehearsalDishState.UPCOMING -> cream
        RehearsalDishState.IN_PROGRESS -> amber
        RehearsalDishState.SERVED -> mint
    }
    Column(modifier.background(background, panel).border(1.dp, line, panel).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.height(31.dp), contentAlignment = Alignment.Center) {
            if (state == RehearsalDishState.SERVED) {
                PixelAsset(dish.asset, dish.name, Modifier.size(33.dp))
            } else {
                Canvas(Modifier.width(31.dp).height(18.dp)) {
                    tile(line, .05f, .25f, .90f, .50f)
                    tile(cream, .16f, .12f, .68f, .52f)
                    if (state == RehearsalDishState.IN_PROGRESS) tile(rust, .38f, .34f, .24f, .14f)
                }
            }
        }
        Text(displayName(dish, longNames), color = ink, style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Text(state.label, color = if (state == RehearsalDishState.IN_PROGRESS) rust else muted,
            style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Readout(frame: RehearsalFrame, longNames: Boolean) {
    val foreground = frame.active?.let { "${displayName(it.dish, longNames)} · ${it.title}" }
        ?: if (frame.dishes.all { it.second == RehearsalDishState.SERVED }) "本餐全部菜品已完成" else "暂时没有人工操作"
    val waiting = frame.waiting.joinToString("、") { "${displayName(it.dish, longNames)} · ${it.title}" }
    Column(Modifier.fillMaxWidth().background(cream, panel).border(1.dp, line, panel).padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        ReadoutRow("人工操作", foreground, mint, olive)
        ReadoutRow("并行等待", waiting.ifBlank { "当前无等待步骤" }, amber, rust)
    }
}

@Composable
private fun ReadoutRow(label: String, description: String, background: Color, foreground: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.Top) {
        Tag(label, background, foreground)
        Text(description, Modifier.weight(1f).padding(top = 2.dp), color = ink, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Timeline(at: Int, end: Int, selectedFrame: Int, select: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().background(olive, panel).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("计划时间", color = mint, style = MaterialTheme.typography.labelMedium)
            Text("${time(at)} / ${time(end)}", color = cream, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
        }
        Canvas(Modifier.fillMaxWidth().height(9.dp)) {
            val fraction = at.toFloat() / end
            tile(Color(0xFF788B6E), .0f, .32f, 1f, .36f)
            tile(Color(0xFFEAC37C), .0f, .32f, fraction, .36f)
            tile(cream, (fraction - .009f).coerceIn(0f, .982f), .0f, .018f, 1f)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            labels.forEachIndexed { index, label ->
                val chosen = index == selectedFrame
                Box(Modifier.weight(1f).heightIn(min = 48.dp)
                    .background(if (chosen) amber else Color(0xFF47604D), RoundedCornerShape(4.dp))
                    .semantics { selected = chosen }.clickable(role = Role.Button) { select(index) }
                    .padding(4.dp), contentAlignment = Alignment.Center) {
                    Text(label, color = if (chosen) ink else cream, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

private fun displayName(dish: RehearsalDish, longNames: Boolean): String =
    if (longNames && dish.asset == "dish.wintermelon_rib_soup") "冬瓜排骨汤配鲜甜玉米与白萝卜（长菜名布局测试）" else dish.name

private fun time(seconds: Int) = String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)

private fun DrawScope.tile(color: Color, x: Float, y: Float, width: Float, height: Float) {
    drawRect(color, Offset(size.width * x, size.height * y), Size(size.width * width, size.height * height))
}

private fun DrawScope.kitchenBackdrop() {
    tile(Color(0xFFF1DBB3), 0f, 0f, 1f, 1f)
    tile(Color(0xFFDDC49A), 0f, .44f, 1f, .036f)
    for (row in 0..3) {
        for (column in 0..11) {
            if ((row + column) % 2 == 0) tile(Color(0xFFE8CEA4), column / 12f, .49f + row * .125f, 1f / 12, .125f)
        }
    }
    tile(Color(0xFFC7A978), 0f, .965f, 1f, .035f)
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
