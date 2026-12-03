package com.yanxu.android.ui.main

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.*
import org.junit.*

class DiningChairMotionUiTest{
    @get:Rule val ui=createAndroidComposeRule<ComponentActivity>()
    private var count by mutableIntStateOf(3)
    private var reduced by mutableStateOf(false)
    private lateinit var motion:DiningMotionState
    private fun launch(initial:Int=3){
        count=initial;ui.mainClock.autoAdvance=false
        ui.setContent{FarmhouseTheme{PageColumn{
            SoftSurface(Modifier.fillMaxWidth()){
                Text("动态圆桌 · $count 位用餐人员")
                val state=rememberDiningMotion(count,320f,reduced)
                SideEffect{motion=state}
                Box(Modifier.width(320.dp)){DiningMotionCanvas(state,DiningTheme.HOME,"清爽家常")}
            }
        }}}
        advance(800)
    }
    private fun advance(ms:Long){ui.mainClock.advanceTimeBy(ms);ui.waitForIdle()}
    private fun change(n:Int){ui.runOnUiThread{count=n};ui.mainClock.advanceTimeByFrame();ui.waitForIdle()}
    private fun capture(name:String){
        val i=InstrumentationRegistry.getInstrumentation()
        val folder=java.io.File(i.targetContext.getExternalFilesDir(null),"chair-motion-20261013").apply{mkdirs()}
        java.io.File(folder,"$name.png").outputStream().use{i.uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG,100,it)}
    }
    @Test fun threeToFourMovesOldSeatsBeforeNewChairAppearsAndRemovalReflows(){
        launch();val original=motion.seats.toList();capture("01-three")
        change(4);advance(112)
        Assert.assertTrue(motion.seats[1]===original[1])
        Assert.assertTrue(motion.seats[1].angle.value in .01f..29.99f)
        Assert.assertEquals(0f,motion.seats.first{it.id==3}.presence.value,.001f)
        capture("02-gap-opening")
        advance(200)
        Assert.assertTrue(motion.seats.first{it.id==3}.presence.value in .01f.. .99f)
        capture("03-new-chair-entering")
        advance(600)
        Assert.assertEquals(4,motion.seats.size)
        Assert.assertEquals(0f,motion.seats[1].angle.value,.001f)
        Assert.assertTrue(motion.seats.all{it.presence.value==1f})
        capture("04-four")
        change(3);advance(96)
        Assert.assertTrue(motion.seats.first{it.id==3}.presence.value in .01f.. .99f)
        capture("05-chair-leaving")
        advance(700)
        Assert.assertEquals(listOf(0,1,2),motion.seats.map{it.id})
        Assert.assertEquals(30f,motion.seats[1].angle.value,.001f)
        capture("06-three-again")
    }
    @Test fun quickChangesRetargetAndReducedMotionHasNoLingeringSeats(){
        launch();val anchor=motion.seats.first()
        for(n in listOf(4,5,2,4,3,6)){change(n);advance(64)}
        advance(1000)
        Assert.assertEquals(6,motion.seats.size)
        Assert.assertEquals(6,motion.seats.map{it.id}.distinct().size)
        Assert.assertTrue(motion.seats.first()===anchor)
        Assert.assertTrue(motion.seats.all{it.presence.value==1f&&it.radius.value.isFinite()})
        ui.runOnUiThread{reduced=true};change(0);advance(32)
        Assert.assertTrue(motion.seats.isEmpty());capture("07-reduced-empty")
        change(4);advance(32)
        Assert.assertEquals(4,motion.seats.size)
        Assert.assertTrue(motion.seats.all{it.presence.value==1f})
    }
    @Test fun thirteenthGuestMovesExistingChairsBetweenTablesWithoutReplacingThem(){
        launch(12);val original=motion.seats.first{it.id==10};val x=original.x.value
        change(13);advance(224)
        Assert.assertTrue(motion.seats.first{it.id==10}===original)
        Assert.assertTrue(original.x.value>x&&original.x.value<240f)
        capture("08-two-tables-midway")
        advance(800)
        Assert.assertEquals(13,motion.seats.size);Assert.assertEquals(2,motion.tables.size)
        Assert.assertEquals(240f,original.x.value,.001f);capture("09-two-tables")
    }
}
