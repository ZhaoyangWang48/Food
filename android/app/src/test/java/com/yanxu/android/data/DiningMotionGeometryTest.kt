package com.yanxu.android.data
import com.yanxu.android.ui.components.*
import org.junit.Assert.*
import org.junit.Test
class DiningMotionGeometryTest{
    @Test fun addedSeatKeepsExistingIdsAndMakesAnEvenGap(){
        val before=diningLayout(3,320f);val after=diningLayout(4,320f)
        assertEquals(listOf(0,1,2),before.seats.map{it.id})
        assertEquals(listOf(0,1,2,3),after.seats.map{it.id})
        assertEquals(listOf(-90f,0f,90f,180f),after.seats.map{it.angle})
        assertEquals(before.tables,after.tables)
    }
    @Test fun angleReflowTakesShortArcEvenAfterSeveralRotations(){
        assertEquals(370f,nearestDiningAngle(350f,10f),.001f)
        assertEquals(-370f,nearestDiningAngle(-350f,-10f),.001f)
        assertEquals(1090f,nearestDiningAngle(1070f,10f),.001f)
    }
    @Test fun largePartiesRemainBoundedAndIdsAreUnique(){
        for(n in 0..100){val plan=diningLayout(n,320f);assertEquals(n,plan.seats.size);assertEquals(n,plan.seats.map{it.id}.distinct().size);assertTrue(plan.seats.all{it.table.diameter>0f&&it.table.x in 0f..320f&&it.table.y in 0f..plan.height})}
    }
}
