package com.yanxu.android.data
import org.junit.Assert.*
import org.junit.Test
class FoodLogicTest {
    private fun meal(status:String="DRAFT",confirmed:Boolean=false)=MealData(7,"家宴","家庭聚餐","",null,status,0,confirmed,emptyList(),emptyList())
    @Test fun countdownUsesElapsedTimeAndNeverAutoCompletes(){assertEquals(475L,remainingSeconds(480,10000,15000));assertEquals(0L,remainingSeconds(1,10000,20000));assertEquals(480L,remainingSeconds(480,10000,9000));assertEquals("08:00",clockText(480))}
    @Test fun stageRequiresAdoptedPlan(){assertEquals(0,stageOf(meal(),null));assertEquals(1,stageOf(meal(confirmed=true).copy(participants=listOf(Participant("任意人员","未指定",emptyList(),emptyList()))),null));assertEquals(1,stageOf(meal(confirmed=false).copy(participants=listOf(Participant("任意人员","未指定",emptyList(),emptyList()))),null));assertEquals(2,stageOf(meal("SHOPPING"),null));assertEquals(3,stageOf(meal("READY"),null));assertEquals(4,stageOf(meal("COOKING"),null));assertEquals(5,stageOf(meal("COMPLETED"),null))}
    @Test fun absentBudgetIsUnknownAndDecimalsStayExact(){assertNull(nonNegativeNumber("","预算"));assertEquals("0.001",positiveNumber("0.001","用量").toPlainString());assertEquals("600",numberText("600.000"))}
    @Test(expected=IllegalArgumentException::class) fun invalidQuantityCannotBecomeZero(){positiveNumber("","购买数量")}
    @Test(expected=IllegalArgumentException::class) fun negativePriceRejected(){nonNegativeNumber("-1","单价")}
}
