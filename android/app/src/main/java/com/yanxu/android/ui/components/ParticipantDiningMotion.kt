package com.yanxu.android.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.*
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

internal data class DiningPersonPayload(val key:String,val json:String)
internal class ParticipantSeatMotion(pose:ParticipantSeatPose,payload:DiningPersonPayload,visible:Boolean){
    val key=pose.key
    var payload by mutableStateOf(payload)
    var width by mutableFloatStateOf(pose.width)
    var height by mutableFloatStateOf(pose.height)
    var active by mutableStateOf(true)
    var targetTable by mutableIntStateOf(pose.tableIndex)
    var awaitingSeat by mutableStateOf(!visible)
    val x=Animatable(pose.x);val y=Animatable(pose.y)
    val presence=Animatable(if(visible)1f else 0f)
    val entryProgress=Animatable(if(visible)1f else 0f)
    val entryScale:Float get()=participantSeatEntryScale(entryProgress.value)
}

internal class ParticipantDiningMotion(layout:ParticipantDiningLayout,payloads:List<DiningPersonPayload>){
    val nodes=mutableStateListOf<ParticipantSeatMotion>().apply{
        addAll(layout.seats.map{p->ParticipantSeatMotion(p,payloads.first{it.key==p.key},true)})
    }
    var tables by mutableStateOf(layout.tables)
    val height=Animatable(layout.height)
    suspend fun moveTo(layout:ParticipantDiningLayout,payloads:List<DiningPersonPayload>,reduced:Boolean)=coroutineScope{
        tables=layout.tables
        val identities=payloads.map{it.key}.toSet()
        val needsSeatClearance=nodes.any{node->
            val target=layout.seats.firstOrNull{it.key==node.key}
            if(target==null)node.presence.value>0f
            else abs(node.x.value-target.x)>.01f||abs(node.y.value-target.y)>.01f
        }
        val movement=tween<Float>(260,easing=FastOutSlowInEasing)
        launch{if(reduced)height.snapTo(layout.height)else height.animateTo(layout.height,movement)}
        layout.seats.forEach{pose->
            val payload=payloads.first{it.key==pose.key}
            val node=nodes.firstOrNull{it.key==pose.key}?:run{
                val table=layout.tables.first{it.index==pose.tableIndex}
                val offset=participantSeatEntryOffset(pose,table,table.x*2f,layout.height)
                val initial=if(reduced)pose else pose.copy(x=pose.x+offset.x,y=pose.y+offset.y)
                ParticipantSeatMotion(initial,payload,reduced).also{nodes.add(it)}
            }
            node.active=true;node.payload=payload;node.width=pose.width;node.height=pose.height;node.targetTable=pose.tableIndex
            launch {
                if(reduced){
                    node.awaitingSeat=false
                    node.x.snapTo(pose.x);node.y.snapTo(pose.y)
                    node.presence.snapTo(1f);node.entryProgress.snapTo(1f)
                }else{
                    if(node.awaitingSeat){
                        // Existing people get the full 260ms to vacate this location first.
                        // Keep the entire new seat invisible, including its chair and name.
                        node.presence.snapTo(0f);node.entryProgress.snapTo(0f)
                        val table=layout.tables.first{it.index==pose.tableIndex}
                        val offset=participantSeatEntryOffset(pose,table,table.x*2f,layout.height)
                        node.x.snapTo(pose.x+offset.x);node.y.snapTo(pose.y+offset.y)
                        // A frame-clock gate stays in sync with seat movement and UI test clocks.
                        // Cancellation keeps awaitingSeat true, so a new layout waits afresh.
                        if(needsSeatClearance)Animatable(0f).animateTo(1f,tween(260,easing=LinearEasing))
                        node.awaitingSeat=false
                    }
                    // Once entrance has begun, quick edits resume it without replaying the gate.
                    val entering=node.entryProgress.value<1f
                    val remaining=participantSeatEntryRemainingMillis(node.entryProgress.value)
                    val seatMovement=if(entering)tween<Float>(remaining,easing=FastOutSlowInEasing)else movement
                    coroutineScope{
                        launch{node.x.animateTo(pose.x,seatMovement)}
                        launch{node.y.animateTo(pose.y,seatMovement)}
                        launch{node.presence.animateTo(1f,tween(160))}
                        launch{if(entering)node.entryProgress.animateTo(1f,tween(remaining,easing=LinearEasing))}
                    }
                }
            }
        }
        nodes.filter{it.key !in identities}.forEach{node->
            node.active=false
            launch{if(reduced)node.presence.snapTo(0f)else node.presence.animateTo(0f,tween(140));if(!node.active)nodes.remove(node)}
        }
    }
}
