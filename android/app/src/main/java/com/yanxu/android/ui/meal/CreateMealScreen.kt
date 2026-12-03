package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.ui.main.LocalEditorDirty
import com.yanxu.android.ui.main.LocalEditorSave
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDateTime

private const val defaultOccasion = "家庭聚餐"
private const val customOccasion = "自定义"
private val commonOccasions = listOf(
    "family" to defaultOccasion,
    "friends" to "朋友聚餐",
    "duo" to "双人晚餐",
)
private val otherOccasions = listOf("家常便饭", "周末家宴", "生日", "春节团圆", "中秋聚餐", "自带菜聚会", "商务宴请")

@Composable
fun CreateMealScreen(
    vm: FoodViewModel,
    edit: Boolean = false,
    initialStep: Int = 0,
    suggestedPeople: Int? = null,
    onCreatedWithAi: ((Long) -> Unit)? = null,
    onCreated: (Long) -> Unit,
) {
    val current = if (edit) vm.state.meal else null
    if (edit && current == null) {
        if (vm.state.loading) BusyState()
        else Notice("本餐资料暂不可用", vm::refresh)
        return
    }
    var submittingWithAi by remember { mutableStateOf(false) }
    val editable = current?.canEditArrangement() ?: true
    val markDirty = LocalEditorDirty.current
    val registerSave = LocalEditorSave.current
    var changed by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf(current?.title.orEmpty()) }
    var occasion by rememberSaveable { mutableStateOf(current?.occasion ?: defaultOccasion) }
    var occasionEdited by rememberSaveable { mutableStateOf(false) }
    var serveAt by rememberSaveable {
        mutableStateOf(if (current == null) mealDayTime(MealDay.TODAY, LocalDateTime.now()).toString() else current.serveAt)
    }
    var timeEdited by rememberSaveable { mutableStateOf(false) }
    var daySelection by rememberSaveable {
        mutableStateOf<String?>(if (current == null) initialDaySelection(serveAt) else null)
    }
    var budget by rememberSaveable { mutableStateOf(current?.budget.orEmpty()) }
    var peopleJson by rememberSaveable {
        mutableStateOf(OrderedPeopleDraft(current?.participants.orEmpty().map { personDraftFromJson(it.snapshotJson()) }).savedJson())
    }
    val people = remember(peopleJson) { peopleFlowFromJson(peopleJson) }
    var customDishCount by rememberSaveable { mutableStateOf(current?.targetDishCount?.toString()) }
    var clearDishCount by rememberSaveable { mutableStateOf(false) }
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var profilesLoading by remember { mutableStateOf(editable) }
    var profileError by remember { mutableStateOf<String?>(null) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var version by rememberSaveable { mutableLongStateOf(current?.version ?: 0L) }
    var arrangementsOpen by rememberSaveable { mutableStateOf(false) }
    var arrangementIssue by rememberSaveable { mutableStateOf<String?>(null) }
    var moreOccasions by rememberSaveable { mutableStateOf(false) }
    var customOccasionOpen by rememberSaveable { mutableStateOf(false) }
    var customOccasionDraft by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    var previewInput by rememberSaveable { mutableStateOf<String?>(null) }
    var previewAttempt by remember { mutableIntStateOf(0) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current

    fun change() {
        changed = true
        markDirty(true)
        error = null
        vm.clearReceipt()
    }

    LaunchedEffect(changed) { if (changed) markDirty(true) }
    LaunchedEffect(loadAttempt, editable) {
        if (!editable) return@LaunchedEffect
        profilesLoading = true
        profileError = null
        try {
            profiles = vm.repository.profiles()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            profileError = readableError(e)
        } finally {
            profilesLoading = false
        }
    }
    LaunchedEffect(edit) {
        if (!edit) try {
            val defaults = LocalApi.objectRequest("GET", "/preferences")
            if (!occasionEdited) occasion = defaults.str("defaultOccasion").ifBlank { defaultOccasion }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The local family-meal default remains usable when preferences are unavailable.
        }
    }
    fun selectOccasion(value: String) {
        occasionEdited = true
        occasion = value
        change()
    }

    fun requestBody(): JSONObject {
        val name = title.trim().ifBlank { occasion.trim() }
        require(occasion.isNotBlank()) { "请填写自定义场合，或选择一个已有场合" }
        require(occasion.trim().length <= 80) { "场合最多 80 字，请缩短场合名称" }
        if (name.length > 120) {
            val message = "聚餐名称最多 120 字，请缩短名称"
            arrangementIssue = message
            arrangementsOpen = true
            throw IllegalArgumentException(message)
        }
        require(people.people.isNotEmpty()) { "请从「添加一位」选择档案或添加本餐临时人员" }
        val now = LocalDateTime.now()
        val dateTime = parseMealTime(serveAt)
        val selectedTime = if (!edit && !timeEdited && dateTime?.isAfter(now) != true) {
            mealDayTime(MealDay.TODAY, now).toString()
        } else serveAt
        val amount = try {
            validateMealTime(serveAt, timeEdited, now)
            mealBudget(budget)
        } catch (e: IllegalArgumentException) {
            arrangementIssue = readableError(e)
            arrangementsOpen = true
            throw e
        }
        val count = resolvePeopleDishCount(customDishCount)
        return JSONObject()
            .put("title", name).put("occasion", occasion.trim())
            .put("serveAt", selectedTime.ifBlank { null } ?: JSONObject.NULL)
            .put("budgetAmount", amount ?: JSONObject.NULL)
            .put("profileIds", JSONArray()).put("guests", JSONArray())
            .put("participants", people.requestParticipants())
            .put("restrictionsConfirmed", true)
            .put("targetDishCount", count ?: JSONObject.NULL)
            .apply {
                if (edit) {
                    put("expectedVersion", version)
                    if (clearDishCount) put("clearTargetDishCount", true)
                }
            }
    }

    fun save(body: JSONObject, withAi: Boolean = false) {
        submittingWithAi = withAi
        var savedId = 0L
        vm.action(if (edit) "本餐已更新" else "聚餐已创建", onSuccess = {
            previewInput = null
            changed = false
            markDirty(false)
            if (withAi && onCreatedWithAi != null) onCreatedWithAi(savedId) else onCreated(savedId)
        }, refreshBeforeSuccess = edit) {
            val response = if (current == null) LocalApi.objectRequest("POST", "/meals", body)
            else LocalApi.objectRequest("PUT", "/meals/${current.id}", body)
            savedId = response.getLong("id")
        }
    }

    fun submit(withAi: Boolean = false) {
        if (!editable || vm.state.submitting || previewInput != null) return
        keyboard?.hide()
        focus.clearFocus()
        val body = try {
            requestBody()
        } catch (e: IllegalArgumentException) {
            error = readableError(e)
            return
        }
        error = null
        if (edit) {
            vm.clearReceipt()
            previewInput = body.toString()
        } else save(body, withAi)
    }

    val currentSave by rememberUpdatedState(newValue = { submit() })
    val canRegisterSave = editable && previewInput == null && !arrangementsOpen && !vm.state.submitting
    DisposableEffect(registerSave, canRegisterSave) {
        if (canRegisterSave) registerSave { currentSave() }
        onDispose { if (canRegisterSave) registerSave(null) }
    }

    FarmPage(scrollable = false, footer = if (editable) {{
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { arrangementIssue = null; arrangementsOpen = true }, enabled = !vm.state.submitting,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("meal-more-arrangements"),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp)) {
                AppIcon(Glyph.Clock, Modifier.size(20.dp), FarmColors.Olive)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("时间、预算与菜数", style = MaterialTheme.typography.labelLarge)
                    val budgetText = numberText(budget).takeIf(String::isNotBlank)?.let { "¥$it" } ?: "预算未设"
                    val countText = customDishCount?.let { "$it 道" } ?: "自动配菜数"
                    Text("${displayTime(serveAt)} · $budgetText · $countText", maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                }
                AppIcon(Glyph.Next, Modifier.size(16.dp), FarmColors.Quiet)
            }
            if (!edit && onCreatedWithAi != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FarmButton("自己搭", { submit() }, Modifier.weight(1f).testTag("meal-submit"),
                        enabled = !vm.state.submitting, busy = vm.state.submitting && !submittingWithAi, large = true)
                    FarmButton("AI搭", { submit(withAi = true) }, Modifier.weight(1f), primary = false,
                        enabled = !vm.state.submitting, busy = vm.state.submitting && submittingWithAi, large = true)
                }
            } else {
                FarmButton(if (edit) "保存安排" else "自己搭", { submit() },
                    modifier = Modifier.testTag("meal-submit"), busy = vm.state.submitting,
                    icon = if (edit) Glyph.Check else Glyph.Arrow, large = true)
            }
        }
    }} else null) {
        error?.let { Text(it, color = FarmColors.Error, style = MaterialTheme.typography.bodyMedium) }
        vm.state.error?.let { Notice(it, vm::refresh) }
        if (!editable) {
            Text(current.title, style = MaterialTheme.typography.headlineSmall)
            Text(current.capabilities?.editArrangementReason?.ifBlank { null } ?: "本餐已开始执行，人员快照可查看",
                color = FarmColors.Quiet, style = MaterialTheme.typography.bodyMedium)
        } else {
            val custom = occasion.takeIf { selected ->
                selected.isNotBlank() && commonOccasions.none { it.second == selected } && selected !in otherOccasions
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(custom ?: "聚餐场合", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { moreOccasions = true }) { Text("更多场合") }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val visibleOccasions = if (occasion in otherOccasions)
                    listOf("family" to occasion) + commonOccasions.drop(1) else commonOccasions
                visibleOccasions.forEach { (tag, value) ->
                    FarmChoice(value, occasion == value, { selectOccasion(value) }, Modifier.weight(1f).testTag("meal-occasion-$tag"))
                }
            }
        }

        PeopleEditor(
            flow = people, onChange = { peopleJson = it.savedJson(); change() },
            profiles = profiles, profilesLoading = profilesLoading, profileError = profileError,
            onReloadProfiles = { loadAttempt++ }, occasion = occasion,
            suggestedPeople = suggestedPeople ?: occasionPeopleSuggestion(occasion),
            initiallyOpen = initialStep == 1 && editable, editable = editable,
            modifier = Modifier.weight(1f), fitSceneToSpace = true,
        )
    }

    if (arrangementsOpen) {
        val settings = MealArrangementDraft(title, serveAt, budget, customDishCount, timeEdited, daySelection)
        MealArrangementDialog(settings, arrangementIssue, onDismiss = { arrangementsOpen = false }) { result ->
            if (settings != result) {
                title = result.title
                serveAt = result.serveAt
                budget = result.budget
                if (settings.count != result.count) {
                    customDishCount = result.count
                    clearDishCount = result.count == null
                }
                timeEdited = result.timeEdited
                daySelection = result.daySelection
                change()
            }
            arrangementsOpen = false
        }
    }

    if (moreOccasions) {
        AlertDialog(
            onDismissRequest = { moreOccasions = false }, title = { Text("更多场合") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    (commonOccasions.map { it.second } + otherOccasions + customOccasion).distinct().forEach { value ->
                        FarmChoice(value, occasion == value, {
                            moreOccasions = false
                            if (value == customOccasion) {
                                customOccasionDraft = occasion.takeUnless { selected ->
                                    commonOccasions.any { it.second == selected } || selected in otherOccasions
                                }.orEmpty()
                                customOccasionOpen = true
                            } else selectOccasion(value)
                        }, Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = { TextButton(onClick = { moreOccasions = false }) { Text("关闭") } },
        )
    }
    if (customOccasionOpen) AlertDialog(
        onDismissRequest = { customOccasionOpen = false }, title = { Text("自定义场合") },
        text = { InputField("场合名称", customOccasionDraft, { customOccasionDraft = it }) },
        confirmButton = {
            TextButton(enabled = customOccasionDraft.trim().length in 1..80, onClick = {
                selectOccasion(customOccasionDraft.trim())
                customOccasionOpen = false
            }) { Text("确定") }
        }, dismissButton = { TextButton(onClick = { customOccasionOpen = false }) { Text("取消") } },
    )
    if (current != null) previewInput?.let { serialized ->
        MealEditReview(
            vm, current.id, serialized, previewAttempt,
            onDismiss = { previewInput = null },
            onRetry = { previewAttempt++ },
            onRefreshVersion = {
                vm.action("已更新聚餐，请再核对") {
                    version = vm.repository.meal(current.id).version
                    previewInput = JSONObject(serialized).put("expectedVersion", version).toString()
                    previewAttempt++
                }
            },
            onSave = { save(JSONObject(serialized)) },
        )
    }
}

private fun initialDaySelection(value: String): String {
    val date = LocalDateTime.parse(value).toLocalDate()
    return if (date == LocalDateTime.now().toLocalDate()) MealDay.TODAY.name else MealDay.TOMORROW.name
}

private data class MealArrangementDraft(
    val title: String,
    val serveAt: String,
    val budget: String,
    val count: String?,
    val timeEdited: Boolean,
    val daySelection: String?,
)

private fun parseMealTime(value: String): LocalDateTime? = runCatching { LocalDateTime.parse(value) }.getOrNull()

private fun validateMealTime(value: String, timeEdited: Boolean, now: LocalDateTime) {
    require(!timeEdited || value.isBlank() || parseMealTime(value)?.isAfter(now) == true) {
        "开饭时间已过，请选择将来的日期或更改具体时间"
    }
}

private fun mealBudget(value: String): BigDecimal? = nonNegativeNumber(value, "预算").also { amount ->
    require(amount == null || amount <= BigDecimal("9999999999.99") && amount.stripTrailingZeros().scale() <= 2) {
        "预算须在 0 到 9999999999.99 元之间，最多填写两位小数"
    }
}

@Composable
private fun MealArrangementDialog(
    settings: MealArrangementDraft, initialError: String?,
    onDismiss: () -> Unit, onApply: (MealArrangementDraft) -> Unit,
) {
    var title by rememberSaveable { mutableStateOf(settings.title) }
    var time by rememberSaveable { mutableStateOf(settings.serveAt) }
    var budget by rememberSaveable { mutableStateOf(settings.budget) }
    var count by rememberSaveable { mutableStateOf(settings.count) }
    var timeEdited by rememberSaveable { mutableStateOf(settings.timeEdited) }
    var daySelection by rememberSaveable { mutableStateOf(settings.daySelection) }
    var error by rememberSaveable { mutableStateOf(initialError) }
    val contentScroll = rememberScrollState()
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    LaunchedEffect(error) { if (error != null) contentScroll.scrollTo(0) }

    AlertDialog(
        modifier = Modifier.testTag("meal-arrangements-dialog"),
        onDismissRequest = onDismiss,
        title = { Text("时间、预算与菜数") },
        text = {
            Column(Modifier.verticalScroll(contentScroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                error?.let { Text(it, color = FarmColors.Error, style = MaterialTheme.typography.bodySmall) }
                InputField("聚餐名称（可选）", title, { title = it; error = null })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MealDay.entries.forEach { day ->
                        FarmChoice(day.label, daySelection == day.name, {
                            val now = LocalDateTime.now()
                            val next = mealDayTime(day, now)
                            time = next.toString()
                            timeEdited = true
                            daySelection = if (day == MealDay.TODAY && next.toLocalDate() != now.toLocalDate()) MealDay.TOMORROW.name else day.name
                            error = null
                        }, Modifier.weight(1f).testTag("meal-day-${day.name.lowercase()}"))
                    }
                }
                DateTimeField(time) { time = it; timeEdited = true; daySelection = null; error = null }
                InputField("预算（元，可不填）", budget, { budget = it; error = null }, numeric = true)
                MealDishCount(count?.toIntOrNull()) { count = it?.toString(); error = null }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                keyboard?.hide()
                focus.clearFocus()
                try {
                    require(title.trim().length <= 120) { "聚餐名称最多 120 字，请缩短名称" }
                    validateMealTime(time, timeEdited, LocalDateTime.now())
                    mealBudget(budget)
                    onApply(MealArrangementDraft(title.trim(), time, budget.trim(), count, timeEdited, daySelection))
                } catch (e: IllegalArgumentException) {
                    error = readableError(e)
                }
            }) { Text("应用安排") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        containerColor = FarmColors.Surface,
    )
}

@Composable
private fun MealDishCount(count: Int?, onChange: (Int?) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("目标菜数", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton(
            onClick = { onChange(count?.minus(1)?.takeIf { it > 0 }) }, enabled = count != null,
            modifier = Modifier.testTag("meal-dishes-decrease").semantics {
                contentDescription = if (count == 1) "恢复自动菜数" else "减少目标菜数"
            },
        ) {
            Text("−", style = MaterialTheme.typography.titleLarge)
        }
        Text(count?.toString() ?: "自动", style = MaterialTheme.typography.labelMedium)
        IconButton(
            onClick = { onChange((count ?: 0) + 1) }, enabled = count != 12,
            modifier = Modifier.testTag("meal-dishes-increase").semantics { contentDescription = "增加目标菜数" },
        ) {
            AppIcon(Glyph.Plus, color = FarmColors.Ink)
        }
    }
}

@Composable
private fun MealEditReview(
    vm: FoodViewModel,
    mealId: Long,
    serialized: String,
    attempt: Int,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onRefreshVersion: () -> Unit,
    onSave: () -> Unit,
) {
    var preview by remember(serialized, attempt) { mutableStateOf<JSONObject?>(null) }
    var busy by remember(serialized, attempt) { mutableStateOf(true) }
    var error by remember(serialized, attempt) { mutableStateOf<String?>(null) }
    var attemptedSave by remember(serialized, attempt) { mutableStateOf(false) }
    LaunchedEffect(serialized, attempt) {
        try {
            preview = LocalApi.objectRequest("POST", "/meals/$mealId/edit-preview", JSONObject(serialized))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        } finally {
            busy = false
        }
    }
    val failure = error ?: vm.state.error.takeIf { attemptedSave }
    AlertDialog(
        onDismissRequest = { if (!vm.state.submitting) onDismiss() },
        title = { Text("核对修改") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) BusyState()
                failure?.let {
                    Text(it, color = FarmColors.Error)
                    if ("版本" in it || "重新核对" in it) {
                        TextButton(onClick = onRefreshVersion, enabled = !vm.state.submitting) { Text("重新核对") }
                    } else TextButton(onClick = onRetry) { Text("重试核对") }
                }
                preview?.let { MealEditImpact(it) }
            }
        },
        confirmButton = {
            TextButton(onClick = { attemptedSave = true; onSave() }, enabled = preview != null && !busy && !vm.state.submitting && failure == null,
                modifier = Modifier.testTag("meal-edit-confirm")) {
                Text(if (vm.state.submitting) "正在保存" else "保存本餐修改")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !vm.state.submitting) { Text("继续编辑") } },
    )
}

@Composable
private fun MealEditImpact(impact: JSONObject) {
    val oldCount = impact.optInt("oldParticipantCount")
    val newCount = impact.optInt("newParticipantCount")
    if (oldCount != newCount) Text("用餐人员：$oldCount 人 → $newCount 人")
    if (impact.textList("changedFields").isEmpty()) Text("当前安排没有变化")
    impact.textList("messages").forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    if (impact.optBoolean("scheduleInvalidated")) Text("排程需要更新：${impact.str("scheduleInvalidationReason")}")
    impact.list("menuConflicts").forEach { Text("需要换菜：${it.str("recipeName")} · ${it.restrictionIssueText()}") }
    impact.list("menuWarnings").forEach { Text("偏好提醒：${it.str("recipeName")} · ${it.restrictionIssueText()}") }
    val unresolved = impact.list("unresolvedRestrictionDetails")
    if (unresolved.isNotEmpty()) unresolved.forEach { Text("待核对：${it.restrictionIssueText()}") }
    else impact.textList("unresolvedRestrictions").forEach { Text("待核对：$it") }
    val servings = impact.list("servingSuggestions")
    servings.forEach { Text("${it.str("recipeName")}：当前 ${numberText(it.str("currentServings"))} 份，建议 ${numberText(it.str("suggestedServings"))} 份") }
    if (servings.isNotEmpty()) Text("份量建议可在菜单中采用", color = FarmColors.Quiet, style = MaterialTheme.typography.bodyMedium)
    impact.list("shoppingChanges").forEach {
        Text("${it.str("ingredientName")}待购：${numberText(it.str("currentRequestedQuantity"))} → ${numberText(it.str("suggestedRequestedQuantity"))} ${it.str("unit")}")
    }
    Text("已购买和已入库的记录会保留", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
}
