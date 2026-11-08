package com.yanxu.android.ui.cooking
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.CancellationException

@Composable fun ScheduleScreen(
    vm:FoodViewModel, preview:(Long)->Unit, openPlan:()->Unit, dual:()->Unit, enter:()->Unit,
){
    val s=vm.state;val meal=s.meal?:return
    var mode by rememberSaveable{mutableIntStateOf(0)}
    var proposalId by rememberSaveable(meal.id){mutableStateOf<Long?>(null)}
    var proposal by remember(meal.id){mutableStateOf<ScheduleData?>(null)}
    var proposalError by remember(meal.id){mutableStateOf<String?>(null)}
    var retry by remember(meal.id){mutableIntStateOf(0)}
    var confirm by remember{mutableStateOf(false)}
    var showSteps by rememberSaveable{mutableStateOf(false)}
    LaunchedEffect(meal.id,proposalId,retry){
        val id=proposalId ?: return@LaunchedEffect
        if(proposal?.planId==id)return@LaunchedEffect
        proposalError=null
        try{proposal=vm.repository.proposal(meal.id,id)}
        catch(e:CancellationException){throw e}
        catch(e:ApiException){
            proposalError=if(e.status==404)"原提案已不可用，请重新生成。" else "提案读取失败，请重试。"
            if(e.status==404)proposalId=null
        }
        catch(_:Exception){proposalError="提案读取失败，请重试。"}
    }
    PageColumn {
        Text(meal.title,style=MaterialTheme.typography.headlineLarge)
        if(meal.cookingMode=="DUAL"){
            Text("本餐使用双人厨房；分工、任务和交接都在协作页面处理。",color=FoodColors.Secondary)
            ActionButton("进入双人厨房",dual)
            Text("开饭彩排目前适用于单人完整计划。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
            return@PageColumn
        }
        if(meal.status=="READY"){
            ActionButton("开启双人厨房",dual,primary=false)
            Text("也可以继续下方的单人制作。",color=FoodColors.Secondary,style=MaterialTheme.typography.bodyMedium)
        }
        Segments(listOf("省时优先","紧凑安排","品质优先"),mode,{mode=it})
        Text(listOf("优先尽快完成所有任务","优先总时长，再让可执行任务尽早开始","优先安排出菜时序")[mode],style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        s.error?.let{Notice(it,vm::refresh)}
        if(meal.status !in listOf("READY","COOKING"))Notice("请先确认菜单并备齐食材，再制定排程。")
        else ActionButton(if(meal.status=="COOKING")"生成重排提案"else"生成排程提案",{vm.action("排程提案已生成"){
            val generated=vm.repository.propose(meal,listOf("SPEED","SIMPLE","QUALITY")[mode])
            proposal=generated;proposalId=generated.planId;proposalError=null;showSteps=false
        }},busy=s.submitting,icon=Glyph.List)
        proposalError?.let{error->if(proposalId!=null)Notice(error){retry++}else Notice(error)}
        proposal?.let{p->
            SoftSurface(Modifier.fillMaxWidth()){
                Text(statusLabel(p.solver),style=MaterialTheme.typography.titleLarge)
                PlanSummary(meal,p)
                if(p.solver in listOf("OPTIMAL","FEASIBLE")){
                    Text(if(meal.status=="COOKING")"仅调整未开始任务，已开始与已完成事实保留。"else"采用后才会成为正式计划。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    if(p.mealVersion!=meal.version)Notice("提案已过期，请重新生成并审阅。")
                    RehearsalEntry(meal,p,preview,busy=s.submitting)
                    ActionButton("确认采用",{confirm=true},enabled=p.mealVersion==meal.version,busy=s.submitting)
                }else Text(if(p.solver=="INFEASIBLE")"请检查菜谱依赖与厨房资源。"else"求解尚未找到可确认的方案，可以重新生成。")
            }
            TextButton(onClick={showSteps=!showSteps}){Text(if(showSteps)"收起完整步骤"else"查看完整步骤 · ${p.tasks.size} 步")}
            if(showSteps)TaskList(p)
        }
        if(s.schedule?.state=="ACTIVE"){
            ActionButton("本餐完整计划",openPlan,primary=false,icon=Glyph.List)
            ActionButton("进入做饭空间",enter,primary=proposal==null,icon=Glyph.Arrow)
        }
    }
    if(confirm&&proposal!=null)ConfirmDialog("采用这份排程？","将设为本餐正式计划。正在进行与已完成的步骤保持不变。","确认采用",s.submitting,{confirm=false},{vm.action("排程已采用",onSuccess={confirm=false;proposal=null;proposalId=null}){vm.repository.adopt(proposal!!)}},error=s.error)
}
@Composable fun PlanScreen(vm:FoodViewModel,preview:(Long)->Unit){
    var showSteps by rememberSaveable(vm.state.schedule?.planId){mutableStateOf(false)}
    PageColumn{
        val p=vm.state.schedule
        if(p==null)Notice("尚无正式计划")else{
            Text("本餐完整计划",style=MaterialTheme.typography.headlineLarge)
            SoftSurface(Modifier.fillMaxWidth()){
                vm.state.meal?.let{
                    PlanSummary(it,p)
                    RehearsalEntry(it,p,preview,busy=vm.state.submitting)
                }
                Text("${p.tasks.size} 个步骤 · ${p.tasks.count{it.state=="COMPLETED"}} 已完成",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
            }
            TextButton(onClick={showSteps=!showSteps}){Text(if(showSteps)"收起完整步骤"else"查看完整步骤 · ${p.tasks.size} 步")}
            if(showSteps)TaskList(p)
        }
    }
}

@Composable private fun RehearsalEntry(meal:MealData,plan:ScheduleData,preview:(Long)->Unit,busy:Boolean){
    val id=plan.planId ?: return
    val reason=when {
        meal.status!="READY" || plan.tasks.any{it.state!="NOT_STARTED"} -> "完整计划彩排在开工前可用。"
        plan.state=="PROPOSED" && plan.mealVersion!=meal.version -> "请重新生成提案后彩排。"
        plan.state !in setOf("PROPOSED","ACTIVE") || plan.solver !in setOf("FEASIBLE","OPTIMAL") ||
            (plan.finishSeconds?:0)<=0 || plan.tasks.isEmpty() -> "本餐需要一份完整可行的计划。"
        else -> null
    }
    if(reason==null)ActionButton("开饭彩排",{preview(id)},primary=false,busy=busy,icon=Glyph.Clock)
    else Text(reason,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
}

@Composable private fun PlanSummary(meal:MealData,p:ScheduleData){
    Text("开饭目标 ${displayTime(meal.serveAt)}",style=MaterialTheme.typography.titleMedium)
    Text("预计总时长 ${p.finishSeconds?.let{clockText(it.toLong())}?:"未知"}")
    if(p.suggestedStart.isNotBlank())Text("建议开始 ${displayTime(p.suggestedStart)}")
    Text(if(p.finishAt.isNotBlank())"预计完成 ${displayTime(p.finishAt)}"else"预计完成时间尚未给出")
    if((p.lateness?:0)>0)Text("预计迟到 ${((p.lateness!!+59)/60)} 分钟；必要步骤不会缩短。")
    val equipment=p.tasks.map{it.equipment}.filter(String::isNotBlank).distinct()
    Text("使用厨具 · ${equipment.joinToString("、").ifBlank{"未标注"}}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
    val blockers=(listOf(p.blockedReason)+listOfNotNull(p.currentAction?.takeIf{!it.canExecute}?.reason,p.nextAction?.takeIf{!it.canExecute}?.reason)+p.tasks.filter{it.state=="RUNNING"}.map{it.blockedReason}).filter(String::isNotBlank).distinct()
    blockers.forEach{Notice(it)}
    val brokenTiming=p.tasks.count{it.start!=null&&it.end!=null&&it.end<it.start}
    if(brokenTiming>0)Notice("$brokenTiming 个步骤的计划结束早于开始，请重新生成并核对排程。")
}
@Composable private fun TaskList(p:ScheduleData){SoftSurface(Modifier.fillMaxWidth()){
    p.tasks.forEachIndexed{i,t->
        if(i>0)HorizontalDivider(color=FoodColors.Line)
        Text("${t.dish} · 步骤 ${t.order}",style=MaterialTheme.typography.titleMedium)
        Text(t.instruction)
        Text("${statusLabel(t.state)} · ${if(t.active)"主动操作"else"等待"} · ${clockText(t.duration.toLong())}${if(t.equipment.isNotBlank())" · ${t.equipment}"else""}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        if(t.start!=null)Text("计划 ${clockText(t.start.toLong())} — ${clockText((t.end?:t.start).toLong())}",style=MaterialTheme.typography.bodyMedium)
        if(t.dependencies.isNotEmpty())Text("前置：本菜步骤 ${t.dependencies.joinToString("、")}",style=MaterialTheme.typography.bodyMedium)
        if(t.blockedReason.isNotBlank()&&t.state=="NOT_STARTED")Text(t.blockedReason,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        if(t.reminder.isNotBlank())Text(t.reminder,style=MaterialTheme.typography.bodyMedium)
    }
}}
