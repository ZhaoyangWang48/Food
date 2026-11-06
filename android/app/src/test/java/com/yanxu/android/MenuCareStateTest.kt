package com.yanxu.android

import com.yanxu.android.data.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class MenuCareStateTest {
    private fun preview(version:Long=4,mealVersion:Long=2)=CarePreview(9,3,version,2,mealVersion,false,"FEATURED",emptyList(),emptyList(),emptyList(),emptyList(),false,emptyList(),emptyList())
    private fun issue(id:Long?,person:String,status:String="CONFLICT",severity:String="HARD",category:String="ALLERGY")=CareIssue(id,person,"同名客人",category,category,severity,status,"花生","花生")
    @Test fun delayedResponseCannotReplaceNewDraftOrDifferentQuery(){
        assertFalse(careResponseAccepted(preview(3),9,4,2,12,12))
        assertFalse(careResponseAccepted(preview(),10,4,2,12,12))
        assertFalse(careResponseAccepted(preview(),9,4,2,12,13))
        assertFalse(careResponseAccepted(preview(mealVersion=1),9,4,2,null,null))
        assertTrue(careResponseAccepted(preview(),9,4,2,12,12))
    }
    @Test fun oldOperationReceiptCannotRestoreAnOlderSession(){
        assertFalse(menuSessionResponseAccepted(9,4,9,3))
        assertFalse(menuSessionResponseAccepted(10,1,9,80))
        assertTrue(menuSessionResponseAccepted(9,4,9,4))
        assertTrue(menuSessionResponseAccepted(9,4,10,1))
    }
    @Test fun sameNamePeopleAreSelectedByIdentityAndOtherPagesCountUniqueDishes(){
        val issues=listOf(issue(1,"a"),issue(7,"b"),issue(7,"a"),issue(7,"a"),issue(null,"a","MISSING","INFO","VERIFY"))
        assertEquals(1,careOtherPageDishCount(issues,"a",setOf(1,2,3,4,5,6)))
        assertEquals(0,careOtherPageDishCount(issues,"b",setOf(7)))
        assertEquals("b",careOrderedIssues(issues,"b").first().personKey)
    }
    @Test fun missingAndUnresolvedNeverReceiveSafeLabels(){
        assertEquals("? 待核对",careIssueLabel(issue(null,"a","UNRESOLVED","HARD","VERIFY")))
        assertTrue(careIssueText(issue(null,"a","MISSING","INFO","VERIFY")).contains("未填写"))
        assertTrue(careIssueText(issue(null,"a","UNRESOLVED","HARD","VERIFY")).contains("无法识别"))
        assertTrue(careIssueText(issue(1,"a","CONFLICT","SOFT","DISLIKE")).contains("可选择保留"))
    }
    @Test fun seatsRemainDistinctAtLargeFontsWithoutShrinkingPortraits(){
        for(count in listOf(1,4,8))for(scale in listOf(1f,1.3f,2f)){
            val layout=careTableLayout(List(count){"person-$it"},379f,scale,6)
            assertEquals(count,layout.seats.size)
            layout.seats.forEach{assertTrue(it.y>=0);assertTrue(it.y+layout.personHeight<=layout.height)}
            layout.seats.forEachIndexed{i,a->layout.seats.drop(i+1).forEach{b->assertTrue("$count people, scale $scale",abs(a.x-b.x)>=layout.personWidth+5||abs(a.y-b.y)>=layout.personHeight+5)}}
        }
    }
    @Test fun measuredMenuEnvelopeDoesNotIntersectAnySeatInBalancedFiveOrEightPersonGroups(){
        for(count in listOf(4,5,8))for(scale in listOf(1f,1.3f))for(dishCount in listOf(4,6)){
            val width=if(dishCount==6)392f else 379f
            val rowHeight=if(scale==1f)116f else 138f
            val personHeight=if(scale==1f)82f else 88f
            val layout=careTableLayout(List(count){"person-$it"},width,scale,dishCount,rowHeight,personHeight)
            val menuHalfWidth=if(dishCount==6)(width-2*layout.personWidth-24)/2 else 101f
            val top=layout.centerY-maxOf(if(dishCount==6)120f else 104f,rowHeight)
            val bottom=top+2*rowHeight
            layout.seats.forEach{seat->
                val overlapX=minOf(seat.x+layout.personWidth,width/2+menuHalfWidth)-maxOf(seat.x,width/2-menuHalfWidth)
                val overlapY=minOf(seat.y+layout.personHeight,bottom)-maxOf(seat.y,top)
                assertFalse("$count people $dishCount dishes font $scale",overlapX>0&&overlapY>0)
            }
        }
    }
}
