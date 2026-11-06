package com.yanxu.android.ui.meal

import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.data.*
import com.yanxu.android.theme.LocalReduceMotion
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.readableError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.abs

private val CarePaper=Color(0xFFFFFAEC)
private val CareRoom=Color(0xFFF4EBDD)
private val CareInk=Color(0xFF4B382D)
private val CareMuted=Color(0xFF796858)
private val CareLine=Color(0xFFD9C6A6)
private val CareAccent=Color(0xFF8C4933)
private val CareHard=Color(0xFFA33D32)
private val CareSoft=Color(0xFF805C20)

/** Network read only; every mutation delegates to the wizard's persisted pending operation. */
@Composable fun MenuCareScreen(
    mealTitle:String,mealId:Long,sessionId:Long,sessionVersion:Long,currentMealVersion:Long,
    enabled:Boolean,submitting:Boolean,awaitingConfirmation:Boolean,mutationError:String?,
    onTurn:(String,Long?,JSONObject?)->Unit,onRetryPending:()->Unit,onRefresh:()->Unit,
    onBack:()->Unit,onEditPeople:()->Unit,onEditMenu:()->Unit,
    loadPreview:suspend(String)->JSONObject={LocalApi.objectRequest("GET",it)},
) {
    BackHandler(onBack=onBack)
    var personKey by rememberSaveable(sessionId){mutableStateOf("")}
    var selectedSlot by rememberSaveable(sessionId){mutableIntStateOf(-1)}
    var tablePage by rememberSaveable(sessionId){mutableIntStateOf(0)}
    var dishPage by rememberSaveable(sessionId){mutableIntStateOf(0)}
    var showCandidates by rememberSaveable(sessionId){mutableStateOf(false)}
    var selectedCandidate by rememberSaveable(sessionId){mutableLongStateOf(-1)}
    var preview by remember(sessionId){mutableStateOf<CarePreview?>(null)}
    var loading by remember{mutableStateOf(true)}
    var readError by remember{mutableStateOf<String?>(null)}
    var refresh by remember{mutableIntStateOf(0)}
    var unlock by remember{mutableStateOf(false)}
    var scopeConfirmation by remember{mutableStateOf(false)}
    var success by remember{mutableStateOf<Pair<Long,String>?>(null)}
    LaunchedEffect(success){
        if(success!=null){delay(3000);success=null}
    }
    val selectedDish=preview?.items?.getOrNull(selectedSlot)
    // A successful replacement removes the old recipe. Refresh the baseline before querying
    // candidates again, otherwise the old recipeId would keep returning 400 forever.
    val queriedRecipeId=if(showCandidates&&preview?.version==sessionVersion)selectedDish?.card?.recipeId else null
    val latestVersion by rememberUpdatedState(sessionVersion)
    val latestMealVersion by rememberUpdatedState(currentMealVersion)
    val latestQuery by rememberUpdatedState(queriedRecipeId)
    val context=LocalContext.current
    val reduced=LocalReduceMotion.current || runCatching{Settings.Global.getFloat(context.contentResolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f}.getOrDefault(false)
    LaunchedEffect(sessionId,sessionVersion,currentMealVersion,queriedRecipeId,refresh) {
        loading=true;readError=null
        val prior=preview
        try {
            val path="/meals/$mealId/menu-sessions/$sessionId/care"+(queriedRecipeId?.let{"?recipeId=$it"}?:"")
            val loaded=parseCarePreview(loadPreview(path))
            if(careResponseAccepted(loaded,sessionId,latestVersion,latestMealVersion,queriedRecipeId,latestQuery)){
                if(prior!=null && loaded.version>prior.version){
                    val before=prior.items.getOrNull(selectedSlot)?.card
                    val after=loaded.items.getOrNull(selectedSlot)?.card
                    if(before!=null&&after!=null&&before.recipeId!=after.recipeId){success=loaded.version to "${before.name} → ${after.name}";showCandidates=false}
                    selectedCandidate=-1
                }
                preview=loaded
            }else readError="菜单已变化，请读取最新草稿后再查看。"
        }catch(e:CancellationException){throw e}
        catch(e:Exception){readError=readableError(e)}
        finally{loading=false}
    }
    val data=preview
    val ready=data!=null&&!loading&&data.version==sessionVersion&&!data.stale&&data.blockedReasons.isEmpty()
    val canWrite=ready&&enabled&&!awaitingConfirmation&&!submitting
    Surface(Modifier.fillMaxSize().testTag("care-root"),color=CareRoom,contentColor=CareInk){
        Column(Modifier.safeDrawingPadding()){
            Row(Modifier.fillMaxWidth().padding(horizontal=8.dp),verticalAlignment=Alignment.CenterVertically){
                TextButton(onClick=onBack){Text("返回菜单回顾",fontSize=14.sp,color=CareInk)}
                Spacer(Modifier.weight(1f))
                Text(if(data?.stale==true)"草稿待同步"else"未确认草稿",fontSize=12.sp,color=CareAccent,modifier=Modifier.padding(end=8.dp))
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal=16.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("一桌照顾",fontSize=27.sp,fontWeight=FontWeight.Bold,color=CareInk)
                Text(mealTitle,fontSize=14.sp,color=CareMuted)
                Text("共享菜单 · ${data?.people?.size?:0} 人 / ${data?.items?.size?:0} 道菜 · 草稿 v$sessionVersion",fontSize=12.sp,color=CareMuted)
                if(loading)LinearProgressIndicator(Modifier.fillMaxWidth(),color=CareAccent)
                (readError?:mutationError)?.let{CarePaperPanel{Text(it,color=CareHard);TextButton(onClick={refresh++;onRefresh()}){Text("重新读取草稿",color=CareAccent)}}}
                if(awaitingConfirmation)CarePaperPanel{
                    Text("上次修改结果尚未确认，已保留原操作编号。核实前暂停新的修改。",fontSize=14.sp,color=CareMuted)
                    CareAction("查询并重试上次操作",!submitting,onRetryPending)
                }
                data?.blockedReasons?.forEach{Text(it,fontSize=14.sp,color=CareHard)}
                if(data?.stale==true)Text("请返回向导同步本餐条件；当前选择仍保留。",fontSize=14.sp,color=CareHard)
                if(data!=null&&data.version>sessionVersion)CarePaperPanel{Text("菜单已在其他位置变化，请读取最新草稿后继续。",fontSize=14.sp,color=CareHard);CareAction("读取最新草稿",!submitting,onRefresh)}
                if(data!=null){
                    val groups=participantDiningGroups(data.people.size)
                    val tableIndex=tablePage.coerceIn(0,groups.lastIndex)
                    val pageCount=((data.items.size+5)/6).coerceAtLeast(1)
                    val currentDishPage=dishPage.coerceIn(0,pageCount-1)
                    val visibleDishes=data.items.drop(currentDishPage*6).take(6)
                    val visiblePeople=data.people.drop(groups.take(tableIndex).sum()).take(groups[tableIndex])
                    if(groups.size>1)CarePager("第 ${tableIndex+1} / ${groups.size} 桌 · 同一份共享菜单",tableIndex,groups.size,"care-table-pages",{tablePage=it})
                    if(pageCount>1)CarePager("菜品第 ${currentDishPage+1} / $pageCount 页",currentDishPage,pageCount,"care-dish-pages",{dishPage=it})
                    if(personKey.isNotEmpty()){
                        val other=careOtherPageDishCount(data.issues,personKey,visibleDishes.map{it.card.recipeId}.toSet())
                        if(other>0)Text("其他菜品页还有 $other 道菜涉及当前人物的提醒，请切页查看。",fontSize=13.sp,color=CareAccent)
                    }
                    if(data.people.isEmpty())CarePaperPanel{Text("还没有用餐人员",fontWeight=FontWeight.Bold,color=CareInk);CareAction("返回编辑用餐人员",true,onEditPeople)}
                    if(data.items.isEmpty())CarePaperPanel{Text("草稿还没有菜品",fontWeight=FontWeight.Bold,color=CareInk);CareAction("返回调整菜单",true,onEditMenu)}
                    if(data.people.isNotEmpty()&&data.items.isNotEmpty())CareRoundTable(visiblePeople,visibleDishes,personKey,selectedDish?.card?.recipeId,reduced,currentDishPage*6,
                        onPerson={personKey=it;selectedSlot=-1;showCandidates=false;selectedCandidate=-1;success=null},
                        onDish={selectedSlot=it;showCandidates=false;selectedCandidate=-1;success=null})
                    success?.let{Text("已更新草稿：${it.second}",fontSize=14.sp,color=CareAccent,modifier=Modifier.testTag("care-success"))}
                    CareExplanation(listOf(personKey,selectedSlot,selectedDish?.card?.recipeId,showCandidates),reduced){
                    if(showCandidates&&selectedDish!=null){
                        CarePaperPanel{
                            Row(verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Text("替换选择",fontSize=20.sp,fontWeight=FontWeight.Bold,color=CareInk);Text("当前：${selectedDish.card.name} · 保留 ${selectedDish.card.servings} 份",fontSize=13.sp,color=CareMuted)};TextButton(onClick={showCandidates=false;selectedCandidate=-1}){Text("取消",color=CareAccent)}}
                            Text("${if(data.recipeScope=="FEATURED")"精选"else"全部"}范围 · ${data.candidates.size} 个候选",fontSize=13.sp,color=CareMuted)
                            data.candidateBlockedReasons.forEach{Text(it,fontSize=14.sp,color=CareHard)}
                            if(!loading&&data.candidates.isEmpty()){
                                Text("当前条件下没有可推荐的替换菜品。",fontSize=14.sp,color=CareMuted)
                                if(data.recipeScope=="FEATURED")CareAction("切换全部菜谱",canWrite){scopeConfirmation=true}
                            }
                            data.candidates.forEach{candidate->key(candidate.card.recipeId){
                                val selected=selectedCandidate==candidate.card.recipeId
                                Column(Modifier.fillMaxWidth().testTag("care-candidate-${candidate.card.recipeId}").semantics{this.selected=selected}.border(if(selected)2.dp else 1.dp,if(selected)CareAccent else CareLine,RoundedCornerShape(10.dp)).clickable(enabled=canWrite,role=Role.RadioButton){selectedCandidate=candidate.card.recipeId}.padding(10.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                                    Row(verticalAlignment=Alignment.CenterVertically){CareRecipeImage(candidate.card,Modifier.size(56.dp));Text(candidate.card.name,Modifier.weight(1f).padding(start=8.dp),fontSize=16.sp,fontWeight=FontWeight.Bold,color=CareInk);Text(if(selected)"●"else"○",color=CareAccent)}
                                    Text("替换后的全桌提醒",fontSize=12.sp,color=CareMuted)
                                    CareIssueList(candidate.issues,personKey,allClear="按已记录条件未发现冲突")
                                }
                            }}
                            val choice=data.candidates.firstOrNull{it.card.recipeId==selectedCandidate}
                            choice?.let{
                                Text("${selectedDish.card.name} → ${it.card.name}",fontSize=16.sp,fontWeight=FontWeight.Bold,color=CareInk)
                                Text("影响全桌：硬冲突 ${it.issues.count{issue->issue.status=="CONFLICT"&&issue.severity=="HARD"}} 项，软提醒 ${it.issues.count{issue->issue.status=="CONFLICT"&&issue.severity=="SOFT"}} 项；信息待核对 ${it.issues.count{issue->issue.category=="VERIFY"}} 项。",fontSize=13.sp,color=CareMuted)
                            }
                            Text("预算和时长仍须返回菜单回顾核对。",fontSize=13.sp,color=CareMuted)
                            CareAction("确认替换",canWrite&&choice!=null&&data.candidateBlockedReasons.isEmpty()){
                                onTurn("REPLACE",selectedDish.card.recipeId,JSONObject().put("replacementRecipeId",selectedCandidate))
                            }
                        }
                    }else{
                        CarePaperPanel{
                            val guest=data.people.firstOrNull{it.key==personKey}
                            if(selectedDish!=null){
                                Text(selectedDish.card.name,fontSize=20.sp,fontWeight=FontWeight.Bold,color=CareInk)
                                Text("${selectedDish.card.servings} 份${if(selectedDish.card.locked)" · 已锁定"else""}",fontSize=13.sp,color=CareMuted)
                                CareIssueList(selectedDish.issues+data.issues.filter{it.recipeId==null},personKey)
                                if(selectedDish.card.locked)CareAction("解锁后再替换",canWrite){unlock=true}
                                else CareAction("看看替换选择",canWrite){showCandidates=true;selectedCandidate=-1}
                            }else if(guest!=null){
                                Text("${guest.name}的照顾纸签",fontSize=20.sp,fontWeight=FontWeight.Bold,color=CareInk)
                                guest.information.forEach{field->Text("${careSourceLabel(field.source)}：${when(field.status){"MISSING"->"未填写，待核对";"EXPLICIT_NONE"->"已明确填写无";"UNRESOLVED"->field.values.joinToString("、")+"（无法识别，待核对）";else->field.values.joinToString("、")}}",fontSize=14.sp,color=CareMuted)}
                                CareIssueList(data.issues.filter{it.personKey==personKey},personKey)
                                Text("点桌上菜品可查看涉及全桌人员的原因。",fontSize=13.sp,color=CareMuted)
                            }else{
                                Text("让每位客人，都被记得",fontSize=20.sp,fontWeight=FontWeight.Bold,color=CareInk)
                                Text("点桌边人物，看看哪些菜需要留意；再点一道菜，查看全桌原因和替换选择。",fontSize=14.sp,color=CareInk)
                                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){CareBadge("! 过敏 / 禁食",CareHard);CareBadge("△ 不喜欢",CareSoft);CareBadge("? 待核对",CareMuted)}
                                Text("当前草稿：硬冲突 ${data.issues.count{it.status=="CONFLICT"&&it.severity=="HARD"}} 项，软提醒 ${data.issues.count{it.status=="CONFLICT"&&it.severity=="SOFT"}} 项；信息待核对 ${data.issues.count{it.category=="VERIFY"}} 项。",fontSize=13.sp,color=CareMuted)
                            }
                        }
                    }
                    }
                    if(data.canUndo)CareAction("撤销上次替换",canWrite){onTurn("UNDO_REPLACE",null,null)}
                    Text("过敏、禁食为硬限制；不喜欢可选择保留。预览不会采用菜单。",fontSize=12.sp,color=CareMuted,modifier=Modifier.padding(bottom=16.dp))
                }
            }
        }
    }
    if(unlock)AlertDialog(onDismissRequest={unlock=false},title={Text("先解锁这道菜？")},text={Text("锁定表示必须保留。明确解锁后，再查看替换选择。")},confirmButton={TextButton(enabled=canWrite,onClick={selectedDish?.let{onTurn("LOCK",it.card.recipeId,JSONObject().put("locked",false))};unlock=false}){Text("确认解锁")}},dismissButton={TextButton(onClick={unlock=false}){Text("取消")}})
    if(scopeConfirmation)AlertDialog(onDismissRequest={scopeConfirmation=false},title={Text("切换到全部菜谱？")},text={Text("保留已选菜、锁定状态与份量。候选仍检查全桌人员和厨房条件。")},confirmButton={TextButton(enabled=canWrite,onClick={onTurn("SET_RECIPE_SCOPE",null,JSONObject().put("recipeScope","ALL"));scopeConfirmation=false}){Text("确认切换全部")}},dismissButton={TextButton(onClick={scopeConfirmation=false}){Text("取消")}})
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

@Composable private fun CarePaperPanel(content:@Composable ColumnScope.()->Unit){Column(Modifier.fillMaxWidth().background(CarePaper,RoundedCornerShape(4.dp)).border(1.dp,CareLine,RoundedCornerShape(4.dp)).padding(16.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)}
@Composable private fun CareAction(text:String,enabled:Boolean,onClick:()->Unit){Button(onClick,Modifier.fillMaxWidth().heightIn(min=48.dp),enabled=enabled,shape=RoundedCornerShape(8.dp),colors=ButtonDefaults.buttonColors(containerColor=CareAccent,contentColor=CarePaper)){Text(text,fontSize=15.sp,color=if(enabled)CarePaper else CareMuted)}}
@Composable private fun CareBadge(text:String,color:Color,fullWidth:Boolean=false){
    // Give the paragraph a real text column instead of a fractional intrinsic width.
    // CJK fallback glyphs must also fit the line box at large system font sizes.
    val column=if(fullWidth)Modifier.fillMaxWidth()else Modifier.widthIn(min=56.dp)
    Text(text,fontSize=11.sp,lineHeight=16.sp,textAlign=TextAlign.Center,color=color,fontWeight=FontWeight.Bold,
        modifier=column.background(CarePaper,RoundedCornerShape(4.dp)).border(1.dp,color.copy(alpha=.3f),RoundedCornerShape(4.dp)).padding(horizontal=5.dp,vertical=3.dp))
}
@Composable private fun CarePager(label:String,page:Int,count:Int,tag:String,onPage:(Int)->Unit){Column{Text(label,fontSize=13.sp,color=CareMuted);Row{TextButton(modifier=Modifier.testTag("$tag-previous"),enabled=page>0,onClick={onPage(page-1)}){Text("上一页",color=CareAccent)};TextButton(modifier=Modifier.testTag("$tag-next"),enabled=page<count-1,onClick={onPage(page+1)}){Text("下一页",color=CareAccent)}}}}
@Composable private fun CareIssueList(issues:List<CareIssue>,personKey:String,allClear:String="按已记录条件未发现冲突"){
    val conflicts=issues.filter{it.status=="CONFLICT"}
    if(conflicts.isEmpty())Text(allClear,fontSize=14.sp,color=CareInk)
    careOrderedIssues(issues.distinct(),personKey).forEach{issue->
        Column(verticalArrangement=Arrangement.spacedBy(3.dp)){CareBadge(careIssueLabel(issue),if(issue.category=="VERIFY")CareMuted else if(issue.severity=="HARD")CareHard else CareSoft);Text(careIssueText(issue),fontSize=13.sp,color=CareInk)}
    }
}
@Composable private fun CareRecipeImage(card:CareCard,modifier:Modifier){PixelAsset(card.assetKey,card.name,modifier){RecipePhoto(card.name,Modifier.fillMaxSize())}}

@Composable private fun CareRoundTable(people:List<CarePerson>,dishes:List<CareDish>,personKey:String,selectedRecipeId:Long?,reduced:Boolean,startSlot:Int,onPerson:(String)->Unit,onDish:(Int)->Unit){
    val density=LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val width=maxOf(maxWidth,if(dishes.size>4)392.dp else 360.dp)
        var measuredTileHeight by remember(dishes.map{it.card.recipeId},density.fontScale,width){mutableFloatStateOf(0f)}
        var measuredPersonHeight by remember(people.map{it.key},density.fontScale,width){mutableFloatStateOf(0f)}
        val baseRowHeight=96+30*(density.fontScale-1).coerceAtLeast(0f)
        val measuredRowHeight=maxOf(baseRowHeight,measuredTileHeight+10)
        val layout=remember(people.map{it.key},width,density.fontScale,dishes.size,measuredRowHeight,measuredPersonHeight){careTableLayout(people.map{it.key},width.value,density.fontScale,dishes.size,measuredRowHeight,measuredPersonHeight)}
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())){
        Box(Modifier.width(width).height(layout.height.dp).testTag("care-table-scene")){
            Canvas(Modifier.fillMaxSize()){drawPixelDiningTable(Offset(size.width/2,layout.centerY.dp.toPx()),size.width*.395f,0)}
            people.forEach{guest->key(guest.key){
                val seat=layout.seats.first{it.key==guest.key}
                val selected=guest.key==personKey
                val lift by animateDpAsState(if(selected)(-4).dp else 0.dp,tween(if(reduced)0 else 180),label="care-person-lift")
                Column(Modifier.offset(seat.x.dp,seat.y.dp+lift).width(layout.personWidth.dp).onSizeChanged{val height=with(density){it.height.toDp().value};if(height>measuredPersonHeight)measuredPersonHeight=height}.testTag("care-person-${guest.key}").semantics{this.selected=selected}.clickable(role=Role.Button){onPerson(guest.key)},horizontalAlignment=Alignment.CenterHorizontally){
                    Box(Modifier.size(62.dp).border(if(selected)2.dp else 0.dp,if(selected)CareAccent else Color.Transparent,RoundedCornerShape(8.dp))){Canvas(Modifier.fillMaxSize()){drawPixelDiningChair(Offset(size.width/2,size.height*.63f),size.width*.84f)};PixelAsset(guest.avatarKey,guest.name,Modifier.fillMaxSize())}
                    Text(guest.name,fontSize=13.sp,lineHeight=16.sp,fontWeight=FontWeight.Bold,color=CareInk,textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis,modifier=Modifier.fillMaxWidth().drawBehind{drawPixelDiningNameplate(selected,wooden=true)}.padding(vertical=2.dp))
                }
            }}
            val columns=if(dishes.size>4)3 else 2
            val tileWidth=if(columns==3)((width.value-2*layout.personWidth-24-12)/3).coerceAtLeast(64f).dp else minOf(98f,(width.value-2*layout.personWidth-12-6)/2).dp
            val gap=6.dp
            val rowHeight=measuredRowHeight.dp
            val innerTop=maxOf(if(dishes.size>4)120f else 104f,measuredRowHeight)
            val top=(layout.centerY-innerTop).dp
            dishes.forEachIndexed{index,dish->key(startSlot+index){
                val x=width/2-(tileWidth*columns+gap*(columns-1))/2+(tileWidth+gap)*(index%columns)
                val y=top+rowHeight*(index/columns)
                CareDishTile(dish,personKey,selectedRecipeId==dish.card.recipeId,reduced,Modifier.offset(x,y).width(tileWidth).onSizeChanged{val height=with(density){it.height.toDp().value};if(height>measuredTileHeight)measuredTileHeight=height},onClick={onDish(startSlot+index)})
            }}
        }
        }
    }
}
@Composable internal fun CareDishTile(dish:CareDish,personKey:String,selected:Boolean,reduced:Boolean,modifier:Modifier,onClick:()->Unit){
    val fontScale=LocalDensity.current.fontScale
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
    val related=careOrderedIssues(visible.issues.filter{it.personKey==personKey},personKey)
    Column(modifier.graphicsLayer{this.alpha=if(reduced)1f else (1f-abs(phase.value)).coerceIn(0f,1f);translationY=if(reduced)0f else phase.value*8.dp.toPx()}.testTag("care-dish-${visible.card.recipeId}").semantics{this.selected=selected}.border(if(selected)2.dp else 0.dp,if(selected)CareAccent else Color.Transparent,RoundedCornerShape(8.dp)).clickable(enabled=!moving,role=Role.Button,onClick=onClick).padding(2.dp),horizontalAlignment=Alignment.CenterHorizontally){
        Box(Modifier.size(56.dp)){
            CareRecipeImage(visible.card,Modifier.fillMaxSize())
            if(visible.card.locked)Text("锁",fontSize=10.sp,lineHeight=12.sp,textAlign=TextAlign.Center,color=CareMuted,
                modifier=Modifier.align(Alignment.TopEnd).width((14*fontScale+4).dp).background(CarePaper).padding(horizontal=2.dp,vertical=1.dp))
        }
        Text(visible.card.name,fontSize=12.sp,lineHeight=15.sp,fontWeight=FontWeight.Bold,color=CareInk,textAlign=TextAlign.Center,modifier=Modifier.fillMaxWidth().drawBehind{drawPixelDiningNameplate(selected,wooden=true)}.padding(vertical=2.dp))
        if(related.isNotEmpty())CareBadge(careIssueLabel(related.first())+if(related.size>1)" +${related.size-1}"else"",if(related.first().severity=="HARD")CareHard else CareSoft,fullWidth=true)
    }
}
