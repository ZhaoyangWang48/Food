package com.yanxu.android.ui.components

import java.util.UUID
import kotlin.math.*

internal data class ParticipantTablePose(val index:Int,val x:Float,val y:Float,val diameter:Float,val people:Int)
internal data class ParticipantSeatPose(val key:String,val tableIndex:Int,val x:Float,val y:Float,val width:Float,val height:Float)
internal data class ParticipantDiningLayout(val tables:List<ParticipantTablePose>,val seats:List<ParticipantSeatPose>,val height:Float)

fun participantDiningGroups(count:Int):List<Int>{
    require(count>=0)
    if(count==0)return listOf(0)
    val tables=(count+7)/8
    return List(tables){count/tables+if(it<count%tables)1 else 0}
}

internal fun validDiningKeys(keys:List<String>):Boolean=keys.distinct().size==keys.size&&keys.all{
    it.length==36&&runCatching{UUID.fromString(it).toString().equals(it,true)}.getOrDefault(false)
}

/** Independent of Compose/JSON: all positions are keyed by identity, never a seat index. */
internal fun participantDiningLayout(keys:List<String>,width:Float,fontScale:Float=1f):ParticipantDiningLayout{
    require(validDiningKeys(keys)){"人员编号缺失或重复，请重新核对"}
    require(width.isFinite()&&width>=200f)
    require(fontScale.isFinite()&&fontScale>0f)
    val cardWidth=(width/4f-5f).coerceIn(46f,82f)
    val cardHeight=60f+44f*fontScale+10f
    val rx=(width-cardWidth)/2f-2f
    // Portrait shoulders deliberately meet the rim. Only people must not overlap;
    // keeping every portrait outside the tabletop produced a tiny isolated table.
    val radius=width*.375f
    val tables=mutableListOf<ParticipantTablePose>()
    val seats=mutableListOf<ParticipantSeatPose>()
    var cursor=0;var top=0f
    participantDiningGroups(keys.size).forEachIndexed{tableIndex,count->
        val angles=if(count==2)listOf(PI,0.0)else List(count){-PI/2+2*PI*it/count}
        var ry=radius+12f
        fun points()=angles.map{rx*cos(it).toFloat() to ry*sin(it).toFloat()}
        fun collides(points:List<Pair<Float,Float>>):Boolean{
            return points.indices.any{i->(i+1 until points.size).any{j->abs(points[i].first-points[j].first)<cardWidth+6f&&abs(points[i].second-points[j].second)<cardHeight+6f}}
        }
        var points=points()
        var attempts=0
        while(collides(points)&&attempts++<200){ry+=8f;points=points()}
        require(!collides(points)){"当前字体和宽度无法安全展示人员"}
        val minY=min(-radius,points.minOfOrNull{it.second-cardHeight/2f}?:-radius)
        val maxY=max(radius,points.maxOfOrNull{it.second+cardHeight/2f}?:radius)
        val centerY=top+16f-minY
        tables+=ParticipantTablePose(tableIndex,width/2f,centerY,radius*2f,count)
        points.forEach{(x,y)->seats+=ParticipantSeatPose(keys[cursor++],tableIndex,width/2f+x,centerY+y,cardWidth,cardHeight)}
        top+=maxY-minY+32f+if(tableIndex<participantDiningGroups(keys.size).lastIndex)20f else 0f
    }
    return ParticipantDiningLayout(tables,seats,top)
}

internal data class ParticipantIdentityChange(val retained:List<String>,val entering:List<String>,val leaving:List<String>)
internal fun participantIdentityChange(before:List<String>,after:List<String>)=ParticipantIdentityChange(
    after.filter{it in before},after.filter{it !in before},before.filter{it !in after})
