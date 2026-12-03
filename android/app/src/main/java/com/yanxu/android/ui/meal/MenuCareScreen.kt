package com.yanxu.android.ui.meal

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import kotlin.math.abs

/** Mutations use the menu wizard's versioned request and persisted receipt. */
@Composable
fun MenuCareScreen(
    mealTitle: String, mealId: Long, sessionId: Long, sessionVersion: Long, currentMealVersion: Long,
    enabled: Boolean, submitting: Boolean, awaitingConfirmation: Boolean, mutationError: String?,
    onTurn: (String, Long?, JSONObject?) -> Unit, onRetryPending: () -> Unit, onRefresh: () -> Unit,
    onBack: () -> Unit, onEditPeople: () -> Unit, onEditMenu: () -> Unit,
    loadPreview: suspend (String) -> JSONObject = { LocalApi.objectRequest("GET", it) },
    onReviewMenu: () -> Unit = onEditMenu,
    onReviewIngredient: ((Long, String) -> Unit)? = null,
) {
    PrepareDiningFurniture()
    var personKey by rememberSaveable(sessionId) { mutableStateOf("") }
    var dishId by rememberSaveable(sessionId) { mutableStateOf<Long?>(null) }
    var tablePage by rememberSaveable(sessionId) { mutableIntStateOf(0) }
    var dishPage by rememberSaveable(sessionId) { mutableIntStateOf(0) }
    var showCandidates by rememberSaveable(sessionId) { mutableStateOf(false) }
    var selectedCandidate by rememberSaveable(sessionId) { mutableLongStateOf(-1) }
    var requestedReplacement by rememberSaveable(sessionId) { mutableStateOf<Long?>(null) }
    var preview by remember(sessionId) { mutableStateOf<CarePreview?>(null) }
    var loadedFor by remember(sessionId) { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(true) }
    var readError by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var unlock by rememberSaveable { mutableStateOf(false) }
    var scopeConfirmation by rememberSaveable { mutableStateOf(false) }
    var success by remember { mutableStateOf<String?>(null) }
    var sources by rememberSaveable(personKey, dishId) { mutableStateOf(false) }
    var checksExpanded by rememberSaveable(sessionId, personKey, dishId) { mutableStateOf(false) }
    val data = preview
    val selectedDish = data?.items?.find { it.card.recipeId == dishId }
    val guest = data?.people?.find { it.key == personKey }
    val query = dishId.takeIf { showCandidates && data?.version == sessionVersion && selectedDish != null }
    val latestVersion by rememberUpdatedState(sessionVersion)
    val latestMealVersion by rememberUpdatedState(currentMealVersion)
    val latestQuery by rememberUpdatedState(query)
    val context = LocalContext.current
    val reduced = LocalReduceMotion.current || runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
    val scroll = rememberScrollState()

    fun closeCandidates() {
        showCandidates = false
        selectedCandidate = -1
    }
    fun back() {
        if (showCandidates) closeCandidates()
        else if (personKey.isNotBlank() || dishId != null) { personKey = ""; dishId = null }
        else onBack()
    }
    BackHandler(onBack = ::back)
    LaunchedEffect(showCandidates, personKey) { scroll.scrollTo(0) }
    LaunchedEffect(success) {
        if (success != null) { delay(3000); success = null }
    }
    LaunchedEffect(sessionId, sessionVersion, currentMealVersion, query, refresh) {
        loading = true
        readError = null
        val prior = preview
        try {
            val base = "/meals/$mealId/menu-sessions/$sessionId/care"
            val loaded = parseCarePreview(loadPreview(if (query == null) base else "$base?recipeId=$query"))
            if (careResponseAccepted(loaded, sessionId, latestVersion, latestMealVersion, query, latestQuery)) {
                if (prior != null && loaded.version > prior.version) {
                    val old = prior.items.find { it.card.recipeId == dishId }
                    val replacement = loaded.items.find { it.card.recipeId == requestedReplacement }
                    if (old != null && loaded.items.none { it.card.recipeId == dishId }) {
                        dishId = replacement?.card?.recipeId
                        if (replacement != null) success = "${old.card.name} → ${replacement.card.name}"
                        closeCandidates()
                    }
                    selectedCandidate = -1
                    requestedReplacement = null
                }
                preview = loaded
                loadedFor = query
            } else readError = "菜单已变化，请读取最新草稿后再查看"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            readError = readableError(e)
        } finally {
            loading = false
        }
    }

    val canWrite = data != null && !loading && readError == null && data.version == sessionVersion &&
        !data.stale && data.blockedReasons.isEmpty() && enabled && !awaitingConfirmation && !submitting
    val candidates = data?.candidates.orEmpty().takeIf { loadedFor == dishId && query == dishId }.orEmpty()
    val choice = candidates.find { it.card.recipeId == selectedCandidate }
    val conflicts = data?.issues.orEmpty().filter { it.status == "CONFLICT" && it.recipeId != null }
    val checks = careCheckGroups(data?.issues.orEmpty())
    val duplicateSeats = careDuplicateSeats(data?.people.orEmpty())
    val seatNumbers = data?.people.orEmpty().mapIndexed { index, person -> person.key to index + 1 }.toMap()
    val issue = careOrderedIssues(conflicts, personKey).firstOrNull { guest == null || it.personKey == personKey }
    val isChoosing = showCandidates && selectedDish != null

    fun focusIssue() {
        issue ?: return
        personKey = issue.personKey
        dishId = issue.recipeId
        data?.let { current ->
            val peopleIndex = current.people.indexOfFirst { it.key == issue.personKey }
            var firstSeat = 0
            for ((index, count) in participantDiningGroups(current.people.size).withIndex()) {
                if (peopleIndex in firstSeat until firstSeat + count) { tablePage = index; break }
                firstSeat += count
            }
            dishPage = (current.items.indexOfFirst { it.card.recipeId == issue.recipeId }.coerceAtLeast(0)) / 6
        }
    }
    val footer: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when {
                data?.stale == true -> FarmButton("返回菜单更新信息", onBack,
                    Modifier.testTag("care-resync"), enabled = !submitting, icon = Glyph.Refresh)
                isChoosing -> FarmButton("确认替换", {
                    val replacement = choice?.card?.recipeId ?: return@FarmButton
                    requestedReplacement = replacement
                    onTurn("REPLACE", selectedDish?.card?.recipeId, JSONObject().put("replacementRecipeId", replacement))
                }, Modifier.testTag("care-confirm-replacement"), enabled = canWrite && choice != null &&
                    data?.candidateBlockedReasons?.isEmpty() == true, busy = submitting, icon = Glyph.Check)
                data?.people?.isEmpty() == true -> FarmButton("安排用餐人员", onEditPeople, icon = Glyph.People)
                data?.items?.isEmpty() == true -> FarmButton("挑选本餐菜品", onEditMenu, icon = Glyph.Chef)
                selectedDish?.card?.locked == true -> FarmButton("取消保留后再替换", { unlock = true },
                    enabled = canWrite, icon = Glyph.Edit)
                selectedDish != null -> FarmButton("查看替换菜品", { showCandidates = true; selectedCandidate = -1 },
                    enabled = canWrite, icon = Glyph.Refresh)
                issue != null -> FarmButton(if (issue.severity == "HARD") "查看需要调整的菜" else "查看口味提醒",
                    ::focusIssue, enabled = !loading, icon = Glyph.Next)
                checks.isNotEmpty() -> FarmButton("核对用餐信息", onEditPeople,
                    Modifier.testTag("care-check-people"), enabled = canWrite, icon = Glyph.People)
                else -> FarmButton("返回菜单回顾", onReviewMenu, Modifier.testTag("care-review"), enabled = canWrite, icon = Glyph.Back)
            }
            if (!isChoosing && data?.stale != true && (issue != null || selectedDish != null || data?.canUndo == true)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (data?.canUndo == true) FarmButton("撤销上次替换", {
                        onTurn("UNDO_REPLACE", null, null)
                    }, Modifier.weight(1f).testTag("care-undo"), primary = false, enabled = canWrite)
                    if (issue != null || selectedDish != null) FarmButton("返回菜单回顾", onReviewMenu,
                        Modifier.weight(1f).testTag("care-review"), primary = false, enabled = canWrite)
                }
            }
        }
    }

    Surface(Modifier.fillMaxSize().testTag("care-root"), color = FarmColors.Paper, contentColor = FarmColors.Ink) {
        Column(Modifier.farmScreenInsets()) {
            FarmHeader(
                when {
                    isChoosing -> "更换${selectedDish?.card?.name.orEmpty()}"
                    guest != null -> "饮食要求"
                    else -> "一桌照顾"
                }, ::back,
            )
            FarmPage(state = scroll, footer = if (data == null) null else footer) {
                if (loading) BusyState()
                (readError ?: mutationError)?.let { message ->
                    Notice(message) { refresh++; onRefresh() }
                }
                if (awaitingConfirmation) {
                    Notice("上次修改结果待核对，已保留原操作")
                    FarmButton("查询并重试上次操作", onRetryPending, primary = false, enabled = !submitting)
                }
                data ?: return@FarmPage
                if (data.stale) Notice(data.blockedReasons.distinct().joinToString("\n")
                    .ifBlank { "请返回菜单更新本餐信息" })
                else data.blockedReasons.distinct().forEach { Notice(it) }
                if (data.version > sessionVersion) FarmButton("读取最新草稿", onRefresh, primary = false, enabled = !submitting)

                if (guest != null) {
                    CareGuest(guest)
                    seatNumbers[guest.key]?.let { Text("本餐座位 $it", color = FarmColors.Quiet) }
                }
                else {
                    Text(mealTitle, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${data.people.size} 人 · ${data.items.size} 道菜", color = FarmColors.Quiet)
                }

                if (isChoosing && selectedDish != null) {
                    Text("请选择替换的菜品", style = MaterialTheme.typography.titleLarge)
                    Text("保留 ${numberText(selectedDish.card.servings)} 份 · ${RecipeScope.fromSession(data.recipeScope).label}",
                        color = FarmColors.Quiet)
                    Text("按本桌忌口和厨房筛选", Modifier.testTag("care-filter-basis"),
                        color = FarmColors.Quiet)
                    if (loadedFor == dishId && !loading) {
                        data.candidateBlockedReasons.forEach { Notice(it) }
                        if (candidates.isEmpty()) {
                            Text("当前人员、厨房和菜谱范围内暂无合适的候选")
                            if (data.recipeScope == "FEATURED") FarmButton("切换全部菜谱", { scopeConfirmation = true },
                                primary = false, enabled = canWrite)
                        }
                    }
                    candidates.forEach { candidate ->
                        key(candidate.card.recipeId) {
                            CareReplacementCandidate(candidate, choice?.card?.recipeId == candidate.card.recipeId, canWrite,
                                { selectedCandidate = candidate.card.recipeId },
                                Modifier.testTag("care-candidate-${candidate.card.recipeId}"))
                        }
                    }
                    choice?.let { candidate ->
                        Text("${selectedDish.card.name} → ${candidate.card.name}",
                            Modifier.testTag("care-replacement-preview"), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        CareIssueList(candidate.issues.filter { it.status == "CONFLICT" }, personKey, duplicateSeats, showClear = false)
                        val candidateChecks = careCheckGroups(candidate.issues)
                        if (candidateChecks.isNotEmpty()) Text("仍有 ${candidateChecks.size} 位用餐者的资料待核对",
                            fontSize = 18.sp, lineHeight = 26.sp, color = FarmColors.Quiet)
                    }
                    FarmButton("返回圆桌", ::closeCandidates, primary = false, icon = Glyph.Back)
                    return@FarmPage
                }

                if (data.people.isEmpty()) FarmRow("返回编辑用餐人员", Glyph.People, onEditPeople, "还没有用餐人员")
                if (data.items.isEmpty()) FarmRow("返回调整菜单", Glyph.Chef, onEditMenu, "草稿还没有菜品")
                if (guest == null && selectedDish == null && data.people.isNotEmpty() && data.items.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().testTag("care-overview-summary").padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(careOverviewTitle(data.issues), fontSize = 24.sp, lineHeight = 32.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (conflicts.any { it.severity == "HARD" }) FarmColors.Error else FarmColors.Ink)
                        if (checks.isNotEmpty()) Text("${checks.size} 位用餐者的资料待核对，尚不能完整判断",
                            fontSize = 18.sp, lineHeight = 26.sp, color = FarmColors.Quiet)
                    }
                }
                val groups = participantDiningGroups(data.people.size)
                val tableIndex = tablePage.coerceIn(0, groups.lastIndex)
                val dishPageCount = ((data.items.size + 5) / 6).coerceAtLeast(1)
                val dishIndex = dishPage.coerceIn(0, dishPageCount - 1)
                val visiblePeople = data.people.drop(groups.take(tableIndex).sum()).take(groups[tableIndex])
                val visibleDishes = data.items.drop(dishIndex * 6).take(6)
                if (groups.size > 1) CarePager("第 ${tableIndex + 1} / ${groups.size} 桌 · 共用本餐菜单", tableIndex,
                    groups.size, "care-table-pages") { tablePage = it }
                if (dishPageCount > 1) CarePager("菜品第 ${dishIndex + 1} / $dishPageCount 页", dishIndex,
                    dishPageCount, "care-dish-pages") { dishPage = it }
                if (data.people.isNotEmpty() && data.items.isNotEmpty()) {
                    CareRoundTable(visiblePeople, visibleDishes, personKey, dishId, reduced, dishIndex * 6, duplicateSeats, seatNumbers,
                        onPerson = { personKey = it; dishId = null; success = null },
                        onDish = { dishId = data.items.getOrNull(it)?.card?.recipeId; success = null })
                }
                if (guest != null) {
                    val other = careOtherPageDishCount(data.issues, guest.key, visibleDishes.map { it.card.recipeId }.toSet())
                    if (other > 0) Text("其他菜品页还有 $other 道菜涉及这位用餐者", color = FarmColors.Quiet)
                }
                success?.let {
                    Text("已更新草稿 · $it", Modifier.testTag("care-success"), color = FarmColors.OliveDark)
                }
                CareExplanation(listOf(personKey, dishId), reduced) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val issues = careRelevantIssues(when {
                            selectedDish != null -> selectedDish.issues + data.issues.filter { it.recipeId == null }
                            guest != null -> data.issues.filter { it.personKey == guest.key }
                            else -> data.issues
                        })
                        if (selectedDish != null) FarmPanel(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CareRecipeImage(selectedDish.card, Modifier.size(88.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(selectedDish.card.name, style = MaterialTheme.typography.titleLarge)
                                    Text("${numberText(selectedDish.card.servings)} 份" +
                                        if (selectedDish.card.locked) " · 已保留" else "", color = FarmColors.Quiet)
                                }
                            }
                            CareIssueList(selectedDish.issues.filter { it.status == "CONFLICT" }, personKey, duplicateSeats,
                                showClear = selectedDish.issues.isEmpty() && checks.isEmpty())
                        } else if (guest == null) {
                            Text("点头像查看忌口", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                        } else {
                            val related = data.items.filter { dish -> dish.issues.any { it.personKey == guest.key && it.status == "CONFLICT" } }
                            if (related.isEmpty()) Text(if (careCheckGroups(issues).isNotEmpty())
                                "资料尚未核对完整，暂不能排除饮食冲突" else "按已记录信息，本餐没有相关饮食冲突", color = FarmColors.Quiet)
                            related.forEach { dish ->
                                Box(Modifier.testTag("care-related-${dish.card.recipeId}")) { FarmRow(dish.card.name, Glyph.Chef, { dishId = dish.card.recipeId },
                                    dish.issues.filter { it.personKey == guest.key && it.status == "CONFLICT" }
                                        .map { "配方含${it.ingredient}" }.distinct().joinToString("、")) }
                            }
                        }
                        val checkGroups = careCheckGroups(issues)
                        if (checkGroups.isNotEmpty()) {
                            HorizontalDivider(color = FarmColors.Border, modifier = Modifier.padding(top = 8.dp))
                            FarmExpandable("${checkGroups.size} 位用餐者的资料待核对", Glyph.People, checksExpanded,
                                { checksExpanded = !checksExpanded }) {
                                checkGroups.forEach { group ->
                                    val person = data.people.firstOrNull { it.key == group.key }
                                    Column(Modifier.fillMaxWidth().testTag("care-check-group-${group.key}")
                                        .padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            if (person != null) PixelAsset(person.avatarKey, "", Modifier.size(44.dp))
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(group.name, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
                                                duplicateSeats[group.key]?.let { Text("本餐座位 $it", color = FarmColors.Quiet) }
                                                Text(careCheckSummary(group.issues), fontSize = 18.sp, lineHeight = 26.sp, color = FarmColors.Quiet)
                                                group.issues.filter { it.recipeId == null }.groupBy { it.source }.forEach { (source, entries) ->
                                                    val originals = entries.filter { it.status != "MISSING" }.map { it.restriction }.filter { it.isNotBlank() }.distinct()
                                                    if (originals.isNotEmpty()) Text("${careSourceLabel(source)}：${originals.joinToString("、")}\n系统暂时无法判断相关食材，请核实",
                                                        fontSize = 18.sp, lineHeight = 26.sp, color = FarmColors.Quiet)
                                                }
                                                group.issues.filter { it.recipeId != null }.distinctBy { it.recipeId to it.ingredient }.forEach { issue ->
                                                    val dishName = data.items.firstOrNull { it.card.recipeId == issue.recipeId }?.card?.name ?: "这道菜"
                                                    val message = if (issue.issueType == "IDENTITY" || issue.issueType == "RECIPE_DATA")
                                                        "$dishName：食材记录不完整或不一致，请编辑菜谱或换菜" else "$dishName：${issue.ingredient.ifBlank { "食材" }}的配料待核对"
                                                    Text(message, fontSize = 18.sp, lineHeight = 26.sp, color = FarmColors.Quiet)
                                                    if (issue.issueType == "COMPOSITION" && issue.ingredientId != null && onReviewIngredient != null) {
                                                        FarmButton("核对${issue.ingredient.ifBlank { "食材" }}配料", { onReviewIngredient(issue.ingredientId, issue.ingredient) }, primary = false, enabled = canWrite, icon = Glyph.Edit)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                FarmButton("修改用餐信息", onEditPeople, primary = false, enabled = canWrite, icon = Glyph.Edit)
                            }
                        }
                        if (guest != null) FarmExpandable(
                            "查看禁食来源", Glyph.Info, sources, { sources = !sources },
                        ) {
                            guest?.information?.forEach { field ->
                                val values = when (field.status) {
                                    "MISSING" -> if (field.source == "DISLIKE") "未填写（可选）" else "未填写，待核对"
                                    "EXPLICIT_NONE" -> "已明确填写无"
                                    "UNRESOLVED" -> "${field.values.joinToString("、")}（待核对）"
                                    else -> field.values.joinToString("、")
                                }
                                Text("${careSourceLabel(field.source)} · $values", color = FarmColors.Quiet)
                            }
                        }
                    }
                }
                if (!canWrite || (checks.isNotEmpty() && issue == null && selectedDish == null)) {
                    TextButton(onClick = onBack) { Text("返回菜单回顾") }
                }
            }
        }
    }

    if (unlock) ConfirmDialog("取消保留这道菜？", "取消保留后，才能从候选中换一道菜", "确认取消保留",
        onDismiss = { unlock = false }, onConfirm = {
            if (canWrite) selectedDish?.let { onTurn("LOCK", it.card.recipeId, JSONObject().put("locked", false)) }
            unlock = false
        })
    if (scopeConfirmation) ConfirmDialog("切换到全部菜谱？", "保留已选菜和份量，并继续核对全桌人员与厨房条件", "确认切换全部",
        onDismiss = { scopeConfirmation = false }, onConfirm = {
            if (canWrite) onTurn("SET_RECIPE_SCOPE", null, JSONObject().put("recipeScope", "ALL"))
            scopeConfirmation = false
        })
}

@Composable
private fun CareGuest(guest: CarePerson) {
    val restrictions = guest.information
        .filter { it.status in setOf("RECORDED", "UNRESOLVED") }
        .flatMap { it.values }.filter(String::isNotBlank).distinct()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        PixelAsset(guest.avatarKey, "${guest.name}的头像", Modifier.size(68.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(guest.name, style = MaterialTheme.typography.headlineSmall)
            Text(if (restrictions.isNotEmpty()) "禁食 · ${restrictions.joinToString("、")}"
                else if (guest.information.filter { it.source != "DISLIKE" }.let { it.isNotEmpty() && it.all { field -> field.status == "EXPLICIT_NONE" } }) "禁食 · 已确认无"
                else "禁食 · 待核对", color = FarmColors.Quiet)
        }
    }
}

/** Only the paper changes opacity; it keeps one live set of controls during rapid selections. */
@Composable internal fun CareExplanation(selectionKey:Any,reduced:Boolean,modifier:Modifier=Modifier,content:@Composable ()->Unit){
    val alpha=remember{Animatable(1f)}
    var previousKey by remember{mutableStateOf(selectionKey)}
    LaunchedEffect(selectionKey,reduced){
        val changed=previousKey!=selectionKey
        previousKey=selectionKey
        if(reduced||!changed)alpha.snapTo(1f)
        else{alpha.snapTo(0f);alpha.animateTo(1f,tween(150))}
    }
    Box(modifier.testTag("care-explanation").graphicsLayer{this.alpha=if(reduced)1f else alpha.value}){content()}
}

@Composable private fun CareBadge(text: String, color: Color, fullWidth: Boolean = false) {
    Text(text, fontSize = 16.sp, lineHeight = 22.sp, textAlign = TextAlign.Center,
        color = color, fontWeight = FontWeight.Bold,
        modifier = (if (fullWidth) Modifier.fillMaxWidth() else Modifier)
            .background(FarmColors.Surface, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 2.dp))
}
@Composable private fun CarePager(label: String, page: Int, count: Int, tag: String, onPage: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(modifier = Modifier.testTag("$tag-previous").semantics { contentDescription = "上一页" },
            enabled = page > 0, onClick = { onPage(page - 1) }) {
            AppIcon(Glyph.Back, color = if (page > 0) FarmColors.Ink else FarmColors.Border)
        }
        Text(label, Modifier.weight(1f), fontSize = 18.sp, lineHeight = 26.sp,
            textAlign = TextAlign.Center, color = FarmColors.Quiet)
        IconButton(modifier = Modifier.testTag("$tag-next").semantics { contentDescription = "下一页" },
            enabled = page < count - 1, onClick = { onPage(page + 1) }) {
            AppIcon(Glyph.Next, color = if (page < count - 1) FarmColors.Ink else FarmColors.Border)
        }
    }
}
@Composable private fun CareIssueList(issues: List<CareIssue>, personKey: String, duplicateSeats: Map<String, Int>, showClear: Boolean = true) {
    val relevant = careRelevantIssues(issues)
    if (relevant.isEmpty() && showClear) Text("按已记录信息，这道菜没有饮食冲突", color = FarmColors.Quiet)
    careOrderedIssues(relevant, personKey).groupBy { it.personKey.ifBlank { it.personName } }.forEach { (key, entries) ->
        Column(Modifier.fillMaxWidth().testTag("care-issue-person-$key").padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(entries.first().personName, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
            duplicateSeats[key]?.let { Text("本餐座位 $it", color = FarmColors.Quiet) }
            entries.forEachIndexed { index, issue ->
                Column(Modifier.testTag("care-issue-${issue.personKey}-${issue.recipeId ?: "unknown"}"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (index == 0) {
                        val hard = entries.any { it.status == "CONFLICT" && it.severity == "HARD" }
                        CareBadge(if (hard) "涉及禁食" else "饮食偏好 · 可保留", if (hard) FarmColors.Error else FarmColors.Quiet)
                    }
                    Text(careIssueText(issue).removePrefix("${issue.personName}："), fontSize = 18.sp, lineHeight = 26.sp, color = FarmColors.Ink)
                    careEvidenceText(issue).takeIf { it.isNotBlank() }?.let { Text(it, fontSize = 18.sp, lineHeight = 26.sp, color = FarmColors.Quiet) }
                }
            }
        }
    }
}
@Composable private fun CareRecipeImage(card: CareCard, modifier: Modifier) {
    RecipePhoto(card.name, modifier, card.assetKey, trimTransparent = true)
}
@Composable private fun CareReplacementCandidate(dish: CareDish, chosen: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    FarmPanel(modifier.fillMaxWidth().selectable(chosen, enabled = enabled, role = Role.RadioButton, onClick = onClick), selected = chosen, padding = 8.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CareRecipeImage(dish.card, Modifier.size(112.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(dish.card.name, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
                if (dish.card.role.isNotBlank()) Text(dish.card.role, fontSize = 18.sp, color = FarmColors.Quiet)
                val remaining = careRelevantIssues(dish.issues).count { it.status == "CONFLICT" }
                if (remaining > 0) Text("仍有 $remaining 项饮食提醒", color = FarmColors.Quiet)
            }
            if (chosen) AppIcon(Glyph.Check, Modifier.size(24.dp), FarmColors.Olive)
        }
    }
}

/** Seats stay outside the dish grid, so two large plates and six normal plates both have a real centre. */
@Composable private fun CareRoundTable(people: List<CarePerson>, dishes: List<CareDish>, personKey: String, selectedRecipeId: Long?, reduced: Boolean, startSlot: Int, duplicateSeats: Map<String, Int>, seatNumbers: Map<String, Int>, onPerson: (String) -> Unit, onDish: (Int) -> Unit) {
    val upperCount = (people.size + 1) / 2
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("care-table-scene"), contentAlignment = Alignment.Center) {
        val columns = when { dishes.size <= 2 -> dishes.size.coerceAtLeast(1); dishes.size <= 4 -> 2; else -> 3 }
        val tileWidth = when {
            dishes.size == 1 -> minOf(180.dp, maxWidth * .55f)
            dishes.size <= 2 -> (maxWidth - 44.dp) / 2
            dishes.size <= 4 -> minOf(124.dp, (maxWidth - 72.dp) / 2)
            else -> minOf(104.dp, (maxWidth - 28.dp) / 3)
        }
        val compactPlates = dishes.size > 2 && LocalDensity.current.fontScale >= 1.2f
        val diameter = maxWidth * if (dishes.size <= 2) .86f else .98f
        // Near the bottom rim a narrow circular table has less usable width for a pair of labels.
        val rimClearance = if (compactPlates) (36.dp + (360.dp - maxWidth).coerceAtLeast(0.dp)).coerceAtMost(76.dp) else 0.dp
        val tabletop = Modifier.drawBehind { drawPixelDiningTable(center, diameter.toPx() / 2, 0) }
        Column(Modifier.fillMaxWidth().then(if (compactPlates) Modifier else tabletop).padding(vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CareSeats(people.take(upperCount), personKey, reduced, duplicateSeats, seatNumbers, onPerson)
            // At large type sizes, seat labels wrap independently of the tabletop and its dish grid.
            Box(Modifier.fillMaxWidth().heightIn(min = if (compactPlates) diameter else 0.dp)
                .then(if (compactPlates) tabletop else Modifier).testTag("care-table-surface"),
                contentAlignment = Alignment.Center) {
                Column(
                    Modifier.padding(bottom = rimClearance),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(if (compactPlates) 4.dp else 12.dp),
                ) {
                    dishes.chunked(columns).forEachIndexed { row, entries ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            entries.forEachIndexed { column, dish -> key(startSlot + row * columns + column) {
                                CareDishTile(dish, personKey, selectedRecipeId == dish.card.recipeId, reduced,
                                    Modifier.width(tileWidth), compactPlates = compactPlates,
                                    onClick = { onDish(startSlot + row * columns + column) })
                            } }
                        }
                    }
                }
            }
            CareSeats(people.drop(upperCount), personKey, reduced, duplicateSeats, seatNumbers, onPerson)
        }
    }
}
@Composable private fun CareSeats(people: List<CarePerson>, personKey: String, reduced: Boolean, duplicateSeats: Map<String, Int>, seatNumbers: Map<String, Int>, onPerson: (String) -> Unit) {
    if (people.isEmpty()) return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Top) {
        people.forEach { guest -> key(guest.key) {
            val selected = guest.key == personKey
            var truncated by remember(guest.name) { mutableStateOf(false) }
            val lift by animateDpAsState(if (selected) (-4).dp else 0.dp, tween(if (reduced) 0 else 180), label = "care-person-lift")
            Column(Modifier.weight(1f).padding(horizontal = 3.dp).offset(y = lift).testTag("care-person-${guest.key}")
                .semantics { this.selected = selected }.clickable(role = Role.Button) { onPerson(guest.key) }, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(56.dp)) {
                    Canvas(Modifier.fillMaxSize()) { drawPixelDiningChair(Offset(size.width / 2, size.height * .63f), size.width * .84f) }
                    PixelAsset(guest.avatarKey, guest.name, Modifier.fillMaxSize())
                }
                Text(guest.name, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { truncated = it.hasVisualOverflow },
                    color = if (selected) FarmColors.OliveDark else FarmColors.Ink, textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(min = 64.dp).drawBehind { drawPixelDiningNameplate(selected, wooden = true) }.padding(horizontal = 4.dp, vertical = 2.dp))
                if (truncated || guest.key in duplicateSeats) seatNumbers[guest.key]?.let {
                    Text("座位 $it", fontSize = 16.sp, lineHeight = 22.sp, color = FarmColors.Quiet)
                }
            }
        } }
    }
}
@Composable internal fun CareDishTile(dish:CareDish,personKey:String,selected:Boolean,reduced:Boolean,modifier:Modifier,compactPlates:Boolean = false,onClick:()->Unit){
    var displayed by remember{mutableStateOf(dish)}
    val phase=remember{Animatable(0f)}
    LaunchedEffect(dish.card.recipeId,reduced){
        if(reduced){displayed=dish;phase.snapTo(0f)}
        else if(displayed.card.recipeId!=dish.card.recipeId){
            phase.animateTo(-1f,tween(175))
            displayed=dish
            phase.snapTo(1f)
            phase.animateTo(0f,tween(175))
        }else if(phase.value!=0f)phase.animateTo(0f,tween(175))
    }
    val visible=if(reduced||displayed.card.recipeId==dish.card.recipeId)dish else displayed
    val moving=!reduced&&(displayed.card.recipeId!=dish.card.recipeId||phase.isRunning)
    val related = visible.issues.filter { it.status == "CONFLICT" && (personKey.isBlank() || it.personKey == personKey) }
    Column(modifier.graphicsLayer{this.alpha=if(reduced)1f else (1f-abs(phase.value)).coerceIn(0f,1f);translationY=if(reduced)0f else phase.value*8.dp.toPx()}.testTag("care-dish-${visible.card.recipeId}").semantics{this.selected=selected}.clickable(enabled=!moving,role=Role.Button,onClick=onClick).padding(2.dp),horizontalAlignment=Alignment.CenterHorizontally){
        CareRecipeImage(visible.card, Modifier.fillMaxWidth().aspectRatio(if (compactPlates) 1.6f else 1f).testTag("care-dish-art-${visible.card.recipeId}"))
        Text(visible.card.name,fontSize=20.sp,lineHeight=26.sp,fontWeight=FontWeight.Bold,color=FarmColors.Ink,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().padding(vertical=2.dp))
        Box(Modifier.width(40.dp).height(3.dp).background(if(selected)FarmColors.Olive else Color.Transparent))
        if (visible.card.locked) CareBadge("已保留", FarmColors.Quiet, fullWidth = true)
        if(related.isNotEmpty())CareBadge(if(related.any{it.severity=="HARD"})"涉及禁食"else"口味提醒",if(related.any{it.severity=="HARD"})FarmColors.Error else FarmColors.Quiet,fullWidth=true)
    }
}
