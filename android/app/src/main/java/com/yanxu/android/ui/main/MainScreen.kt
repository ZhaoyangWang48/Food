package com.yanxu.android.ui.main

import android.provider.Settings
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.*
import androidx.navigation3.ui.NavDisplay
import com.yanxu.android.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.meal.*
import com.yanxu.android.ui.cooking.*
import com.yanxu.android.ui.catalog.*
import com.yanxu.android.ui.records.*
import com.yanxu.android.ui.settings.*

val LocalEditorDirty=staticCompositionLocalOf<(Boolean)->Unit>{{}}
val LocalEditorSave = staticCompositionLocalOf<((() -> Unit)?) -> Unit> { {} }

@Composable fun MainScreen(accountName:String="本地账号",onLogout:()->Unit={},onExpired:()->Unit={},modifier:Modifier=Modifier,vm:FoodViewModel=viewModel()) {
    FarmhouseTheme { FarmMainScreen(modifier, vm, accountName, onLogout, onExpired) }
}

@Composable private fun FarmMainScreen(modifier: Modifier, vm: FoodViewModel, accountName:String, onLogout:()->Unit, onExpired:()->Unit) {
    val backStack=rememberNavBackStack(Main)
    var tab by rememberSaveable{mutableIntStateOf(0)}
    var kitchenRevision by rememberSaveable { mutableIntStateOf(0) }
    var dirty by rememberSaveable{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf<Detail?>(null)}
    var saveEditor by remember { mutableStateOf<(() -> Unit)?>(null) }
    val registerSave = remember { { save: (() -> Unit)? -> saveEditor = save } }
    val context=LocalContext.current
    val owner=LocalLifecycleOwner.current
    DisposableEffect(owner,vm){
        val observer=LifecycleEventObserver{_,event->if(event==Lifecycle.Event.ON_RESUME)vm.refresh()}
        owner.lifecycle.addObserver(observer)
        onDispose{owner.lifecycle.removeObserver(observer)}
    }
    val systemReduced=runCatching{Settings.Global.getFloat(context.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f}.getOrDefault(false)
    val reduced=vm.reduceMotion||systemReduced
    val holder=rememberSaveableStateHolder()
    val view=LocalView.current
    LaunchedEffect(vm.state.receipt){if(vm.state.receipt!=null&&vm.haptics)view.performHapticFeedback(if(android.os.Build.VERSION.SDK_INT>=30)android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.KEYBOARD_TAP)}
    fun back(){if(vm.state.submitting)return;if(dirty){pending=null;discard=true}else if(backStack.size>1){backStack.removeLastOrNull();vm.refresh()}}
    fun open(detail: Detail) {
        vm.clearReceipt()
        when (detail.page) {
            "stockLibrary", "peopleLibrary", "foodLibrary" -> {
                tab = if (detail.page == "foodLibrary") 1 else 2
                while (backStack.size > 1) backStack.removeLastOrNull()
            }
            "people" -> backStack.add(Detail("editPeople", detail.mealId, detail.itemId))
            "shopping", "schedule" -> {
                val target = detail.copy(mealId = detail.mealId ?: vm.state.meal?.id)
                val existing = backStack.indexOfLast { it == target }
                if (existing < 0) backStack.add(target)
                else while (backStack.lastIndex > existing) backStack.removeLastOrNull()
            }
            else -> backStack.add(detail)
        }
    }
    fun go(detail:Detail){if(vm.state.submitting)return;if(dirty){pending=detail;discard=true}else open(detail)}
    fun leaveCooking(){while(backStack.size>1)backStack.removeLastOrNull();tab=0;vm.refresh()}
    fun openSoloCooking(mealId: Long) {
        while (backStack.size > 1) backStack.removeLastOrNull()
        tab = 0
        vm.select(mealId)
        backStack.add(Detail("cooking", mealId))
    }
    CompositionLocalProvider(
        LocalReduceMotion provides reduced,
        LocalHaptics provides vm.haptics,
        LocalEditorDirty provides { dirty = it },
        LocalEditorSave provides registerSave,
    ) {
        Box(modifier.fillMaxSize().background(FarmColors.Paper).farmScreenInsets().imePadding()) {
            NavDisplay(backStack=backStack,onBack={back()},
                entryDecorators=listOf(rememberSaveableStateHolderNavEntryDecorator()),
                transitionSpec={
                    val cooking=targetState.entries.lastOrNull()?.contentKey?.toString()?.startsWith("cooking:")==true
                    if(cooking)(fadeIn(tween(if(reduced)80 else 400))+scaleIn(tween(if(reduced)0 else 400),initialScale=if(reduced)1f else .98f)) togetherWith fadeOut(tween(100))
                    else (fadeIn(tween(if(reduced)80 else 260))+slideInHorizontally(tween(if(reduced)0 else 260)){if(reduced)0 else it/20}) togetherWith fadeOut(tween(100))
                },
                popTransitionSpec={
                    val cooking=initialState.entries.lastOrNull()?.contentKey?.toString()?.startsWith("cooking:")==true
                    fadeIn(tween(if(reduced)80 else 150)) togetherWith (fadeOut(tween(if(reduced)80 else if(cooking)320 else 220))+slideOutHorizontally(tween(if(reduced)0 else if(cooking)320 else 220)){if(reduced)0 else it/24})
                },
                entryProvider=entryProvider {
                    entry<Main>{
                        Column(Modifier.fillMaxSize()) {
                            FarmHeader(listOf("宴序", "菜谱", "我的")[tab], decorate = true,
                                titleStyle = if (tab == 2) MaterialTheme.typography.headlineMedium.copy(fontSize = 23.sp)
                                    else MaterialTheme.typography.headlineMedium)
                            Box(Modifier.weight(1f)) {holder.SaveableStateProvider(tab){when(tab){
                                0->MealOverview(vm, browseRecipes = { tab = 1 }, navigate = ::go)
                                1->RecipeLibrary(vm, onManage = { go(Detail("recipes")) }, onNavigateMeal = { id -> vm.select(id); go(Detail("menu",id)) }, onCreateMeal = { go(Detail("create")) })
                                else->SettingsScreen(vm,accountName,onLogout,onExpired,onNavigate={go(Detail(it))}){go(Detail("market"))}
                            }}}
                            BottomNavigation(tab){tab=it}
                        }
                    }
                    entry<Detail>({"${it.page}:${it.mealId}:${it.itemId}"}){route->
                        LaunchedEffect(route.mealId){if(route.mealId!=null&&vm.state.meal?.id!=route.mealId)vm.select(route.mealId)}
                        if (route.page in setOf("stockLibrary", "foodLibrary", "peopleLibrary")) {
                            LaunchedEffect(route.page) { open(route) }
                            return@entry
                        }
                        Column(Modifier.fillMaxSize()) {
                            if(route.page !in setOf("cooking", "history")) PageHeader(pageTitle(route.page), ::back)
                            if(route.page in listOf("editMeal","editPeople","people","menu","manualMenu","shopping","schedule","cooking","plan","ai","photos")&&(vm.state.meal==null||(route.mealId!=null&&vm.state.meal?.id!=route.mealId))){
                                if (route.page == "cooking") FarmHeader("做饭空间", ::back)
                                if(vm.state.loading)BusyState()else Notice(vm.state.error?:"本餐资料暂不可用，请返回总览重新选择",vm::refresh)
                            }else when(route.page){
                                "meals"->MealList(vm,{id->vm.select(id);backStack.removeLastOrNull()},{go(Detail("create"))},{go(Detail("history"))})
                                "create" -> {
                                    fun openMenu(id: Long, ai: Boolean) {
                                        vm.select(id)
                                        dirty = false
                                        backStack.removeLastOrNull()
                                        open(Detail("menu", id, requestInitialAi = ai))
                                    }
                                    CreateMealScreen(vm, onCreatedWithAi = { openMenu(it, true) }) { openMenu(it, false) }
                                }
                                "editMeal"->CreateMealScreen(vm,edit=true){id->vm.select(id);dirty=false;backStack.removeLastOrNull()}
                                "editPeople","people"->CreateMealScreen(vm,edit=true,initialStep=1,suggestedPeople=route.itemId?.toInt()?.takeIf{it==2}){id->vm.select(id);dirty=false;backStack.removeLastOrNull()}
                                "menu"->MenuScreen(vm,requestInitialAi=route.requestInitialAi,onEditPeople={count->go(Detail("editPeople",route.mealId,count?.toLong()))},
                                    kitchenRevision=kitchenRevision){go(Detail(it,route.mealId))}
                                "manualMenu"->ManualMenuScreen(vm){go(Detail(it,route.mealId))}
                                "support","preferences","interactionSettings","aiUsage","connectionSettings","help","photoCredits"->SettingsDetailScreen(route.page,vm){go(Detail(it))}
                                "market"->MarketPricesScreen(vm)
                                "shopping"->ShoppingScreen(vm){go(Detail("schedule",route.mealId))}
                                "schedule"->ScheduleScreen(vm,
                                    preview={planId, proposal->go(Detail(if(proposal) "rehearsalProposal" else "rehearsalActive",vm.state.meal?.id,planId))},
                                    openPlan={go(Detail("plan",route.mealId))},editKitchen={go(Detail("kitchen"))},dual={go(Detail("dual",route.mealId ?: vm.state.meal?.id))},
                                    openShopping={go(Detail("shopping",route.mealId ?: vm.state.meal?.id))}){go(Detail("cooking",route.mealId))}
                                "cooking"->if(vm.state.meal?.cookingMode=="DUAL"){
                                    FarmHeader("双人厨房", ::back)
                                    DualKitchenScreen(vm, route.mealId ?: vm.state.meal?.id,
                                        editKitchen = { go(Detail("kitchen")) }, returnToSolo = ::openSoloCooking,
                                        leaveRoom = ::leaveCooking, openJournal = { go(Detail("journal", it)) },
                                        openShopping = { go(Detail("shopping", it)) }) { id -> go(Detail("history", id)) }
                                }else CookingSpace(vm,{leaveCooking()},{go(Detail(it,route.mealId ?: vm.state.meal?.id))})
                                "dual", "dualJoin" -> DualKitchenScreen(vm, route.mealId,
                                    editKitchen = { go(Detail("kitchen")) }, returnToSolo = ::openSoloCooking,
                                    leaveRoom = ::leaveCooking, openJournal = { go(Detail("journal", it)) },
                                    openShopping = { go(Detail("shopping", it)) }) { id -> go(Detail("history", id)) }
                                "plan"->PlanScreen(vm){go(Detail("rehearsalActive",vm.state.meal?.id,it))}
                                "rehearsalProposal","rehearsalActive"->{
                                    val mealId=route.mealId
                                    val planId=route.itemId
                                    if(mealId!=null&&planId!=null)RehearsalScreen(vm.repository,mealId,planId,route.page=="rehearsalProposal",::back)
                                    else Notice("找不到彩排计划，请返回本餐")
                                }
                                "profiles","kitchen","ingredients","inventory"->CatalogScreen(route.page,vm){kitchenRevision++}
                                "recipes"->RecipeLibrary(vm,onNavigateMeal={id->vm.select(id);go(Detail("menu",id))},onCreateMeal={go(Detail("create"))})
                                "ai"->AiReviewScreen(vm)
                                "photos"->PhotoScreen(vm)
                                "history"->HistoryRecords(vm, route.mealId, ::back, { go(Detail("photos", it)) },
                                    { go(Detail("journal", it)) }) { go(Detail("create")) }
                                "journal"->route.mealId?.let { MealJournalScreen(it) } ?: Notice("请从已完成的一餐打开分享")
                                else->SettingsScreen(vm,accountName,onLogout,onExpired,onNavigate={go(Detail(it))}){go(Detail("market"))}
                            }
                        }
                    }
                })
            if (discard) {
                val close = { discard = false; pending = null }
                FarmUnsavedDialog(
                    message = "本次修改还未保存",
                    onContinue = close,
                    onSave = saveEditor?.let { save -> { close(); save() } },
                    onDiscard = {
                        val next = pending
                        dirty = false
                        close()
                        if (next != null) open(next)
                        else if (backStack.size > 1) backStack.removeLastOrNull()
                    },
                )
            }
        }
    }
}

private fun pageTitle(page:String)=when(page){"preferences"->"用餐默认值";"interactionSettings"->"交互偏好";"aiUsage"->"AI 助手用量";"connectionSettings"->"连接与版本";"help"->"使用帮助与隐私";"photoCredits"->"图片素材来源";"meals"->"全部聚餐";"create"->"新建聚餐";"editMeal"->"编辑本餐";"editPeople"->"编辑用餐人员";"people"->"本餐人员";"menu"->"这一桌吃什么";"support"->"帮助与连接";"manualMenu"->"调整本餐菜单";"market"->"食材行情";"shopping"->"采购清单";"schedule"->"排程计划";"dual","dualJoin"->"双人厨房";"plan"->"完整计划";"rehearsalProposal","rehearsalActive"->"开饭彩排";"profiles"->"人员档案";"kitchen"->"默认厨房";"ingredients"->"标准食材";"inventory"->"食材库存";"recipes"->"菜谱";"ai"->"辅助填写";"photos"->"照片与营养";"history"->"餐后记录";"journal"->"分享这一餐";"stockLibrary"->"食材与库存";"foodLibrary"->"菜谱与食材";"peopleLibrary"->"人员与厨房";else->"我的"}
@Composable fun PageHeader(title:String,onBack:()->Unit) {
    FarmHeader(title, onBack)
}
@Composable private fun BottomNavigation(selected:Int,onSelect:(Int)->Unit) {
    Column(Modifier.fillMaxWidth().background(FarmColors.Paper).navigationBarsPadding()) {
        HorizontalDivider(thickness = .5.dp, color = FarmColors.Border)
        Row(Modifier.fillMaxWidth().semantics { contentDescription = "主导航" }.padding(horizontal = 16.dp, vertical = 4.dp)) {
            listOf("聚餐" to Glyph.Chef, "菜谱" to Glyph.Book, "我的" to Glyph.Person).forEachIndexed { index, (label, icon) ->
                val active = selected == index
                val ink = if (active) FarmColors.OliveDark else FarmColors.Quiet
                Column(
                    Modifier.weight(1f).heightIn(min = 50.dp).clip(RoundedCornerShape(12.dp))
                        .selectable(active, role = Role.Tab) { onSelect(index) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
                ) {
                    val indicator = if (active) Modifier.background(FarmColors.Selected, RoundedCornerShape(16.dp)) else Modifier
                    Box(indicator.width(48.dp).height(28.dp), contentAlignment = Alignment.Center) {
                        AppIcon(icon, Modifier.size(24.dp), ink)
                    }
                    Text(label, style = MaterialTheme.typography.labelSmall, color = ink)
                }
            }
        }
    }
}
