package com.yanxu.android.ui.meal

import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import org.json.JSONObject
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
    var tab by rememberSaveable(meal.id){mutableIntStateOf(0)}
    var editId by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var editingPending by rememberSaveable(meal.id){mutableStateOf(false)}
    var copied by remember{mutableStateOf(false)}
    val clipboard=LocalClipboardManager.current
    val reduced=LocalReduceMotion.current
    val haptics=LocalHaptics.current
    val view=LocalView.current
    val markDirty=LocalEditorDirty.current
    LaunchedEffect(vm.state.shopping){purchases.sync(vm.state.shopping)}
    LaunchedEffect(purchases){markDirty(false);purchases.resume()}
    LaunchedEffect(state.receiptSequence){if(state.receiptSequence>0&&haptics)view.performHapticFeedback(if(android.os.Build.VERSION.SDK_INT>=30)android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.KEYBOARD_TAP)}
    fun edit(line:ShoppingLine,pending:Boolean){editingPending=pending;editId=line.id;purchases.clearError()}
    val displayed=if(tab==0)batch?.lines.orEmpty()else batch?.purchasedLines.orEmpty()
    val allLines=(batch?.lines.orEmpty()+batch?.purchasedLines.orEmpty()).distinctBy{it.id}
    val orphaned=state.pending.values.filter{pending->allLines.none{it.id==pending.line.id}}
    LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(start=20.dp,end=20.dp,top=12.dp,bottom=28.dp),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        item("hero") {
            SoftSurface(Modifier.fillMaxWidth(),padding=14.dp) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val artSize=if(LocalDensity.current.fontScale>1.3f)80.dp else if(maxWidth<300.dp)112.dp else 142.dp
                    Row(Modifier.heightIn(min=138.dp).padding(start=6.dp),verticalAlignment=Alignment.CenterVertically) {
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text(if(tab==0)"待购食材"else"已买食材",style=MaterialTheme.typography.headlineLarge)
                            Text(if(tab==0)"${displayed.size} 项待购买"else"${displayed.size} 项购买记录",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                        }
                        Artwork(Art.Basket,Modifier.size(artSize))
                    }
                }
                Segments(listOf("待购买","已买到"),tab,{tab=it},accent=true)
            }
        }
        item("guidance") {
            Text(if(tab==0)"买到了就点右侧圆圈，立即入库。点食材可改数量。"else"买错了可取消勾选；已消耗的数量会保留。点食材可补实际单价。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        }
        (state.error?:vm.state.error)?.let{error->item("error"){Notice(error,{purchases.refresh();vm.refresh()})}}
        state.receipt?.let{receipt->item("receipt"){Text(receipt,Modifier.semantics{liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}}
        if(batch==null&&(vm.state.loading||state.refreshing))item("loading"){BusyState()}
        if(batch!=null&&displayed.isEmpty())item("empty") {
            SoftSurface(Modifier.fillMaxWidth()) {
                Text(if(tab==1)"还没有买到的食材"else if(meal.status=="DRAFT")"确认菜单后生成采购清单"else if(meal.status in listOf("COOKING","COMPLETED"))"本餐采购已完成"else"当前食材已备齐",style=MaterialTheme.typography.titleMedium)
                Text(if(tab==1)"在待购买页点“买到了”，成功后会自动出现在这里。"else if(meal.status=="DRAFT")"菜单或参与人员有变化时，请先回到菜单核对。"else"已买数量和实际价格可在“已买到”中查看。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }
        }
        items(displayed,key={"line-${it.id}"}) { line ->
            ShoppingItem(line,tab==1,state.pending[line.id],state.drafts.containsKey(line.id),state.storageBlocked,Modifier.animateItem(fadeInSpec=tween(if(reduced)0 else 180),placementSpec=tween(if(reduced)0 else 220),fadeOutSpec=tween(if(reduced)0 else 160)),
                onEdit={edit(line,tab==0)},onPurchase={if(state.drafts.containsKey(line.id))edit(line,true)else purchases.buy(line)},onUndo={if(line.canUndo)purchases.undo(line)else edit(line,false)},onVerify={purchases.verify(line.id)},onRetry={purchases.retryOriginal(line.id)})
        }
        items(orphaned,key={"unresolved-${it.line.id}"}) { item ->
            SoftSurface(Modifier.fillMaxWidth(),padding=16.dp) {
                Text(item.line.name,style=MaterialTheme.typography.titleMedium)
                Text("此记录已不在当前清单，保留上次操作以核实结果。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                ShoppingSyncStatus(item,{purchases.verify(item.line.id)},{purchases.retryOriginal(item.line.id)},{purchases.dismissFailure(item.line.id)})
            }
        }
        if(tab==0&&batch?.lines?.isNotEmpty()==true)item("estimate") {
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)) {
                Text(if(batch.total!=null)"待买参考 ${numberText(batch.total)} 元${if(batch.overBudget)" · 超出本餐预算"else""}"else"${batch.unpriced} 项未估价，待买总金额尚不完整",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                Text("参考价仅用于估算；实际花费可购买后再补。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                TextButton(onClick={clipboard.setText(AnnotatedString(batch.lines.joinToString("\n"){"${it.name} ${numberText(it.quantity)} ${it.unit}"}));copied=true}){AppIcon(Glyph.List,Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text(if(copied)"清单已复制"else"复制采购清单")}
            }
        }
        if(meal.status=="READY"&&batch?.lines?.isEmpty()==true)item("next") {
            Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
                ActionButton("食材备齐，制定排程",next,enabled=!state.unresolved,large=true,icon=Glyph.Arrow)
                if(state.unresolved)Text("先核实正在同步的采购记录，再继续排程。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }
        }
        item("refresh"){TextButton(onClick={purchases.refresh();vm.refresh()},enabled=!state.refreshing){AppIcon(Glyph.Refresh,Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text(if(state.refreshing)"正在更新清单"else"刷新库存与清单")}}
    }
    editId?.let { id ->
        val line=allLines.find{it.id==id}?:state.pending[id]?.line
        if(line!=null) {
            val pending=state.pending[id]
            val unresolved=state.storageBlocked||(pending!=null&&pending.phase!=ShoppingSyncPhase.FAILED)
            val draft=purchases.draft(line,editingPending)
            val staleDraft=draft.expectedVersion!=null&&draft.expectedVersion!=line.version
            val bought=line.bought?.toBigDecimalOrNull()?:BigDecimal.ZERO
            val legacy=bought>BigDecimal.ZERO&&line.consumedQuantity==null
            var estimate by rememberSaveable(id){mutableStateOf(line.estimate.orEmpty())}
            var showEstimate by rememberSaveable(id){mutableStateOf(false)}
            var formError by remember(id){mutableStateOf<String?>(null)}
            ModalBottomSheet(onDismissRequest={editId=null},containerColor=FoodColors.Surface) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(24.dp).navigationBarsPadding().imePadding(),verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    Text(line.name,style=MaterialTheme.typography.headlineSmall)
                    Text(if(editingPending)"还需 ${numberText(line.quantity)} ${line.unit} · 已记录 ${numberText(line.bought).ifBlank{"0"}} ${line.unit}"else"已入库 ${numberText(line.bought)} ${line.unit}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    InputField("累计已购数量（${line.unit}）",draft.quantity,{purchases.edit(id,draft.copy(quantity=it));formError=null},numeric=true,enabled=!unresolved&&!legacy)
                    Text(if(legacy)"旧记录缺少批次分摊依据，数量保留不变；可补实际单价。"else"填写这项食材总共买到的数量；只把增加的部分入库。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                    InputField("实际单价（元/${line.unit}，可稍后补）",draft.price,{purchases.edit(id,draft.copy(price=it));formError=null},numeric=true,enabled=!unresolved)
                    if(line.actualPrice!=null)Text("留空将保留原实际单价 ${numberText(line.actualPrice)} 元/${line.unit}。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                    if(bought>BigDecimal.ZERO) {
                        Text(if(line.consumedQuantity==null)"消耗归属未知，不能直接撤回旧采购。"else"记账已消耗 ${numberText(line.consumedQuantity)} ${line.unit} · 最多可撤回 ${numberText(line.reversibleQuantity)} ${line.unit}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                        line.consumptionRecords.forEach{record->Text("${if(record.mealId!=null)"聚餐 #${record.mealId}"else if(record.sourceType=="ADJUSTMENT")"库存更正"else"库存使用"}：${numberText(record.quantity)} ${line.unit}",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)}
                        if(!line.canUndo&&line.undoReason.isNotBlank())Text(line.undoReason,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    }
                    if(!line.canPurchase&&line.purchaseReason.isNotBlank())Text(line.purchaseReason,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    if(staleDraft&&!unresolved) {
                        Text("这项采购记录已更新，输入已保留。请核对当前已购数量和可撤回范围后继续。",style=MaterialTheme.typography.bodyMedium)
                        TextButton(onClick={purchases.acknowledgeLatest(line)}){Text("已核对，使用最新记录")}
                    }
                    formError?.let{Text(it,Modifier.semantics{liveRegion=LiveRegionMode.Polite})}
                    state.error?.let{Text(it,style=MaterialTheme.typography.bodyMedium)}
                    if(pending!=null)ShoppingSyncStatus(pending,{purchases.verify(id)},{purchases.retryOriginal(id)},{purchases.dismissFailure(id)})
                    ActionButton(if(bought>BigDecimal.ZERO)"保存购买信息"else"保存并入库",{
                        try{ShoppingPurchaseRules.command(line,draft.quantity,draft.price);if(purchases.submit(line,draft.quantity,draft.price,draft.expectedVersion?:line.version))editId=null}catch(e:IllegalArgumentException){formError=e.message}
                    },enabled=!unresolved&&!staleDraft,busy=pending?.phase==ShoppingSyncPhase.SUBMITTING,icon=Glyph.Check)
                    if(bought>BigDecimal.ZERO&&line.consumedQuantity!=null&&(line.reversibleQuantity.toBigDecimalOrNull()?:BigDecimal.ZERO)>BigDecimal.ZERO) {
                        ActionButton(if(line.canUndo)"取消这项购买"else"撤回未消耗的 ${numberText(line.reversibleQuantity)} ${line.unit}",{
                            val target=bought.subtract(line.reversibleQuantity.toBigDecimal()).max(BigDecimal.ZERO)
                            if(purchases.submit(line,target.toPlainString(),""))editId=null
                        },primary=false,enabled=!unresolved,icon=Glyph.Refresh)
                    }
                    TextButton(onClick={showEstimate=!showEstimate}){Text(if(showEstimate)"收起参考价"else"参考价与来源")}
                    if(showEstimate) {
                        Text(if(line.estimate==null)"暂缺参考价"else"参考 ${numberText(line.estimate)} 元/${line.unit}",style=MaterialTheme.typography.bodyMedium)
                        if(line.source.isNotBlank())Text("${line.source} · ${displayTime(line.priceDate)}",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                        if(editingPending&&meal.status in listOf("SHOPPING","READY")) {
                            InputField("本次参考估价（元/${line.unit}）",estimate,{estimate=it},numeric=true,enabled=!unresolved)
                            ActionButton("保存参考估价",{
                                try {
                                    val value=ShoppingPurchaseRules.price(estimate,"估价")
                                    vm.action("参考估价已保存",onSuccess={purchases.refresh()}){LocalApi.objectRequest("PUT","/meals/${meal.id}/shopping/lines/$id/estimate",JSONObject().put("expectedMealVersion",meal.version).put("estimatedUnitPrice",value?:JSONObject.NULL).put("source",if(value==null)JSONObject.NULL else"用户本次估价"))}
                                }catch(e:IllegalArgumentException){formError=e.message}
                            },primary=false,enabled=!unresolved,busy=vm.state.submitting)
                        }
                    }
                    TextButton(onClick={editId=null}){Text("收起，保留输入")}
                }
            }
        }
    }
}

@Composable private fun ShoppingItem(line:ShoppingLine,purchased:Boolean,pending:ShoppingPendingPurchase?,hasDraft:Boolean,storageBlocked:Boolean,modifier:Modifier,onEdit:()->Unit,onPurchase:()->Unit,onUndo:()->Unit,onVerify:()->Unit,onRetry:()->Unit) {
    val busy=pending?.phase==ShoppingSyncPhase.SUBMITTING
    val enlarged=LocalDensity.current.fontScale>1.3f
    val amount="${numberText(if(purchased)line.bought else line.quantity)} ${line.unit}${if(purchased)" · 已入库"else""}"
    val price=if(purchased){if(line.actualPrice==null)"实际单价待补"else"实付 ¥${numberText(line.actualPrice)}/${line.unit}"}else if(line.estimate==null)"参考价待补"else"参考 ¥${numberText(line.estimate)}/${line.unit}"
    val unresolved=pending!=null&&pending.phase!=ShoppingSyncPhase.FAILED
    SoftSurface(modifier.fillMaxWidth(),radius=24.dp,padding=14.dp,spacing=8.dp) {
        Row(Modifier.fillMaxWidth().heightIn(min=76.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(role=Role.Button,onClick=onEdit).semantics{contentDescription="${line.name}，数量与价格"}.padding(vertical=5.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                if(!enlarged)Box(Modifier.size(44.dp).softShadow(15.dp,true).clip(RoundedCornerShape(15.dp)).background(FoodColors.Surface),contentAlignment=Alignment.Center){AppIcon(if(line.name.contains("番茄")||line.name.contains("西红柿"))Glyph.Tomato else if(line.category.contains("肉")||line.category.contains("蛋")||line.category.contains("水产"))Glyph.Protein else Glyph.Leaf,Modifier.size(27.dp),FoodColors.Muted)}
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    Text(line.name,style=MaterialTheme.typography.titleMedium)
                    if(!enlarged) {
                        Text(amount,style=MaterialTheme.typography.bodyLarge)
                        Text(price,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
                    }
                }
            }
            Column(Modifier.widthIn(min=52.dp,max=84.dp),horizontalAlignment=Alignment.CenterHorizontally) {
                if(busy)Box(Modifier.size(48.dp).semantics{contentDescription="${line.name}，正在同步"},contentAlignment=Alignment.Center){CircularProgressIndicator(Modifier.size(24.dp),strokeWidth=2.dp,color=FoodColors.Secondary)}
                else RoundCheck(purchased,if(!unresolved&&!storageBlocked&&(purchased||line.canPurchase)){{_->if(purchased)onUndo()else onPurchase()}}else null,"${line.name}，${if(storageBlocked)"恢复记录暂不可用"else if(unresolved)"结果待核实"else if(purchased&&line.canUndo)"取消购买"else if(purchased)"查看消耗与更正"else if(hasDraft)"继续填写购买信息"else"买到了，立即入库"}")
                Text(if(storageBlocked)"待恢复"else if(busy)"同步中"else if(unresolved)"待核实"else if(purchased&&line.canUndo)"可取消"else if(purchased)"更正"else if(hasDraft)"继续填写"else"买到了",style=MaterialTheme.typography.labelMedium,color=FoodColors.Secondary)
            }
        }
        if(enlarged) {
            Text(amount,Modifier.fillMaxWidth(),style=MaterialTheme.typography.bodyLarge)
            Text(price,Modifier.fillMaxWidth(),style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
        }
        if(!purchased&&!line.canPurchase&&line.purchaseReason.isNotBlank())Text(line.purchaseReason,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
        if(purchased&&!line.canUndo)Text(if(line.consumedQuantity==null)"旧记录 · 消耗归属未知"else"已用 ${numberText(line.consumedQuantity)} ${line.unit} · 可撤回 ${numberText(line.reversibleQuantity)} ${line.unit}",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
        if(pending!=null)ShoppingSyncStatus(pending,onVerify,onRetry,onEdit)
    }
}

@Composable private fun ShoppingSyncStatus(item:ShoppingPendingPurchase,onVerify:()->Unit,onRetry:()->Unit,onEdit:()->Unit) {
    if(item.phase==ShoppingSyncPhase.SUBMITTING)return
    Text(item.message,Modifier.semantics{liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
    if(item.phase==ShoppingSyncPhase.UNKNOWN) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            TextButton(onClick=onVerify,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text("查询结果")}
            TextButton(onClick=onRetry,modifier=Modifier.weight(1f).heightIn(min=48.dp)){Text("重试原操作")}
        }
    }else TextButton(onClick=onEdit){Text("保留输入，重新核对")}
}
