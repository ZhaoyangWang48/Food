package com.yanxu.android.ui.records

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import java.time.LocalDateTime

private const val HISTORY_MENU_REUSE_ENABLED = false

@Composable
internal fun MealKeepsakeActions(ticketLabel: String, openPhotos: () -> Unit, openTicket: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth < 300.dp || LocalDensity.current.fontScale > 1.45f) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmShortcut("照片与营养", Glyph.Photo, openPhotos, Modifier.fillMaxWidth())
                FarmShortcut(ticketLabel, Glyph.Book, openTicket, Modifier.fillMaxWidth())
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmShortcut("照片与营养", Glyph.Photo, openPhotos, Modifier.weight(1f))
                FarmShortcut(ticketLabel, Glyph.Book, openTicket, Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun HistoryRecords(
    vm: FoodViewModel, initialMealId: Long?, onBack: () -> Unit, openPhotos: (Long) -> Unit,
    openJournal: (Long) -> Unit, create: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var history by remember { mutableStateOf(emptyList<JSONObject>()) }
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var selected by rememberSaveable { mutableStateOf(initialMealId) }
    var query by rememberSaveable { mutableStateOf("") }
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var detail by remember(selected) { mutableStateOf<JSONObject?>(null) }
    var detailLoading by remember(selected) { mutableStateOf(selected != null) }
    var detailError by remember(selected) { mutableStateOf<String?>(null) }
    var detailRefresh by remember { mutableIntStateOf(0) }
    var menuOpen by rememberSaveable(selected) { mutableStateOf(false) }
    var recordsOpen by rememberSaveable(selected) { mutableStateOf(false) }
    var feedbackOpen by rememberSaveable(selected) { mutableStateOf(false) }
    var reuseOpen by rememberSaveable(selected) { mutableStateOf(false) }
    var confirmCopy by rememberSaveable(selected) { mutableStateOf(false) }
    var target by rememberSaveable(selected) { mutableStateOf("") }
    var reuseSearch by rememberSaveable(selected) { mutableStateOf("") }
    var tab by rememberSaveable(selected) { mutableStateOf("dish") }
    var itemId by rememberSaveable(selected) { mutableStateOf("") }
    var personId by rememberSaveable(selected) { mutableStateOf("") }
    var rating by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("") }
    var difficulty by rememberSaveable { mutableStateOf("") }
    var notes by rememberSaveable { mutableStateOf("") }
    var sentiment by rememberSaveable { mutableStateOf("") }
    var reason by rememberSaveable { mutableStateOf("") }
    var dishLoaded by rememberSaveable { mutableStateOf("") }
    var personLoaded by rememberSaveable { mutableStateOf("") }
    var dishDirty by rememberSaveable { mutableStateOf(false) }
    var personDirty by rememberSaveable { mutableStateOf(false) }
    var pendingKind by rememberSaveable { mutableStateOf("") }
    var pendingValue by rememberSaveable { mutableStateOf("") }
    var leaveAfterSave by rememberSaveable { mutableStateOf(false) }
    val markDirty = LocalEditorDirty.current
    val record = detail?.takeIf { it.getJSONObject("meal").optLong("id") == selected }
    val state = vm.state
    val scroll = rememberScrollState()

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(refresh) {
        loading = true
        try {
            history = (try { LocalApi.arrayRequest("/history/summaries") }
                catch (e: ApiException) { if (e.status == 404) LocalApi.arrayRequest("/history") else throw e }).objects()
            profiles = LocalApi.arrayRequest("/profiles").objects()
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        } finally {
            loading = false
        }
    }
    LaunchedEffect(selected, refresh, detailRefresh) {
        val id = selected ?: return@LaunchedEffect
        detailLoading = true
        try {
            detail = LocalApi.objectRequest("GET", "/history/$id")
            detailError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            detailError = readableError(e)
        } finally {
            detailLoading = false
        }
    }
    LaunchedEffect(selected, record != null) {
        if (record != null) {
            if (itemId.isBlank()) itemId=record.list("menu").firstOrNull()?.optLong("id")?.toString().orEmpty()
            if (personId.isBlank()) personId=record.list("participants").firstOrNull { it.optBoolean("active",true) }?.optLong("id")?.toString().orEmpty()
        }
    }
    LaunchedEffect(selected, itemId, record != null, dishLoaded) {
        val key = "$selected:$itemId"
        if (record != null && dishLoaded != key) {
            val saved = record.list("dishFeedback").find { it.optLong("menuItemId").toString() == itemId }
            rating = saved?.str("satisfaction").orEmpty()
            minutes = saved?.str("actualMinutes").orEmpty()
            difficulty = saved?.str("difficultyNote").orEmpty()
            notes = saved?.str("notes").orEmpty()
            dishLoaded = key
            dishDirty = false
        }
    }
    LaunchedEffect(selected, itemId, personId, record != null, personLoaded) {
        val key = "$selected:$itemId:$personId"
        if (record != null && personLoaded != key) {
            val saved = record.list("personFeedback").find {
                it.optLong("menuItemId").toString() == itemId && it.optLong("participantId").toString() == personId
            }
            sentiment = saved?.str("sentiment").orEmpty()
            reason = saved?.str("reason").orEmpty()
            personLoaded = key
            personDirty = false
        }
    }
    LaunchedEffect(dishDirty, personDirty) { markDirty(dishDirty || personDirty) }
    LaunchedEffect(selected) { scroll.scrollTo(0) }

    fun applyDestination(kind: String, value: String) {
        when (kind) {
            "item" -> itemId = value
            "person" -> personId = value
            "tab" -> tab = value
            "photos" -> openPhotos(value.toLong())
            "journal" -> openJournal(value.toLong())
            "ticket" -> MealTicketActivity.open(context, value.toLong(), MealTicketActivity.EntryPoint.HISTORY)
            "back" -> onBack()
            else -> selected = null
        }
    }
    fun finishDestination() {
        val kind = pendingKind
        pendingKind = ""
        leaveAfterSave = false
        applyDestination(kind, pendingValue)
    }
    LaunchedEffect(leaveAfterSave, state.submitting) {
        if (leaveAfterSave && !state.submitting) finishDestination()
    }
    fun switch(kind: String, value: String = "") {
        if (state.submitting) return
        if (dishDirty || personDirty) {
            pendingKind = kind
            pendingValue = value
        } else applyDestination(kind, value)
    }
    fun goBack() { if (state.submitting) return; if (selected == null) onBack() else switch(if (initialMealId != null) "back" else "list") }
    BackHandler(selected != null && pendingKind.isBlank()) { goBack() }
    fun saveDish(after: () -> Unit = {}) {
        vm.action("菜品反馈已保存", refreshBeforeSuccess = false, onSuccess = {
            dishDirty = false
            markDirty(personDirty)
            detailRefresh++
            after()
        }) {
            val actual = if (minutes.isBlank()) null else minutes.toIntOrNull()?.takeIf { it > 0 }
                ?: throw IllegalArgumentException("实际用时须为正整数")
            LocalApi.objectRequest("PUT", "/meals/$selected/menu-items/$itemId/feedback",
                JSONObject().put("satisfaction", rating.toIntOrNull() ?: JSONObject.NULL)
                    .put("actualMinutes", actual ?: JSONObject.NULL).put("difficultyNote", difficulty).put("notes", notes))
        }
    }
    fun savePerson(after: () -> Unit = {}) {
        vm.action("参与者反馈已保存", refreshBeforeSuccess = false, onSuccess = {
            personDirty = false
            markDirty(dishDirty)
            detailRefresh++
            after()
        }) {
            LocalApi.objectRequest("PUT", "/meals/$selected/menu-items/$itemId/participants/$personId/feedback",
                JSONObject().put("sentiment", sentiment).put("reason", reason))
        }
    }
    val canSaveDish = dishDirty && itemId.isNotBlank()
    val canSavePerson = personDirty && itemId.isNotBlank() && personId.isNotBlank() && sentiment.isNotBlank()
    val requestSave = LocalEditorSave.current
    val saveLatest by rememberUpdatedState(newValue = { if (canSaveDish) saveDish() else if (canSavePerson) savePerson() })
    DisposableEffect(requestSave, canSaveDish, canSavePerson) {
        if (canSaveDish || canSavePerson) requestSave { saveLatest() }
        onDispose { if (canSaveDish || canSavePerson) requestSave(null) }
    }

    Column(Modifier.fillMaxSize()) {
        FarmHeader(if (record == null) "历史聚餐" else record.getJSONObject("meal").str("title"), ::goBack)
        FarmPage(state = scroll, footer = if (record == null || !HISTORY_MENU_REUSE_ENABLED) null else { {
            FarmButton("再做这一桌", { target = ""; reuseSearch = ""; reuseOpen = true }, icon = Glyph.Refresh, enabled = !state.submitting)
        } }) {
            (error ?: state.error)?.let { Notice(it) { refresh++ } }
            state.receipt?.let { Text(it, color = FarmColors.OliveDark) }
            if (selected != null && record == null) {
                if (detailLoading) BusyState() else detailError?.let { Notice(it) { detailRefresh++ } }
                return@FarmPage
            }
            if (loading && history.isEmpty()) BusyState()
            if (record == null) {
                if (history.isEmpty() && !loading && error == null) {
                    Text("完成一餐后，记录会出现在这里", style = MaterialTheme.typography.titleLarge)
                    FarmButton("新建聚餐", create, icon = Glyph.Plus)
                }
                if (history.isNotEmpty()) {
                    InputField("搜索聚餐", query, { query = it })
                    val shown = history.filter { it.getJSONObject("meal").str("title").contains(query.trim(), ignoreCase = true) }
                    if (shown.isEmpty()) Text("没有符合条件的聚餐", color = FarmColors.Quiet)
                    shown.groupBy { historyDate(it).take(7).ifBlank { "日期未记录" } }.forEach { (month, rows) ->
                        Text(month, style = MaterialTheme.typography.titleMedium, color = FarmColors.Quiet)
                        rows.forEach { row ->
                            val meal = row.getJSONObject("meal")
                            key(meal.getLong("id")) {
                                FarmPanel(Modifier.fillMaxWidth(), padding = 8.dp) {
                                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
                                        val dish = meal.list("items").firstOrNull()
                                        FarmDishArt(dish?.str("assetKey"), dish?.str("recipeName").orEmpty(), Modifier.size(64.dp))
                                        Box(Modifier.weight(1f)) {
                                            FarmRow(meal.str("title"), Glyph.Book, { selected = meal.getLong("id") },
                                                "${displayTime(historyDate(row))} · ${if (row.has("menuCount")) row.optInt("menuCount") else row.list("menu").size} 道菜")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                HistoryFlavorSuggestions(vm, profiles, { refresh++ })
                return@FarmPage
            }

            val meal = record.getJSONObject("meal")
            val id = meal.getLong("id")
            val menu = record.list("menu")
            val people = record.list("participants")
            val activePeople = people.filter { it.optBoolean("active", true) }
            val cooking = record.list("cooking")
            val purchases = record.list("purchases")
            val assets = meal.list("items").associateBy { it.optLong("menuItemId") }
            SoftSurface(Modifier.fillMaxWidth(), inset = true, spacing = 10.dp) {
                Text(
                    "本次菜单 · ${menu.size} 道菜",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.testTag("history-meal-$id"),
                )
                val date = displayTime(historyDate(record))
                val details = listOf(date, meal.str("occasion"), "${activePeople.size} 人").filter(String::isNotBlank)
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
                if (activePeople.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        activePeople.take(4).forEach { person -> key(person.optLong("id")) { PersonAvatar(person, 48) } }
                        if (activePeople.size > 4) Text("+${activePeople.size - 4}", color = FarmColors.Quiet)
                    }
                }
                record.optJSONObject("collaboration")?.let { collaboration ->
                    val members = collaboration.list("members")
                    if (members.isNotEmpty()) Text(
                        members.joinToString(" · ") { "${it.str("displayName")}完成 ${it.optInt("completedSteps")} 步" } +
                            " · 已接受交接 ${collaboration.optInt("acceptedHandoffs")} 次",
                        style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet,
                    )
                }
                menu.chunked(3).forEach { dishes ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        dishes.forEach { dish ->
                            val name = dish.str("recipeName")
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                FarmDishArt(assets[dish.getLong("id")]?.str("assetKey"), name, Modifier.fillMaxWidth().height(76.dp))
                                Text(name, style = MaterialTheme.typography.titleSmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                            }
                        }
                        repeat(3 - dishes.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            FarmButton("分享这一餐", { switch("journal", id.toString()) }, icon = Glyph.Share)
            MealKeepsakeActions(
                if (record.optLong("ticketRevision", 0) > 0) "查看像素饭票" else "制作像素饭票",
                { switch("photos", id.toString()) }, { switch("ticket", id.toString()) },
            )
            CompletedMenuNutrition(id)
            FarmExpandable("菜单与份量", Glyph.Chef, menuOpen, { menuOpen = !menuOpen }, "${menu.size} 道") {
                menu.forEach { dish ->
                    key(dish.getLong("id")) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            FarmDishArt(assets[dish.getLong("id")]?.str("assetKey"), dish.str("recipeName"), Modifier.size(64.dp))
                            Column {
                                Text(dish.str("recipeName"), style = MaterialTheme.typography.titleMedium)
                                Text("${numberText(dish.str("servings"))} 份", color = FarmColors.Quiet)
                            }
                        }
                    }
                }
            }
            FarmExpandable("采购与制作记录", Glyph.List, recordsOpen, { recordsOpen = !recordsOpen },
                "${cooking.count { it.str("state") == "COMPLETED" }} / ${cooking.size} 步已完成") {
                HistoryExecution(purchases, cooking, record.list("inventory"))
            }
            val feedbackCount = record.list("dishFeedback").size + record.list("personFeedback").size
            FarmExpandable("本餐反馈", Glyph.Edit, feedbackOpen, { feedbackOpen = !feedbackOpen },
                if (dishDirty || personDirty) "有未保存修改" else "$feedbackCount 条已保存") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FarmChoice("菜品", tab == "dish", { if (tab != "dish") switch("tab", "dish") }, Modifier.weight(1f))
                    FarmChoice("人员", tab == "person", { if (tab != "person") switch("tab", "person") }, Modifier.weight(1f))
                }
                ChoiceField("选择菜品", itemId, menu.map { it.getLong("id").toString() to it.str("recipeName") }) { switch("item", it) }
                if (tab == "dish") {
                    ChoiceField("满意度", rating, listOf("" to "未评价") + (1..5).map { it.toString() to "$it 分" }) { if (!state.submitting) { rating = it; dishDirty = true } }
                    InputField("实际用时（分钟，可不填）", minutes, { if (!state.submitting) { minutes = it; dishDirty = true } }, numeric = true, enabled = !state.submitting)
                    InputField("制作难点", difficulty, { if (!state.submitting) { difficulty = it; dishDirty = true } }, enabled = !state.submitting)
                    InputField("备注", notes, { if (!state.submitting) { notes = it; dishDirty = true } }, multiline = true, enabled = !state.submitting)
                    FarmButton("保存菜品反馈", { saveDish() }, enabled = itemId.isNotBlank(), busy = state.submitting)
                } else {
                    ChoiceField("参与者", personId, people.map { it.getLong("id").toString() to it.str("displayName") }) { switch("person", it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("LIKE" to "喜欢", "NEUTRAL" to "一般", "DISLIKE" to "不喜欢").forEach { (value, label) ->
                            FarmChoice(label, sentiment == value, { if (!state.submitting) { sentiment = value; personDirty = true } }, Modifier.weight(1f))
                        }
                    }
                    InputField("原因（可不填）", reason, { if (!state.submitting) { reason = it; personDirty = true } }, multiline = true, enabled = !state.submitting)
                    FarmButton("保存参与者反馈", { savePerson() },
                        enabled = itemId.isNotBlank() && personId.isNotBlank() && sentiment.isNotBlank(), busy = state.submitting)
                }
            }
        }
    }

    if (pendingKind.isNotBlank()) {
        FarmUnsavedDialog(
            message = "这条反馈有未保存的修改",
            onContinue = { pendingKind = ""; vm.clearReceipt() },
            onDiscard = {
                if (dishDirty) dishLoaded = ""
                if (personDirty) personLoaded = ""
                dishDirty = false
                personDirty = false
                markDirty(false)
                vm.clearReceipt()
                finishDestination()
            },
            onSave = when {
                canSaveDish -> { { saveDish { leaveAfterSave = true } } }
                canSavePerson -> { { savePerson { leaveAfterSave = true } } }
                else -> null
            },
            busy = state.submitting,
            error = state.error,
        )
    }
    if (HISTORY_MENU_REUSE_ENABLED && reuseOpen && record != null) {
        val drafts = state.meals.filter { it.id != selected && it.status == "DRAFT" && it.restrictionsConfirmed }
        PersonPanel("再做这一桌", { if (!state.submitting) reuseOpen = false }) {
            FarmPage(footer = {
                FarmButton(
                    if (drafts.isEmpty()) "新建聚餐" else "复制菜单",
                    {
                        if (drafts.isEmpty()) { reuseOpen = false; create() }
                        else confirmCopy = true
                    },
                    enabled = drafts.isEmpty() || drafts.any { it.id.toString() == target }, busy = state.submitting, icon = Glyph.Refresh,
                )
            }) {
                if (drafts.isEmpty()) {
                    Text("还没有可以使用的聚餐，请先新建一场聚餐", style = MaterialTheme.typography.bodyLarge)
                } else {
                    Text("把这桌菜用在哪次聚餐？", style = MaterialTheme.typography.titleLarge)
                    Text("选择一场准备中的聚餐，再复制菜单", color = FarmColors.Quiet)
                    if (drafts.size > 5) InputField("搜索聚餐", reuseSearch, { reuseSearch = it; target = "" })
                    val visibleDrafts = drafts.filter { it.title.contains(reuseSearch.trim(), ignoreCase = true) }
                    if (visibleDrafts.isEmpty()) Text("没有找到这场聚餐", color = FarmColors.Quiet)
                    visibleDrafts.forEach { meal ->
                        val sameName = drafts.filter { it.title == meal.title }
                        val date = meal.serveAt.take(10).takeIf { it.isNotBlank() }
                        val detail = listOfNotNull(date, if (sameName.size > 1) "同名第 ${sameName.indexOfFirst { it.id == meal.id } + 1} 场" else null).joinToString(" · ")
                        FarmChoice(if (detail.isBlank()) meal.title else "${meal.title} · $detail", meal.id.toString() == target,
                            { if (!state.submitting) target = meal.id.toString() }, Modifier.fillMaxWidth().testTag("reuse-meal-${meal.id}"))
                    }
                }
                state.error?.let { Notice(it) }
            }
            if (confirmCopy) ConfirmDialog("复制这桌菜？", "将更新所选聚餐的菜单。复制后请检查菜品，再确认菜单", "确认复制",
                state.submitting, { confirmCopy = false }, {
                    vm.action("历史菜单已复制，请在本餐复核", onSuccess = { confirmCopy = false; reuseOpen = false }) {
                        val meal = drafts.first { it.id.toString() == target }
                        LocalApi.objectRequest("POST", "/meals/$target/copy-from-history/$selected", JSONObject().put("expectedVersion", meal.version))
                    }
                }, error = state.error)
        }
    }
}

private fun historyDate(record: JSONObject): String =
    record.str("completedAt").takeIf(String::isNotBlank)
        ?: record.list("cooking").map { it.str("completedAt") }.filter(String::isNotBlank).maxOrNull()
        ?: record.getJSONObject("meal").str("serveAt")

@Composable
private fun HistoryExecution(purchases: List<JSONObject>, cooking: List<JSONObject>, inventory: List<JSONObject>) {
    val missingPrices = purchases.count { it.str("boughtQuantity").toBigDecimalOrNull()?.signum() == 1 && it.isNull("actualUnitPrice") }
    val incomplete = cooking.count { it.str("state") != "COMPLETED" }
    val inconsistent = cooking.count { row ->
        val started = runCatching { LocalDateTime.parse(row.str("startedAt")) }.getOrNull()
        val ended = runCatching { LocalDateTime.parse(row.str("completedAt")) }.getOrNull()
        started != null && ended != null && ended.isBefore(started)
    }
    val missingTimes = cooking.count { it.str("state") == "COMPLETED" && (it.str("startedAt").isBlank() || it.str("completedAt").isBlank()) }
    if (missingPrices > 0) Text("$missingPrices 项采购缺少实际单价", color = FarmColors.Quiet)
    if (incomplete > 0) Notice("有 $incomplete 个步骤缺少完成记录")
    if (inconsistent > 0 || missingTimes > 0) Notice("有 ${inconsistent + missingTimes} 个步骤的实际时间需要核对")
    if (purchases.isNotEmpty()) Text("采购", style = MaterialTheme.typography.titleMedium)
    purchases.forEach {
        val price = if (it.isNull("actualUnitPrice")) "单价未知" else "${it.str("actualUnitPrice")} 元"
        val quantity = numberText(it.str("boughtQuantity")).takeIf(String::isNotBlank)?.let { amount -> "$amount ${it.str("unit")}" }
        FarmIngredientLine(it.str("ingredientName"), null, quantity ?: "数量未知", price)
    }
    if (cooking.isNotEmpty()) Text("执行", style = MaterialTheme.typography.titleMedium)
    cooking.forEach {
        Text("${it.str("dishName")} · ${it.str("instruction")}")
        Text("${statusLabel(it.str("state"))} · ${displayTime(it.str("startedAt"))} → ${displayTime(it.str("completedAt"))}",
            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
    }
    if (inventory.isNotEmpty()) Text("库存流水", style = MaterialTheme.typography.titleMedium)
    inventory.forEach { Text("${it.str("ingredientName")} ${numberText(it.str("quantityChange"))} ${it.str("unit")}") }
}

@Composable
private fun HistoryFlavorSuggestions(vm: FoodViewModel, profiles: List<JSONObject>, refresh: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var profile by rememberSaveable { mutableStateOf("") }
    var suggestions by remember { mutableStateOf(emptyList<JSONObject>()) }
    FarmExpandable("从历史反馈了解口味", Glyph.Leaf, open, { open = !open }) {
        ChoiceField("选择人员", profile, profiles.map { it.getLong("id").toString() to it.str("displayName") }) {
            profile = it
            suggestions = emptyList()
        }
        FarmButton("查看建议依据", {
            vm.action("建议依据已读取", refreshBeforeSuccess = false) { suggestions = LocalApi.arrayRequest("/profiles/$profile/flavor-suggestions").objects() }
        }, primary = false, enabled = profile.isNotBlank(), busy = vm.state.submitting)
        if (suggestions.isEmpty() && profile.isNotBlank()) Text("形成建议需要至少两条一致的有效反馈", color = FarmColors.Quiet)
        suggestions.forEach { suggestion ->
            Text("${suggestion.str("flavor")} · 喜欢 ${suggestion.optInt("likes")} / 不喜欢 ${suggestion.optInt("dislikes")}")
            if (suggestion.str("sentiment") == "LIKE") FarmButton("确认加入喜欢的口味", {
                vm.action("偏好已确认", onSuccess = refresh) {
                    val person = profiles.first { it.getLong("id").toString() == profile }
                    LocalApi.objectRequest("POST", "/profiles/$profile/flavor-suggestions/confirm",
                        JSONObject().put("expectedVersion", person.getLong("version")).put("flavor", suggestion.str("flavor")))
                }
            }, primary = false, busy = vm.state.submitting)
        }
    }
}
