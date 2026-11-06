package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

@Composable fun CreateMealScreen(vm: FoodViewModel, edit: Boolean = false, initialStep: Int = 0, suggestedPeople: Int? = null, onCreated: (Long) -> Unit) {
    val current = if (edit) vm.state.meal else null
    val markDirty = LocalEditorDirty.current
    var step by rememberSaveable { mutableIntStateOf(initialStep.coerceIn(0, 1)) }
    var title by rememberSaveable { mutableStateOf(current?.title.orEmpty()) }
    var occasion by rememberSaveable { mutableStateOf(current?.occasion ?: "家庭聚餐") }
    var occasionEdited by rememberSaveable { mutableStateOf(false) }
    var serveAt by rememberSaveable { mutableStateOf(current?.serveAt.orEmpty()) }
    var budget by rememberSaveable { mutableStateOf(current?.budget.orEmpty()) }
    var peopleJson by rememberSaveable { mutableStateOf(OrderedPeopleDraft(current?.participants.orEmpty().map { personDraftFromJson(it.snapshotJson()) }).savedJson()) }
    val people = peopleFlowFromJson(peopleJson)
    var targetDishCount by rememberSaveable { mutableStateOf(current?.targetDishCount?.toString().orEmpty()) }
    var dishCountEdited by rememberSaveable { mutableStateOf(edit && current?.targetDishCount != null) }
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var profileError by remember { mutableStateOf<String?>(null) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var version by rememberSaveable { mutableLongStateOf(current?.version ?: 0L) }
    var preview by remember { mutableStateOf<JSONObject?>(null) }
    var previewBusy by remember { mutableStateOf(false) }
    var previewError by remember { mutableStateOf<String?>(null) }
    var previewAttempt by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    fun change() { markDirty(true); error = null; preview = null }
    LaunchedEffect(loadAttempt) {
        loading = true; profileError = null
        try { profiles = vm.repository.profiles() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { profileError = readableError(e) }
        finally { loading = false }
    }
    LaunchedEffect(edit) {
        if (!edit) try {
            val defaults = LocalApi.objectRequest("GET", "/preferences")
            if (!occasionEdited && occasion == "家庭聚餐") occasion = defaults.str("defaultOccasion").ifBlank { "家庭聚餐" }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    LaunchedEffect(people.people.size) { if (!edit && !dishCountEdited) targetDishCount = (people.people.size + 1).coerceIn(1, 12).toString() }
    fun requestBody(): JSONObject = JSONObject().put("title", title).put("occasion", occasion)
        .put("serveAt", serveAt.ifBlank { null } ?: JSONObject.NULL).put("budgetAmount", nonNegativeNumber(budget, "预算") ?: JSONObject.NULL)
        .put("profileIds", JSONArray()).put("guests", JSONArray()).put("participants", people.requestParticipants())
        .put("restrictionsConfirmed", true).put("targetDishCount", resolvePeopleDishCount(edit, dishCountEdited, targetDishCount) ?: JSONObject.NULL)
        .apply { if (edit) put("expectedVersion", version) }
    LaunchedEffect(step) { scroll.scrollTo(0) }
    LaunchedEffect(step, previewAttempt, version) {
        if (edit && step == 2 && current != null) {
            previewBusy = true; preview = null; previewError = null
            try { preview = LocalApi.objectRequest("POST", "/meals/${current.id}/edit-preview", requestBody()) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { previewError = readableError(e) }
            finally { previewBusy = false }
        }
    }
    PageColumn(state = scroll) {
        Text("${step + 1} / 3 · ${listOf("基本安排", "用餐人员", if (current == null) "核对创建" else "核对修改")[step]}", style = MaterialTheme.typography.titleMedium, color = FoodColors.Secondary)
        error?.let { Notice(it) }
        vm.state.error?.let { Notice(it, vm::refresh) }
        when (step) {
            0 -> SoftSurface(Modifier.fillMaxWidth()) {
                Text(if (edit) "本餐安排" else "准备一次相聚", style = MaterialTheme.typography.headlineLarge)
                InputField("聚餐名称", title, { title = it; change() })
                val occasions = listOf("家庭聚餐", "双人晚餐", "周末家宴", "朋友聚餐", "生日", "春节团圆", "中秋聚餐", "自带菜聚会", "商务宴请")
                ChoiceField("用餐场合", if (occasion in occasions) occasion else "自定义", (occasions + "自定义").map { it to it }) {
                    occasionEdited = true; occasion = if (it == "自定义") "" else it; change()
                }
                if (occasion !in occasions) InputField("自定义场合", occasion, { occasionEdited = true; occasion = it; change() })
                Text("场合不会自动增加或减少人员。只有双人晚餐提供 2 人建议，需在下一步主动安排。", color = FoodColors.Secondary)
                DateTimeField(serveAt) { serveAt = it; change() }
                InputField("预算（元，可不填）", budget, { budget = it; change() }, numeric = true)
            }
            1 -> {
                if (suggestedPeople != null) Text("这里保留菜单向导的人数建议；本餐场合仍为“$occasion”，不会因建议自动改写。", color = FoodColors.Secondary)
                PeopleEditor(people, { peopleJson = it.savedJson(); change() }, profiles, loading, profileError, { loadAttempt++ }, occasion = occasion,
                    suggestedPeople = suggestedPeople ?: occasionPeopleSuggestion(occasion))
                InputField("计划菜品数量（1–12 道）", targetDishCount, { targetDishCount = it; dishCountEdited = true; change() }, numeric = true)
                Text(if (edit) "保留本餐原有菜数设置；原来未设置时可继续留空，不会因打开人员编辑器自动改变。" else "菜数默认按实际人数 + 1 建议；这不会改变用餐人员。", color = FoodColors.Secondary)
            }
            else -> SoftSurface(Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.headlineLarge)
                Text(occasion); Text("开饭：${displayTime(serveAt)}"); Text("预算：${if (budget.isBlank()) "未设置" else "$budget 元"}")
                Text("${people.people.size} 人：" + people.people.joinToString("、") { JSONObject(it.snapshot).str("displayName") })
                Text("${if (targetDishCount.isBlank()) "保留原菜数设置" else "计划 $targetDishCount 道菜"}；过敏与禁食继续由后端检查，未填写信息仍需核对。", color = FoodColors.Secondary)
            }
        }
        if(edit&&step==2){
            if(previewBusy){Text("正在核对修改影响",color=FoodColors.Secondary);BusyState()}
            previewError?.let{Notice(it){previewAttempt++}}
            if(previewError?.contains("版本")==true)ActionButton("保留输入，按最新版本重新检查",{vm.action("已读取最新版本，请重新核对修改影响"){version=vm.repository.meal(current!!.id).version}},primary=false,busy=vm.state.submitting)
            preview?.let{impact->SoftSurface(Modifier.fillMaxWidth()){
                Text("这次修改会影响什么",style=MaterialTheme.typography.titleLarge)
                Text("人员：${impact.optInt("oldParticipantCount")} → ${impact.optInt("newParticipantCount")} 人")
                impact.textList("messages").forEach{Text(it,style=MaterialTheme.typography.bodyMedium)}
                if(impact.optBoolean("scheduleInvalidated"))Text("排程需要更新：${impact.str("scheduleInvalidationReason")}")
                impact.list("menuConflicts").forEach{Text("需要换菜：${it.str("recipeName")} · ${it.restrictionIssueText()}")}
                impact.list("menuWarnings").forEach{Text("偏好提醒：${it.str("recipeName")} · ${it.restrictionIssueText()}")}
                if(impact.list("unresolvedRestrictionDetails").isNotEmpty())impact.list("unresolvedRestrictionDetails").forEach{Text("未知映射，待核对：${it.restrictionIssueText()}")}
                else impact.textList("unresolvedRestrictions").forEach{Text("待核对：$it")}
                impact.list("servingSuggestions").forEach{Text("${it.str("recipeName")}：当前 ${numberText(it.str("currentServings"))} 份，建议 ${numberText(it.str("suggestedServings"))} 份")}
                if(impact.list("servingSuggestions").isNotEmpty())Text("份量建议供菜单调整时参考，保存人员不会擅自修改份量。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                impact.list("shoppingChanges").forEach{Text("${it.str("ingredientName")}待购：${numberText(it.str("currentRequestedQuantity"))} → ${numberText(it.str("suggestedRequestedQuantity"))} ${it.str("unit")}",style=MaterialTheme.typography.bodyMedium)}
                Text("已购买和已入库的记录会保留。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }}
        }
        if (step < 2) ActionButton("下一步", {
            try {
                require(title.isNotBlank() && occasion.isNotBlank()) { "请填写聚餐名称与场合" }; nonNegativeNumber(budget, "预算")
                if (step == 1) { require(people.people.isNotEmpty()) { "请至少添加一位用餐人员" }; requestBody() }
                step++; error = null
            } catch (e: Exception) { error = readableError(e) }
        }, enabled = (!edit || current != null) && !vm.state.submitting, icon = Glyph.Arrow)
        else ActionButton(if (edit) "保存本餐修改" else "创建聚餐", {
            vm.action(if (edit) "本餐已更新" else "聚餐已创建") {
                val result = LocalApi.objectRequest(if (edit) "PUT" else "POST", if (edit) "/meals/${current!!.id}" else "/meals", requestBody())
                markDirty(false); onCreated(result.getLong("id"))
            }
        }, enabled = !edit || (current != null && preview != null && !previewBusy), busy = vm.state.submitting)
        if (step > 0) ActionButton("上一步", { step-- }, primary = false, enabled = !vm.state.submitting)
    }
}
