package com.yanxu.android.ui.components

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yanxu.android.data.*
import com.yanxu.android.theme.FoodColors
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.LocalReduceMotion
import org.json.JSONObject
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlin.math.*

fun diningParticipantKey(person:JSONObject):String=person.str("participantKey").ifBlank{person.str("uiDraftKey")}
val DiningPersonAvatar=SemanticsPropertyKey<String>("DiningPersonAvatar")
val DiningPersonPresence=SemanticsPropertyKey<Float>("DiningPersonPresence")
val DiningPersonEntryProgress=SemanticsPropertyKey<Float>("DiningPersonEntryProgress")
val DiningPersonEntryScale=SemanticsPropertyKey<Float>("DiningPersonEntryScale")
val DiningPersonX=SemanticsPropertyKey<Float>("DiningPersonX")
val DiningPersonY=SemanticsPropertyKey<Float>("DiningPersonY")
val DiningSelectedPersonKey=SemanticsPropertyKey<String>("DiningSelectedPersonKey")

@Composable private fun diningMotionReduced():Boolean{
    val resolver=LocalContext.current.contentResolver
    fun read()=runCatching{Settings.Global.getFloat(resolver,Settings.Global.ANIMATOR_DURATION_SCALE,1f)==0f}.getOrDefault(false)
    var systemReduced by remember{mutableStateOf(read())}
    DisposableEffect(resolver){
        val observer=object:ContentObserver(Handler(Looper.getMainLooper())){override fun onChange(selfChange:Boolean){systemReduced=read()}}
        resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),false,observer)
        onDispose{resolver.unregisterContentObserver(observer)}
    }
    return LocalReduceMotion.current||systemReduced
}

/** Real participants only. The flat key scope survives balancing and moves between tables. */
@Composable fun ParticipantDiningTables(people:List<JSONObject>,onPerson:(String)->Unit,onAdd:(()->Unit)?=null,onRemovePerson:((String)->Unit)?=null,modifier:Modifier=Modifier,occasion:String="家庭聚餐",style:String="清爽家常",simple:Boolean=false,dishes:List<MenuItem> = emptyList()){
    PrepareDiningFurniture()
    val payloads=remember(people){people.map{DiningPersonPayload(diningParticipantKey(it),it.toString())}}
    if(!validDiningKeys(payloads.map{it.key})){
        Notice("人员编号缺失或重复，请重新读取后再调整座位。")
        return
    }
    val reduced=diningMotionReduced()
    val density=LocalDensity.current
    var selectedKey by rememberSaveable{mutableStateOf<String?>(null)}
    val pageReveal=LocalPageScrollReveal.current
    val detailRequester=remember{BringIntoViewRequester()}
    var detailCoordinates by remember{mutableStateOf<LayoutCoordinates?>(null)}
    var revealRequest by remember{mutableIntStateOf(0)}
    LaunchedEffect(revealRequest){
        if(revealRequest>0){
            snapshotFlow{detailCoordinates?.takeIf{it.isAttached}}.filterNotNull().first()
            withFrameNanos{} // Wait for the newly selected card to be measured.
            val coordinates=detailCoordinates
            if(coordinates!=null&&coordinates.isAttached&&pageReveal!=null)pageReveal.reveal(coordinates,reduced)
            else if(!reduced)detailRequester.bringIntoView()
        }
    }
    val selectedPerson=people.firstOrNull{diningParticipantKey(it)==selectedKey}
    LaunchedEffect(payloads){if(selectedKey!=null&&selectedPerson==null)selectedKey=null}
    Column(modifier.fillMaxWidth().then(if(simple) Modifier else Modifier.background(Color(0xFFFFF8E7)).padding(12.dp)),verticalArrangement=Arrangement.spacedBy(8.dp)){
        if (!simple) Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Column(Modifier.weight(1f)){
                Text("家常圆桌",style=MaterialTheme.typography.titleMedium,color=Color(0xFF493B2D))
                val groups=participantDiningGroups(people.size)
                Text("${people.size} 位 · ${groups.size} 桌 · 每桌最多8位",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
            }
            if(onAdd!=null)TextButton(onClick=onAdd){Text("添加人员")}
        }
        if (simple && people.size > 8) {
            Text("已分 ${participantDiningGroups(people.size).size} 桌", style = MaterialTheme.typography.labelMedium, color = FarmColors.Quiet)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()){
            if(maxWidth<200.dp){Notice("请扩大显示区域后查看人员座位；人员资料仍保留。");return@BoxWithConstraints}
            val layout=remember(payloads,maxWidth,density.fontScale){participantDiningLayout(payloads.map{it.key},maxWidth.value,density.fontScale)}
            val motion=remember{ParticipantDiningMotion(layout,payloads)}
            LaunchedEffect(layout,payloads,reduced){motion.moveTo(layout,payloads,reduced)}
            Box(Modifier.fillMaxWidth().height(motion.height.value.dp).testTag("participant-dining-scene").semantics{contentDescription="真实人员俯视圆桌，共${people.size}位；${if(reduced)"减少动态效果"else"短过渡"}"}){
                Canvas(Modifier.matchParentSize()){
                    motion.tables.forEach{table->
                        val center=Offset(table.x.dp.toPx(),table.y.dp.toPx());val radius=table.diameter.dp.toPx()/2f
                        drawPixelDiningTable(center,radius,if(dishes.isEmpty()) table.people else 0)
                    }
                }
                motion.tables.forEach{table->key("table-label-${table.index}"){
                    val artworkSize = table.diameter.dp * .68f
                    Box(Modifier.offset{IntOffset(
                        with(density){(table.x.dp-artworkSize/2).roundToPx()},
                        with(density){(table.y.dp-artworkSize/2).roundToPx()}
                    )}.size(artworkSize).semantics{contentDescription="第${table.index+1}桌，${table.people}位"},
                        contentAlignment = Alignment.Center
                    ) {
                        if (dishes.isNotEmpty()) TableDishes(dishes, artworkSize)
                    }
                }}
                // Never nest these nodes inside table subtrees: UUID owns the remembered image.
                motion.nodes.forEach{node->key(node.key){
                    val person=remember(node.payload.json){JSONObject(node.payload.json)}
                    val name=person.str("displayName").ifBlank{"待填写称呼"}
                    val allergy=person.personTextValues("allergies");val dietary=person.personTextValues("dietaryRestrictions");val disliked=person.dislikedNameValues()
                    val description="$name；过敏：${restrictionSummary(allergy)}；明确禁食：${restrictionSummary(dietary)}；不喜欢：${disliked.joinToString("、").ifBlank{"未填写"}}"
                    Box(Modifier.offset{IntOffset(with(density){(node.x.value-node.width/2f).dp.roundToPx()},with(density){(node.y.value-node.height/2f).dp.roundToPx()})}
                        .width(node.width.dp).height(node.height.dp)
                        .graphicsLayer{alpha=node.presence.value;scaleX=node.entryScale;scaleY=scaleX;rotationZ=0f}
                        .testTag("dining-person-${node.key}")
                        .semantics(mergeDescendants=true){contentDescription=description;selected=node.key==selectedKey;stateDescription="第${node.targetTable+1}桌；${if(node.active)"在座"else"移除中"}";this[DiningPersonAvatar]=personAvatarKey(person.str("ageGroup"),person.str("gender"),person.str("avatarMode"),person.str("avatarKey"));this[DiningPersonPresence]=node.presence.value;this[DiningPersonEntryProgress]=node.entryProgress.value;this[DiningPersonEntryScale]=node.entryScale;this[DiningPersonX]=node.x.value;this[DiningPersonY]=node.y.value;if(onRemovePerson!=null&&node.active)customActions=listOf(CustomAccessibilityAction("移除$name"){onRemovePerson(node.key);true})}
                        .clickable(enabled=node.active,role=Role.Button){
                            if (simple) onPerson(node.key) else { selectedKey=node.key;revealRequest++ }
                        }){
                        // Furniture, existing portrait and nameplate share this one animated seat layer.
                        Canvas(Modifier.matchParentSize()){
                            drawPixelDiningChair(Offset(size.width/2f,48.dp.toPx()),54.dp.toPx())
                            if(node.key==selectedKey){
                                val u=2.dp.toPx();val x=size.width/2f
                                drawRect(Color(0xFF705029),Offset(x-3*u,0f),androidx.compose.ui.geometry.Size(6*u,u))
                                drawRect(Color(0xFFE1A23B),Offset(x-2*u,u),androidx.compose.ui.geometry.Size(4*u,u))
                                drawRect(Color(0xFFE1A23B),Offset(x-u,2*u),androidx.compose.ui.geometry.Size(2*u,u))
                            }
                        }
                        PixelAsset(personAvatarKey(person.str("ageGroup"),person.str("gender"),person.str("avatarMode"),person.str("avatarKey")),"${name}头像",Modifier.align(Alignment.TopCenter).offset(y=(-4).dp).requiredSize(72.dp))
                        val plaqueWidth=(name.length*16f*density.fontScale+16f).coerceIn(42f,node.width)
                        Text(name,Modifier.align(Alignment.TopCenter).offset(y=56.dp).width(plaqueWidth.dp)
                            .drawBehind{drawPixelDiningNameplate(node.key==selectedKey)}.padding(horizontal=6.dp,vertical=5.dp),
                            style=MaterialTheme.typography.labelMedium.copy(fontSize=16.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold),color=Color(0xFF493524),textAlign=TextAlign.Center,maxLines=2,overflow=TextOverflow.Ellipsis)
                        DiningRestrictionBadges(person,Modifier.align(Alignment.TopEnd).offset(x=10.dp,y=34.dp),maxVisible=1)
                    }
                }}
            }
        }
        if(!simple && people.isEmpty())Text("还没有用餐人员，添加真实人员后显示头像与限制。",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
        if(!simple && people.isNotEmpty())Text("点击头像，查看饮食信息",style=MaterialTheme.typography.bodySmall,color=FoodColors.Secondary)
        if(!simple) selectedPerson?.let{person->
            Column(Modifier.fillMaxWidth().background(Color(0xFFF0E3C3)).padding(2.dp).background(Color(0xFFFFF9E8)).padding(12.dp)
                .bringIntoViewRequester(detailRequester).onGloballyPositioned{detailCoordinates=it}
                .testTag("dining-selected-person").semantics{this[DiningSelectedPersonKey]=diningParticipantKey(person)},verticalArrangement=Arrangement.spacedBy(6.dp)){
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    PersonAvatar(person,56)
                    Text(person.str("displayName").ifBlank{"待填写称呼"},style=MaterialTheme.typography.titleMedium,color=Color(0xFF493B2D),modifier=Modifier.weight(1f))
                }
                Text("过敏：${restrictionSummary(person.personTextValues("allergies"))}",style=MaterialTheme.typography.bodyMedium)
                Text("禁食：${restrictionSummary(person.personTextValues("dietaryRestrictions"))}",style=MaterialTheme.typography.bodyMedium)
                Text("不喜欢：${person.dislikedNames()}",style=MaterialTheme.typography.bodyMedium,color=FoodColors.Secondary)
                TextButton(onClick={onPerson(diningParticipantKey(person))},modifier=Modifier.align(Alignment.End).testTag("dining-selected-details")){Text("查看详情")}
            }
        }
    }
}

@Composable
private fun TableDishes(dishes: List<MenuItem>, available: androidx.compose.ui.unit.Dp) {
    val columns = when (dishes.size) {
        1 -> 1
        in 2..6 -> 2
        else -> 3
    }
    val rows = dishes.chunked(columns)
    val tile = available / maxOf(rows.size, columns).coerceAtLeast(2)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.Center) {
                row.forEach { dish ->
                    key(dish.menuItemId ?: dish.recipeId) {
                        FarmDishArt(dish.assetKey, dish.name, Modifier.size(tile))
                    }
                }
            }
        }
    }
}
