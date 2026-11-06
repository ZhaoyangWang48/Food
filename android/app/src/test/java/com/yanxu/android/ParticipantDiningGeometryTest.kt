package com.yanxu.android

import com.yanxu.android.ui.components.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import androidx.compose.runtime.MonotonicFrameClock
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

class ParticipantDiningGeometryTest {
    private fun keys(count:Int)=List(count){UUID(0,it.toLong()+1).toString()}
    @Test fun supportedCountsBalanceAtMostEightAndPreserveInputOrder(){
        val expected=mapOf(0 to listOf(0),1 to listOf(1),2 to listOf(2),8 to listOf(8),9 to listOf(5,4),16 to listOf(8,8))
        expected.forEach{(count,groups)->
            assertEquals(groups,participantDiningGroups(count))
            val p=participantDiningLayout(keys(count),320f)
            assertEquals(keys(count),p.seats.map{it.key})
            assertEquals(groups,p.tables.map{it.people})
        }
    }
    @Test fun narrowScreensAndLargeOrSmallFontsDoNotOverlapOrEscape(){
        for(width in listOf(240f,280f,320f,400f))for(scale in listOf(.85f,1f,1.6f))for(count in listOf(0,1,2,8,9,16)){
            val p=participantDiningLayout(keys(count),width,scale)
            assertTrue(p.seats.all{it.x-it.width/2>=0&&it.x+it.width/2<=width&&it.y-it.height/2>=0&&it.y+it.height/2<=p.height})
            p.seats.forEachIndexed{i,a->p.seats.drop(i+1).forEach{b->assertTrue("$width/$scale/$count: ${a.key},${b.key}",abs(a.x-b.x)>=((a.width+b.width)/2) || abs(a.y-b.y)>=((a.height+b.height)/2))}}
        }
    }
    @Test fun deletingTheMiddleOnlyRemovesItsIdentityAndRestoreReusesAllOthers(){
        val before=keys(9);val after=before.filterIndexed{i,_->i!=4}
        val diff=participantIdentityChange(before,after)
        assertEquals(after,diff.retained);assertEquals(listOf(before[4]),diff.leaving);assertTrue(diff.entering.isEmpty())
        assertEquals(before,participantDiningLayout(before,320f).seats.map{it.key})
        assertEquals(listOf(before[4]),participantIdentityChange(after,before).entering)
    }
    @Test fun crossingEightToNineMovesExistingIdentitiesAcrossTables(){
        val before=participantDiningLayout(keys(8),320f)
        val after=participantDiningLayout(keys(9),320f)
        assertEquals(keys(8),participantIdentityChange(keys(8),keys(9)).retained)
        assertEquals(listOf(keys(9).last()),participantIdentityChange(keys(8),keys(9)).entering)
        assertTrue(before.seats.filter{old->after.seats.first{it.key==old.key}.tableIndex!=old.tableIndex}.isNotEmpty())
    }
    @Test fun reducedMotionSnapsWithoutRequestingAnyAnimationFrame()=runTest{
        val first=participantDiningLayout(keys(8),320f)
        val payloads=keys(8).map{DiningPersonPayload(it,"{}")}
        val motion=ParticipantDiningMotion(first,payloads)
        val retained=motion.nodes.associateBy{it.key}
        val after=participantDiningLayout(keys(9),280f,1.6f)
        val noFrame=object:MonotonicFrameClock{override suspend fun <R> withFrameNanos(onFrame:(Long)->R):R=error("Reduced motion requested a frame")}
        withContext(noFrame){motion.moveTo(after,keys(9).map{DiningPersonPayload(it,"{}")},true)}
        after.seats.forEach{pose->val node=motion.nodes.first{it.key==pose.key};assertEquals(pose.x,node.x.value,0f);assertEquals(pose.y,node.y.value,0f);assertEquals(1f,node.presence.value,0f);retained[pose.key]?.let{assertSame(it,node)}}
        withContext(noFrame){motion.moveTo(first,payloads,true)}
        assertEquals(keys(8).toSet(),motion.nodes.map{it.key}.toSet())
    }
    @Test(expected=IllegalArgumentException::class) fun duplicateKeysCannotBecomeAnonymousSeats(){participantDiningLayout(listOf(keys(1).first(),keys(1).first()),320f)}
    @Test(expected=IllegalArgumentException::class) fun absentKeysCannotUseArrayPositions(){participantDiningLayout(listOf(""),320f)}
}
