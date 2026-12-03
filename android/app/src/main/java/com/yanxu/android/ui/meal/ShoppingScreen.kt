package com.yanxu.android.ui.meal

import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yanxu.android.data.*
import com.yanxu.android.theme.warmSheetProperties
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.LocalHaptics
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.CancellationException
import java.math.BigDecimal

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun ShoppingScreen(vm:FoodViewModel,next:()->Unit) {
    val meal=vm.state.meal?:return
    val context=LocalContext.current
    val owner:ShoppingPurchaseViewModel=viewModel(key="shopping-${meal.id}-${System.identityHashCode(vm)}",factory=remember(meal.id,vm){object:ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T:ViewModel> create(modelClass:Class<T>):T=ShoppingPurchaseViewModel(meal.id,vm.repository,DeviceShoppingPurchaseJournal(context,meal.id),vm::refresh) as T
    }})
    val purchases=owner.purchases
    val state by purchases.state.collectAsState()
    val batch=state.shopping?:vm.state.shopping
    val staleReady = meal.status == "READY" && meal.capabilities?.stockShortage == true
    var tab by rememberSaveable(meal.id){mutableIntStateOf(0)}
    var editId by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var editingPending by rememberSaveable(meal.id){mutableStateOf(false)}
    var stockExpanded by rememberSaveable(meal.id) { mutableStateOf(false) }
    var copiedList by remember(meal.id) { mutableStateOf<String?>(null) }
    var ingredientAssets by remember { mutableStateOf(emptyMap<Long, String>()) }
    val clipboard=LocalClipboardManager.current
    val reduced=LocalReduceMotion.current
    val haptics=LocalHaptics.current
    val view=LocalView.current
    val markDirty=LocalEditorDirty.current
    LaunchedEffect(vm.state.shopping){purchases.sync(vm.state.shopping)}
    LaunchedEffect(purchases){markDirty(false);purchases.resume()}
    LaunchedEffect(meal.id) {
        try {
            ingredientAssets = vm.repository.shoppingIngredientAssets()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ingredientAssets = emptyMap()
        }
    }
    LaunchedEffect(state.receiptSequence){if(state.receiptSequence>0&&haptics)view.performHapticFeedback(if(android.os.Build.VERSION.SDK_INT>=30)android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.KEYBOARD_TAP)}
    fun edit(line:ShoppingLine,pending:Boolean){editingPending=pending;editId=line.id;purchases.clearError()}
    val displayed=if(tab==0)batch?.lines.orEmpty()else batch?.purchasedLines.orEmpty()
    val allLines=(batch?.lines.orEmpty()+batch?.purchasedLines.orEmpty()).distinctBy{it.id}
    val orphaned=state.pending.values.filter{pending->allLines.none{it.id==pending.line.id}}
    val listState = rememberLazyListState()
    val pendingList = remember(batch?.lines) {
        batch?.lines.orEmpty().joinToString("\n") { "${it.name} ${numberText(it.quantity)} ${it.unit}" }
    }
    fun reconcileStock() {
        vm.action("库存已核对") { purchases.sync(vm.repository.reconcileShopping(meal.id)) }
    }
    LaunchedEffect(meal.id, staleReady) { if (staleReady) reconcileStock() }
    fun selectTab(value: Int) {
        if (tab != value) {
            tab = value
            listState.requestScrollToItem(0)
        }
    }
    fun refresh() {
        if (staleReady) {
            reconcileStock()
            return
        }
        purchases.refresh()
        vm.refresh()
    }

    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FarmChoice("待购买", tab == 0, { selectTab(0) }, Modifier.weight(1f).testTag("shopping-tab-pending"))
            FarmChoice("已购买", tab == 1, { selectTab(1) }, Modifier.weight(1f).testTag("shopping-tab-purchased"))
        }
        LazyColumn(
            Modifier.weight(1f).widthIn(max = 640.dp).fillMaxWidth(),
            state = listState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item("overview") {
                ShoppingOverview(meal, batch)
            }
            val stocked = batch?.inStockLines.orEmpty()
            if (tab == 0 && stocked.isNotEmpty()) item("household-stock") {
                FarmExpandable("库存已有 · ${stocked.size} 项（免买）", Glyph.Box, stockExpanded, { stockExpanded = !stockExpanded }) {
                    stocked.forEach { line ->
                        FarmIngredientLine(line.name, ingredientAssets[line.ingredientId],
                            amount = "${numberText(line.coveredByStockQuantity)} ${line.unit}")
                    }
                }
            }
            item("actions") {
                Row(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (tab == 0 && pendingList.isNotEmpty()) {
                        ShoppingListAction(if (copiedList == pendingList) "已复制" else "复制清单", Glyph.List) {
                            clipboard.setText(AnnotatedString(pendingList))
                            copiedList = pendingList
                        }
                    }
                    ShoppingListAction(
                        if (state.refreshing) "更新中" else "刷新清单", Glyph.Refresh, !state.refreshing, ::refresh,
                    )
                }
            }
            (state.error ?: vm.state.error)?.let { error -> item("error") { Notice(error, ::refresh) } }
            state.receipt?.let { receipt ->
                item("receipt") {
                    Text(receipt, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
                }
            }
            if (batch == null && (vm.state.loading || state.refreshing)) item("loading") { BusyState() }
            if (batch != null && displayed.isEmpty() && (tab == 1 || stocked.isEmpty())) item("empty") {
                FarmPanel(Modifier.fillMaxWidth()) {
                    Text(if (tab == 1) "还没有买到的食材" else if (staleReady) "食材库存有缺口，请更新清单"
                        else if (meal.status == "DRAFT") "确认菜单后生成采购清单"
                        else if (meal.status in listOf("COOKING", "COMPLETED")) "本餐采购已完成" else "当前食材已备齐",
                        style = MaterialTheme.typography.titleMedium)
                }
            }
            items(displayed, key = { "line-${it.id}" }) { line ->
                ShoppingItem(
                    line, ingredientAssets[line.ingredientId], tab == 1, state.pending[line.id],
                    state.drafts.containsKey(line.id), state.storageBlocked, line.id in state.householdUpdates,
                    Modifier.animateItem(fadeInSpec = tween(if (reduced) 0 else 180),
                        placementSpec = tween(if (reduced) 0 else 220), fadeOutSpec = tween(if (reduced) 0 else 160)),
                    onEdit = { edit(line, tab == 0) },
                    onPurchase = { if (state.drafts.containsKey(line.id)) edit(line, true) else purchases.buy(line) },
                    onUndo = { if (line.canUndo) purchases.undo(line) else edit(line, false) },
                    onVerify = { purchases.verify(line.id) },
                    onRetry = { purchases.retryOriginal(line.id) },
                )
            }
            items(orphaned, key = { "unresolved-${it.line.id}" }) { item ->
                FarmPanel(Modifier.fillMaxWidth()) {
                    Text(item.line.name, style = MaterialTheme.typography.titleMedium)
                    Text("请核对这笔采购", style = MaterialTheme.typography.bodyMedium, color = FarmColors.Quiet)
                    ShoppingSyncStatus(item, { purchases.verify(item.line.id) }, { purchases.retryOriginal(item.line.id) },
                        { purchases.dismissFailure(item.line.id) })
                }
            }
        }
        val previouslyCovered = meal.status == "SHOPPING" && batch?.status == "COMPLETED" &&
            (batch.inStockLines.isNotEmpty() || batch.purchasedLines.any { it.requiredQuantity != null })
        if (!staleReady && (meal.status == "READY" || previouslyCovered) && batch?.lines?.isEmpty() == true) {
            HorizontalDivider(color = FarmColors.Border)
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.unresolved) Text("请先核对采购结果", style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                FarmButton("去安排做饭", {
                    if (previouslyCovered) {
                        vm.action("库存已核对", onSuccess = { if (vm.state.meal?.status == "READY") next() }) {
                            purchases.sync(vm.repository.reconcileShopping(meal.id))
                        }
                    } else next()
                }, Modifier.testTag("shopping-plan"), enabled = !state.unresolved && !vm.state.submitting, large = true, icon = Glyph.Arrow)
            }
        }
    }
    editId?.let { id ->
        val pendingLine = batch?.lines?.find { it.id == id }
        val purchasedLine = batch?.purchasedLines?.find { it.id == id }
        val showPending = pendingLine != null && (editingPending || purchasedLine == null)
        val line = (if (showPending) pendingLine else purchasedLine) ?: state.pending[id]?.line
        if(line!=null) {
            val pending=state.pending[id]
            val unresolved=state.storageBlocked||id in state.householdUpdates||(pending!=null&&pending.phase!=ShoppingSyncPhase.FAILED)
            val draft=purchases.draft(line,showPending)
            val staleDraft=draft.expectedVersion!=null&&draft.expectedVersion!=line.version
            val bought=line.bought?.toBigDecimalOrNull()?:BigDecimal.ZERO
            val legacy=bought>BigDecimal.ZERO&&line.consumedQuantity==null
            var showEstimate by rememberSaveable(id){mutableStateOf(false)}
            var formError by remember(id){mutableStateOf<String?>(null)}
            ModalBottomSheet(properties = warmSheetProperties, onDismissRequest={editId=null},sheetState=rememberModalBottomSheetState(skipPartiallyExpanded=true),containerColor=FarmColors.Paper) {
                Column(Modifier.widthIn(max=640.dp).fillMaxWidth().navigationBarsPadding().imePadding()
                    .verticalScroll(rememberScrollState()).padding(start=20.dp,end=20.dp,top=4.dp,bottom=24.dp),
                    verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    FarmIngredientLine(line.name,ingredientAssets[line.ingredientId],
                        note=if(showPending) pendingQuantityLabel(line) else "已买 ${numberText(line.bought)} ${line.unit}",
                        action={IconAction(Glyph.Close,"收起购买信息",{editId=null})})
                    if (showPending) {
                        if (line.requiredQuantity != null && meal.status in setOf("SHOPPING", "READY")) {
                            TextButton(onClick = { if (purchases.useHouseholdStock(line)) editId = null },
                                enabled = !unresolved, modifier = Modifier.heightIn(min = 48.dp).testTag("shopping-home-$id")) {
                                AppIcon(Glyph.Home, Modifier.size(18.dp), FarmColors.OliveDark)
                                Spacer(Modifier.width(6.dp))
                                Text("家里已有")
                            }
                        }
                        val reference = line.estimate
                        Text(if (reference == null) "暂无参考价" else "参考价 ¥" + numberText(reference) + " / " + line.unit,
                            style = MaterialTheme.typography.bodyLarge)
                        if (line.source.isNotBlank() && line.source != "宴序备餐估价") Text(line.source,
                            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                        purchaseAmount(line.quantity, reference)?.let {
                            Text("本项预计 " + yuan(it), style = MaterialTheme.typography.bodyMedium)
                        }
                        HorizontalDivider(color = FarmColors.Border)
                    }
                    Text("购买记录", style = MaterialTheme.typography.titleSmall)
                    InputField("已买总量（${line.unit}）",draft.quantity,{purchases.edit(id,draft.copy(quantity=it));formError=null},numeric=true,enabled=!unresolved&&!legacy)
                    if(legacy)Text("这笔采购只可补填单价",style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
                    InputField("实付单价（元/${line.unit}，可不填）",draft.price,{purchases.edit(id,draft.copy(price=it));formError=null},numeric=true,enabled=!unresolved)
                    purchaseAmount(draft.quantity, draft.price.ifBlank { line.actualPrice.orEmpty() })?.let {
                        Text("本项实付 " + yuan(it), style = MaterialTheme.typography.bodyMedium)
                    }
                    if(!line.canPurchase&&line.purchaseReason.isNotBlank())Text(line.purchaseReason,style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
                    if(staleDraft&&!unresolved) {
                        Text("采购记录有更新，请核对后再保存",style=MaterialTheme.typography.bodyMedium)
                        TextButton(onClick={purchases.acknowledgeLatest(line)}){Text("已核对")}
                    }
                    formError?.let{Text(it,Modifier.semantics{liveRegion=LiveRegionMode.Polite})}
                    state.error?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
                    if(pending!=null)ShoppingSyncStatus(pending,{purchases.verify(id)},{purchases.retryOriginal(id)},{purchases.dismissFailure(id)})
                    FarmButton(if(bought>BigDecimal.ZERO)"保存修改"else"保存并入库",{
                        try{ShoppingPurchaseRules.command(line,draft.quantity,draft.price);if(purchases.submit(line,draft.quantity,draft.price,draft.expectedVersion?:line.version))editId=null}catch(e:IllegalArgumentException){formError=e.message}
                    },Modifier.testTag("shopping-save-$id"),enabled=!unresolved&&!staleDraft&&!vm.state.submitting,busy=pending?.phase==ShoppingSyncPhase.SUBMITTING,icon=Glyph.Check)
                    if(bought>BigDecimal.ZERO&&line.consumedQuantity!=null&&(line.reversibleQuantity.toBigDecimalOrNull()?:BigDecimal.ZERO)>BigDecimal.ZERO) {
                        FarmButton(if(line.canUndo)"撤销购买"else"撤回未消耗的 ${numberText(line.reversibleQuantity)} ${line.unit}",{
                            val target=bought.subtract(line.reversibleQuantity.toBigDecimal()).max(BigDecimal.ZERO)
                            if(purchases.submit(line,target.toPlainString(),""))editId=null
                        },primary=false,enabled=!unresolved,icon=Glyph.Refresh)
                    }
                    if (showPending && line.canPurchase) key(meal.id, id) {
                        PurchaseAppearanceCard(meal.id, id)
                    }
                    if (bought > BigDecimal.ZERO) {
                        FarmExpandable("库存用量", Glyph.List, showEstimate, { showEstimate = !showEstimate }) {
                            val used = line.consumedQuantity
                            if (used != null) {
                                Text("已用 " + numberText(used) + " " + line.unit + " · 可撤回 " +
                                    numberText(line.reversibleQuantity) + " " + line.unit)
                            }
                            line.consumptionRecords.forEach{record->Text("${if(record.mealId!=null)"聚餐 #${record.mealId}"else if(record.sourceType=="ADJUSTMENT")"库存更正"else"库存使用"} · ${numberText(record.quantity)} ${line.unit}",style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)}
                            if (!line.canUndo && line.undoReason.isNotBlank()) Text(line.undoReason)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShoppingOverview(meal: MealData, batch: ShoppingData?) {
    val budget = meal.budget?.toBigDecimalOrNull()
    val pending = batch?.lines.orEmpty()
    val purchased = batch?.purchasedLines.orEmpty()
    val pendingIds = pending.map { it.ingredientId }.toSet()
    val purchasedCount = (purchased.map { it.ingredientId }.toSet() - pendingIds).size
    val lineCount = pendingIds.size + purchasedCount
    val stockedIds = batch?.inStockLines.orEmpty().map { it.ingredientId }.toSet()
    val menuFromStock = meal.capabilities?.stockShortage != true && pending.isEmpty() && stockedIds.isNotEmpty() && purchased.all {
        it.ingredientId in stockedIds || it.requiredQuantity?.toBigDecimalOrNull()?.signum() == 0
    }
    val estimates = pending.mapNotNull { purchaseAmount(it.quantity, it.estimate) }
    val payments = purchased.mapNotNull { purchaseAmount(it.bought, it.actualPrice) }
    val estimated = estimates.fold(BigDecimal.ZERO, BigDecimal::add)
    val paid = payments.fold(BigDecimal.ZERO, BigDecimal::add)
    val overBudget = when {
        budget == null -> null
        paid > budget -> "已超预算"
        (paid + estimated) > budget -> "预计超预算"
        else -> null
    }

    FarmPanel(Modifier.fillMaxWidth().testTag("shopping-overview"), padding = 12.dp) {
        Text(meal.title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (meal.participants.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                meal.participants.take(4).forEach { person -> PersonAvatar(person.snapshotJson(), 36) }
                if (meal.participants.size > 4) {
                    Text("+${meal.participants.size - 4}", style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
                }
            }
        }
        if (menuFromStock) {
            Text("库存已备齐，无需采购", style = MaterialTheme.typography.titleMedium, color = FarmColors.OliveDark)
        } else if (lineCount > 0) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("采购进度", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
                Text("$purchasedCount/$lineCount 项已购买", style = MaterialTheme.typography.labelMedium, color = FarmColors.OliveDark)
            }
            LinearProgressIndicator(
                progress = { purchasedCount.toFloat() / lineCount },
                modifier = Modifier.fillMaxWidth().height(5.dp),
                color = FarmColors.Olive, trackColor = FarmColors.Selected,
            )
            if (pending.isNotEmpty() || payments.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (pending.isNotEmpty()) ShoppingCost("待买预计", estimated, estimates.size, pending.size, "项暂无参考价", Modifier.weight(1f))
                if (payments.isNotEmpty()) ShoppingCost("已买实付", paid, payments.size, purchased.size, null, Modifier.weight(1f))
            }
        }
        if (budget != null) Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "本餐预算 ${yuan(budget)}",
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet,
            )
            if (overBudget != null) Text(overBudget, style = MaterialTheme.typography.bodySmall, color = FarmColors.Error)
        }
    }
}

@Composable
private fun ShoppingCost(
    title: String, total: BigDecimal, pricedCount: Int, lineCount: Int, missingLabel: String?, modifier: Modifier,
) {
    val missing = lineCount - pricedCount
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
        if (pricedCount > 0) Text(yuan(total), style = MaterialTheme.typography.titleMedium)
        if (missing > 0) Text(if (missingLabel != null) "$missing $missingLabel" else "已记 $pricedCount 项",
            style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
    }
}

@Composable
private fun ShoppingListAction(label: String, icon: Glyph, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
        AppIcon(icon, Modifier.size(18.dp), LocalContentColor.current)
        Spacer(Modifier.width(5.dp))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

private fun pendingQuantityLabel(line: ShoppingLine): String {
    val needed = "还需买 ${numberText(line.quantity)} ${line.unit}"
    return if (line.coveredByStockQuantity.toBigDecimalOrNull()?.signum() == 1)
        "库存已有 ${numberText(line.coveredByStockQuantity)} ${line.unit} · $needed" else needed
}

@Composable private fun ShoppingItem(line:ShoppingLine,assetKey:String?,purchased:Boolean,pending:ShoppingPendingPurchase?,hasDraft:Boolean,storageBlocked:Boolean,householdUpdating:Boolean,modifier:Modifier,onEdit:()->Unit,onPurchase:()->Unit,onUndo:()->Unit,onVerify:()->Unit,onRetry:()->Unit) {
    val busy=householdUpdating || pending?.phase==ShoppingSyncPhase.SUBMITTING
    val partlyStocked = line.coveredByStockQuantity.toBigDecimalOrNull()?.signum() == 1
    val amount="${numberText(if(purchased)line.bought else line.quantity)} ${line.unit}"
    val lineTotal = if (purchased) purchaseAmount(line.bought, line.actualPrice) else purchaseAmount(line.quantity, line.estimate)
    val price = if (lineTotal == null) {
        if (purchased) "已记录购买" else "暂无参考价"
    } else {
        (if (purchased) "实付 " else "预计 ") + yuan(lineTotal)
    }
    val unresolved=pending!=null&&pending.phase!=ShoppingSyncPhase.FAILED
    FarmPanel(modifier.fillMaxWidth(),padding=8.dp) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            if(busy)Box(Modifier.size(48.dp).semantics{contentDescription="${line.name}，正在同步"},contentAlignment=Alignment.Center){CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp,color=FarmColors.Olive)}
            else RoundCheck(purchased,if(!unresolved&&!storageBlocked&&(purchased||line.canPurchase)){{_->if(purchased)onUndo()else onPurchase()}}else null,"${line.name}，${if(storageBlocked)"恢复记录暂不可用"else if(unresolved)"请核对采购"else if(purchased&&line.canUndo)"取消购买"else if(purchased)"查看消耗与更正"else if(hasDraft)"继续填写购买信息"else"买到了，立即入库"}")
            Row(
                Modifier.weight(1f).heightIn(min = 48.dp).clickable(role=Role.Button,onClick=onEdit)
                    .semantics{contentDescription="${line.name}，数量与价格"}.testTag("shopping-edit-${line.id}"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FarmIngredientArt(assetKey, "", Modifier.size(44.dp).clearAndSetSemantics {})
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(line.name, style = MaterialTheme.typography.titleMedium)
                    if (partlyStocked) {
                        Text(if (purchased) "库存已有 ${numberText(line.coveredByStockQuantity)} ${line.unit}" else pendingQuantityLabel(line),
                            style = MaterialTheme.typography.bodySmall, color = FarmColors.OliveDark)
                    }
                    Text(if (hasDraft) "继续填写购买信息" else price,
                        style = MaterialTheme.typography.bodySmall, color = FarmColors.Quiet)
                }
                if (purchased || !partlyStocked) {
                    Text(amount, Modifier.widthIn(max = 88.dp), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.End)
                }
                AppIcon(Glyph.Next, Modifier.size(14.dp), FarmColors.Quiet)
            }
        }
        if(!purchased&&!line.canPurchase&&line.purchaseReason.isNotBlank())Text(line.purchaseReason,style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
        if(purchased&&!line.canUndo)Text(if(line.consumedQuantity==null)"无法撤回"else"已用 ${numberText(line.consumedQuantity)} ${line.unit} · 可撤回 ${numberText(line.reversibleQuantity)} ${line.unit}",style=MaterialTheme.typography.bodySmall,color=FarmColors.Quiet)
        if(pending!=null)ShoppingSyncStatus(pending,onVerify,onRetry,onEdit)
    }
}

@Composable private fun ShoppingSyncStatus(item:ShoppingPendingPurchase,onVerify:()->Unit,onRetry:()->Unit,onEdit:()->Unit) {
    if(item.phase==ShoppingSyncPhase.SUBMITTING)return
    Text(if (item.phase == ShoppingSyncPhase.UNKNOWN) "采购结果未确认" else item.message,Modifier.semantics{liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.bodyMedium,color=FarmColors.Quiet)
    if(item.phase==ShoppingSyncPhase.UNKNOWN) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(onClick=onVerify,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text("核对结果")}
            TextButton(onClick=onRetry,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text("重试")}
        }
    }else TextButton(onClick=onEdit){Text("核对购买信息")}
}
