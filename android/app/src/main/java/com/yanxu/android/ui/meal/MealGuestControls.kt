package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel

/** Read-only summary. Every roster mutation is routed to the same creation/editing flow. */
@Composable fun MealGuestControls(vm: FoodViewModel, occasion: String, style: String, onEditPeople: (Int?) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, showTable: Boolean = false) {
    val meal = vm.state.meal ?: return
    var detailKey by rememberSaveable(meal.id) { mutableStateOf<String?>(null) }
    val rows = meal.participants.map { it.snapshotJson() }
    val suggestion = occasionPeopleSuggestion(occasion)
    val editable = enabled && meal.canEditArrangement()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showTable) {
            ParticipantDiningTables(rows, onPerson = { detailKey = it }, onAdd = if (editable) ({ onEditPeople(suggestion) }) else null,
                occasion = occasion, style = style)
            Text("${rows.size} 位实际用餐人员 · 点击人物查看完整快照", color = FoodColors.Secondary)
        } else {
            val names = rows.take(3).joinToString("、") { it.str("displayName") }
            Text("${rows.size} 位实际用餐人员${if (names.isBlank()) "" else " · $names"}${if (rows.size > 3) " 等" else ""}",
                color = FoodColors.Secondary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        if (suggestion != null && suggestion != rows.size) Text("双人晚餐建议 $suggestion 人，当前 ${rows.size} 人；到同一人员编辑页明确选人调整，不会自动改人数。", color = FoodColors.Secondary)
        if (editable) ActionButton("编辑用餐人员", { onEditPeople(suggestion) }, primary = false, icon = Glyph.People)
        Text("过敏、禁食与不喜欢沿用本餐快照；空信息仍是未填写，需核对。", color = FoodColors.Secondary, style = MaterialTheme.typography.bodyMedium)
    }
    detailKey?.let { key -> rows.firstOrNull { it.str("participantKey") == key }?.let { person ->
        PersonReadDetails(person, onEdit = if (editable) ({ detailKey = null; onEditPeople(suggestion) }) else null) { detailKey = null }
    } }
}
