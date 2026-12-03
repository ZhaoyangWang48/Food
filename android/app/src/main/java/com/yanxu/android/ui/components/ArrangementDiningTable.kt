package com.yanxu.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import org.json.JSONObject
import kotlin.math.*

/** The short arrangement form owns the scene's available height. Text is never scaled. */
@Composable
fun ArrangementDiningTable(
    people: List<JSONObject>, height: Dp, onPerson: (String) -> Unit, onAdd: (() -> Unit)?,
    fitHeight: Boolean = false,
) {
    PrepareDiningFurniture()
    var page by rememberSaveable { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val pagerHeight = 52.dp
    val seatLabelHeight = 44f * density.fontScale + 6f
    val fourSeatsHeight = (2 * (54f + seatLabelHeight)).dp + pagerHeight
    val capacity = when {
        fitHeight && height < fourSeatsHeight -> 2
        density.fontScale > 1.25f || configuration.screenWidthDp < 380 || fitHeight && height < 422.dp -> 4
        else -> 8
    }
    val groupCount = ((people.size + capacity - 1) / capacity).coerceAtLeast(1)
    val groups = List(groupCount) { people.size / groupCount + if (it < people.size % groupCount) 1 else 0 }
    val safePage = page.coerceIn(0, groups.lastIndex)
    val shown = people.drop(groups.take(safePage).sum()).take(groups[safePage])
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        if (groups.size > 1) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { page = safePage - 1 }, enabled = safePage > 0) { Text("上一桌") }
            Text("第 ${safePage + 1} / ${groups.size} 桌", style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = { page = safePage + 1 }, enabled = safePage < groups.lastIndex) { Text("下一桌") }
        }
        val tableHeight = when {
            fitHeight && groups.size > 1 -> (height - pagerHeight).coerceAtLeast(0.dp)
            fitHeight -> height
            shown.size > 4 -> height.coerceAtLeast(370.dp)
            else -> height
        }
        BoxWithConstraints(Modifier.fillMaxWidth().height(tableHeight).testTag("participant-dining-scene")
            .semantics { contentDescription = "用餐圆桌，共${people.size}位" }) {
            val w = maxWidth.value
            val h = maxHeight.value
            val largeText = density.fontScale > 1.25f
            val seatWidth = if (largeText) 100f else 88f
            val seatArtHeight = when {
                fitHeight && shown.size in 3..4 -> (h / 2f - seatLabelHeight).coerceIn(54f, 82f)
                fitHeight && h < 255f -> 54f
                else -> 82f
            }
            val seatHeight = (seatArtHeight + seatLabelHeight).coerceAtMost(h)
            val radius = min(w * .39f, ((h - 66f) / 2f).coerceAtLeast(0f))
            Canvas(Modifier.matchParentSize()) {
                drawPixelDiningTable(Offset(size.width / 2, size.height / 2), radius.dp.toPx(), 0)
                if (shown.isEmpty()) {
                    listOf(.16f, .84f).forEach { x ->
                        drawPixelDiningChair(Offset(size.width * x, size.height * .50f), 72.dp.toPx())
                    }
                }
            }
            val points: List<Pair<Float, Float>> = when (shown.size) {
                0 -> emptyList()
                1 -> listOf(w / 2 to seatHeight / 2)
                2 -> listOf(seatWidth / 2 to h / 2, w - seatWidth / 2 to h / 2)
                in 3..4 -> List(shown.size) { i ->
                    val angle = -PI / 2 + 2 * PI * i / shown.size
                    (w / 2 + (w - seatWidth) / 2 * cos(angle).toFloat()) to
                        (h / 2 + (h - seatHeight) / 2 * sin(angle).toFloat())
                }
                else -> {
                    // Two seats at each edge, rather than squeezing eight nameplates onto a circle.
                    val all = listOf(w * .36f to seatHeight / 2, w * .64f to seatHeight / 2,
                        w - seatWidth / 2 to h * .32f, w - seatWidth / 2 to h * .68f,
                        w * .64f to h - seatHeight / 2, w * .36f to h - seatHeight / 2,
                        seatWidth / 2 to h * .68f, seatWidth / 2 to h * .32f)
                    all.take(shown.size)
                }
            }
            shown.forEachIndexed { index, person -> key(diningParticipantKey(person)) {
                val name = person.str("displayName").ifBlank { "待填写称呼" }
                val (x, y) = points[index]
                Column(Modifier.offset((x - seatWidth / 2).dp, (y - seatHeight / 2).dp)
                    .width(seatWidth.dp).height(seatHeight.dp)
                    .testTag("dining-person-${diningParticipantKey(person)}")
                    .clickable(role = Role.Button) { onPerson(diningParticipantKey(person)) }
                    .semantics { contentDescription = "$name，编辑本餐人员" },
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(88.dp, seatArtHeight.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.matchParentSize()) {
                            drawPixelDiningChair(Offset(size.width / 2, (seatArtHeight * .63f).dp.toPx()), (seatArtHeight * .88f).dp.toPx())
                        }
                        PersonAvatar(person, if (seatArtHeight < 82f) 60 else 88)
                    }
                    Text(name, Modifier.widthIn(min = 60.dp).fillMaxWidth()
                        .drawBehind { drawPixelDiningNameplate(false) }.padding(horizontal = 5.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium, color = FarmColors.Ink,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                }
            } }
            if (shown.isEmpty() && onAdd != null) {
                OutlinedButton(onClick = onAdd, modifier = Modifier.align(Alignment.Center).heightIn(min = 52.dp),
                    colors = ButtonDefaults.outlinedButtonColors(containerColor = FarmColors.Surface)) {
                    AppIcon(Glyph.Plus, Modifier.size(22.dp), FarmColors.Olive)
                    Spacer(Modifier.width(8.dp))
                    Text("添加一位", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
