package com.yanxu.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.theme.Theme
import com.yanxu.android.ui.components.PixelAsset
import com.yanxu.android.ui.cooking.RehearsalCook

/** Independent offline frames: navigation is illustrative, with no networking or business writes. */
class DualKitchenPreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        val member = intent.getStringExtra("member")?.takeIf { it == "li" } ?: "wang"
        val initial = intent.getIntExtra("frame", 0).coerceIn(0, 4)
        setContent { Theme { DualPreview(member, initial) } }
    }
}

private val ink = Color(0xFF293F31)
private val muted = Color(0xFF526757)
private val cream = Color(0xFFFFF8EA)
private val olive = Color(0xFF375A45)
private val mint = Color(0xFFD9E7D0)
private val amber = Color(0xFFF4DEAC)
private val labels = listOf("加入", "分工", "并行", "交接", "完成")

@Composable private fun DualPreview(member: String, initial: Int) {
    var frame by rememberSaveable { mutableIntStateOf(initial) }
    val isWang = member == "wang"
    val me = if (isWang) "小王" else "小李"
    Column(Modifier.fillMaxSize().background(cream).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("双人厨房", color = ink, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("离线视觉样板 · 示例数据 · 两端不联动", color = muted, fontSize = 12.sp)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            labels.forEachIndexed { index, label ->
                Box(Modifier.weight(1f).heightIn(min = 44.dp).background(if (index == frame) olive else mint, RoundedCornerShape(6.dp)).clickable { frame = index }, contentAlignment = Alignment.Center) {
                    Text(label, color = if (index == frame) cream else ink, fontSize = 13.sp)
                }
            }
        }
        when (frame) {
            0 -> {
                Text(if (isWang) "邀请搭档一起做饭" else "加入搭档的厨房", color = ink, style = MaterialTheme.typography.headlineSmall)
                Panel { Text(if (isWang) "示例加入码" else "输入示例加入码", color = muted); Text("482 615", color = ink, fontSize = 30.sp, fontWeight = FontWeight.Bold); Text("此号码仅用于展示，不可加入", color = muted, fontSize = 13.sp) }
                Members(me, "已开启", if (isWang) "等待加入" else "准备加入")
                Panel { Text("我的称呼与头像", color = muted); Person(me, if (isWang) "avatar.adult.masculine" else "avatar.adult.feminine", "本人 · 示例") }
                PreviewAction(if (isWang) "等待搭档加入" else "加入厨房") { frame = 1 }
            }
            1 -> {
                Text("先分好工，再一起开火", color = ink, style = MaterialTheme.typography.headlineSmall)
                Members(me, "已加入", "已加入")
                Panel { Text("建议分工 · 示例", color = muted); Text("小王：宫保鸡丁前置准备、白米饭", color = ink, fontWeight = FontWeight.Bold); Text("小李：黄瓜拌木耳、鸡丁炒制", color = ink, fontWeight = FontWeight.Bold); Text("前置准备完成后，在步骤边界交给小李。", color = muted) }
                Text("双方确认后由发起人统一开始。", color = muted)
                PreviewAction("查看并行制作样板") { frame = 2 }
            }
            else -> {
                Members(me, if (frame == 4) "已完成" else "制作中", if (frame == 4) "已完成" else "制作中")
                Kitchen(frame, isWang)
                when (frame) {
                    2 -> {
                        TaskCard(if (isWang) "宫保鸡丁 · 切配鸡丁" else "黄瓜拌木耳 · 拌匀", if (isWang) "鸡肉切成均匀小丁，继续完成调汁和花生准备。" else "已煮熟的木耳与黄瓜拌匀，调味后装盘。", if (isWang) "dish.kung_pao_chicken" else "dish.cucumber_wood_ear", "我的任务 · 进行中")
                        Text(if (isWang) "搭档正在做：黄瓜拌木耳" else "搭档正在做：宫保鸡丁切配", color = muted)
                        PreviewAction("查看交接样板") { frame = 3 }
                    }
                    3 -> {
                        Panel {
                            Text(if (isWang) "已完成，交给小李" else "小王交给你", color = olive, fontWeight = FontWeight.Bold)
                            Row(verticalAlignment = Alignment.CenterVertically) { PixelAsset("dish.kung_pao_chicken", "宫保鸡丁", Modifier.size(64.dp)); Column { Text("宫保鸡丁 · 炒制", color = ink, fontWeight = FontWeight.Bold); Text(if (isWang) "前置准备完成 · 等待搭档" else "前置准备完成 · 炒锅空闲", color = muted) } }
                        }
                        PreviewAction(if (isWang) "查看共同完成" else "接下并开始（样板）") { frame = 4 }
                        Text("交接卡为示例状态，未发送请求。", color = muted, fontSize = 12.sp)
                    }
                    else -> { TaskCard("一起完成这顿饭", "小王和小李一起完成了宫保鸡丁、黄瓜拌木耳和白米饭。", "dish.kung_pao_chicken", "共同完成 · 示例"); PreviewAction("返回加入样板") { frame = 0 } }
                }
            }
        }
    }
}

@Composable private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(10.dp)).border(1.dp, Color(0xFFE2D7C0), RoundedCornerShape(10.dp)).padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp), content = content)
}
@Composable private fun PreviewAction(label: String, action: () -> Unit) {
    Button(onClick = action, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), colors = ButtonDefaults.buttonColors(containerColor = olive, contentColor = cream)) { Text(label, color = cream) }
}
@Composable private fun Person(name: String, avatar: String, state: String) {
    Row(verticalAlignment = Alignment.CenterVertically) { PixelAsset(avatar, name, Modifier.size(48.dp)); Column { Text(name, color = ink, fontWeight = FontWeight.Bold); Text(state, color = muted, fontSize = 12.sp) } }
}
@Composable private fun Members(me: String, wang: String, li: String) {
    Row(Modifier.fillMaxWidth().background(mint, RoundedCornerShape(10.dp)).padding(8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Person("小王", "avatar.adult.masculine", (if (me == "小王") "本人 · " else "搭档 · ") + wang)
        Person("小李", "avatar.adult.feminine", (if (me == "小李") "本人 · " else "搭档 · ") + li)
    }
}
@Composable private fun Kitchen(frame: Int, isWang: Boolean) {
    Column(Modifier.fillMaxWidth().background(olive, RoundedCornerShape(10.dp)).padding(10.dp)) {
        Text("共同厨房 · 示例", color = cream, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).background(Color(0xFFF0DEBC), RoundedCornerShape(5.dp)).padding(8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.Bottom) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) { RehearsalCook(frame != 4, false, Modifier.width(45.dp).height(64.dp)); Text("小王${if (isWang) " · 我" else ""}", color = ink, fontSize = 12.sp); Text("备菜台", color = muted, fontSize = 12.sp) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { PixelAsset("kitchen.wok", "炒锅", Modifier.size(48.dp)); Text(if (frame == 3) "炒锅空闲" else "炒锅", color = ink, fontSize = 12.sp) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { RehearsalCook(frame != 4, false, Modifier.width(45.dp).height(64.dp)); Text("小李${if (!isWang) " · 我" else ""}", color = ink, fontSize = 12.sp); Text(if (frame == 3) "待接炒制" else "拌菜区", color = muted, fontSize = 12.sp) }
        }
        Text(if (frame == 4) "3 道菜已完成" else "电饭煲等待中 · 小王检查", color = cream, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
    }
}
@Composable private fun TaskCard(title: String, description: String, asset: String, caption: String) {
    Panel { Text(caption, color = olive, fontWeight = FontWeight.Bold); Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(title, color = ink, fontWeight = FontWeight.Bold, fontSize = 18.sp); Text(description, color = muted) }; PixelAsset(asset, title, Modifier.size(80.dp)) } }
}
