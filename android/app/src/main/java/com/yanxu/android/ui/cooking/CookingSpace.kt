package com.yanxu.android.ui.cooking
import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*
import kotlinx.coroutines.*
import org.json.JSONObject

@Composable fun CookingSpace(vm:FoodViewModel,exit:()->Unit,navigate:(String)->Unit){
    val s=vm.state;val meal=s.meal?:return;val plan=s.schedule
    val owner=LocalLifecycleOwner.current
    val actions=remember(meal.id){vm.cookingActions(meal.id)}
    val tasks=plan?.tasks.orEmpty()
    val current=plan?.currentAction
    val speechError=cookingSpeechStatus(meal.id,vm.speech,current?.task,plan?.nextAction?.task,tasks.filter{it.state=="RUNNING"},s.fetchedAt)
    val reduced=LocalReduceMotion.current
    val scroll=rememberScrollState()
    BackHandler(onBack=exit)
    LaunchedEffect(meal.id){actions.recover()}
    LaunchedEffect(current?.task?.id){scroll.animateScrollTo(0,animationSpec=tween(if(reduced)0 else 220))}
    LaunchedEffect(meal.id,owner){owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){
        val socket=CookingEvents.connect(meal.id,{vm.refresh()},{})
        try{while(true){vm.refresh();delay(5000)}}finally{socket.close(1000,"cooking screen left")}
    }}
    fun perform(action:String,task:CookingTask?=null){actions.submit(CookingCommand(meal.id,plan?.mealVersion?:meal.version,action,task?.id,task?.version))}
    val waitingForRefresh=actions.confirmedCommand?.let{last->
        if(last.action=="START_MEAL")meal.status=="READY" else tasks.any{it.id==last.taskId&&it.version==last.taskVersion}
    }==true
    val busy=actions.busy||waitingForRefresh
    val blocked=busy||actions.pending!=null||actions.storageBlocked
    var resetLocal by remember{mutableStateOf(false)}
    PageColumn(state=scroll,spacing=16.dp){
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            val large=LocalDensity.current.fontScale>1.3f
            val title=if(meal.status=="READY")"准备做饭"else if(meal.status=="COMPLETED")"聚餐已完成"else"正在做饭"
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                Row(Modifier.heightIn(min=48.dp).softShadow(20.dp,true).clip(RoundedCornerShape(20.dp)).background(FoodColors.Surface).clickable(role=Role.Button,onClick=exit).padding(horizontal=10.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){AppIcon(Glyph.Back,Modifier.size(18.dp));Text("退出做饭空间",style=MaterialTheme.typography.bodyMedium)}
                if(!large)Text(title,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,textAlign=androidx.compose.ui.text.style.TextAlign.Center)else Spacer(Modifier.weight(1f))
                if(!large)Text("${tasks.count{it.state=="COMPLETED"}}/${tasks.size}",Modifier.semantics{contentDescription="已完成 ${tasks.count{it.state=="COMPLETED"}} 步，共 ${tasks.size} 步"},color=FoodColors.Secondary,style=MaterialTheme.typography.titleMedium)
            }
            if(large)Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(title,style=MaterialTheme.typography.titleLarge);Text("${tasks.count{it.state=="COMPLETED"}}/${tasks.size}",color=FoodColors.Secondary)}
        }
        s.error?.let{Notice(it,vm::refresh)}
        speechError?.let{Notice(it)}
        actions.error?.let{Notice(it)}
        if(actions.storageBlocked){
            ActionButton("查看完整计划",{navigate("plan")},primary=false)
            ActionButton("已核对，恢复本机操作",{resetLocal=true},primary=false)
        }
        if(actions.pending!=null&&!actions.busy)ActionButton("核对并恢复这次操作",actions::recover,primary=false,icon=Glyph.Refresh)
        actions.receipt?.let{Text(it,Modifier.semantics{liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
        if(plan?.state!="ACTIVE"){Notice("请先生成并确认采用排程。");ActionButton("制定排程计划",{navigate("schedule")});return@PageColumn}
        if(meal.status=="COMPLETED"){
            val ticketContext=androidx.compose.ui.platform.LocalContext.current
            ActionButton("制作像素饭票",{com.yanxu.android.ui.records.MealTicketActivity.open(ticketContext,meal.id)})
            SoftSurface(Modifier.fillMaxWidth()){Artwork(Art.Cloche,Modifier.size(150.dp));Text("聚餐已完成",style=MaterialTheme.typography.headlineLarge);Text("${tasks.size} 个步骤已确认完成");ActionButton("查看餐后记录",{navigate("history")})}
            return@PageColumn
        }
        AnimatedContent(targetState=current,transitionSpec={
            (fadeIn(tween(if(reduced)0 else 200))+slideInHorizontally(tween(if(reduced)0 else 220)){if(reduced)0 else it/15}) togetherWith fadeOut(tween(if(reduced)0 else 120))
        },contentKey={it?.task?.id},label="current-task"){shown->
            val task=shown?.task
            SoftSurface(Modifier.fillMaxWidth(),spacing=12.dp){
                if(task==null){
                    Artwork(Art.PrepareTools,Modifier.size(110.dp).align(Alignment.End))
                    Text(if(meal.status=="READY")"准备开火"else"等待下一项操作",style=MaterialTheme.typography.headlineMedium)
                    Text(if(meal.status=="READY")"食材与计划已备好，一次开始进入当前步骤。"else plan.blockedReason.ifBlank{"检查下方并行等待，或查看完整计划。"})
                }else{
                    BoxWithConstraints(Modifier.fillMaxWidth()){
                        val vertical=LocalDensity.current.fontScale>1.3f||maxWidth<270.dp
                        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
                            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)){
                                    Text(task.dish,style=MaterialTheme.typography.titleLarge)
                                    Text(if(task.state=="RUNNING")"现在要做"else"即将开始",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                                    Text(task.title,Modifier.semantics{heading()},style=MaterialTheme.typography.headlineMedium)
                                    TaskTechniques(task)
                                }
                                if(!vertical)Artwork(taskArt(task),Modifier.size(112.dp))
                            }
                            if(vertical)Artwork(taskArt(task),Modifier.size(112.dp).align(Alignment.End))
                        }
                    }
                    if(task.shortTitle.isBlank()||task.completionCriteria.isBlank())Text(task.instruction,style=MaterialTheme.typography.bodyLarge)
                    val details=listOf(task.heatLevel,task.equipment,if(task.active)"需要动手"else"可并行等待").filter(String::isNotBlank)
                    Text(details.joinToString(" · "),style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    if(task.state=="RUNNING")TaskTimer(task,s.fetchedAt,large=true)
                    else Text("预计 ${clockText(task.duration.toLong())}",style=MaterialTheme.typography.titleLarge,color=FoodColors.Secondary)
                    if(task.completionCriteria.isNotBlank()){
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){AppIcon(Glyph.Check);Column{Text("做到什么程度",style=MaterialTheme.typography.titleMedium);Text(task.completionCriteria)}}
                    }
                    if(task.safetyNote.isNotBlank())Text("注意：${task.safetyNote}",style=MaterialTheme.typography.bodyMedium)
                    if(task.timerSource=="LEGACY_LOCAL")Text("历史计时为估算，请以食物状态为准。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                }
                if(meal.status=="READY"){
                    Text("开始时按本餐用量扣减库存，并启动首个可执行步骤。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    ActionButton("开始做饭",{perform("START_MEAL")},busy=busy,enabled=!blocked,large=true,icon=Glyph.Arrow)
                }else if(task!=null){
                    ActionButton(if(task.state=="RUNNING")"完成并继续"else"开始这一步",{perform(if(task.state=="RUNNING")"ADVANCE"else"START",task)},busy=busy,enabled=!blocked&&shown.canExecute&&shown.task.id==current?.task?.id&&shown.task.version==current?.task?.version,large=true,icon=Glyph.Arrow)
                    if(!shown.canExecute)Text(shown.reason.ifBlank{plan.blockedReason}.ifBlank{"等待条件满足后可继续。"},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                }
            }
        }
        plan.nextAction?.let{next->SoftSurface(Modifier.fillMaxWidth()){
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text("接下来",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                    Text(next.task.title,style=MaterialTheme.typography.titleLarge)
                    if(next.task.title!=next.task.dish)Text(next.task.dish,style=MaterialTheme.typography.bodyLarge)
                    Text(next.reason.ifBlank{"完成当前操作后，按最新条件继续。"},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                };AppIcon(Glyph.Next)
            }
        }}
        if(plan.parallelWaiting.isNotEmpty())SoftSurface(Modifier.fillMaxWidth(),padding=16.dp){
            Text("并行等待",style=MaterialTheme.typography.titleLarge)
            plan.parallelWaiting.forEachIndexed{i,action->
                if(i>0)HorizontalDivider(color=FoodColors.Line)
                ParallelTaskRow(action,s.fetchedAt,blocked){perform("COMPLETE",action.task)}
            }
        }
        if(LocalDensity.current.fontScale>1.3f){
            ActionButton("查看完整计划",{navigate("plan")},primary=false,icon=Glyph.List)
            ActionButton("申请重排",{navigate("schedule")},primary=false,icon=Glyph.Refresh)
        }else Row(horizontalArrangement=Arrangement.spacedBy(12.dp)){
            ActionButton("查看完整计划",{navigate("plan")},Modifier.weight(1f),primary=false,icon=Glyph.List)
            ActionButton("申请重排",{navigate("schedule")},Modifier.weight(1f),primary=false,icon=Glyph.Refresh)
        }
        Text("退出后保留进度；到时仅提示检查。可在「我的」开启前台朗读。",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        Decoration(Modifier.align(Alignment.End).height(50.dp))
    }
    if(resetLocal)ConfirmDialog("恢复本机操作？","请先核对完整计划。系统会备份无法读取的本机记录，保留服务端已确认的步骤；不会重放旧操作。","已核对并恢复",onDismiss={resetLocal=false},onConfirm={actions.clearCorruptAfterReview();resetLocal=false})
}

@Composable private fun TaskTechniques(task:CookingTask){
    var expanded by rememberSaveable(task.id){mutableStateOf(false)}
    val extra=listOf("详细做法" to task.instruction,"关键技巧" to task.technique,"出错时" to task.troubleshooting,"检查提醒" to task.reminder).filter{it.second.isNotBlank()}
    if(extra.isNotEmpty()){
        TextButton(onClick={expanded=!expanded}){Text(if(expanded)"收起技巧"else"查看做法与技巧")}
        if(expanded)extra.forEach{(label,value)->Text("$label：$value",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)}
    }
}

@Composable fun ParallelTaskRow(action:CookingAction,fetchedAt:Long,busy:Boolean,onAction:()->Unit){
    val task=action.task
    Row(horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically){
        AppIcon(Glyph.Clock)
        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
            Text(task.dish,style=MaterialTheme.typography.titleMedium)
            if(task.title!=task.dish)Text(task.title,style=MaterialTheme.typography.bodyMedium)
            TaskTimer(task,fetchedAt)
        }
    }
    if(task.completionCriteria.isNotBlank())Text(task.completionCriteria,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
    ActionButton("检查完成 · ${task.dish}",onAction,primary=false,enabled=!busy&&action.canExecute)
    if(!action.canExecute&&action.reason.isNotBlank())Text(action.reason,style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
}

@Composable fun TaskTimer(task:CookingTask,fetchedAt:Long,large:Boolean=false){
    var now by remember{mutableLongStateOf(SystemClock.elapsedRealtime())}
    val owner=LocalLifecycleOwner.current
    LaunchedEffect(task.id,task.state,owner){owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED){while(task.state=="RUNNING"){now=SystemClock.elapsedRealtime();delay(1000)}}}
    val left=remainingSeconds(task.remaining,fetchedAt,now)
    val view=LocalView.current;val haptics=LocalHaptics.current
    var announced by rememberSaveable(task.id){mutableStateOf(false)}
    LaunchedEffect(task.id,left==0L){if(left==0L&&!announced&&task.state=="RUNNING"){announced=true;if(haptics)view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)}}
    if(large){
        Text(if(left==0L)"到时检查 · 以完成判断为准"else"剩余时间",Modifier.semantics{liveRegion=LiveRegionMode.Polite},style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(16.dp)){
            SoftSurface(Modifier.weight(1f),inset=true,radius=24.dp,padding=12.dp){
                BoxWithConstraints {val fontScale=LocalDensity.current.fontScale;val digits=clockText(left);val fitted=(maxWidth.value/(digits.length*.6f)/fontScale).coerceAtMost(64f);Text(digits,maxLines=1,style=TextStyle(fontSize=fitted.sp,fontWeight=FontWeight.Bold,fontFeatureSettings="tnum",letterSpacing=(-1).sp,color=FoodColors.Ink))}
            }
            if(LocalDensity.current.fontScale<=1.3f)SoftSurface(Modifier.size(68.dp),radius=34.dp,padding=20.dp){AppIcon(Glyph.Clock,Modifier.size(28.dp),FoodColors.Muted)}
        }
    }else Text(if(left==0L)"到时检查"else clockText(left),style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
}

