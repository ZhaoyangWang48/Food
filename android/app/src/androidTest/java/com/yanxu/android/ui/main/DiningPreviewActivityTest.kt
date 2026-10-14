package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.DiningMotionPreviewActivity
import com.yanxu.android.ui.components.dining3d.Dining3DStatus
import com.yanxu.android.ui.components.dining3d.DiningTextureView
import org.junit.*
import java.io.File

class DiningPreviewActivityTest {
    @get:Rule val ui=createAndroidComposeRule<DiningMotionPreviewActivity>()
    private fun status():Dining3DStatus? {
        var result:Dining3DStatus?=null
        ui.activityRule.scenario.onActivity {
            result=it.window.decorView.findViewWithTag<DiningTextureView>("dining-realtime-3d")?.rendererStatus
        }
        return result
    }
    private fun gpu(seats:Int,tables:Int=1,afterFrame:Long=0) {
        ui.waitUntil(15_000) {
            status()?.let { it.ready && it.frameCount>afterFrame && it.lastError==null &&
                it.lastRenderedSeatCount==seats && it.lastRenderedTableCount==tables && it.lastDrawCallCount>0 }==true
        }
        Assert.assertFalse(status()!!.renderer.isBlank())
    }
    private fun capture(name:String) {
        ui.waitForIdle()
        val i=InstrumentationRegistry.getInstrumentation()
        val folder=File(i.targetContext.getExternalFilesDir(null),"dining-3d-20261013-accepted").apply{mkdirs()}
        File(folder,"$name.png").outputStream().use { i.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG,100,it) }
        var bitmap:Bitmap?=null
        ui.activityRule.scenario.onActivity { bitmap=it.window.decorView.findViewWithTag<DiningTextureView>("dining-realtime-3d")?.bitmap }
        Assert.assertNotNull(bitmap)
        val b=bitmap!!
        var opaque=0
        for(y in 0 until b.height step 8)for(x in 0 until b.width step 8)if(android.graphics.Color.alpha(b.getPixel(x,y))>32)opaque++
        Assert.assertTrue("GPU texture must contain visible furniture",opaque>100)
        for(x in 0 until b.width step 4) {
            Assert.assertTrue("Furniture clipped at top",android.graphics.Color.alpha(b.getPixel(x,0))<190)
            Assert.assertTrue("Furniture clipped at bottom",android.graphics.Color.alpha(b.getPixel(x,b.height-1))<190)
        }
        for(y in 0 until b.height step 4) {
            Assert.assertTrue("Furniture clipped at left",android.graphics.Color.alpha(b.getPixel(0,y))<190)
            Assert.assertTrue("Furniture clipped at right",android.graphics.Color.alpha(b.getPixel(b.width-1,y))<190)
        }
        File(folder,"$name-status.txt").writeText(status().toString())
        File(folder,"$name-texture.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG,100,it) }
        b.recycle()
    }
    @Test fun previewUsesRealGpuAndControlsChangeSeatsAndSixThemes() {
        gpu(3)
        capture("01-home-3")
        val initial=status()!!.frameCount
        ui.onNodeWithContentDescription("增加用餐人数").performClick()
        gpu(4)
        Assert.assertTrue(status()!!.frameCount>initial)
        capture("02-home-4")
        ui.onNodeWithContentDescription("减少用餐人数").performClick()
        gpu(3)
        var old="家常便饭"
        for((index,next) in listOf("春节团圆","商务宴请","生日聚会","中秋团圆","户外野餐").withIndex()) {
            val before=status()!!.frameCount
            ui.onNode(hasText(old) and hasClickAction()).performScrollTo().performClick()
            ui.onNodeWithText(next).performClick()
            gpu(3,afterFrame=before)
            capture("0${index+3}-theme")
            old=next
        }
    }
    @Test fun realGpuSurvivesActivityRecreationAndMultipleTables() {
        gpu(3)
        ui.onNodeWithText("减少动态效果").performScrollTo().performClick()
        ui.onNodeWithContentDescription("增加用餐人数").performScrollTo()
        repeat(10) { ui.onNodeWithContentDescription("增加用餐人数").performClick() }
        gpu(13,2)
        capture("08-two-tables")
        ui.activityRule.scenario.recreate()
        gpu(13,2)
        capture("09-recreated")
        val before=status()!!.frameCount
        Thread.sleep(400)
        Assert.assertEquals("Idle scene must stop continuous rendering",before,status()!!.frameCount)
        ui.onNodeWithContentDescription("增加用餐人数").performScrollTo()
        repeat(23) { ui.onNodeWithContentDescription("增加用餐人数").performClick() }
        gpu(36,3)
        capture("10-three-tables-36")
        repeat(36) { ui.onNodeWithContentDescription("减少用餐人数").performClick() }
        gpu(0,1)
        capture("11-empty-table")
    }
}
