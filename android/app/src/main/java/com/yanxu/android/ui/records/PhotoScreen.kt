package com.yanxu.android.ui.records
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import android.util.LruCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val photoDateFormat = DateTimeFormatter.ofPattern("M月d日 HH:mm")

@Composable fun PhotoScreen(vm: FoodViewModel) {
    val meal = vm.state.meal ?: return
    val cacheScope = ApiEndpoint.scopedName("meal-photos")
    key(cacheScope, meal.id) { MealPhotos(vm, meal, cacheScope) }
}

@Composable private fun MealPhotos(vm: FoodViewModel, meal: MealData, cacheScope: String) {
    var photos by remember{mutableStateOf(emptyList<JSONObject>())}
    var totals by remember{mutableStateOf<JSONObject?>(null)}
    var selected by rememberSaveable{mutableStateOf<Long?>(null)}
    var recipe by rememberSaveable(selected){mutableStateOf("")}
    var servings by rememberSaveable(selected){mutableStateOf("")}
    // A cached null represents a successful lookup with no analysis yet (HTTP 404).
    val analyses = remember { mutableStateMapOf<Long, JSONObject?>() }
    val analysisErrors = remember { mutableStateMapOf<Long, String>() }
    val analysisScope = rememberCoroutineScope()
    var analyzingPhoto by remember { mutableStateOf<Long?>(null) }
    var photoRefresh by remember { mutableIntStateOf(0) }
    var nutritionRefresh by remember { mutableIntStateOf(0) }
    var tab by rememberSaveable{mutableIntStateOf(0)}
    var photoError by remember { mutableStateOf<String?>(null) }
    var nutritionError by remember { mutableStateOf<String?>(null) }
    var loadingPhotos by remember { mutableStateOf(true) }
    var loadingNutrition by remember { mutableStateOf(true) }
    var storageUnavailable by remember { mutableStateOf(false) }
    var deletePhoto by remember { mutableStateOf<Long?>(null) }
    var deleteEntry by remember { mutableStateOf<Long?>(null) }
    var viewingOriginal by rememberSaveable { mutableStateOf<Long?>(null) }
    var sources by remember{mutableStateOf<List<JSONObject>?>(null)}
    var showSources by remember { mutableStateOf(false) }
    val reportDirty=LocalEditorDirty.current
    val registerSave = LocalEditorSave.current
    var modified by rememberSaveable{mutableStateOf(false)}
    var pendingPhoto by rememberSaveable{mutableStateOf<Long?>(null)}
    val selectedRecord = photos.firstOrNull { it.optLong("id") == selected }
    val selectedPhoto = selectedRecord?.getLong("id")
    val savedEntry = selectedRecord?.optJSONObject("foodEntry")
    val listedStatus = selectedRecord?.str("analysisStatus").orEmpty()
    val entries = totals?.list("entries").orEmpty()
    var analysisRefresh by remember { mutableIntStateOf(0) }
    var readingPhoto by remember { mutableStateOf<Long?>(null) }
    fun updatePhoto(id: Long, change: (JSONObject) -> Unit) {
        photos = photos.map { photo ->
            if (photo.optLong("id") == id) JSONObject(photo.toString()).also(change) else photo
        }
    }
    fun selectPhoto(id: Long) {
        if (selected == id) return
        if (modified) pendingPhoto = id else selected = id
    }
    LaunchedEffect(modified){reportDirty(modified)}
    LaunchedEffect(photoRefresh) {
        loadingPhotos = true
        try {
            val latestPhotos = LocalApi.arrayRequest("/meals/${meal.id}/photos").objects()
            latestPhotos.forEach { photo ->
                val id = photo.getLong("id")
                val status = photo.str("analysisStatus")
                if (status.isNotBlank() && (analyses[id]?.str("status") ?: "NONE") != status) analyses.remove(id)
            }
            photos = latestPhotos
            if (!modified && selected != null && latestPhotos.none { it.optLong("id") == selected }) {
                selected = null
            }
            storageUnavailable = false
            photoError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            storageUnavailable = e is ApiException && e.status == 404
            photoError = if (storageUnavailable) "照片功能暂不可用" else readableError(e)
        } finally {
            loadingPhotos = false
        }
    }
    LaunchedEffect(tab, nutritionRefresh) {
        if (tab != 1) return@LaunchedEffect
        loadingNutrition = true
        try {
            totals = LocalApi.objectRequest("GET", "/meals/${meal.id}/nutrition")
            nutritionError = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            nutritionError = if (e is ApiException && e.status == 404) "营养参考暂不可用" else readableError(e)
        } finally {
            loadingNutrition = false
        }
    }
    LaunchedEffect(selectedPhoto, listedStatus, analysisRefresh, analyzingPhoto) {
        val id = selectedPhoto ?: return@LaunchedEffect
        if (listedStatus == "NONE" || analyzingPhoto == id || analyses.containsKey(id)) return@LaunchedEffect
        readingPhoto = id
        analysisErrors.remove(id)
        try {
            val detail = LocalApi.objectRequest("GET", "/meals/${meal.id}/photos/$id/analysis")
            analyses[id] = detail
            updatePhoto(id) { it.put("analysisStatus", detail.str("status")) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiException) {
            if (e.status == 404) {
                analyses[id] = null
                updatePhoto(id) { it.put("analysisStatus", "NONE") }
            } else analysisErrors[id] = readableError(e)
        } catch (e: Exception) {
            analysisErrors[id] = readableError(e)
        } finally {
            readingPhoto = null
        }
    }
    LaunchedEffect(selectedPhoto, savedEntry) {
        if (!modified) {
            recipe = savedEntry?.str("recipeId").orEmpty()
            servings = savedEntry?.str("consumedServings").orEmpty()
        }
    }
    val portion = servings.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO && it <= BigDecimal(100) }
    val canSave = selectedPhoto != null && meal.items.any { it.recipeId.toString() == recipe } && portion != null && !storageUnavailable
    fun saveFoodEntry(nextPhoto: Long? = null) {
        val id = selectedPhoto ?: return
        val recipeId = recipe.toLongOrNull() ?: return
        val dish = meal.items.firstOrNull { it.recipeId == recipeId } ?: return
        val amount = portion ?: return
        vm.action("食用记录已确认", refreshBeforeSuccess = false, onSuccess = {
            updatePhoto(id) {
                it.put("foodEntry", JSONObject().put("recipeId", recipeId).put("recipeName", dish.name)
                    .put("consumedServings", amount))
            }
            totals = null
            nutritionRefresh++
            if (selected == id && recipe == recipeId.toString() && servings.toBigDecimalOrNull()?.compareTo(amount) == 0) {
                modified = false
                if (vm.state.meal?.id == meal.id) reportDirty(false)
                if (nextPhoto != null) {
                    pendingPhoto = null
                    selected = nextPhoto
                }
            }
        }) {
            LocalApi.objectRequest("PUT", "/meals/${meal.id}/photos/$id/food-entry",
                JSONObject().put("recipeId", recipeId).put("consumedServings", amount))
        }
    }
    fun analyzePhoto(id: Long) {
        val status = analyses[id]?.str("status") ?: listedStatus
        if (selected != id || analyzingPhoto != null || readingPhoto == id || status !in setOf("NONE", "FAILED")) return
        analyzingPhoto = id
        analysisScope.launch {
            analysisErrors.remove(id)
            try {
                val detail = LocalApi.objectRequest("POST", "/meals/${meal.id}/photos/$id/analyze")
                analyses[id] = detail
                updatePhoto(id) { it.put("analysisStatus", detail.str("status")) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                analysisErrors[id] = readableError(e)
                photoRefresh++
            } finally {
                analyzingPhoto = null
            }
        }
    }
    val saveLatest by rememberUpdatedState(newValue = { saveFoodEntry() })
    DisposableEffect(registerSave, modified, canSave) {
        if (modified && canSave) registerSave { saveLatest() }
        onDispose { if (modified && canSave) registerSave(null) }
    }
    val photoScroll = rememberScrollState()
    val nutritionScroll = rememberScrollState()
    FarmPage(state = if (tab == 0) photoScroll else nutritionScroll, header = {
        Text(meal.title,style=MaterialTheme.typography.headlineSmall,
            maxLines=2,overflow=TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FarmChoice("照片记录", tab == 0, { tab = 0 }, Modifier.weight(1f))
            FarmChoice("营养参考", tab == 1, { tab = 1 }, Modifier.weight(1f))
        }
    }) {
        if(tab==0){
            photoError?.let { Notice(it) { photoRefresh++ } }
            vm.state.error?.let { Notice(it) }
            if (loadingPhotos) BusyState()
            key(meal.id) {
                val uploaded = vm.cameraUpload?.takeIf { it.mealId == meal.id }
                MealCameraCapture(
                    enabled = !modified && !loadingPhotos && !storageUnavailable,
                    busy = vm.state.submitting,
                    uploadError = vm.state.error,
                    uploadedUri = uploaded?.uri,
                    onUploadAcknowledged = {
                        uploaded?.let {
                            selectPhoto(it.photoId)
                            photoRefresh++
                            vm.acknowledgeCameraUpload(it)
                        }
                    },
                ) { uri -> vm.uploadCapturedPhoto(meal.id, uri) }
            }
            if (photos.isEmpty() && !loadingPhotos && photoError == null)
                Text("还没有照片，拍一道菜或从相册选择即可", color = FarmColors.Quiet)
            photos.withIndex().chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { (index, photo) ->
                        val id = photo.getLong("id")
                        key(id) {
                            PhotoThumbnailCard(
                                photo, index + 1, selected == id, analyzingPhoto == id,
                                MealPhotoKey(cacheScope, meal.id, id, thumbnail = true),
                                Modifier.weight(1f),
                            ) { selectPhoto(id) }
                        }
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            selectedPhoto?.let { id -> key(id) {
                FarmPanel(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PrivatePhoto(
                            MealPhotoKey(cacheScope, meal.id, id, thumbnail = true),
                            Modifier.size(76.dp), "所选照片缩略图",
                        )
                        Column {
                            Text("所选照片", style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = { viewingOriginal = id }) { Text("查看大图") }
                        }
                    }
                    val analysis = analyses[id]
                    val status = analysis?.str("status") ?: listedStatus
                    val candidateId = analysis?.takeIf { status == "READY" }?.optLong("candidateRecipeId")
                    val candidate = meal.items.find { it.recipeId == candidateId }
                    val readingAnalysis = readingPhoto == id
                    val hasResult = analysis != null && status in setOf("READY", "UNKNOWN")
                    if (hasResult) {
                        Column(Modifier.fillMaxWidth().background(FarmColors.Paper, RoundedCornerShape(12.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(photoAnalysisLabel(status), style = MaterialTheme.typography.labelMedium, color = FarmColors.Olive)
                            if (candidate != null) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("可能是 ${candidate.name}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                                    TextButton(onClick = {
                                        if (selected == id && recipe != candidate.recipeId.toString()) {
                                            recipe = candidate.recipeId.toString()
                                            modified = true
                                        }
                                    }, enabled = !vm.state.submitting) { Text("填入") }
                                }
                            }
                            val observations = analysis?.textList("observations").orEmpty()
                            val checks = analysis?.textList("needsReview").orEmpty()
                            if (observations.isNotEmpty() || checks.isNotEmpty()) {
                                var expanded by rememberSaveable { mutableStateOf(false) }
                                FarmExpandable("识图详情", Glyph.Photo, expanded, { expanded = !expanded }) {
                                    PhotoAnalysisNotes("画面线索", observations)
                                    PhotoAnalysisNotes("请再看看", checks)
                                }
                            }
                            Text("新鲜度和熟度请以实物为准", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                        }
                    } else {
                        val label = when {
                            analyzingPhoto == id -> "识别中"
                            readingAnalysis -> "正在读取识别结果…"
                            status == "FAILED" -> photoAnalysisFailure(analysis?.str("errorCode"))
                            status.isNotBlank() -> photoAnalysisLabel(status)
                            else -> ""
                        }
                        if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                    }
                    val lookupError = analysisErrors[id]
                    lookupError?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = FarmColors.Error) }
                    if (status == "RUNNING" || (lookupError != null && status != "NONE" && status != "FAILED")) {
                        TextButton(enabled = !readingAnalysis && analyzingPhoto != id, onClick = {
                            analyses.remove(id)
                            analysisRefresh++
                        }) { Text("刷新识别结果") }
                    }
                    Text("记录菜品", style = MaterialTheme.typography.titleMedium)
                    ChoiceField("本餐菜品",recipe,meal.items.map{it.recipeId.toString() to it.name}){recipe=it;modified=true}
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("0.5", "1", "1.5", "2").forEach { amount ->
                            FilterChip(
                                selected = portion?.compareTo(BigDecimal(amount)) == 0,
                                onClick = { servings = amount; modified = true },
                                label = { Text("$amount 份", maxLines = 1) },
                                enabled = !vm.state.submitting,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    InputField("吃了几份",servings,{servings=it;modified=true},numeric=true)
                    if (servings.isNotBlank() && portion == null)
                        Text("请输入大于 0、最多 100 的份数", color = FarmColors.Error, style = MaterialTheme.typography.bodySmall)
                    if (meal.items.isEmpty()) Text("本餐还没有菜单，暂时只能保存照片", color = FarmColors.Quiet)
                    FarmButton("保存记录", { saveFoodEntry() }, enabled = canSave && modified, busy = vm.state.submitting)
                    if (savedEntry != null && !modified) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { tab = 1 }) { Text("查看本餐营养") }
                            TextButton(enabled = !vm.state.submitting, onClick = { deleteEntry = id }) {
                                Text("移除记录", color = FarmColors.Error)
                            }
                        }
                    }
                    if (status == "NONE" || status == "FAILED") {
                        Text("识图会将照片发送给图片模型", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                        ActionButton(if (status == "FAILED") "重试识图" else "开始识图", { analyzePhoto(id) }, primary = false,
                            enabled = analyzingPhoto == null && !readingAnalysis && !storageUnavailable,
                            busy = analyzingPhoto == id)
                    }
                    TextButton(enabled = analyzingPhoto != id && !vm.state.submitting, onClick = { deletePhoto = id }) {
                        Text("删除照片", color = FarmColors.Error)
                    }
                }
            } }
        }else{
            nutritionError?.let { Notice(it) { nutritionRefresh++ } }
            if (loadingNutrition) BusyState()
            totals?.let { NutritionOverview(meal.items, it, entries, photos.size.takeIf { !loadingPhotos && photoError == null }) { tab = 0 } }
            ActionButton(if (showSources) "收起营养数据来源" else "查看营养数据来源", {
                showSources = !showSources
                if (showSources && sources == null) {
                    vm.action("来源已读取", refreshBeforeSuccess = false) {
                        sources = LocalApi.arrayRequest("/nutrition/ingredients").objects()
                    }
                }
            }, primary = false, busy = vm.state.submitting)
            if (showSources) {
                val recipes = totals?.optJSONObject("menu")?.list("dishes").orEmpty() + entries.mapNotNull { it.optJSONObject("nutrition") }
                NutritionSources(recipes, sources.orEmpty())
            }
        }
    }
    deleteEntry?.let { id ->
        ConfirmDialog("移除记录？", "照片会保留，本餐营养会重新估算",
            "确认移除", vm.state.submitting, { deleteEntry = null }, {
                vm.action("食用记录已删除", refreshBeforeSuccess = false, onSuccess = {
                    deleteEntry = null
                    updatePhoto(id) { it.remove("foodEntry") }
                    totals = null
                    nutritionRefresh++
                }) { LocalApi.objectRequest("DELETE", "/meals/${meal.id}/photos/$id/food-entry") }
            }, error = vm.state.error)
    }
    pendingPhoto?.let { target ->
        FarmUnsavedDialog("这张照片有未保存的食用记录",
            onContinue = { pendingPhoto = null },
            onDiscard = { modified = false; selected = target; pendingPhoto = null },
            onSave = if (canSave) ({ saveFoodEntry(target) }) else null,
            busy = vm.state.submitting, error = vm.state.error)
    }
    viewingOriginal?.takeIf { it == selectedPhoto }?.let { id ->
        AlertDialog(
            onDismissRequest = { viewingOriginal = null },
            containerColor = FarmColors.Surface,
            tonalElevation = 0.dp,
            title = { Text("本餐照片") },
            text = { Box(Modifier.verticalScroll(rememberScrollState())) {
                PrivatePhoto(MealPhotoKey(cacheScope, meal.id, id, thumbnail = false))
            } },
            confirmButton = { TextButton(onClick = { viewingOriginal = null }) { Text("关闭") } },
        )
    }
    deletePhoto?.let { id ->
        ConfirmDialog("删除照片？", "这张照片的识图结果和菜品记录也会删除",
            "确认删除", vm.state.submitting, { deletePhoto = null }, {
                vm.action("照片及相关记录已删除", refreshBeforeSuccess = false, onSuccess = {
                    deletePhoto = null
                    if (selected == id) {
                        selected = null
                        modified = false
                    }
                    photos = photos.filterNot { it.optLong("id") == id }
                    analyses.remove(id)
                    analysisErrors.remove(id)
                    MealPhotoCache.remove(cacheScope, meal.id, id)
                    totals = null
                    nutritionRefresh++
                }) { LocalApi.objectRequest("DELETE", "/meals/${meal.id}/photos/$id") }
            }, error = vm.state.error)
    }
}

@Composable
private fun PhotoThumbnailCard(
    photo: JSONObject,
    index: Int,
    selected: Boolean,
    analyzing: Boolean,
    image: MealPhotoKey,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier.clip(shape)
            .background(if (selected) FarmColors.Selected else FarmColors.Surface)
            .border(if (selected) 2.dp else 1.dp, if (selected) FarmColors.Olive else FarmColors.Border, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PrivatePhoto(image)
        Text("照片 $index", style = MaterialTheme.typography.titleSmall)
        val status = if (analyzing) "RUNNING" else photo.str("analysisStatus")
        if (status.isNotBlank()) {
            Text(
                if (status == "NONE") "未识图" else photoAnalysisLabel(status),
                style = MaterialTheme.typography.bodySmall,
                color = FarmColors.Quiet,
            )
        }
        val entry = photo.optJSONObject("foodEntry")
        val summary = if (entry == null) "未记"
            else "${entry.str("recipeName")} · ${numberText(entry.str("consumedServings"))} 份"
        Text(summary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val time = photo.str("createdAt")
        if (time.isNotBlank()) {
            val capturedAt = runCatching { photoDateFormat.format(Instant.parse(time).atZone(ZoneId.systemDefault())) }
                .getOrElse { displayTime(time) }
            Text(capturedAt, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        }
    }
}

@Composable private fun PhotoAnalysisNotes(title: String, items: List<String>) {
    if (items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        items.forEach { Text(it.trimEnd().trimEnd('。'), style = MaterialTheme.typography.bodyMedium) }
    }
}

@Composable
internal fun NutritionOverview(
    menuItems: List<MenuItem>,
    totals: JSONObject,
    entries: List<JSONObject>,
    photoCount: Int?,
    openPhotos: () -> Unit,
) {
    MenuNutritionCard(remember(totals) { totals.optJSONObject("menu")?.menuEstimate() })
    val estimates = entries.mapNotNull { it.optJSONObject("nutrition") }.filter { it.str("kcal").isNotBlank() }
    val calculated = totals.optInt("calculatedEntryCount", estimates.size)
    val unknown = totals.optInt("unknownEntryCount", entries.size - calculated)
    val partial = totals.optInt("partialEntryCount", estimates.count { it.str("status") == "PARTIAL" })
    val heading = when {
        entries.isEmpty() -> "暂无食用记录"
        calculated == 0 -> "暂无法估算"
        unknown > 0 || partial > 0 -> "可估算部分的热量"
        else -> "已记录的摄入热量"
    }
    FarmPanel(Modifier.fillMaxWidth()) {
        Text("照片摄入", style = MaterialTheme.typography.labelLarge, color = FarmColors.Quiet)
        Text(heading, style = MaterialTheme.typography.titleLarge)
        if (calculated > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
                Text(
                    numberText(totals.str("knownKcalSubtotal")),
                    style = MaterialTheme.typography.displaySmall,
                    color = FarmColors.OliveDark,
                )
                Text("kcal", Modifier.padding(bottom = 5.dp), color = FarmColors.Quiet)
            }
        }
        if (photoCount != null && photoCount > 0) {
            Text("已记录 ${entries.size} / $photoCount 张照片", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
        }
        if (entries.isEmpty()) {
            Text("选一张照片，记下实际吃了多少，就能查看这部分摄入", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
            TextButton(onClick = openPhotos) { Text("去记录照片") }
        }
        if (unknown > 0 && calculated > 0) {
            Text("另有 $unknown 条食用记录暂无法估算", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
        }
        if (partial > 0) {
            Text("$partial 条记录仅包含可估算食材", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
        }
        if (estimates.isNotEmpty()) {
            NutritionMacros(estimates)
            Text("按菜谱和确认份数估算，仅供参考", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        }
    }
    if (entries.isNotEmpty()) {
        FarmPanel(Modifier.fillMaxWidth()) {
            Text("照片摄入明细", style = MaterialTheme.typography.titleLarge)
            entries.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(color = FarmColors.Border)
                NutritionDishRow(entry, menuItems.firstOrNull { it.recipeId == entry.optLong("recipeId") })
            }
        }
    }
}

@Composable
private fun NutritionMacros(estimates: List<JSONObject>) {
    fun total(key: String) = estimates.mapNotNull { it.str(key).toBigDecimalOrNull() }
        .fold(BigDecimal.ZERO, BigDecimal::add)

    val macros = listOf(
        Triple("蛋白质", total("proteinGrams"), FarmColors.Olive),
        Triple("脂肪", total("fatGrams"), FarmColors.Amber),
        Triple("碳水", total("carbsGrams"), FarmColors.HoneyEdge),
    )
    val energyWeights = macros.mapIndexed { index, (_, grams, _) ->
        grams.toFloat() * if (index == 1) 9f else 4f
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        macros.forEach { (label, grams, tint) ->
            Column(
                Modifier.weight(1f).clip(MaterialTheme.shapes.small).background(FarmColors.Shade).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(tint))
                    Text(label, style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                }
                Text(
                    "${numberText(grams.toPlainString())} g",
                    style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
    if (energyWeights.any { it > 0f }) {
        Text("三大营养素供能占比", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
        Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
            energyWeights.forEachIndexed { index, energy ->
                if (energy > 0f) Box(Modifier.weight(energy).fillMaxHeight().background(macros[index].third))
            }
        }
    }
}

@Composable
private fun NutritionDishRow(entry: JSONObject, dish: MenuItem?) {
    val nutrition = entry.optJSONObject("nutrition")
    val name = dish?.name ?: nutrition?.str("recipeName")?.ifBlank { "已记录菜品" } ?: "已记录菜品"
    val kcal = nutrition?.str("kcal").orEmpty()
    val energy = when {
        kcal.isBlank() -> "营养未知"
        nutrition?.str("status") == "PARTIAL" -> "${numberText(kcal)} kcal（部分）"
        else -> "${numberText(kcal)} kcal"
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FarmDishArt(dish?.assetKey, name, Modifier.size(60.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text("${numberText(entry.str("consumedServings"))} 份 · $energy", style = MaterialTheme.typography.bodyMedium)
            if (nutrition != null && kcal.isNotBlank()) {
                val protein = numberText(nutrition.str("proteinGrams"))
                val fat = numberText(nutrition.str("fatGrams"))
                val carbs = numberText(nutrition.str("carbsGrams"))
                Text("蛋白质 $protein g · 脂肪 $fat g · 碳水 $carbs g", style = MaterialTheme.typography.bodySmall)
            }
            val missing = nutrition?.textList("missingIngredients").orEmpty()
            if (missing.isNotEmpty()) {
                Text("暂缺数据：${missing.joinToString("、")}", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
            }
            if (nutrition?.optBoolean("approximate") == true) {
                Text("部分用量按常用份量换算", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
            }
        }
    }
}

@Composable private fun NutritionSources(recipes: List<JSONObject>, catalog: List<JSONObject>) {
    val recipeSources = recipes.filter { it.textList("sources").isNotEmpty() }.distinctBy { it.optLong("recipeId") }
    if (recipeSources.isEmpty() && catalog.isEmpty()) return
    FarmPanel(Modifier.fillMaxWidth()) {
        if (recipeSources.isNotEmpty()) {
            Text("本餐菜品的估算依据", style = MaterialTheme.typography.titleMedium)
            for (recipe in recipeSources) {
                Text(recipe.str("recipeName"), style = MaterialTheme.typography.titleSmall)
                Text(recipe.textList("sources").joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (catalog.isNotEmpty()) {
            if (recipeSources.isNotEmpty()) HorizontalDivider(color = FarmColors.Border)
            Text("食材数据来源", style = MaterialTheme.typography.titleMedium)
            for (ingredient in catalog) {
                Text(ingredient.str("ingredientName"), style = MaterialTheme.typography.titleSmall)
                val details = listOf("sourceSystem", "sourceRelease", "sourceFoodId", "sourceDescription", "sourceNote")
                    .map { ingredient.str(it) }.filter(String::isNotBlank)
                Text(details.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

internal fun photoAnalysisFailure(code: String?): String = when (code) {
    "PROVIDER_TIMEOUT" -> "等了好一会儿，还没收到识图结果。可以重试，也可以手动选菜。"
    "PROVIDER_BUSY" -> "识图服务正忙，请稍后再试。"
    "PROVIDER_REJECTED" -> "识图服务暂时无法受理这张照片，可以先手动选菜。"
    "INVALID_OUTPUT" -> "这次没能读出完整结果，可以重试或手动选菜。"
    "INTERRUPTED" -> "这次识图中断了，可以重新识别。"
    else -> "暂时无法完成识图，可以稍后重试或手动选菜。"
}

private fun photoAnalysisLabel(status: String): String = when (status) {
    "NONE" -> "尚未识图"
    "READY" -> "识别完成"
    "RUNNING" -> "识别中"
    "FAILED" -> "识别失败"
    "UNKNOWN" -> "未能识别菜品"
    else -> "识别状态暂不可用"
}

private data class MealPhotoKey(val scope: String, val mealId: Long, val photoId: Long, val thumbnail: Boolean)

private object MealPhotoCache {
    private val cache = object : LruCache<MealPhotoKey, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: MealPhotoKey, value: Bitmap) = value.allocationByteCount
    }
    private val downloads = Semaphore(3)

    fun remove(scope: String, mealId: Long, photoId: Long) {
        cache.remove(MealPhotoKey(scope, mealId, photoId, thumbnail = true))
        cache.remove(MealPhotoKey(scope, mealId, photoId, thumbnail = false))
    }

    suspend fun load(key: MealPhotoKey): Bitmap = withContext(Dispatchers.IO) {
        cache.get(key) ?: downloads.withPermit {
            cache.get(key) ?: run {
                val bytes = LocalApi.photoBytes(key.mealId, key.photoId, thumbnail = key.thumbnail)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                require(bounds.outWidth > 0 && bounds.outHeight > 0) { "照片无法解码" }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1024) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: error("照片无法解码")
                cache.put(key, bitmap)
                bitmap
            }
        }
    }
}

@Composable private fun PrivatePhoto(
    key: MealPhotoKey,
    modifier: Modifier = Modifier,
    description: String = if (key.thumbnail) "本餐照片缩略图" else "本餐照片",
) {
    var bitmap by remember(key) { mutableStateOf<Bitmap?>(null) }
    var failure by remember(key){mutableStateOf<String?>(null)}
    var retry by remember(key){mutableIntStateOf(0)}
    LaunchedEffect(key,retry){
        try{bitmap=MealPhotoCache.load(key);failure=null}
        catch(e:CancellationException){throw e}
        catch(e:Exception){failure=readableError(e)}
    }
    val image = bitmap
    val thumbnail = key.thumbnail
    val imageModifier = if (thumbnail) {
        modifier.fillMaxWidth().height(100.dp).clip(MaterialTheme.shapes.small)
    } else modifier.fillMaxWidth().heightIn(max = 420.dp)
    if(image!=null)Image(image.asImageBitmap(),description,imageModifier,contentScale=if(thumbnail)ContentScale.Crop else ContentScale.Fit)
    else if(failure!=null){if(thumbnail)TextButton(onClick={retry++}){Text("重试图片")}else Notice(failure!!){retry++}}
    else Box(imageModifier,contentAlignment=androidx.compose.ui.Alignment.Center){BusyState()}
}
