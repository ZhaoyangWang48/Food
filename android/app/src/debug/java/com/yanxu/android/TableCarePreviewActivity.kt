package com.yanxu.android

import com.yanxu.android.theme.useWarmSystemBars
import android.os.Bundle
import android.provider.Settings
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.PixelAsset
import com.yanxu.android.ui.components.drawPixelDiningChair
import com.yanxu.android.ui.components.drawPixelDiningTable

/** Stage A only: explicit local storyboard. No repository, HTTP, session mutation or APPLY. */
class TableCarePreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        useWarmSystemBars()
        val initialState = intent.getStringExtra("state") ?: "default"
        val initialScale = intent.getFloatExtra("fontScale", 1f)
        val reduceMotion = Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        setContent { FarmhouseTheme {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, initialScale)) {
                TableCareStoryboard(initialState, reduceMotion, ::finish)
            }
        } }
    }
}

private val Paper = Color(0xFFFFFAEC)
private val Room = Color(0xFFF4EBDD)
private val Ink = Color(0xFF4B382D)
private val Muted = Color(0xFF796858)
private val Line = Color(0xFFD9C6A6)
private val Accent = Color(0xFF8C4933)
private val Hard = Color(0xFFA33D32)
private val Soft = Color(0xFF805C20)
private data class CareGuest(val key: String, val name: String, val avatar: String, val note: String)
private data class CareDish(val key: String, val name: String, val label: String = "", val person: String = "")
private val guests = listOf(
    CareGuest("sample-ming", "小明", "avatar.child.masculine", "过敏 · 花生"),
    CareGuest("sample-lan", "阿岚", "avatar.adult.feminine", "禁食 · 猪肉"),
    CareGuest("sample-qiao", "小乔", "avatar.adult.neutral", "不喜欢 · 黄瓜"),
    CareGuest("sample-zhou", "周叔", "avatar.elder.masculine", "限制信息未填写 · 待核对")
)
private val originalDishes = listOf(
    CareDish("dish.kung_pao_chicken", "宫保鸡丁", "! 过敏", "sample-ming"),
    CareDish("dish.wintermelon_rib_soup", "冬瓜排骨汤", "! 禁食", "sample-lan"),
    CareDish("dish.tomato_egg", "番茄炒蛋"),
    CareDish("dish.cucumber_wood_ear", "黄瓜拌木耳", "△ 不喜欢", "sample-qiao")
)
private val sampleCandidates = listOf(
    CareDish("dish.roasted_pumpkin", "烤南瓜"),
    CareDish("dish.steamed_bass", "清蒸鲈鱼"),
    CareDish("dish.white_rice", "白米饭")
)

@Composable private fun TableCareStoryboard(initialState: String, reduced: Boolean, onBack: () -> Unit) {
    var person by rememberSaveable { mutableStateOf(if (initialState == "default") "" else "sample-ming") }
    var dish by rememberSaveable { mutableIntStateOf(if (initialState == "candidates") 0 else -1) }
    var candidates by rememberSaveable { mutableStateOf(initialState == "candidates") }
    var chosen by rememberSaveable { mutableIntStateOf(-1) }
    var replacement by rememberSaveable { mutableIntStateOf(-1) }
    var replacedSlot by rememberSaveable { mutableIntStateOf(-1) }
    val dishes = originalDishes.mapIndexed { i, d -> if (i == replacedSlot && replacement >= 0) sampleCandidates[replacement] else d }
    Surface(Modifier.fillMaxSize(), color = Room, contentColor = Ink) {
        Column(Modifier.safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("‹ 返回菜单回顾", color = Ink, fontSize = 14.sp) }
                Spacer(Modifier.weight(1f))
                Text("未确认草稿", color = Accent, fontSize = 12.sp, modifier = Modifier.padding(end = 10.dp))
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text("一桌照顾", fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("周末家宴 · 4 人 / 4 道菜", fontSize = 13.sp, color = Muted)
                    }
                    Text("共享菜单\n第 1 桌 · 菜品 1/1 页", fontSize = 12.sp, textAlign = TextAlign.End, color = Muted)
                }
                Text("离线视觉样例 · 虚构人员与提醒，不写入餐次", fontSize = 12.sp, color = Accent)
                CareTable(dishes, person, dish, onPerson = { person = it; dish = -1; candidates = false; chosen = -1 }, onDish = { dish = it; candidates = false; chosen = -1 })
                if (candidates) {
                    PaperPanel {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("替换选择", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                                Text("当前：${dishes[dish].name} · 保留原份量", fontSize = 13.sp, color = Muted)
                            }
                            TextButton(onClick = { candidates = false; chosen = -1 }) { Text("取消", color = Accent) }
                        }
                        Text("精选范围 · 3 个样例候选", fontSize = 13.sp, color = Muted)
                        Text("离线样例候选，未连接菜单会话。周叔信息待核对。", fontSize = 13.sp, color = Muted)
                        sampleCandidates.forEachIndexed { index, item ->
                            Row(Modifier.fillMaxWidth().border(if(chosen == index) 2.dp else 1.dp, if(chosen == index) Accent else Line, RoundedCornerShape(10.dp)).clickable { chosen = index }.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                PixelAsset(item.key, item.name, Modifier.size(56.dp))
                                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                    Text(item.name, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    Text("样例：无新增已知硬冲突", fontSize = 12.sp, color = Muted)
                                    Text("全桌仍有其他提醒 · 信息待核对", fontSize = 12.sp, color = Muted)
                                }
                                Text(if(chosen == index) "●" else "○", color = Accent)
                            }
                        }
                        if(chosen >= 0) {
                            Text("${dishes[dish].name} → ${sampleCandidates[chosen].name}", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                            Text("样例影响：移除该菜关联提醒；其他菜的提醒保留。预算、时长需回顾核对。", fontSize = 13.sp, color = Muted)
                        }
                        CareButton("确认替换（仅样例）", enabled = chosen >= 0) { replacement = chosen; replacedSlot = dish; candidates = false; chosen = -1 }
                    }
                } else {
                    PaperPanel {
                        if(dish >= 0) {
                            val current = dishes[dish]
                            Text(current.name, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            val affected = guests.firstOrNull { it.key == current.person }
                            if(affected != null) {
                                Text("${current.label} · ${affected.name}", color = if(dish == 3) Soft else Hard, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                Text(when(current.key) {
                                    "dish.kung_pao_chicken" -> "配方含花生，与小明记录的花生过敏冲突。"
                                    "dish.wintermelon_rib_soup" -> "配方含排骨，与阿岚记录的猪肉禁食冲突。"
                                    else -> "配方含黄瓜，小乔记录为不喜欢，可选择保留。"
                                }, fontSize = 14.sp)
                            } else Text("按已记录条件未发现冲突", fontSize = 14.sp)
                            Text("周叔：限制信息未填写，仍需核对。", fontSize = 13.sp, color = Muted)
                            CareButton("看看替换选择") { candidates = true }
                        } else if(person.isNotEmpty()) {
                            val guest = guests.first { it.key == person }
                            Text("${guest.name}的照顾纸签", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(guest.note, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if(person == "sample-ming" || person == "sample-lan") Hard else Soft)
                            val related = dishes.filter { it.person == person }
                            Text(if(related.isEmpty()) if(person == "sample-zhou") "请先核对过敏、禁食与不喜欢信息。" else "按已记录条件未发现冲突" else "涉及 ${related.joinToString { it.name }}，点桌上这道菜查看原因。", fontSize = 14.sp)
                            if(person != "sample-zhou") Text("其他限制字段为样例明确填写的“无”；其余客人仍需单独核对。", fontSize = 13.sp, color = Muted)
                        } else {
                            Text("让每位客人，都被记得", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text("点桌边人物，看看哪些菜需要留意；\n再点一道菜，查看原因与替换选择。", fontSize = 14.sp, lineHeight = 22.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                CareLabel("! 过敏 / 禁食", Hard)
                                CareLabel("△ 不喜欢", Soft)
                                CareLabel("? 待核对", Muted)
                            }
                            Text("本样例有 2 项硬冲突、1 项软提醒；周叔信息待核对。", fontSize = 13.sp, color = Muted)
                        }
                        if(replacement >= 0) TextButton(onClick = { replacement = -1; replacedSlot = -1 }) { Text("撤销上次样例替换", color = Accent) }
                    }
                }
                Text("${if(reduced) "减少动态效果 · " else ""}视觉样例不执行菜单采用 · 返回保留原流程", fontSize = 11.sp, color = Muted, modifier = Modifier.padding(bottom = 16.dp))
            }
        }
    }
}

@Composable private fun PaperPanel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Paper, RoundedCornerShape(4.dp)).border(1.dp, Line, RoundedCornerShape(4.dp)).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
}
@Composable private fun CareLabel(text: String, color: Color) {
    Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.background(Paper, RoundedCornerShape(4.dp)).border(1.dp, color.copy(alpha = .3f), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 3.dp))
}
@Composable private fun CareButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled, shape = RoundedCornerShape(8.dp), colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Paper)) { Text(text, fontSize = 15.sp, color = if(enabled) Paper else Muted) }
}

@Composable private fun CareTable(dishes: List<CareDish>, person: String, selectedDish: Int, onPerson: (String) -> Unit, onDish: (Int) -> Unit) {
    val fs = LocalDensity.current.fontScale
    // Keep asset and text sizes: large type grows the scene vertically, never shrinks labels.
    val extra = ((fs - 1f).coerceAtLeast(0f) * 46).dp
    val rowGap = ((fs - 1f).coerceAtLeast(0f) * 64).dp
    BoxWithConstraints(Modifier.fillMaxWidth().height(384.dp + extra * 2 + rowGap)) {
        val w = maxWidth
        val cy = 188.dp + extra + rowGap / 2
        Canvas(Modifier.fillMaxSize()) {
            drawPixelDiningTable(Offset(size.width / 2, cy.toPx()), size.width * .395f, 0)
        }
        guests.forEachIndexed { index, guest ->
            key(guest.key) {
                val x = when(index) { 0,2 -> w / 2 - 37.dp; 1 -> w - 74.dp; else -> 0.dp }
                val y = when(index) { 0 -> 0.dp; 2 -> 296.dp + extra * 2 + rowGap; else -> 146.dp + extra + rowGap / 2 }
                val selected = person == guest.key
                Column(Modifier.offset(x, y - if(selected) 4.dp else 0.dp).width(74.dp).clickable { onPerson(guest.key) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(62.dp).border(if(selected) 2.dp else 0.dp, if(selected) Accent else Color.Transparent, RoundedCornerShape(8.dp))) {
                        Canvas(Modifier.fillMaxSize()) { drawPixelDiningChair(Offset(size.width/2, size.height*.63f), size.width*.84f) }
                        PixelAsset(guest.avatar, guest.name, Modifier.fillMaxSize())
                    }
                    Text(guest.name, textAlign = TextAlign.Center, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().background(if(selected) Color(0xFFF5D9A6) else Paper, RoundedCornerShape(3.dp)).border(1.dp, if(selected) Accent else Line, RoundedCornerShape(3.dp)).padding(vertical = 2.dp))
                }
            }
        }
        dishes.forEachIndexed { index, item ->
            key(index) {
                val x = w / 2 + if(index % 2 == 0) (-101).dp else 3.dp
                val y = (if(index < 2) 94.dp else 198.dp + rowGap) + extra
                val selected = selectedDish == index
                val related = person.isNotEmpty() && item.person == person
                Column(Modifier.offset(x, y).width(98.dp).border(if(selected) 2.dp else 0.dp, if(selected) Accent else Color.Transparent, RoundedCornerShape(8.dp)).clickable { onDish(index) }.padding(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    PixelAsset(item.key, item.name, Modifier.size(58.dp))
                    Text(item.name, textAlign = TextAlign.Center, color = Ink, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().background(Paper.copy(alpha = .94f), RoundedCornerShape(3.dp)).padding(vertical = 2.dp))
                    if(related) CareLabel(item.label, if(item.label.contains("不喜欢")) Soft else Hard)
                }
            }
        }
    }
}
