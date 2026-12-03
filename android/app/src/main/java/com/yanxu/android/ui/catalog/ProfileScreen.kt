package com.yanxu.android.ui.catalog

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.FoodViewModel
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun ProfileScreen(vm: FoodViewModel) {
    var profiles by remember { mutableStateOf(emptyList<JSONObject>()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    var query by rememberSaveable { mutableStateOf("") }
    var showExamples by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<Long?>(null) }
    var archiveId by rememberSaveable { mutableStateOf<Long?>(null) }
    var originalJson by rememberSaveable { mutableStateOf<String?>(null) }
    var editJson by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(loadAttempt) {
        loading = true
        error = null
        try {
            profiles = vm.repository.profiles()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        } finally {
            loading = false
        }
    }

    fun edit(row: JSONObject?) {
        vm.clearReceipt()
        val start = row ?: JSONObject().put("ageGroup", "未指定").put("gender", "UNSPECIFIED").put("avatarMode", "AUTO")
        originalJson = start.toString()
        editJson = originalJson
    }
    fun closeEditor() {
        editJson = null
        originalJson = null
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        val shown = profiles.filter { it.str("displayName").contains(query.trim(), ignoreCase = true) }
        if (profiles.size > 8 || query.isNotBlank()) {
            Box(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                PersonTextField("搜索称呼", query, { query = it })
            }
        }
        LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp).testTag("profile-list"),
            contentPadding = PaddingValues(vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            error?.let { message -> item { Notice(message) { loadAttempt++ } } }
            vm.state.receipt?.let { message -> item { Text(message, style = MaterialTheme.typography.bodyMedium, color = FarmColors.OliveDark) } }
            if (loading && profiles.isEmpty()) item { BusyState() }
            if (!loading && profiles.isEmpty() && error == null) item {
                Text("还没有人员档案", style = MaterialTheme.typography.titleLarge)
                Text("建档后，可以在安排聚餐时直接选人", color = FarmColors.Quiet)
            }
            if (profiles.isNotEmpty() && shown.isEmpty()) item { Text("没有符合条件的人员", color = FarmColors.Quiet) }
            items(shown.chunked(2), key = { row -> row.first().getLong("id") }) { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { person -> key(person.getLong("id")) {
                        FarmPanel(Modifier.weight(1f).testTag("profile-${person.getLong("id")}")
                            .clickable(role = Role.Button) { selectedId = person.getLong("id") }, padding = 8.dp) {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { PersonAvatar(person, 132) }
                            Text(person.str("displayName"), Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleLarge,
                                textAlign = TextAlign.Center)
                        }
                    } }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        HorizontalDivider(color = FarmColors.Border)
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FarmButton("使用示例人物", { showExamples = true }, Modifier.weight(1f), primary = false)
            FarmButton("新建档案", { edit(null) }, Modifier.weight(1f), icon = Glyph.Plus)
        }
    }

    if (showExamples) {
        PersonPanel("示例人物", { if (!vm.state.submitting) showExamples = false }) {
            FarmPage {
                ProfileTemplatePicker(vm) { showExamples = false; loadAttempt++ }
                vm.state.error?.let { Notice(it) }
            }
        }
    }

    val selected = profiles.firstOrNull { it.optLong("id") == selectedId }
    if (selected != null && editJson == null && archiveId == null && !showExamples) {
        ProfileReadDetails(selected, onEdit = { edit(selected) },
            onArchive = { archiveId = selectedId }, onClose = { selectedId = null })
    }

    val base = originalJson
    val draft = editJson
    if (base != null && draft != null) {
        ProfileEditor(
            base, draft, vm, onChange = { editJson = it },
            onClose = {
                closeEditor()
                if (vm.state.error?.contains("版本") == true) {
                    selectedId = null
                    loadAttempt++
                }
            },
            onSaved = { selectedId = null; query = ""; closeEditor(); loadAttempt++ },
        )
    }

    archiveId?.let { id ->
        ConfirmDialog(
            "归档人员档案？", "归档后可在历史聚餐中查看此人的本餐资料", "归档",
            busy = vm.state.submitting, onDismiss = { archiveId = null },
            onConfirm = {
                vm.action("档案已归档", onSuccess = { selectedId = null; archiveId = null; loadAttempt++ }) {
                    LocalApi.objectRequest("DELETE", "/profiles/$id")
                }
            },
            error = vm.state.error,
        )
    }
}

@Composable
private fun ProfileEditor(
    originalJson: String, draftJson: String, vm: FoodViewModel,
    onChange: (String) -> Unit, onClose: () -> Unit, onSaved: () -> Unit,
) {
    val person = remember(draftJson) { JSONObject(draftJson) }
    val original = remember(originalJson) { JSONObject(originalJson) }
    val id = original.optLong("id").takeIf { it > 0L }
    val scroll = rememberScrollState()
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    var attempted by rememberSaveable { mutableStateOf(false) }
    var inputError by rememberSaveable { mutableStateOf<String?>(null) }
    val visibleError = inputError ?: vm.state.error.takeIf { attempted }
    LaunchedEffect(visibleError) {
        if (visibleError != null) scroll.animateScrollTo(0)
    }
    fun back() {
        if (vm.state.submitting) return
        if (originalJson == draftJson) onClose() else askDiscard = true
    }
    fun save() {
        if (vm.state.submitting) return
        askDiscard = false
        val request = try {
            profileWriteBody(original, person)
        } catch (e: IllegalArgumentException) {
            inputError = e.message
            return
        }
        inputError = null
        attempted = true
        vm.action("档案已保存", onSuccess = onSaved) {
            LocalApi.objectRequest(if (id == null) "POST" else "PUT", if (id == null) "/profiles" else "/profiles/$id", request)
        }
    }
    PersonPanel(if (id == null) "新建档案" else "编辑档案", ::back) {
        FarmPage(state = scroll, footer = {
            FarmButton("保存档案", ::save, busy = vm.state.submitting, icon = Glyph.Check)
        }) {
            visibleError?.let { Notice(it) }
            if (visibleError?.contains("版本") == true) {
                Text("当前输入已保留。可返回档案列表重新打开最新版本", color = FarmColors.Quiet)
            }
            PersonEditorFields(person, { next ->
                inputError = null
                attempted = false
                onChange(next.toString())
            })
        }
        if (askDiscard) {
            FarmUnsavedDialog("档案有尚未保存的修改", { askDiscard = false }, onClose, ::save, vm.state.submitting)
        }
    }
}

@Composable
private fun ProfileReadDetails(person: JSONObject, onEdit: () -> Unit, onArchive: () -> Unit, onClose: () -> Unit) {
    var sources by rememberSaveable { mutableStateOf(false) }
    var more by rememberSaveable { mutableStateOf(false) }
    var ingredientArt by remember { mutableStateOf(emptyMap<String, String>()) }
    LaunchedEffect(Unit) {
        try { ingredientArt = LocalApi.arrayRequest("/ingredients").objects().associate { it.str("name") to it.str("assetKey") } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* The stored restrictions remain readable without artwork. */ }
    }
    val restrictions = (person.personTextValues("allergies") + person.personTextValues("dietaryRestrictions") + person.dislikedNameValues()).distinct()
    PersonPanel("人员档案", onClose) {
        FarmPage(footer = { FarmButton("编辑档案", onEdit, icon = Glyph.Edit) }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PersonAvatar(person, 152)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(person.str("displayName"), style = MaterialTheme.typography.headlineSmall)
                    Text(person.str("ageGroup").ifBlank { "未指定年龄段" }, style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
                }
            }
            HorizontalDivider(color = FarmColors.Border)
            FarmExpandable("禁食", Glyph.Leaf, sources, { sources = !sources }) {
                PersonRestrictionLine("过敏", restrictionSummary(person.personTextValues("allergies")))
                PersonRestrictionLine("明确禁食", restrictionSummary(person.personTextValues("dietaryRestrictions")))
                PersonRestrictionLine("不喜欢（软偏好）", person.dislikedNames())
            }
            if (restrictions.isEmpty()) Text("未填写", style = MaterialTheme.typography.bodyLarge, color = FarmColors.Quiet)
            else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                restrictions.take(3).forEach { name ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        FarmIngredientArt(ingredientArt[name], name, Modifier.fillMaxWidth().height(64.dp))
                        Text(name, style = compactActionTextStyle(), textAlign = TextAlign.Center)
                    }
                }
            }
            if (restrictions.size > 3 && !sources) Text("共 ${restrictions.size} 项，展开查看来源", color = FarmColors.Quiet)
            val preferences = person.personTextValues("cuisinePreferences") + person.personTextValues("flavorPreferences")
            if (preferences.isNotEmpty()) {
                HorizontalDivider(color = FarmColors.Border)
                Text("偏好 · ${preferences.joinToString("、")}", style = MaterialTheme.typography.bodyLarge)
            }
            HorizontalDivider(color = FarmColors.Border)
            FarmExpandable("更多", Glyph.List, more, { more = !more }) {
                personGenderChoices[person.str("gender")]?.let { Text("性别 · $it") }
                person.str("hometown").takeIf(String::isNotBlank)?.let { Text("籍贯 · $it") }
                person.str("notes").takeIf(String::isNotBlank)?.let { Text(it) }
                TextButton(onClick = onArchive) { Text("归档人员档案", color = FarmColors.Error) }
            }
        }
    }
}

internal fun profileWriteBody(original: JSONObject, draft: JSONObject): JSONObject {
    val name = draft.str("displayName").trim()
    val age = draft.str("ageGroup").trim().ifBlank { "未指定" }
    require(name.isNotBlank()) { "请填写称呼" }
    require(name.length <= 80) { "称呼最多 80 个字符" }
    require(age.length <= 32) { "年龄段最多 32 个字符" }
    require(draft.str("hometown").length <= 80) { "籍贯最多 80 个字符" }
    require(draft.str("notes").length <= 500) { "备注最多 500 个字符" }
    val body = JSONObject()
        .put("displayName", name).put("ageGroup", age)
        .put("hometown", draft.opt("hometown") ?: JSONObject.NULL)
        .put("notes", draft.opt("notes") ?: JSONObject.NULL)
        .put("gender", draft.str("gender").ifBlank { "UNSPECIFIED" })
        .put("avatarMode", draft.str("avatarMode").ifBlank { "AUTO" })
        .put("avatarKey", draft.opt("avatarKey") ?: JSONObject.NULL)
    val arrayFields = listOf(
        "allergies" to "过敏", "dietaryRestrictions" to "禁食",
        "cuisinePreferences" to "菜系偏好", "flavorPreferences" to "口味偏好",
    )
    arrayFields.forEach { (key, label) ->
        val values = draft.personTextValues(key)
        require(values.joinToString("|").length <= 500) { "${label}最多 500 个字符，请精简后保存" }
        body.put(key, draft.optJSONArray(key) ?: JSONArray(values))
    }
    if (original.optLong("id") > 0) body.put("expectedVersion", original.getLong("version"))
    listOf("allergySelection", "dietarySelection").forEach { key ->
        val next = draft.optJSONObject(key)
        if (next != null && next.toString() != original.optJSONObject(key)?.toString()) body.put(key, JSONObject(next.toString()))
    }
    val dislikes = draft.longList("dislikedIngredientIds")
    // The profile API preserves the relation when the field is omitted.
    if (dislikes != original.longList("dislikedIngredientIds")) {
        require(dislikes.size <= 200) { "不喜欢的食材最多选择 200 项" }
        body.put("dislikedIngredientIds", JSONArray(dislikes))
    }
    return body
}
