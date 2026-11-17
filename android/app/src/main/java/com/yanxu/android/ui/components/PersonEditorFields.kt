package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import org.json.JSONObject

private fun JSONObject.resolvedAvatarKey() = personAvatarKey(
    str("ageGroup"), str("gender"), str("avatarMode"), str("avatarKey"),
)

@Composable
fun PersonAvatar(person: JSONObject, size: Int = 64) {
    PixelAsset(person.resolvedAvatarKey(), "${person.str("displayName")}头像", Modifier.size(size.dp))
}

@Composable
fun PersonRestrictionLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Top) {
        val icon = when (label) {
            "明确禁食" -> Glyph.Close
            "不喜欢" -> Glyph.Leaf
            else -> Glyph.Info
        }
        AppIcon(icon, Modifier.size(18.dp), FarmColors.Quiet)
        Text("$label：$value", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
    }
}

fun JSONObject.dislikedNameValues(): List<String> {
    val names = list("dislikedIngredients")
    val ids = longList("dislikedIngredientIds")
    if (ids.isEmpty()) return names.map { it.str("name") }.filter(String::isNotBlank)
    val byId = names.associateBy { it.optLong("id") }
    return ids.map { id -> byId[id]?.str("name")?.ifBlank { null } ?: "标准食材 #$id" }
}

fun JSONObject.dislikedNames() = dislikedNameValues().joinToString("、").ifBlank { "未填写" }

/** Shared by the profile and meal snapshot editors. Only explicit edits replace fields. */
@Composable
fun PersonEditorFields(person: JSONObject, onChange: (JSONObject) -> Unit, ingredients: List<JSONObject>? = null) {
    var showAvatar by rememberSaveable { mutableStateOf(false) }
    var showRestrictions by rememberSaveable { mutableStateOf(false) }
    var showPreferences by rememberSaveable { mutableStateOf(false) }
    var showCustomAge by rememberSaveable { mutableStateOf(false) }
    val age = person.str("ageGroup")
    val gender = person.str("gender").ifBlank { "UNSPECIFIED" }
    fun set(key: String, value: Any) { onChange(JSONObject(person.toString()).put(key, value)) }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        PersonAvatar(person, 112)
        FarmRow("换头像", Glyph.Person, onClick = { showAvatar = true },
            summary = if (person.str("avatarMode") == "MANUAL") "自己选" else "自动匹配")
    }
    PersonTextField("称呼", person.str("displayName"), { set("displayName", it) })
    PersonOptions("年龄段", personAgeChoices.map { it to it }, age.ifBlank { "未指定" }) { value ->
        showCustomAge = false
        set("ageGroup", value)
    }
    if (showCustomAge || age !in personAgeChoices && age.isNotBlank()) {
        PersonTextField("自定义年龄段", age, { set("ageGroup", it) })
    } else {
        TextButton(onClick = { showCustomAge = true }) { Text("自定义年龄段") }
    }
    PersonOptions("性别（选填）", personGenderChoices.toList(), gender) { set("gender", it) }
    HorizontalDivider(color = FarmColors.Border)
    FarmRow("禁食", Glyph.Leaf, onClick = { showRestrictions = true }, summary = personRestrictionSummary(person))
    HorizontalDivider(color = FarmColors.Border)
    FarmRow("更多偏好", Glyph.List, onClick = { showPreferences = !showPreferences },
        summary = if (showPreferences) "收起" else null)
    if (showPreferences) {
        PersonTextField("籍贯", person.str("hometown"), { set("hometown", it) })
        PersonTextField("菜系偏好（逗号分隔）", person.personTextInput("cuisinePreferences"), { set("cuisinePreferences", it) })
        PersonTextField("口味偏好（逗号分隔）", person.personTextInput("flavorPreferences"), { set("flavorPreferences", it) })
        PersonTextField("备注", person.str("notes"), { set("notes", it) }, singleLine = false)
    }
    if (showAvatar) AvatarPicker(person, onClose = { showAvatar = false }) { avatar ->
        if (avatar.toString() != person.toString()) onChange(avatar)
        showAvatar = false
    }
    if (showRestrictions) PersonRestrictionsPicker(person, ingredients, onClose = { showRestrictions = false }) { updated ->
        if (updated.toString() != person.toString()) onChange(updated)
        showRestrictions = false
    }
}

private fun JSONObject.personTextInput(field: String) =
    if (opt(field) is org.json.JSONArray) textList(field).joinToString("、") else str(field)

@Composable
internal fun PersonTextField(label: String, value: String, onChange: (String) -> Unit, singleLine: Boolean = true) {
    OutlinedTextField(
        value, onChange, modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        label = { Text(label) }, singleLine = singleLine,
        shape = MaterialTheme.shapes.small,
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = FarmColors.Surface, focusedContainerColor = FarmColors.Surface,
            unfocusedBorderColor = FarmColors.Border, focusedBorderColor = FarmColors.Olive,
        ),
    )
}

@Composable
private fun PersonOptions(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 400.dp || LocalDensity.current.fontScale >= 1.3f) 2 else 4
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (value, title) ->
                            FarmChoice(title, selected == value, { onSelect(value) }, Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

/** A picker is a separate editor with its own back action and an inset-aware action area. */
@Composable
internal fun PersonPanel(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = true
            }
        }
        Surface(Modifier.fillMaxSize(), color = FarmColors.Paper) {
            Column(Modifier.fillMaxSize().farmScreenInsets().imePadding()) {
                FarmHeader(title, onBack, decorate = true)
                content()
            }
        }
    }
}

@Composable
private fun AvatarPicker(person: JSONObject, onClose: () -> Unit, onSave: (JSONObject) -> Unit) {
    var manual by rememberSaveable { mutableStateOf(person.str("avatarMode") == "MANUAL") }
    var avatarKey by rememberSaveable { mutableStateOf(person.resolvedAvatarKey()) }
    val previewKey = if (manual) avatarKey else automaticPersonAvatar(person.str("ageGroup"), person.str("gender"))
    PersonPanel("选择头像", onClose) {
        FarmPage(footer = {
            FarmButton("使用这个头像", onClick = {
                onSave(JSONObject(person.toString())
                    .put("avatarMode", if (manual) "MANUAL" else "AUTO")
                    .put("avatarKey", if (manual) avatarKey else JSONObject.NULL))
            }, icon = Glyph.Check)
        }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PixelAsset(previewKey, "所选头像", Modifier.size(140.dp))
                Column(Modifier.weight(1f)) {
                    Text("头像预览", style = MaterialTheme.typography.titleLarge)
                    Text(if (manual) "使用选择的头像" else "按年龄段和性别匹配", color = FarmColors.Quiet)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmChoice("自动匹配", !manual, { manual = false }, Modifier.weight(1f))
                FarmChoice("自己选", manual, { manual = true }, Modifier.weight(1f))
            }
            if (manual) {
                val columns = if (LocalDensity.current.fontScale >= 1.3f) 2 else 3
                personAvatarChoices.entries.chunked(columns).forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (key, label) ->
                            val selected = avatarKey == key
                            FarmPanel(Modifier.weight(1f).testTag(key).selectable(selected, role = Role.RadioButton,
                                onClick = { avatarKey = key }), selected, padding = 8.dp) {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    PixelAsset(key, "", Modifier.fillMaxWidth().height(92.dp))
                                    if (selected) AppIcon(Glyph.Check, Modifier.size(18.dp).align(Alignment.TopEnd), FarmColors.Olive)
                                }
                                Text(label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                            }
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}
