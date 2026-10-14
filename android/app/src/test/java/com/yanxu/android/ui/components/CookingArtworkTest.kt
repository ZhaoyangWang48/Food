package com.yanxu.android.ui.components

import com.yanxu.android.data.CookingTask
import org.junit.Assert.*
import org.junit.Test

class CookingArtworkTest {
    private fun task(title:String,equipment:String="")=CookingTask(1,"香煎鸡肉",1,title,60,60,true,equipment,"","NOT_STARTED",0,"",null,null)
    @Test fun currentActionOverridesDishAndEquipment(){
        assertEquals(Art.CutTools,taskArt(task("切配食材","OVEN")))
        assertEquals(Art.CutTools,taskArt(task("切番茄")))
        assertEquals(Art.CutTools,taskArt(task("处理虾仁切蒜")))
        assertEquals(Art.WashTools,taskArt(task("清洗并沥干","STEAMER")))
        assertEquals(Art.PrepareTools,taskArt(task("称量调味料","POT")))
        assertEquals(Art.WaitTools,taskArt(task("静置冷却","POT")))
    }
    @Test fun operationFamiliesHaveDistinctTools(){
        val actions=listOf("翻炒","香煎","油炸","煮沸","上锅蒸","烤制")
        val expected=listOf(Art.WokTools,Art.PanTools,Art.FryTools,Art.BoilTools,Art.SteamTools,Art.OvenTools)
        assertEquals(expected,actions.map{taskArt(task(it))})
        assertEquals(expected.size,expected.toSet().size)
    }
    @Test fun futureInstructionDoesNotChangeCurrentPreparation(){
        assertEquals(Art.PrepareTools,taskArt(task("准备工具；随后翻炒")))
        assertEquals(Art.PrepareTools,taskArt(task("摆盘")))
        assertEquals(Art.SteamTools,taskArt(task("开始加热","STEAMER")))
    }
    @Test fun seatingConservesEveryActualParticipantWithoutOverlappingRings(){
        for(count in 0..200){val groups=diningSeatGroups(count);assertEquals(count,groups.sum());assertTrue(groups.all{it in 0..12});assertTrue(groups.maxOrNull()!!-groups.minOrNull()!!<=1)}
        assertEquals(listOf(7,6),diningSeatGroups(13))
        assertEquals(listOf(12,12),diningSeatGroups(24))
    }
    @Test fun themeUsesBothOccasionAndStyle(){
        assertEquals(DiningTheme.BUSINESS,diningTheme("聚餐","正式宴请"))
        assertEquals(DiningTheme.FESTIVE,diningTheme("春节","丰盛"))
        assertEquals(DiningTheme.PICNIC,diningTheme("朋友","轻松聚会"))
    }
}

