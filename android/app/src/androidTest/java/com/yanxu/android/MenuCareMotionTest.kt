package com.yanxu.android

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.yanxu.android.data.CareCard
import com.yanxu.android.data.CareDish
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.meal.CareDishTile
import com.yanxu.android.ui.meal.CareExplanation
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Controlled frame time verifies the rendered transition, rather than its configured duration. */
class MenuCareMotionTest {
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private fun dish(id:Long)=CareDish(CareCard(id,when(id){11L->"宫保鸡丁";12L->"烤南瓜";else->"番茄炒蛋"},
        when(id){11L->"dish.kung_pao_chicken";12L->"dish.roasted_pumpkin";else->"dish.tomato_egg"},"4",false,"主菜"),emptyList())
    private fun pixels(tag:String):IntArray {
        val image=ui.onNodeWithTag(tag).captureToImage()
        return IntArray(image.width*image.height).also{image.readPixels(it)}
    }

    @Test fun explanationFadesOnlyItsPaperAndRapidSelectionKeepsOneLiveExplanation(){
        var selection by mutableIntStateOf(1)
        var reduced by mutableStateOf(false)
        ui.setContent{FarmhouseTheme{Column(Modifier.background(Color.Black)){
            Box(Modifier.size(160.dp,30.dp).background(Color.Green).testTag("outside-paper"))
            CareExplanation(selection,reduced){Box(Modifier.size(160.dp,80.dp).background(Color.White)){Text("说明$selection")}}
        }}}
        ui.waitForIdle()
        val outside=pixels("outside-paper")
        fun brightness():Float {val map=ui.onNodeWithTag("care-explanation").captureToImage().toPixelMap();return map[map.width-8,map.height-8].red}
        assertTrue(brightness()>.95f)
        ui.mainClock.autoAdvance=false
        try{
            ui.runOnIdle{selection=2};ui.mainClock.advanceTimeByFrame();ui.waitForIdle()
            ui.onNodeWithText("说明1").assertDoesNotExist();ui.onNodeWithText("说明2").assertExists()
            val start=brightness()
            ui.mainClock.advanceTimeBy(64);ui.waitForIdle()
            val middle=brightness()
            assertTrue("The new paper must become visible progressively: $start -> $middle",middle>start+.1f&&middle<.95f)
            assertArrayEquals(outside,pixels("outside-paper"))
            ui.runOnIdle{selection=3};ui.mainClock.advanceTimeByFrame()
            ui.runOnIdle{reduced=true};ui.mainClock.advanceTimeByFrame();ui.waitForIdle()
            ui.onNodeWithText("说明2").assertDoesNotExist();ui.onNodeWithText("说明3").assertExists()
            assertTrue("Reduced motion immediately restores full opacity",brightness()>.95f)
        }finally{ui.mainClock.autoAdvance=true}
    }

    @Test fun oldDishExitsBeforeNewDishLandsAndOtherSlotRemainsUnchanged(){
        var current by mutableStateOf(dish(11))
        var clicks=0
        ui.setContent{FarmhouseTheme{Row{
            CareDishTile(current,"",true,false,Modifier.width(98.dp)){clicks++}
            CareDishTile(dish(22),"",false,false,Modifier.width(98.dp)){}
        }}}
        ui.waitForIdle();val unchanged=pixels("care-dish-22")
        ui.mainClock.autoAdvance=false
        try{
            ui.runOnIdle{current=dish(12)};ui.mainClock.advanceTimeByFrame();ui.waitForIdle()
            ui.mainClock.advanceTimeBy(80);ui.waitForIdle()
            ui.onNodeWithTag("care-dish-11").assertExists().assertIsNotEnabled()
            ui.onNodeWithTag("care-dish-12").assertDoesNotExist()
            ui.mainClock.advanceTimeBy(144);ui.waitForIdle()
            ui.onNodeWithTag("care-dish-11").assertDoesNotExist()
            ui.onNodeWithTag("care-dish-12").assertExists().assertIsNotEnabled()
            ui.mainClock.advanceTimeBy(192);ui.waitForIdle()
            ui.onNodeWithTag("care-dish-12").assertIsEnabled().performClick()
            assertArrayEquals("An unchanged slot must not animate",unchanged,pixels("care-dish-22"))
            ui.runOnIdle{assertEquals(1,clicks)}
        }finally{ui.mainClock.autoAdvance=true}
    }

    @Test fun rapidUndoCancelsObsoleteDishAndReducedMotionFinishesImmediately(){
        var current by mutableStateOf(dish(11))
        var reduced by mutableStateOf(false)
        ui.setContent{FarmhouseTheme{CareDishTile(current,"",true,reduced,Modifier.width(98.dp)){} }}
        ui.waitForIdle();ui.mainClock.autoAdvance=false
        try{
            ui.runOnIdle{current=dish(12)};ui.mainClock.advanceTimeByFrame();ui.mainClock.advanceTimeBy(64)
            ui.runOnIdle{current=dish(11)};ui.mainClock.advanceTimeByFrame();ui.mainClock.advanceTimeBy(224);ui.waitForIdle()
            ui.onNodeWithTag("care-dish-11").assertIsEnabled();ui.onNodeWithTag("care-dish-12").assertDoesNotExist()
            ui.runOnIdle{current=dish(12)};ui.mainClock.advanceTimeByFrame();ui.mainClock.advanceTimeBy(64)
            ui.runOnIdle{reduced=true};ui.mainClock.advanceTimeByFrame();ui.waitForIdle()
            ui.onNodeWithTag("care-dish-12").assertIsEnabled();ui.onNodeWithTag("care-dish-11").assertDoesNotExist()
        }finally{ui.mainClock.autoAdvance=true}
    }
}
