package com.yanxu.android.ui.meal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.warmSheetProperties
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** New profile selection has a UI identity while the server resolves its participant key. */
fun personDraftFromJson(person: JSONObject): PeopleDraftPerson {
    val copy = JSONObject(person.toString())
    val profileId = if (!copy.isNull("profileId")) copy.optLong("profileId") else if (!copy.isNull("id")) copy.optLong("id") else null
    profileId?.let { copy.put("profileId", it) }
    val serverKey = copy.str("participantKey").ifBlank { null }
    val key = serverKey ?: copy.str("uiDraftKey").ifBlank { UUID.randomUUID().toString() }
    copy.put("uiDraftKey", key)
    return PeopleDraftPerson(key, profileId, copy.toString())
}

fun peopleFlowFromJson(value: String): OrderedPeopleDraft {
    val json = JSONObject(value)
    return OrderedPeopleDraft(json.list("people").map(::personDraftFromJson), json.list("removed").map(::personDraftFromJson))
}

fun OrderedPeopleDraft.savedJson(): String = JSONObject()
    .put("people", JSONArray(people.map { JSONObject(it.snapshot) }))
    .put("removed", JSONArray(removed.map { JSONObject(it.snapshot) })).toString()

fun OrderedPeopleDraft.requestParticipants(): JSONArray = JSONArray(people.map { item ->
    normalizedPersonSnapshot(JSONObject(item.snapshot)).apply {
        remove("uiDraftKey")
        remove("id")
        remove("retained")
        // A catalog profile can return null notes, while a meal snapshot requires a string.
        put("notes", str("notes"))
        personDraftIssue(this)?.let { throw IllegalArgumentException(it) }
    }
})

private fun personDraftIssue(person: JSONObject): String? {
    val name = person.str("displayName")
    val age = person.str("ageGroup")
    return when {
        name.isBlank() -> "请填写本餐人员的称呼"
        name.length > 80 -> "人员称呼最多 80 字，请编辑「$name」的称呼"
        age.isBlank() -> "请为「$name」选择年龄段，可选未指定"
        age.length > 32 -> "年龄描述最多 32 字，请编辑「$name」的年龄段"
        person.str("notes").length > 2000 -> "备注最多 2000 字，请缩短「$name」的备注"
        else -> null
    }
}

@Composable
fun PeopleEditor(
    flow: OrderedPeopleDraft,
    onChange: (OrderedPeopleDraft) -> Unit,
    profiles: List<JSONObject>,
    profilesLoading: Boolean = false,
    profileError: String? = null,
    onReloadProfiles: () -> Unit = {},
    ingredients: List<JSONObject>? = null,
    occasion: String = "家庭聚餐",
    suggestedPeople: Int? = occasionPeopleSuggestion(occasion),
    initiallyOpen: Boolean = false,
    editable: Boolean = true,
    sceneHeight: androidx.compose.ui.unit.Dp = 340.dp,
    modifier: Modifier = Modifier,
    fitSceneToSpace: Boolean = false,
) {
    var pickerJson by rememberSaveable { mutableStateOf(if (initiallyOpen) flow.savedJson() else null) }
    var pickerTarget by rememberSaveable { mutableStateOf<Int?>(null) }
    var adding by rememberSaveable { mutableStateOf(flow.people.isEmpty()) }
    var keptSuggestion by rememberSaveable(occasion, flow.people.size) { mutableStateOf(false) }
    var readKey by rememberSaveable { mutableStateOf<String?>(null) }
    var editorJson by rememberSaveable { mutableStateOf<String?>(null) }
    var editorKey by rememberSaveable { mutableStateOf<String?>(null) }
    var undo by rememberSaveable { mutableStateOf<String?>(null) }
    var rosterOpen by rememberSaveable { mutableStateOf(false) }
    val rows = remember(flow.people) { flow.people.map { JSONObject(it.snapshot) } }

    fun change(next: OrderedPeopleDraft) {
        if (next != flow) {
            undo = flow.savedJson()
            onChange(next)
        }
    }
    fun openPicker(target: Int? = null) {
        pickerJson = flow.savedJson()
        pickerTarget = target
        adding = flow.people.isEmpty() || (target != null && flow.people.size < target)
    }
    fun closePicker() {
        pickerJson = null
        pickerTarget = null
    }
    fun openPerson(key: String) {
        val person = flow.people.firstOrNull { it.key == key } ?: return
        if (editable) {
            editorKey = key
            editorJson = person.snapshot
        } else {
            readKey = key
        }
    }
    fun closePerson() {
        editorJson = null
        editorKey = null
    }

    val addPerson = if (editable) ({ openPicker() }) else null
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (fitSceneToSpace) {
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                if (maxHeight >= 170.dp) {
                    ArrangementDiningTable(rows, maxHeight, ::openPerson, addPerson, fitHeight = true)
                }
            }
        } else ArrangementDiningTable(rows, sceneHeight, ::openPerson, addPerson)
        if (editable || fitSceneToSpace && rows.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (editable) {
                    TextButton(onClick = { openPicker() }, modifier = Modifier.weight(1f).testTag("meal-people-picker")) {
                        AppIcon(Glyph.People, Modifier.size(22.dp), FarmColors.Quiet)
                        Spacer(Modifier.width(8.dp))
                        Text(if (rows.isEmpty()) "选择用餐人员" else "${rows.size} 位 · 添加或调整",
                            modifier = Modifier.weight(1f, fill = false), style = compactActionTextStyle())
                    }
                }
                if (fitSceneToSpace && rows.isNotEmpty()) IconAction(Glyph.List, "查看本餐座位", { rosterOpen = true })
                undo?.let { saved ->
                    TextButton(onClick = { onChange(peopleFlowFromJson(saved)); undo = null }) { Text("撤回") }
                }
            }
        }
        if (editable && !keptSuggestion && suggestedPeople != null && suggestedPeople != rows.size) {
            FarmPanel(Modifier.fillMaxWidth()) {
                Text("双人晚餐建议 $suggestedPeople 位，当前 ${rows.size} 位", style = MaterialTheme.typography.bodyMedium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (rows.isNotEmpty()) TextButton(onClick = { keptSuggestion = true }, modifier = Modifier.weight(1f)) {
                        Text("保留 ${rows.size} 位")
                    }
                    TextButton(onClick = { openPicker(suggestedPeople) }, modifier = Modifier.weight(1f)) { Text("调整人员") }
                }
            }
        }
    }

    if (rosterOpen) PersonPanel("本餐座位", { rosterOpen = false }) {
        FarmPage {
            flow.people.forEach { person ->
                FarmRow(JSONObject(person.snapshot).str("displayName"), Glyph.Person, {
                    rosterOpen = false
                    openPerson(person.key)
                })
            }
        }
    }

    val staged = remember(pickerJson) { pickerJson?.let(::peopleFlowFromJson) }
    if (editable && staged != null && editorJson == null) {
        MealPeoplePicker(
            original = flow, draft = staged, target = pickerTarget, adding = adding,
            profiles = profiles, profilesLoading = profilesLoading, profileError = profileError,
            onReloadProfiles = onReloadProfiles,
            onChange = { pickerJson = it.savedJson() },
            onAdd = { adding = true },
            onNewGuest = { editorJson = newGuestPerson("").toString() },
            onConfirm = {
                val selected = staged.people.associateBy { it.key }
                val retained = flow.people.mapNotNull { selected[it.key] }
                val originalKeys = flow.people.mapTo(mutableSetOf()) { it.key }
                change(staged.copy(people = retained + staged.people.filter { it.key !in originalKeys }))
                closePicker()
            },
            onDismiss = ::closePicker,
        )
    }

    if (editable) editorJson?.let { serialized ->
        val person = remember(serialized) { JSONObject(serialized) }
        val key = editorKey
        val index = flow.people.indexOfFirst { it.key == key }
        val draftIssue = personDraftIssue(person)
        var attempted by rememberSaveable(key) { mutableStateOf(false) }
        val editScroll = rememberScrollState()
        LaunchedEffect(attempted) {
            if (attempted) editScroll.scrollTo(0)
        }
        PersonPanel(if (key == null) "添加本餐人员" else "编辑本餐人员", ::closePerson) {
            FarmPage(state = editScroll, footer = {
                FarmButton(
                    if (key == null) "加入本餐" else "保存人员",
                    onClick = {
                        if (draftIssue != null) {
                            attempted = true
                        } else if (key == null && staged != null) {
                            pickerJson = staged.add(personDraftFromJson(person)).savedJson()
                            closePerson()
                        } else if (key != null && index >= 0) {
                            change(flow.update(key, serialized))
                            closePerson()
                        }
                    },
                    modifier = Modifier.testTag(if (key == null) "guest-save" else "person-save"),
                    icon = if (key == null) Glyph.Plus else Glyph.Check,
                )
            }) {
                if (attempted && draftIssue != null) {
                    Text(draftIssue, color = FarmColors.Error, style = MaterialTheme.typography.bodyMedium)
                }
                PersonEditorFields(person, { editorJson = it.toString() }, ingredients)
                if (key != null && index >= 0) {
                    HorizontalDivider(color = FarmColors.Border)
                    Text("本餐座位", style = MaterialTheme.typography.titleMedium)
                    if (flow.people.size > 1) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FarmButton("上移", {
                                change(flow.update(key, serialized).move(key, -1))
                                closePerson()
                            }, Modifier.weight(1f), primary = false, enabled = index > 0 && draftIssue == null)
                            FarmButton("下移", {
                                change(flow.update(key, serialized).move(key, 1))
                                closePerson()
                            }, Modifier.weight(1f), primary = false, enabled = index < flow.people.lastIndex && draftIssue == null)
                        }
                    }
                    TextButton(onClick = { change(flow.remove(setOf(key))); closePerson() }) {
                        Text("移除此人", color = FarmColors.Error)
                    }
                }
            }
        }
    }

    readKey?.let { id ->
        flow.people.firstOrNull { it.key == id }?.let { item ->
            PersonReadDetails(JSONObject(item.snapshot), onClose = { readKey = null })
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MealPeoplePicker(
    original: OrderedPeopleDraft,
    draft: OrderedPeopleDraft,
    target: Int?,
    adding: Boolean,
    profiles: List<JSONObject>,
    profilesLoading: Boolean,
    profileError: String?,
    onReloadProfiles: () -> Unit,
    onChange: (OrderedPeopleDraft) -> Unit,
    onAdd: () -> Unit,
    onNewGuest: () -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val candidates = remember(profiles) { profiles.map(::personDraftFromJson) }
    val selected = draft.people.mapTo(mutableSetOf()) { it.key }
    val initialRows = original.people + original.removed
    val localProfiles = initialRows.mapNotNullTo(mutableSetOf()) { it.profileId }
    val draftedProfiles = (draft.people + draft.removed).associateBy { it.profileId }
    val available = if (adding) candidates.filter { it.profileId !in localProfiles }.map {
        draftedProfiles[it.profileId] ?: it
    } else emptyList()
    val rows = (initialRows + available + draft.people + draft.removed).distinctBy { it.key }
    val people = remember(rows) { rows.associate { it.key to JSONObject(it.snapshot) } }
    val duplicateNames = people.values.groupingBy { it.str("displayName") }.eachCount()
    val fontScale = LocalDensity.current.fontScale
    ModalBottomSheet(properties = warmSheetProperties, onDismissRequest = onDismiss, sheetState = sheet, containerColor = FarmColors.Paper) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            val columnCount = if (maxWidth < 310.dp || fontScale > 1.3f) 2 else 3
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().heightIn(max = (maxHeight * .9f).coerceAtMost(640.dp)),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("选择用餐人员", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(onClick = onDismiss, modifier = Modifier.semantics { contentDescription = "取消选择" }) {
                        AppIcon(Glyph.Close, color = FarmColors.Ink)
                    }
                }
                if (target != null) {
                    Text("请保留 $target 位，已选 ${draft.people.size} 位", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
                }
                if (adding && profilesLoading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                if (adding && profileError != null) Notice("人员档案暂不可用。$profileError", onReloadProfiles)
                if (rows.isEmpty() && !profilesLoading && profileError == null) {
                    Text("还没有可选档案，可以新增本餐人员", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
                }
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    modifier = Modifier.weight(1f, fill = false).testTag("meal-people-grid"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rows, key = { it.key }) { item ->
                        val person = people.getValue(item.key)
                        val inMeal = item.key in selected
                        val duplicate = duplicateNames[person.str("displayName")]?.let { it > 1 } == true
                        val index = draft.people.indexOfFirst { it.key == item.key }
                        FarmPersonCard(
                            person = person,
                            onClick = { onChange(if (inMeal) draft.remove(setOf(item.key)) else draft.add(item)) },
                            modifier = Modifier.fillMaxWidth().testTag(item.profileId?.let { "people-profile-$it" } ?: "people-guest-${item.key}"),
                            selected = inMeal,
                            summary = if (duplicate) {
                                val identity = if (index >= 0) "本餐第 ${index + 1} 位" else if (item.profileId != null) "档案" else "本餐人员"
                                "$identity · ${person.str("ageGroup").ifBlank { "年龄未指定" }}"
                            } else null,
                        )
                    }
                }
                if (!adding) {
                    FarmButton("添加一位", onAdd, primary = false, icon = Glyph.Plus, modifier = Modifier.testTag("people-add-more"))
                } else {
                    FarmButton("新建本餐人员", onNewGuest, primary = false, icon = Glyph.Plus, modifier = Modifier.testTag("people-add-guest"))
                }
                FarmButton(
                    "确认人员", onConfirm, icon = Glyph.Check,
                    enabled = target == null || draft.people.size == target,
                    modifier = Modifier.testTag("people-confirm"),
                )
            }
        }
    }
}
