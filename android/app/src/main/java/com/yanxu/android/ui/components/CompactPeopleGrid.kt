package com.yanxu.android.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import org.json.JSONObject

@Composable
fun CompactPeopleGrid(people: List<JSONObject>, onRemove: ((JSONObject) -> Unit)? = null, onDetails: (JSONObject) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (maxWidth < 280.dp || LocalDensity.current.fontScale >= 1.5f) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            people.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { person ->
                        val profileId = person.optLong("id").takeIf { it > 0L }
                        key(profileId) {
                            Column(Modifier.weight(1f)) {
                                val restrictions = personRestrictionSummary(person, empty = "")
                                val preference = person.personTextValues("flavorPreferences").firstOrNull()
                                    ?: person.personTextValues("cuisinePreferences").firstOrNull()
                                FarmPersonCard(
                                    person, { onDetails(person) },
                                    modifier = Modifier.fillMaxWidth().then(
                                        if (profileId != null) Modifier.testTag("profile-$profileId") else Modifier,
                                    ),
                                    summary = if (restrictions.isNotBlank()) "禁食：$restrictions" else preference,
                                )
                                if (onRemove != null) TextButton(onClick = { onRemove(person) }) { Text("取消") }
                            }
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
fun PersonReadDetails(person: JSONObject, onEdit: (() -> Unit)? = null, onArchive: (() -> Unit)? = null, onClose: () -> Unit) {
    var showSources by rememberSaveable { mutableStateOf(false) }
    var showMore by rememberSaveable { mutableStateOf(false) }
    val name = person.str("displayName").ifBlank { "待填写称呼" }
    val profile = person.optLong("id") > 0L
    PersonPanel(if (profile) "人员档案" else "本餐人员", onClose) {
        FarmPage(footer = {
            if (onEdit == null) FarmButton("关闭", onClose, primary = false)
            else FarmButton(if (profile) "编辑档案" else "编辑人员", onEdit, icon = Glyph.Edit)
        }) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                PersonAvatar(person, 96)
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.headlineSmall)
                    Text(person.str("ageGroup").ifBlank { "未指定年龄段" }, color = FarmColors.Quiet)
                    val gender = person.str("gender").takeUnless { it == "UNSPECIFIED" }?.let(personGenderChoices::get)
                    if (gender != null) Text(gender, color = FarmColors.Quiet)
                }
            }
            HorizontalDivider(color = FarmColors.Border)
            FarmRow("禁食", Glyph.Leaf, { showSources = !showSources }, summary = personRestrictionSummary(person))
            if (showSources) {
                PersonRestrictionLine("过敏", restrictionSummary(person.personTextValues("allergies")))
                PersonRestrictionLine("明确禁食", restrictionSummary(person.personTextValues("dietaryRestrictions")))
                PersonRestrictionLine("不喜欢（软偏好）", person.dislikedNames())
            }
            val preferences = person.personTextValues("cuisinePreferences") + person.personTextValues("flavorPreferences")
            if (preferences.isNotEmpty()) {
                HorizontalDivider(color = FarmColors.Border)
                Text("偏好", style = MaterialTheme.typography.titleMedium)
                Text(preferences.joinToString("、"), color = FarmColors.Quiet)
            }
            val hometown = person.str("hometown")
            val notes = person.str("notes")
            if (hometown.isNotBlank() || notes.isNotBlank() || onArchive != null) {
                HorizontalDivider(color = FarmColors.Border)
                FarmRow("更多", Glyph.List, { showMore = !showMore })
                if (showMore) {
                    if (hometown.isNotBlank()) Text("籍贯 $hometown")
                    if (notes.isNotBlank()) Text(notes)
                    if (onArchive != null) TextButton(onClick = onArchive) { Text("归档人员档案", color = FarmColors.Error) }
                }
            }
        }
    }
}
