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
    Box(Modifier.fillMaxSize()){
        Decoration(Modifier.align(Alignment.TopStart))
        PageColumn {
            Row(Modifier.fillMaxWidth().padding(top=8.dp,bottom=4.dp),verticalAlignment=Alignment.CenterVertically){Spacer(Modifier.size(48.dp));Text("当前聚餐",Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center);IconAction(Glyph.Settings,"设置",settings)}
            if(s.error!=null)Notice(s.error,vm::refresh)
            if(s.loading&&s.meal==null)BusyState()
            else if(s.meal==null){
                SoftSurface(Modifier.fillMaxWidth()){
                    Artwork(Art.Cloche,Modifier.size(152.dp).align(Alignment.CenterHorizontally))
                    Text(if(s.meals.any{it.status !in listOf("COMPLETED","CANCELLED")})"选择正在准备的一餐" else "开始准备一餐",style=MaterialTheme.typography.headlineLarge)
                    ActionButton(if(s.meals.any{it.status !in listOf("COMPLETED","CANCELLED")})"选择聚餐" else "新建聚餐",{navigate(Detail(if(s.meals.any{it.status !in listOf("COMPLETED","CANCELLED")})"meals" else "create"))},icon=Glyph.Arrow)
                }
            } else {
                val meal=s.meal;val stage=stageOf(meal,s.schedule)
                SoftSurface(Modifier.fillMaxWidth(),padding=20.dp){
                    BoxWithConstraints(Modifier.fillMaxWidth()){
                        val artSize=if(maxWidth<300.dp)112.dp else 144.dp
                        val stacked=LocalDensity.current.fontScale>1.3f
                        Row(Modifier.heightIn(min=160.dp),verticalAlignment=Alignment.CenterVertically){
                            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(10.dp)){
                                Text(meal.title,style=MaterialTheme.typography.headlineLarge)
                                Text("${meal.participants.size} 人 · ${if(meal.serveAt.isBlank())statusLabel(meal.status) else displayTime(meal.serveAt)}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                            }
                            if(!stacked)Artwork(Art.Cloche,Modifier.size(artSize))
                        }
                    }
                    StageProgress(stage){index->navigate(Detail(listOf("people","menu","shopping","schedule","cooking")[index],meal.id))}
                    Spacer(Modifier.height(8.dp))
                    val route=listOf("people","menu","shopping","schedule","cooking","photos")[stage]
                    ActionButton(listOf("完善人员","选择菜单","查看采购","制定计划","进入做饭空间","查看餐后记录")[stage],{navigate(Detail(route,meal.id))},icon=Glyph.Arrow,large=true)
                }
            }
            s.meal?.let{meal->
                EntryRow("本餐人员",Glyph.People,"${meal.participants.size} 人 · 查看档案与调整人员"){navigate(Detail("people",meal.id))}
                if(meal.items.isNotEmpty())EntryRow("本餐菜单",Glyph.Chef,"${meal.items.size} 道 · 查看或调整菜品"){navigate(Detail("manualMenu",meal.id))}
            }
            EntryRow("菜谱与食材",Glyph.Chef){navigate(Detail("foodLibrary"))}
            EntryRow("人员与厨房",Glyph.People){navigate(Detail("peopleLibrary"))}
            val secondaryActions:@Composable ()->Unit={
                TextButton(onClick={navigate(Detail("meals"))}){Text("全部聚餐")}
                TextButton(onClick={navigate(Detail("create"))}){Text("新建聚餐")}
                if(s.meal!=null)TextButton(onClick={navigate(Detail("photos",s.meal.id))}){Text("本餐记录")}
            }
            if(LocalDensity.current.fontScale>1.3f)Column(Modifier.fillMaxWidth(),content= {secondaryActions()})
            else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){secondaryActions()}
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
    MealGuestControls(vm,meal.occasion,style,onChanged={vm.refresh()})
    Text("档案中的过敏与禁食自动检查，人员变化后会重新核对菜单。",color=FoodColors.Secondary)
    meal.menuConflicts.forEach{Notice("${it.participantName} · ${it.restriction}：${it.recipeName}含${it.matchedIngredient}，请替换这道菜。")}
    meal.unresolvedRestrictions.forEach{Notice("需要核对：$it")}
    ActionButton("继续选择菜单",{navigate("menu")})
    ActionButton("编辑本餐安排与人员",{navigate("editMeal")},primary=false,enabled=meal.canEditArrangement())
    if(!meal.canEditArrangement())Text(meal.capabilities?.editArrangementReason?.ifBlank{null}?:"本餐已开始执行，人员快照保留。可新建一餐使用新的安排。",color=FoodColors.Secondary)
    vm.state.error?.let{Notice(it,vm::refresh)}
}}
