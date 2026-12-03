package com.yanxu.android.ui.meal

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import com.yanxu.android.Detail
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel

private val finishedStatuses = setOf("COMPLETED", "CANCELLED")

private data class MealNext(val page: String, val label: String, val status: String, val icon: Glyph)

private fun nextMealStep(meal: MealData, schedule: ScheduleData?): MealNext {
    if (meal.status == "CANCELLED") return MealNext("meals", "查看全部聚餐", "已取消", Glyph.List)
    return when (stageOf(meal, schedule)) {
        0 -> MealNext("editPeople", "安排用餐人员", "待选人员", Glyph.People)
        1 -> MealNext("menu", "继续定菜单", if (meal.items.isEmpty()) "待定菜单" else "菜单待确认", Glyph.Chef)
        2 -> MealNext("shopping", "查看采购", "待采购", Glyph.Basket)
        3 -> MealNext("schedule", "安排做饭", "待排程", Glyph.Clock)
        4 -> MealNext("cooking", "进入做饭空间", if (meal.status == "COOKING") "正在做饭" else "可以开始做饭", Glyph.Kitchen)
        else -> MealNext("history", "查看餐后记录", "已完成", Glyph.Book)
    }
}

@Composable
fun MealOverview(vm: FoodViewModel, browseRecipes: (() -> Unit)? = null, navigate: (Detail) -> Unit) {
    val state = vm.state
    val meal = state.meal
    var draftDishes by remember(meal?.id) { mutableStateOf(emptyList<MenuItem>()) }
    LaunchedEffect(meal?.id, meal?.version, state.loading) {
        if (meal != null && meal.canEditArrangement() && !state.loading) {
            try {
                val draft=LocalApi.objectRequest("GET","/meals/${meal.id}/menu-sessions/latest")
                draftDishes=if(draft.str("stage") !in setOf("APPLIED","CANCELLED") && draft.optLong("mealVersion")==meal.version)
                    draft.list("items").map { MenuItem(it.getLong("recipeId"),it.str("name"),it.str("servings"),it.optBoolean("locked"),it.str("assetKey")) }
                    else emptyList()
            } catch(e:CancellationException) { throw e }
            catch(_:Exception) { draftDishes=emptyList() }
        } else if(meal==null || !meal.canEditArrangement()) draftDishes=emptyList()
    }
    val next = meal?.let { nextMealStep(it, state.schedule) }?.let {
        if(it.page=="menu" && draftDishes.isNotEmpty()) it.copy(status="菜单待确认") else it
    }
    val visibleDishes=if(draftDishes.isNotEmpty()) draftDishes else meal?.items.orEmpty()
    val hasOpenMeals = state.meals.any { it.status !in finishedStatuses }
    val starting = state.loading && meal == null
    var more by rememberSaveable(meal?.id) { mutableStateOf(false) }
    val mainAction = next?.label ?: if (hasOpenMeals) "选择聚餐" else "新建聚餐"
    val openMain = {
        navigate(
            if (next != null) Detail(next.page, meal.id.takeUnless { next.page == "meals" })
            else Detail(if (hasOpenMeals) "meals" else "create"),
        )
    }
    var tableOpen by rememberSaveable(meal?.id) { mutableStateOf(false) }
    FarmPage(
        scrollable = false,
        header = if (meal != null && next != null) ({
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(meal.title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                FarmTag(next.status, warm = meal.status == "COOKING")
            }
            if (meal.status != "CANCELLED") MealStageRail(stageOf(meal, state.schedule))
        }) else null,
        footer = if (starting) null else ({
            Column {
                FarmButton(mainAction, openMain, icon = next?.icon ?: Glyph.Plus, large = true)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    if (meal != null) {
                        TextButton(onClick = { more = true }) { Text("更多本餐操作") }
                        if (meal.status == "READY" && meal.capabilities?.stockShortage != true || meal.cookingMode == "DUAL") {
                            TextButton(onClick = { navigate(Detail("dual", meal.id)) }) {
                                Text(if (meal.cookingMode == "DUAL") "进入双人厨房" else "邀请搭档做饭")
                            }
                        } else {
                            TextButton(onClick = { navigate(Detail("meals")) }) { Text("全部聚餐") }
                        }
                    } else {
                        if (hasOpenMeals) TextButton(onClick = { navigate(Detail("create")) }) { Text("新建聚餐") }
                    }
                }
            }
        }),
    ) {
        state.error?.let { Notice(it, vm::refresh) }
        if (starting) {
            BusyState()
        } else if (meal == null || next == null) {
            FarmPanel(Modifier.fillMaxWidth().weight(1f), selected = false) {
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    val tableWidth = minOf(maxWidth, (maxHeight - 32.dp) / .75f, 330.dp)
                    if (tableWidth >= 200.dp) ParticipantDiningTables(emptyList(), onPerson = {},
                        modifier = Modifier.width(tableWidth), simple = true)
                }
                Text(if (hasOpenMeals) "选择要继续准备的一餐" else "还没有聚餐",
                    Modifier.fillMaxWidth().semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center)
                if (!hasOpenMeals) Text("下次围桌，从这里开始",
                    Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall,
                    color = FarmColors.Quiet, textAlign = TextAlign.Center)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmShortcut("加入双人厨房", Glyph.People, { navigate(Detail("dualJoin")) }, Modifier.weight(1f))
                FarmShortcut("历史回忆", Glyph.Book, { navigate(Detail("history")) }, Modifier.weight(1f))
                FarmShortcut("逛逛菜谱", Glyph.Chef, browseRecipes ?: { navigate(Detail("recipes")) }, Modifier.weight(1f))
            }
            if (state.meals.isNotEmpty() && !hasOpenMeals)
                FarmRow("全部聚餐", Glyph.List, { navigate(Detail("meals")) })
        } else {
            val people = remember(meal.participants) { meal.participants.map { it.snapshotJson() } }
            FarmPanel(Modifier.fillMaxWidth()) {
                Text("本餐一览", Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MealMetric("用餐", "${meal.participants.size} 位", Modifier.weight(1f))
                    MealMetric("菜品", "${visibleDishes.size} 道", Modifier.weight(1f))
                    MealMetric("预算", meal.budget?.let { "¥${numberText(it)}" } ?: "未设", Modifier.weight(1f))
                }
                if (meal.serveAt.isNotBlank())
                    Text("开饭 · ${displayTime(meal.serveAt)}", Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet, textAlign = TextAlign.Center)
            }
            val keys = people.map(::diningParticipantKey)
            if (validDiningKeys(keys)) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val scale = LocalDensity.current.fontScale
                    val width = remember(keys, maxWidth, maxHeight, scale) {
                        (minOf(maxWidth.value.toInt(), 390) downTo 200 step 4).firstOrNull {
                            participantDiningLayout(keys, it.toFloat(), scale).height + 24 <= maxHeight.value
                        }
                    }
                    if (width != null && people.size <= 8) {
                        ParticipantDiningTables(people, { navigate(Detail("editPeople", meal.id)) },
                            modifier = Modifier.width(width.dp), simple = true, dishes = visibleDishes)
                    } else FarmButton("查看餐桌", { tableOpen = true }, primary = false, icon = Glyph.People)
                }
                if (tableOpen) PersonPanel("本餐座位", { tableOpen = false }) {
                    FarmPage { ParticipantDiningTables(people, { tableOpen = false; navigate(Detail("editPeople", meal.id)) },
                        simple = true, dishes = visibleDishes) }
                }
            } else Notice("人员座位暂不可用，请重新读取本餐资料", vm::refresh)
        }
    }
    if (meal != null && more) FarmOptionsDialog("本餐操作", { more = false }) {
        fun open(page: String, id: Long? = meal.id) { more = false; navigate(Detail(page, id)) }
        FarmRow("新建聚餐", Glyph.Plus, { open("create", null) })
        FarmRow("全部聚餐", Glyph.List, { open("meals", null) })
        if (visibleDishes.isNotEmpty()) FarmRow("本餐菜单", Glyph.Chef, { open(if (meal.canEditArrangement()) "menu" else "manualMenu") })
        if (meal.canEditArrangement()) FarmRow("编辑本餐", Glyph.Edit, { open("editMeal") })
        FarmRow("本餐人员", Glyph.People, { open("editPeople") })
        if (meal.status == "DRAFT") FarmRow("AI 辅助填写", Glyph.Chef, { open("ai") })
        FarmRow("照片与营养", Glyph.Camera, { open("photos") })
        FarmRow("历史聚餐", Glyph.Book, { open("history", null) })
        FarmRow("加入双人厨房", Glyph.People, { open("dualJoin", null) })
    }
}

@Composable
private fun MealStageRail(stage: Int) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("选人", "定菜", "采购", "排程", "开做").forEachIndexed { index, label ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val color = when {
                    index < stage -> FarmColors.Olive
                    index == stage -> FarmColors.Amber
                    else -> FarmColors.Border
                }
                Box(Modifier.fillMaxWidth().height(5.dp).background(color, RoundedCornerShape(8.dp)))
                Text(label, style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                    color = if (index == stage) FarmColors.Ink else FarmColors.Quiet, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun MealMetric(label: String, value: String, modifier: Modifier) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = FarmColors.Quiet, textAlign = TextAlign.Center)
        Text(value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
private fun mealSummary(meal: MealData): String = buildList {
    if (meal.serveAt.isNotBlank()) add(displayTime(meal.serveAt))
    add("${meal.participants.size} 人")
    if (meal.items.isNotEmpty()) add("${meal.items.size} 道菜")
}.joinToString(" · ")

@Composable
fun MealList(vm: FoodViewModel, select: (Long) -> Unit, create: () -> Unit, history: () -> Unit) {
    val state = vm.state
    var ended by rememberSaveable { mutableStateOf(false) }
    val meals = state.meals.filter { (it.status in finishedStatuses) == ended }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp).testTag("meal-list"),
            contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FarmChoice("进行中", !ended, { ended = false }, Modifier.weight(1f))
                    FarmChoice("已结束", ended, { ended = true }, Modifier.weight(1f))
                }
            }
            state.error?.let { message -> item { Notice(message, vm::refresh) } }
            if (state.loading) item { BusyState() }
            if (meals.isEmpty() && !state.loading) item {
                Text(if (ended) "还没有已结束的聚餐" else "还没有进行中的聚餐",
                    style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
            }
            items(meals, key = { it.id }) { meal ->
                MealListCard(meal, meal.id == state.meal?.id, { select(meal.id) })
            }
            if (ended) item { FarmRow("历史详情与复制", Glyph.Book, history) }
        }
        HorizontalDivider(color = FarmColors.Border)
        Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            FarmButton("新建聚餐", create, icon = Glyph.Plus)
        }
    }
}

@Composable
private fun MealListCard(meal: MealData, selected: Boolean, onClick: () -> Unit) {
    val fonts = LocalDensity.current.fontScale
    FarmPanel(
        Modifier.fillMaxWidth().testTag("meal-card-${meal.id}").clickable(role = Role.Button, onClick = onClick),
        selected = selected,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(meal.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(mealSummary(meal), style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            }
            AppIcon(Glyph.Next, Modifier.size(20.dp), FarmColors.Quiet)
        }
        if (fonts <= 1.3f && (meal.participants.isNotEmpty() || meal.items.isNotEmpty())) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val people = meal.participants.take(3)
                people.forEach { person ->
                    key(person.participantKey) { PersonAvatar(person.snapshotJson(), 52) }
                }
                meal.items.take(3).forEach { dish ->
                    key(dish.menuItemId ?: dish.recipeId) { FarmDishArt(dish.assetKey, dish.name, Modifier.size(64.dp)) }
                }
            }
        }
        Text(nextMealStep(meal, null).status, style = MaterialTheme.typography.labelMedium, color = FarmColors.OliveDark)
    }
}
