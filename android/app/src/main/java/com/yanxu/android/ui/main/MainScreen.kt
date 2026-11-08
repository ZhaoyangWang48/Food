package com.yanxu.android.ui.main

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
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

@Composable fun MainScreen(modifier:Modifier=Modifier,vm:FoodViewModel=viewModel()) {
    val backStack=rememberNavBackStack(Main)
    var tab by rememberSaveable{mutableIntStateOf(0)}
    var dirty by rememberSaveable{mutableStateOf(false)}
    var discard by remember{mutableStateOf(false)}
    var pending by remember{mutableStateOf<Detail?>(null)}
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
    fun go(detail:Detail){if(vm.state.submitting)return;if(dirty){pending=detail;discard=true}else{vm.clearReceipt();backStack.add(detail)}}
    fun leaveCooking(){while(backStack.size>1)backStack.removeLastOrNull();tab=0;vm.refresh()}
    CompositionLocalProvider(LocalReduceMotion provides reduced,LocalHaptics provides vm.haptics,LocalEditorDirty provides {dirty=it}) {
        Box(modifier.fillMaxSize().background(FoodColors.Canvas).safeDrawingPadding().imePadding()) {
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
                            Box(Modifier.weight(1f)) {holder.SaveableStateProvider(tab){when(tab){
                                0->MealOverview(vm,{go(it)},{tab=2})
                                1->CatalogHome{go(Detail(it))}
                                else->SettingsScreen(vm,onNavigate={go(Detail(it))}){go(Detail("market"))}
                            }}}
                            BottomNavigation(tab){tab=it}
                        }
                    }
                    entry<Detail>({"${it.page}:${it.mealId}:${it.itemId}"}){route->
                        LaunchedEffect(route.mealId){if(route.mealId!=null&&vm.state.meal?.id!=route.mealId)vm.select(route.mealId)}
                        Column(Modifier.fillMaxSize()) {
                            if(route.page!="cooking")PageHeader(pageTitle(route.page),{back()})
                            if(route.page in listOf("editMeal","editPeople","people","menu","manualMenu","shopping","schedule","cooking","plan","ai","photos")&&(vm.state.meal==null||(route.mealId!=null&&vm.state.meal?.id!=route.mealId))){
                                if(vm.state.loading)BusyState()else Notice(vm.state.error?:"本餐资料暂不可用，请返回总览重新选择。",vm::refresh)
                            }else when(route.page){
                                "meals"->MealList(vm,{id->vm.select(id);backStack.removeLastOrNull()},{go(Detail("create"))},{go(Detail("history"))})
                                "create"->CreateMealScreen(vm){id->vm.select(id);dirty=false;backStack.removeLastOrNull()}
                                "editMeal"->CreateMealScreen(vm,edit=true){id->vm.select(id);dirty=false;backStack.removeLastOrNull()}
                                "editPeople"->CreateMealScreen(vm,edit=true,initialStep=1,suggestedPeople=route.itemId?.toInt()?.takeIf{it==2}){id->vm.select(id);dirty=false;backStack.removeLastOrNull()}
                                "people"->MealPeople(vm){go(Detail(it,route.mealId))}
                                "menu"->MenuScreen(vm,onEditPeople={count->go(Detail("editPeople",route.mealId,count?.toLong()))}){go(Detail(it,route.mealId))}
                                "manualMenu"->ManualMenuScreen(vm){go(Detail(it,route.mealId))}
                                "preferences","interactionSettings","aiUsage","connectionSettings","help","photoCredits"->SettingsDetailScreen(route.page,vm)
                                "market"->MarketPricesScreen(vm)
                                "shopping"->ShoppingScreen(vm){go(Detail("schedule",route.mealId))}
                                "schedule"->ScheduleScreen(vm,
                                    preview={go(Detail("rehearsalProposal",vm.state.meal?.id,it))},
                                    openPlan={go(Detail("plan",route.mealId))},dual={go(Detail("dual",route.mealId ?: vm.state.meal?.id))}){go(Detail("cooking",route.mealId))}
                                "cooking"->if(vm.state.meal?.cookingMode=="DUAL")DualKitchenScreen(vm,route.mealId ?: vm.state.meal?.id){go(Detail("history"))}else CookingSpace(vm,{leaveCooking()},{go(Detail(it,route.mealId))})
                                "dual"->DualKitchenScreen(vm,route.mealId){go(Detail("history"))}
                                "dualJoin"->DualKitchenScreen(vm,null){go(Detail("history"))}
                                "plan"->PlanScreen(vm){go(Detail("rehearsalActive",vm.state.meal?.id,it))}
                                "rehearsalProposal","rehearsalActive"->{
                                    val mealId=route.mealId
                                    val planId=route.itemId
                                    if(mealId!=null&&planId!=null)RehearsalScreen(vm.repository,mealId,planId,route.page=="rehearsalProposal",::back)
                                    else Notice("找不到彩排计划，请返回本餐。")
                                }
                                "profiles","kitchen","ingredients","inventory"->CatalogScreen(route.page,vm)
                                "recipes"->RecipeLibrary(vm)
                                "ai"->AiReviewScreen(vm)
                                "photos"->PhotoScreen(vm)
                                "history"->HistoryRecords(vm){go(Detail("create"))}
                                "stockLibrary"->CatalogGroup(true,includeRecipes=false){go(Detail(it))}
                                "foodLibrary"->CatalogGroup(true){go(Detail(it))}
                                "peopleLibrary"->CatalogGroup(false){go(Detail(it))}
                                else->SettingsScreen(vm,onNavigate={go(Detail(it))}){go(Detail("market"))}
                            }
                        }
                    }
                })
            if(discard)ConfirmDialog("放弃未保存的修改？","正式保存的内容会保留。", "放弃修改",onDismiss={discard=false},onConfirm={dirty=false;discard=false;val next=pending;if(next!=null)backStack.add(next)else backStack.removeLastOrNull();pending=null})
        }
    }
}

private fun pageTitle(page:String)=when(page){"preferences"->"用餐默认值";"interactionSettings"->"交互偏好";"aiUsage"->"AI 助手用量";"connectionSettings"->"连接与版本";"help"->"使用帮助与隐私";"photoCredits"->"图片素材来源";"meals"->"全部聚餐";"create"->"新建聚餐";"editMeal"->"编辑本餐";"editPeople"->"编辑用餐人员";"people"->"本餐人员";"menu"->"制定菜单";"manualMenu"->"直接编辑菜单";"market"->"食材行情";"shopping"->"采购清单";"schedule"->"排程计划";"dual","dualJoin"->"双人厨房";"plan"->"完整计划";"rehearsalProposal","rehearsalActive"->"开饭彩排";"profiles"->"人员档案";"kitchen"->"默认厨房";"ingredients"->"标准食材";"inventory"->"食材库存";"recipes"->"菜谱";"ai"->"辅助填写";"photos"->"照片与营养";"history"->"餐后记录";"stockLibrary"->"食材与库存";"foodLibrary"->"菜谱与食材";"peopleLibrary"->"人员与厨房";else->"我的"}
@Composable fun PageHeader(title:String,onBack:()->Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal=20.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        IconAction(Glyph.Back,"返回",onBack)
        Box(Modifier.weight(1f),contentAlignment=Alignment.Center){Text(title,style=MaterialTheme.typography.headlineSmall)}
        if(title=="采购清单")Decoration(Modifier.size(48.dp))else Spacer(Modifier.size(48.dp))
    }
}
@Composable private fun BottomNavigation(selected:Int,onSelect:(Int)->Unit) {
    SoftSurface(Modifier.padding(horizontal=16.dp,vertical=10.dp).fillMaxWidth().semantics{contentDescription="主导航"},radius=28.dp,padding=5.dp) {
        SlidingSelection(selected,3,onSelect=onSelect){Row(Modifier.fillMaxWidth()) {listOf("聚餐" to Glyph.Home,"资料库" to Glyph.Book,"我的" to Glyph.Person).forEachIndexed{i,(label,icon)->
            Column(Modifier.weight(1f).clip(RoundedCornerShape(23.dp))
                .clickable(role=Role.Tab){onSelect(i)}.semantics{this.selected=i==selected}.padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(3.dp)) {
                AppIcon(icon,Modifier.size(25.dp),if(i==selected)FoodColors.Ink else FoodColors.Secondary)
                Text(label,style=MaterialTheme.typography.labelMedium,color=if(i==selected)FoodColors.Ink else FoodColors.Secondary)
            }
        }}}
    }
}
