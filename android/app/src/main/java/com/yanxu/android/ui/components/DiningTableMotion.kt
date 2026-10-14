package com.yanxu.android.ui.components

import androidx.compose.animation.core.*
import androidx.compose.runtime.*
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.*

internal data class DiningTablePose(val id:Int,val x:Float,val y:Float,val diameter:Float)
internal data class DiningSeatPose(val id:Int,val table:DiningTablePose,val angle:Float)
internal data class DiningLayout(val tables:List<DiningTablePose>,val seats:List<DiningSeatPose>,val height:Float)

/** Geometry is in dp so the same identities can move between table layouts. */
internal fun diningLayout(count:Int,width:Float):DiningLayout{
    val groups=diningSeatGroups(count)
    val rowHeight=if(groups.size==1)228f else 154f
    var seatId=0
    val tables=mutableListOf<DiningTablePose>()
    val seats=mutableListOf<DiningSeatPose>()
    groups.chunked(2).forEachIndexed{rowIndex,row->
        row.forEachIndexed{column,n->
            val cell=width/row.size
            val table=DiningTablePose(tables.size,cell*(column+.5f),rowIndex*rowHeight+rowHeight*.48f,min(cell,rowHeight)*.92f)
            tables+=table
            repeat(n){i->seats+=DiningSeatPose(seatId++,table,-90f+360f*i/n)}
        }
    }
    return DiningLayout(tables,seats,rowHeight*ceil(groups.size/2f))
}
internal fun nearestDiningAngle(current:Float,target:Float):Float=current+(((target-current+180f)%360f+360f)%360f)-180f

internal class DiningSeatMotion(p:DiningSeatPose,shown:Boolean=true){
    val id=p.id
    var active=shown
    val x=Animatable(p.table.x);val y=Animatable(p.table.y);val diameter=Animatable(p.table.diameter)
    val angle=Animatable(p.angle);val presence=Animatable(if(shown)1f else 0f);val radius=Animatable(if(shown)1f else 1.07f)
}
internal class DiningTableMotion(p:DiningTablePose,shown:Boolean=true){
    val id=p.id
    var active=shown
    val x=Animatable(p.x);val y=Animatable(p.y);val diameter=Animatable(p.diameter);val presence=Animatable(if(shown)1f else 0f)
}
internal class DiningMotionState(layout:DiningLayout){
    val seats=mutableStateListOf<DiningSeatMotion>().apply{addAll(layout.seats.map{DiningSeatMotion(it)})}
    val tables=mutableStateListOf<DiningTableMotion>().apply{addAll(layout.tables.map{DiningTableMotion(it)})}
    val height=Animatable(layout.height)
    suspend fun moveTo(layout:DiningLayout,reduced:Boolean)=coroutineScope{
        val movement=tween<Float>(520,easing=FastOutSlowInEasing)
        launch{if(reduced)height.snapTo(layout.height)else height.animateTo(layout.height,movement)}
        val tableIds=layout.tables.map{it.id}.toSet()
        layout.tables.forEach{p->
            val table=tables.firstOrNull{it.id==p.id}?:DiningTableMotion(p,false).also{tables.add(it)}
            table.active=true
            launch{if(reduced)table.x.snapTo(p.x)else table.x.animateTo(p.x,movement)}
            launch{if(reduced)table.y.snapTo(p.y)else table.y.animateTo(p.y,movement)}
            launch{if(reduced)table.diameter.snapTo(p.diameter)else table.diameter.animateTo(p.diameter,movement)}
            launch{if(reduced)table.presence.snapTo(1f)else table.presence.animateTo(1f,tween(380))}
        }
        tables.filter{it.id !in tableIds}.forEach{table->
            table.active=false
            launch{if(reduced)table.presence.snapTo(0f)else table.presence.animateTo(0f,tween(220));if(!table.active)tables.remove(table)}
        }
        val seatIds=layout.seats.map{it.id}.toSet()
        val removing=seats.any{it.id !in seatIds}
        layout.seats.forEach{p->
            val seat=seats.firstOrNull{it.id==p.id}?:DiningSeatMotion(p,false).also{seats.add(it)}
            val entering=!seat.active
            seat.active=true
            launch{if(reduced)seat.x.snapTo(p.table.x)else seat.x.animateTo(p.table.x,movement)}
            launch{if(reduced)seat.y.snapTo(p.table.y)else seat.y.animateTo(p.table.y,movement)}
            launch{if(reduced)seat.diameter.snapTo(p.table.diameter)else seat.diameter.animateTo(p.table.diameter,movement)}
            launch{
                if(reduced)seat.angle.snapTo(p.angle)
                else seat.angle.animateTo(nearestDiningAngle(seat.angle.value,p.angle),tween(520,delayMillis=if(removing)80 else 0,easing=FastOutSlowInEasing))
            }
            launch{
                if(reduced)seat.presence.snapTo(1f)
                else seat.presence.animateTo(1f,tween(320,delayMillis=if(entering)190 else 0,easing=FastOutSlowInEasing))
            }
            launch{
                if(reduced)seat.radius.snapTo(1f)
                else{
                    val start=seat.radius.value
                    seat.radius.animateTo(1f,if(entering)keyframes{
                        durationMillis=600
                        start at 0;start at 190
                        .995f at 490 using FastOutSlowInEasing
                        1f at 600
                    }else tween(320,easing=FastOutSlowInEasing))
                }
            }
        }
        seats.filter{it.id !in seatIds}.forEach{seat->
            seat.active=false
            launch{if(reduced)seat.radius.snapTo(1.07f)else seat.radius.animateTo(1.07f,tween(200))}
            launch{if(reduced)seat.presence.snapTo(0f)else seat.presence.animateTo(0f,tween(200));if(!seat.active)seats.remove(seat)}
        }
    }
}
@Composable internal fun rememberDiningMotion(count:Int,width:Float,reduced:Boolean):DiningMotionState{
    val layout=remember(count,width){diningLayout(count,width)}
    val motion=remember{DiningMotionState(layout)}
    // Cancellation keeps the current positions; fast successive changes retarget smoothly.
    LaunchedEffect(count,width,reduced){motion.moveTo(layout,reduced)}
    return motion
}
