package com.yanxu.android.ui.records

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.ApiEndpoint
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.objects
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MealJournalScreen(mealId: Long) {
    val account = ApiEndpoint.scopedName("meal-journal")
    key(account, mealId) {
        var journal by remember { mutableStateOf<MealJournal?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var attempt by remember { mutableIntStateOf(0) }
        LaunchedEffect(attempt) {
            error = null
            try {
                journal = readMealJournal(LocalApi.objectRequest("GET", "/history/$mealId/journal"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = readableError(e)
            }
        }
        val meal = journal
        when {
            meal != null -> JournalEditor(mealId, meal)
            error != null -> FarmPage { Notice(error.orEmpty()) { attempt++ } }
            else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun JournalEditor(mealId: Long, journal: MealJournal) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val images = remember(mealId, context) { JournalPhotos(context.applicationContext, mealId) }
    var photos by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var table by rememberSaveable { mutableStateOf<String?>(null) }
    var excluded by rememberSaveable { mutableIntStateOf(0) }
    var separate by rememberSaveable { mutableStateOf(false) }
    var optionsOpen by rememberSaveable { mutableStateOf(false) }
    var editedChapter by rememberSaveable { mutableStateOf<JournalSection?>(null) }
    var separateChapter by rememberSaveable { mutableStateOf<JournalSection?>(null) }
    val previewState = rememberLazyListState()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val available = JournalSection.entries.filter { journal.hasContent(it, photos.size) }
    val included = available.filter { excluded and (1 shl it.ordinal) == 0 }
    val chapterIndex = included.indexOf(separateChapter).coerceAtLeast(0)
    val shownChapter = included.getOrNull(chapterIndex)

    fun selectChapter(chapter: JournalSection, checked: Boolean) {
        val bit = 1 shl chapter.ordinal
        excluded = if (checked) excluded and bit.inv() else excluded or bit
    }

    fun export(save: Boolean) {
        if (busy || included.isEmpty()) return
        busy = true
        message = null
        scope.launch {
            try {
                val mealPhotos = buildList {
                    if (JournalSection.PHOTOS in included) addAll(photos)
                    if (JournalSection.TABLE in included) table?.let(::add)
                }.filter { it.startsWith("meal:") }.toSet()
                if (mealPhotos.isNotEmpty()) {
                    val active = LocalApi.arrayRequest("/meals/$mealId/photos").objects()
                        .mapTo(mutableSetOf()) { "meal:${it.getLong("id")}" }
                    require(active.containsAll(mealPhotos)) { "有本餐照片已移除，请重新配照片" }
                }
                val results = JournalFiles.export(context, included, separate, save) { sections ->
                    withContext(Dispatchers.Default) {
                        val height = JournalRenderer.height(context, journal, sections, photos.size, table != null)
                        JournalRenderer.render(context, journal, sections, photos, table, journalPixelWidth(height, false)) { key, edge ->
                            images.bitmap(key, edge, thumbnail = false)
                        }
                    }
                }
                if (save) message = "已存入相册「宴序」，共 ${results.size} 张"
                else JournalFiles.share(context, results)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = readableError(e)
            } finally {
                busy = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) export(true) else message = "保存到相册需要照片写入权限，也可以直接分享"
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (separate) "${included.size} 张分图" else "长图预览",
                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = FarmColors.Quiet)
            TextButton(onClick = { message = null; optionsOpen = true }, enabled = !busy) { Text("选章节") }
        }
        if (separate && shownChapter != null) {
            if (included.size > 1) {
                Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(enabled = chapterIndex > 0, onClick = { separateChapter = included[chapterIndex - 1] }) {
                        Text("上一章")
                    }
                    Text("${chapterIndex + 1} / ${included.size}", Modifier.weight(1f).testTag("journal-page-position"),
                        style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, color = FarmColors.Quiet)
                    TextButton(enabled = chapterIndex < included.lastIndex, onClick = { separateChapter = included[chapterIndex + 1] }) {
                        Text("下一章")
                    }
                }
            }
            key(shownChapter) {
                LazyColumn(Modifier.weight(1f).widthIn(max = 560.dp).fillMaxWidth().testTag("journal-preview"),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 8.dp)) {
                    item {
                        JournalPreview(journal, shownChapter, JournalFrame.PAGE,
                            if (shownChapter == JournalSection.PHOTOS) photos else emptyList(),
                            table.takeIf { shownChapter == JournalSection.TABLE }, images)
                    }
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth().testTag("journal-preview"),
                state = previewState, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                if (included.isEmpty()) item { Text("选一段你想分享的内容", Modifier.padding(20.dp)) }
                itemsIndexed(included, key = { _, chapter -> chapter.name }) { index, chapter ->
                    JournalPreview(journal, chapter, JournalFrame.forChapter(index, included.size),
                        if (chapter == JournalSection.PHOTOS) photos else emptyList(),
                        table.takeIf { chapter == JournalSection.TABLE }, images)
                }
            }
        }
        HorizontalDivider(color = FarmColors.Border)
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            message?.let { Text(it, color = FarmColors.Ink, style = MaterialTheme.typography.bodySmall) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FarmButton("存入相册", {
                    if (Build.VERSION.SDK_INT <= 28 && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
                        permission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    else export(true)
                }, Modifier.weight(1f), primary = false, enabled = !busy && included.isNotEmpty())
                FarmButton("分享图片", { export(false) }, Modifier.weight(1f),
                    enabled = included.isNotEmpty(), busy = busy)
            }
        }
    }

    if (optionsOpen) {
        JournalSectionsSheet(
            mealId = mealId, images = images, photos = photos, table = table, separate = separate,
            available = available, included = included,
            onSeparate = { separate = it }, onSection = ::selectChapter,
            onProcess = { next ->
                editedChapter = if (next.isEmpty()) JournalSection.TABLE else JournalSection.PHOTOS
                photos = ArrayList(next)
            },
            onTable = { next ->
                if (next != null) selectChapter(JournalSection.TABLE, true)
                table = next
                editedChapter = JournalSection.TABLE
            },
            onClose = {
                optionsOpen = false
                val edited = editedChapter
                val index = included.indexOf(edited)
                if (index >= 0) {
                    if (separate) separateChapter = edited
                    else scope.launch { previewState.scrollToItem(index) }
                }
                editedChapter = null
            },
        )
    }
}

@Composable
private fun JournalPreview(
    journal: MealJournal, chapter: JournalSection, frame: JournalFrame, photos: List<String>, table: String?, images: JournalPhotos,
) {
    val context = LocalContext.current
    val height = remember(journal, chapter, photos.size, table != null) {
        JournalRenderer.height(context, journal, listOf(chapter), photos.size, table != null)
    }
    var attempt by remember { mutableIntStateOf(0) }
    var bitmap by remember(journal, chapter, frame, photos, table) { mutableStateOf<Bitmap?>(null) }
    var error by remember(journal, chapter, frame, photos, table) { mutableStateOf<String?>(null) }
    LaunchedEffect(journal, chapter, frame, photos, table, attempt) {
        error = null
        try {
            bitmap = withContext(Dispatchers.Default) {
                JournalRenderer.render(context, journal, listOf(chapter), photos, table, journalPixelWidth(height, true), frame) { key, edge ->
                    images.bitmap(key, edge, thumbnail = true)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = readableError(e)
        }
    }
    if (error != null) Notice(error.orEmpty()) { attempt++ }
    else Box(Modifier.fillMaxWidth().aspectRatio(JournalRenderer.DESIGN_WIDTH.toFloat() / height)
        .background(FarmColors.Paper), contentAlignment = Alignment.Center) {
        val preview = bitmap
        if (preview == null) CircularProgressIndicator(Modifier.size(22.dp))
        else Image(preview.asImageBitmap(), chapter.label, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
    }
}
