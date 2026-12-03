package com.yanxu.android.ui.records

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.objects
import com.yanxu.android.theme.warmSheetProperties
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException

private class LocalProcessPhotoPicker : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JournalSectionsSheet(
    mealId: Long, images: JournalPhotos, photos: List<String>, table: String?,
    separate: Boolean, available: List<JournalSection>, included: List<JournalSection>,
    onSeparate: (Boolean) -> Unit, onSection: (JournalSection, Boolean) -> Unit,
    onProcess: (List<String>) -> Unit, onTable: (String?) -> Unit, onClose: () -> Unit,
) {
    var tableMode by rememberSaveable { mutableStateOf(false) }
    var ids by remember { mutableStateOf<List<Long>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var pickerError by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    fun addProcess(keys: List<String>) {
        if (keys.isEmpty()) return
        onSection(JournalSection.PHOTOS, true)
        onProcess((photos + keys).distinct())
    }
    val processPicker = rememberLauncherForActivityResult(remember { LocalProcessPhotoPicker() }) { uris ->
        addProcess(uris.filter { it.scheme == "content" }.map { it.toString() })
    }
    val tablePicker = rememberLauncherForActivityResult(remember { LocalImagePicker() }) { uri ->
        if (uri?.scheme == "content") onTable(uri.toString())
    }
    LaunchedEffect(mealId, attempt) {
        error = null
        try {
            ids = LocalApi.arrayRequest("/meals/$mealId/photos").objects().map { it.getLong("id") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = if (e is com.yanxu.android.data.ApiException && e.status == 404) "这餐的照片暂不可用，可从相册选择"
                else readableError(e)
        }
    }
    fun choose(key: String) {
        if (tableMode) onTable(if (table == key) null else key)
        else if (key in photos) onProcess(photos - key)
        else addProcess(listOf(key))
    }
    fun move(from: Int, to: Int) {
        if (from in photos.indices && to in photos.indices)
            onProcess(photos.toMutableList().apply { add(to, removeAt(from)) })
    }
    ModalBottomSheet(
        properties = warmSheetProperties,
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = FarmColors.Surface,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(.93f).navigationBarsPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("选章节", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onClose) { Text("看预览") }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth().testTag("journal-options-list"),
                contentPadding = PaddingValues(bottom = 20.dp),
            ) {
                item(key = "mode") {
                    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FarmChoice("一张长图", !separate, { onSeparate(false) }, Modifier.weight(1f))
                        FarmChoice("按章分图", separate, { onSeparate(true) }, Modifier.weight(1f))
                    }
                }
                items(JournalSection.entries, key = { it.name }) { chapter ->
                    val enabled = chapter in available
                    val checked = chapter in included
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onSection(chapter, it) })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Checkbox(checked, onCheckedChange = null, enabled = enabled)
                        Column {
                            Text(chapter.label, color = if (enabled) FarmColors.Ink else FarmColors.Quiet)
                            if (!enabled) Text(
                                if (chapter == JournalSection.PHOTOS) "选入过程照后自动加入" else "这餐还没有烹饪记录",
                                style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet,
                            )
                        }
                    }
                }
                item(key = "photo-tools") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        HorizontalDivider(Modifier.padding(top = 8.dp), color = FarmColors.Border)
                        Text("配照片", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FarmChoice("过程照", !tableMode, { tableMode = false }, Modifier.weight(1f))
                            FarmChoice("全桌照", tableMode, { tableMode = true }, Modifier.weight(1f))
                        }
                        FarmButton("从手机相册选", {
                            pickerError = null
                            try {
                                if (tableMode) tablePicker.launch(arrayOf("image/*"))
                                else processPicker.launch(arrayOf("image/*"))
                            } catch (_: ActivityNotFoundException) {
                                pickerError = "这台设备暂时打不开相册，请从本餐照片中选择"
                            }
                        }, primary = false, icon = Glyph.Plus)
                        pickerError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet) }
                    }
                }
                if (tableMode) {
                    item(key = "selected-table") {
                        if (table == null) Text("还没有全桌照，预览将使用像素餐桌",
                            Modifier.padding(top = 8.dp), color = FarmColors.Quiet, style = MaterialTheme.typography.bodySmall)
                        else Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            JournalThumb(table, images, Modifier.size(56.dp))
                            Text("已选全桌照", Modifier.weight(1f).padding(horizontal = 10.dp))
                            TextButton(onClick = { onTable(null) }) { Text("移除") }
                        }
                    }
                } else if (photos.isNotEmpty()) {
                    item(key = "photo-order") {
                        Text("出图顺序", Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
                    }
                    itemsIndexed(photos, key = { _, key -> "chosen-$key" }) { index, key ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                            JournalThumb(key, images, Modifier.size(46.dp))
                            Text("第 ${index + 1} 张", Modifier.weight(1f).padding(start = 8.dp),
                                style = MaterialTheme.typography.bodySmall)
                            JournalPhotoAction("第 ${index + 1} 张前移", Glyph.Back, 90f, index > 0) { move(index, index - 1) }
                            JournalPhotoAction("第 ${index + 1} 张后移", Glyph.Back, -90f, index < photos.lastIndex) { move(index, index + 1) }
                            JournalPhotoAction("移除第 ${index + 1} 张", Glyph.Close, 0f, true) { onProcess(photos - key) }
                        }
                    }
                }
                item(key = "meal-photo-heading") {
                    Column(Modifier.padding(top = 14.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("本餐照片", style = MaterialTheme.typography.titleSmall)
                        if (ids == null && error == null) CircularProgressIndicator(Modifier.size(20.dp))
                        if (ids?.isEmpty() == true) Text("还没有本餐照片，可从手机相册选择",
                            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                        error?.let { Notice(it) { attempt++ } }
                    }
                }
                items(ids.orEmpty().chunked(3), key = { "meal-row-${it.first()}" }) { row ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { id ->
                            val key = "meal:$id"
                            val picked = if (tableMode) table == key else key in photos
                            Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp))
                                .testTag("journal-photo-$id")
                                .clickable(role = Role.Button) { choose(key) }
                                .semantics { contentDescription = if (picked) "已选本餐照片" else "选择本餐照片" }) {
                                JournalThumb(key, images, Modifier.fillMaxSize())
                                if (picked) Box(Modifier.align(Alignment.TopEnd).background(FarmColors.Olive, RoundedCornerShape(bottomStart = 8.dp)).padding(4.dp)) {
                                    AppIcon(Glyph.Check, Modifier.size(16.dp), androidx.compose.ui.graphics.Color.White)
                                }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun JournalPhotoAction(label: String, icon: Glyph, angle: Float, enabled: Boolean, click: () -> Unit) {
    IconButton(onClick = click, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        AppIcon(icon, Modifier.size(18.dp).rotate(angle), if (enabled) FarmColors.Olive else FarmColors.Border)
    }
}

@Composable
private fun JournalThumb(key: String, images: JournalPhotos, modifier: Modifier) {
    var bitmap by remember(key, images) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(key, images) { mutableStateOf(false) }
    LaunchedEffect(key, images) {
        try {
            bitmap = images.bitmap(key, 160, thumbnail = true)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
        }
    }
    Box(modifier.clip(RoundedCornerShape(6.dp)).background(FarmColors.Shade), contentAlignment = Alignment.Center) {
        val thumb = bitmap
        if (thumb != null) Image(thumb.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (failed) Text("无法预览", style = MaterialTheme.typography.labelSmall)
    }
}
