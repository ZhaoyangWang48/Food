package com.yanxu.android.ui.meal
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import com.yanxu.android.Detail
import com.yanxu.android.data.*
import com.yanxu.android.theme.*
import com.yanxu.android.ui.components.*
import com.yanxu.android.ui.main.*

@Composable fun MealOverview(vm:FoodViewModel,navigate:(Detail)->Unit,settings:()->Unit){
    val s=vm.state
    BoxWithConstraints(Modifier.fillMaxSize()){
        if(maxHeight<400.dp || LocalDensity.current.fontScale>=1.3f || (s.meal!=null && s.error!=null && maxHeight<700.dp)){
            MinimalMealOverview(vm,navigate,settings)
            return@BoxWithConstraints
        }
        val tight=maxHeight<560.dp
        val compact=maxHeight<700.dp || (s.meal!=null && maxHeight<820.dp) || LocalDensity.current.fontScale>1.3f
        Decoration(Modifier.align(Alignment.TopStart))
        Column(Modifier.fillMaxSize().padding(horizontal=20.dp).padding(top=8.dp,bottom=8.dp),verticalArrangement=Arrangement.spacedBy(if(compact)8.dp else 14.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Spacer(Modifier.size(48.dp));Text("当前聚餐",Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center);IconAction(Glyph.Settings,"设置",settings)}
            s.error?.let{message->
                SoftSurface(Modifier.fillMaxWidth(),radius=20.dp,padding=8.dp,spacing=0.dp){
                    Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                        AppIcon(Glyph.Info,Modifier.size(20.dp))
                        Text(message,Modifier.weight(1f),style=MaterialTheme.typography.bodySmall,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        TextButton(onClick=vm::refresh){Text("重新连接")}
                    }
                }
            }
            if(s.loading&&s.meal==null)Box(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){BusyState()}
            else if(s.meal==null){
                SoftSurface(Modifier.fillMaxWidth().weight(1f),padding=if(compact)16.dp else 24.dp){
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(),contentAlignment=Alignment.Center){Artwork(Art.Cloche,Modifier.size(minOf(maxWidth,maxHeight,152.dp)))}
                    Text(if(s.meals.any{it.status !in listOf("COMPLETED","CANCELLED")})"选择正在准备的一餐" else "开始准备一餐",style=MaterialTheme.typography.headlineSmall,maxLines=2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    ActionButton(if(s.meals.any{it.status !in listOf("COMPLETED","CANCELLED")})"选择聚餐" else "新建聚餐",{navigate(Detail(if(s.meals.any{it.status !in listOf("COMPLETED","CANCELLED")})"meals" else "create"))},icon=Glyph.Arrow)
                }
            } else {
                val meal=s.meal;val stage=stageOf(meal,s.schedule)
                SoftSurface(Modifier.fillMaxWidth().weight(1f),padding=if(compact)12.dp else 20.dp,spacing=8.dp){
                    Row(Modifier.fillMaxWidth().weight(1f),verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
                            Text(meal.title,style=if(compact)MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineLarge,maxLines=if(tight)1 else 2,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            if(!tight)Text("${meal.participants.size} 人 · ${if(meal.serveAt.isBlank())statusLabel(meal.status) else displayTime(meal.serveAt)}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        if(!compact)BoxWithConstraints(Modifier.weight(.65f).fillMaxHeight(),contentAlignment=Alignment.Center){Artwork(Art.Cloche,Modifier.size(minOf(maxWidth,maxHeight,144.dp)))}
                    }
                    if(!tight)StageProgress(stage){index->navigate(Detail(listOf("people","menu","shopping","schedule","cooking")[index],meal.id))}
                    val route=listOf("people","menu","shopping","schedule","cooking","history")[stage]
                    ActionButton(listOf("完善人员","选择菜单","查看采购","制定计划","进入做饭空间","查看餐后记录")[stage],{navigate(Detail(route,meal.id))},icon=Glyph.Arrow,large=!compact)
                }
            }
            s.meal?.let{meal->
                if(compact){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        OverviewEntry("本餐人员",Glyph.People,Modifier.weight(1f),"${meal.participants.size} 人",showIcon=!tight){navigate(Detail("people",meal.id))}
                        if(meal.items.isNotEmpty())OverviewEntry("本餐菜单",Glyph.Chef,Modifier.weight(1f),"${meal.items.size} 道",showIcon=!tight){navigate(Detail("manualMenu",meal.id))}
                    }
                }else{
                    EntryRow("本餐人员",Glyph.People,"${meal.participants.size} 人 · 查看档案与调整人员"){navigate(Detail("people",meal.id))}
                    if(meal.items.isNotEmpty())EntryRow("本餐菜单",Glyph.Chef,"${meal.items.size} 道 · 查看或调整菜品"){navigate(Detail("manualMenu",meal.id))}
                }
            }
            if(tight){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    OverviewEntry("菜谱与食材",Glyph.Chef,Modifier.weight(1f),showIcon=false){navigate(Detail("foodLibrary"))}
                    OverviewEntry("人员与厨房",Glyph.People,Modifier.weight(1f),showIcon=false){navigate(Detail("peopleLibrary"))}
                }
            }else if(compact){
                OverviewEntry("菜谱与食材",Glyph.Chef){navigate(Detail("foodLibrary"))}
                OverviewEntry("人员与厨房",Glyph.People){navigate(Detail("peopleLibrary"))}
            }else{
                EntryRow("菜谱与食材",Glyph.Chef){navigate(Detail("foodLibrary"))}
                EntryRow("人员与厨房",Glyph.People){navigate(Detail("peopleLibrary"))}
            }
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                TextButton(onClick={navigate(Detail("meals"))}){Text("全部聚餐")}
                TextButton(onClick={navigate(Detail("create"))}){Text("新建聚餐")}
                TextButton(onClick={navigate(Detail("dualJoin"))}){Text("加入厨房")}
                if(s.meal!=null)TextButton(onClick={navigate(Detail("photos",s.meal.id))}){Text("本餐记录")}
            }
        }
    }
}
/** Short windows and large fonts keep the main action; secondary links remain in a menu. */
@Composable private fun MinimalMealOverview(vm:FoodViewModel,navigate:(Detail)->Unit,settings:()->Unit){
    val s=vm.state
    val meal=s.meal
    var shortcuts by remember{mutableStateOf(false)}
    val stage=meal?.let{stageOf(it,s.schedule)}?:0
    val action=if(meal==null)"新建聚餐"else listOf("完善人员","选择菜单","查看采购","制定计划","进入做饭空间","查看餐后记录")[stage]
    Column(Modifier.fillMaxSize().padding(12.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text("当前聚餐",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if(s.error!=null)IconAction(Glyph.Refresh,"重新连接",vm::refresh)
            Box{
                IconAction(Glyph.Book,"首页快捷入口",{shortcuts=true})
                DropdownMenu(expanded=shortcuts,onDismissRequest={shortcuts=false}){
                    DropdownMenuItem(text={Text("全部聚餐")},onClick={shortcuts=false;navigate(Detail("meals"))})
                    DropdownMenuItem(text={Text("新建聚餐")},onClick={shortcuts=false;navigate(Detail("create"))})
                    DropdownMenuItem(text={Text("加入双人厨房")},onClick={shortcuts=false;navigate(Detail("dualJoin"))})
                    DropdownMenuItem(text={Text("菜谱与食材")},onClick={shortcuts=false;navigate(Detail("foodLibrary"))})
                    DropdownMenuItem(text={Text("人员与厨房")},onClick={shortcuts=false;navigate(Detail("peopleLibrary"))})
                    meal?.let{
                        DropdownMenuItem(text={Text("本餐人员")},onClick={shortcuts=false;navigate(Detail("people",it.id))})
                        if(it.items.isNotEmpty())DropdownMenuItem(text={Text("本餐菜单")},onClick={shortcuts=false;navigate(Detail("manualMenu",it.id))})
                        DropdownMenuItem(text={Text("本餐记录")},onClick={shortcuts=false;navigate(Detail("photos",it.id))})
                    }
                    DropdownMenuItem(text={Text("设置")},onClick={shortcuts=false;settings()})
                }
            }
        }
        SoftSurface(Modifier.fillMaxWidth().weight(1f),padding=8.dp){
            Row(Modifier.fillMaxSize(),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(meal?.title?:"开始准备一餐",style=MaterialTheme.typography.titleLarge,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(s.error?:action,style=if(s.error!=null)MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if(s.loading)CircularProgressIndicator(Modifier.size(32.dp),color=FoodColors.Secondary)
                else IconAction(Glyph.Arrow,action,{
                    if(meal==null)navigate(Detail("create"))
                    else navigate(Detail(listOf("people","menu","shopping","schedule","cooking","history")[stage],meal.id))
                })
            }
        }
    }
}
@Composable private fun OverviewEntry(title:String,icon:Glyph,modifier:Modifier=Modifier,subtitle:String?=null,showIcon:Boolean=true,onClick:()->Unit){
    SoftSurface(modifier.fillMaxWidth().heightIn(min=56.dp).clickable(onClick=onClick,role=Role.Button),radius=20.dp,padding=12.dp,spacing=0.dp){
        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
            if(showIcon)AppIcon(icon,Modifier.size(24.dp))
            Column(Modifier.weight(1f)){
                Text(title,style=MaterialTheme.typography.titleMedium,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                subtitle?.let{Text(it,style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary,maxLines=1)}
            }
            if(showIcon && subtitle==null)AppIcon(Glyph.Next,Modifier.size(20.dp))
        }
    }
}
@Composable fun StageProgress(stage:Int,onClick:(Int)->Unit){
    Box(Modifier.fillMaxWidth()){
        Box(Modifier.fillMaxWidth().padding(horizontal=25.dp).padding(top=16.dp).height(2.dp).background(FoodColors.Line))
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){listOf("人员","菜单","采购","排程","烹饪").forEachIndexed{i,label->
            Column(Modifier.weight(1f).heightIn(min=64.dp).semantics{contentDescription="$label，${if(i<stage)"已完成"else if(i==stage)"当前阶段"else"尚未完成"}"},horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(7.dp)){
                Box(Modifier.size(34.dp).clip(CircleShape).background(if(i<stage)FoodColors.Secondary else FoodColors.Surface).border(if(i==stage)3.dp else 1.dp,if(i<=stage)FoodColors.Secondary else FoodColors.Line,CircleShape).padding(6.dp),contentAlignment=Alignment.Center){if(i<stage)AppIcon(Glyph.Check,Modifier.size(18.dp),Color.White)else if(i==stage)Box(Modifier.size(18.dp).background(FoodColors.Muted,CircleShape))}
                Text(label,style=MaterialTheme.typography.labelMedium,color=if(i==stage)FoodColors.Ink else FoodColors.Secondary)
            }
        }}
    }
}
@Composable fun MealList(vm:FoodViewModel,select:(Long)->Unit,create:()->Unit,history:()->Unit){PageColumn{
    ActionButton("新建聚餐",create,icon=Glyph.Plus)
    vm.state.error?.let{Notice(it,vm::refresh)}
    if(vm.state.loading)BusyState()
    if(vm.state.meals.isEmpty()&&!vm.state.loading)Text("还没有聚餐记录")
    vm.state.meals.forEach{meal->EntryRow(meal.title,Glyph.Home,"${displayTime(meal.serveAt)} · ${statusLabel(meal.status)}"){select(meal.id)}}
    ActionButton("查看餐后历史",history,primary=false,icon=Glyph.Book)
}}
@Composable fun MealPeople(vm:FoodViewModel,navigate:(String)->Unit){val meal=vm.state.meal;PageColumn{
    if(meal==null){Notice("请先选择一餐");return@PageColumn}
    Text(meal.title,style=MaterialTheme.typography.headlineLarge)
    var style by remember(meal.id){mutableStateOf("清爽家常")}
    LaunchedEffect(meal.id,meal.version){try{style=LocalApi.objectRequest("GET","/meals/${meal.id}/menu-sessions/latest").optJSONObject("answers")?.str("style")?.ifBlank{null}?:"清爽家常"}catch(e:kotlinx.coroutines.CancellationException){throw e}catch(_:Exception){}}
    MealGuestControls(vm,meal.occasion,style,onEditPeople={navigate("editPeople")},showTable=true)
    Text("本餐快照中的过敏与禁食自动检查，不喜欢独立作为软偏好提醒。",color=FoodColors.Secondary)
    MealRestrictionNotices(meal)
    ActionButton("继续选择菜单",{navigate("menu")})
    ActionButton("编辑本餐基本安排",{navigate("editMeal")},primary=false,enabled=meal.canEditArrangement())
    if(!meal.canEditArrangement())Text(meal.capabilities?.editArrangementReason?.ifBlank{null}?:"本餐已开始执行，人员快照保留。可新建一餐使用新的安排。",color=FoodColors.Secondary)
    vm.state.error?.let{Notice(it,vm::refresh)}
}}
