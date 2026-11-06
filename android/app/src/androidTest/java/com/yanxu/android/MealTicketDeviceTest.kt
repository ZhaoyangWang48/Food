package com.yanxu.android

import android.content.Intent
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import com.yanxu.android.data.*
import com.yanxu.android.ui.records.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.UUID

class MealTicketDeviceTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val inst=InstrumentationRegistry.getInstrumentation()
    private val context get()=inst.targetContext
    private val evidence get()=File(context.getExternalFilesDir(null),"ticket-stage2").apply{mkdirs()}
    private fun get(path:String)=runBlocking{LocalApi.objectRequest("GET",path)}
    private fun shot(name:String){ui.waitForIdle();inst.uiAutomation.takeScreenshot().let{b->File(evidence,name).outputStream().use{b.compress(Bitmap.CompressFormat.PNG,100,it)}}}
    private fun click(text:String){ui.onNodeWithText(text).performScrollTo().performClick()}
    @Test fun realTicketEditSaveReopenExportAndShare() {
        assertTrue(ApiEndpoint.restBaseUrl.contains(":8086/"))
        inst.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        val id=runBlocking{LocalApi.arrayRequest("/history")}.getJSONObject(0).getJSONObject("meal").getLong("id")
        val path="/meals/$id/ticket"
        val old=get(path)
        val full=JSONObject(old.getJSONObject("document").getJSONObject("options").toString())
        full.put("dishes",JSONArray(old.getJSONObject("document").getJSONObject("source").list("dishes").map{it.getLong("id")}))
        runBlocking{LocalApi.objectRequest("PUT",path,JSONObject().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",old.getLong("revision")).put("options",full))}
        val before=get(path).getLong("revision")
        val intent=Intent(context,MealTicketActivity::class.java).putExtra("mealId",id)
        ActivityScenario.launch<MealTicketActivity>(intent).use{scenario->
            ui.waitUntil(20000){ui.onAllNodesWithText("再次编辑").fetchSemanticsNodes().isNotEmpty()}
            click("再次编辑")
            ui.onNode(hasSetTextAction() and hasText("给这一顿写句话（选填）")).performScrollTo().performTextReplacement("第一次给家里做六道菜，最后大家一起收了桌子。😊")
            ui.onNode(hasSetTextAction() and hasText("下次想吃什么（选填，30字）")).performScrollTo().performTextReplacement("糖醋排骨")
            shot("01-editor.png")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            ui.onNodeWithText("点击出票").performScrollTo()
            ui.mainClock.autoAdvance=false
            ui.onNodeWithText("点击出票").performClick()
            repeat(50){ui.mainClock.advanceTimeBy(100);Thread.sleep(100)}
            ui.mainClock.autoAdvance=true
            ui.waitUntil(20000){ui.onAllNodesWithText("选一枚章，亲手盖上").fetchSemanticsNodes().isNotEmpty()}
            click("家常好味")
            ui.waitUntil(20000){ui.onAllNodesWithText("饭票已保存在本餐记录中").fetchSemanticsNodes().isNotEmpty()}
            click("保存图片")
            ui.waitUntil(20000){ui.onAllNodesWithText("已保存到相册 · Pictures/宴序").fetchSemanticsNodes().isNotEmpty()}
            shot("02-saved.png")
            assertEquals(before+1,get(path).getLong("revision"))
            click("重播出票")
            ui.waitUntil(20000){ui.onAllNodesWithText("再次编辑").fetchSemanticsNodes().isNotEmpty()}
            assertEquals(before+1,get(path).getLong("revision"))
            scenario.recreate()
            ui.waitUntil(20000){ui.onAllNodesWithText("再次编辑").fetchSemanticsNodes().isNotEmpty()}
            shot("03-reopened.png")
            click("分享饭票")
            Thread.sleep(1500)
            shot("04-share-panel.png")
        }
        val document=get(path).getJSONObject("document")
        val rendered=TicketRenderer.render(context,document)
        val file=TicketExport.file(context,id,before+1,rendered.bitmap)
        file.copyTo(File(evidence,"regular.png"),true)
        val saved=TicketExport.save(context,file)
        val decoded=context.contentResolver.openInputStream(saved)!!.use{BitmapFactory.decodeStream(it)}!!
        assertEquals(rendered.bitmap.width,decoded.width);assertEquals(rendered.bitmap.height,decoded.height)
        assertTrue(rendered.bitmap.sameAs(decoded))
        File(evidence,"saved-uri.txt").writeText(saved.toString())
        val long=JSONObject(document.toString());val src=long.getJSONObject("source");val options=long.getJSONObject("options")
        val people=JSONArray();val dishes=JSONArray()
        repeat(16){i->people.put(JSONObject(src.list("people")[i%4].toString()).put("key","stress-$i").put("name","同名来宾与长长的称呼$i"))}
        repeat(20){i->dishes.put(JSONObject(src.list("dishes")[i%6].toString()).put("id",1000+i).put("name","家常风味·长名称菜品（少盐版）$i"))}
        src.put("people",people).put("dishes",dishes)
        options.put("people",JSONArray((0..15).map{"stress-$it"})).put("namedPeople",JSONArray((0..15).map{"stress-$it"})).put("dishes",JSONArray((1000..1019).toList())).put("message","😊".repeat(100))
        val longBitmap=TicketRenderer.render(context,long).bitmap
        assertTrue(longBitmap.height>rendered.bitmap.height)
        File(evidence,"long-stress.png").outputStream().use{longBitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        File(evidence,"results.json").writeText(JSONObject().put("mealId",id).put("revision",before+1).put("regularHeight",rendered.bitmap.height).put("longHeight",longBitmap.height).put("galleryPixelEquality",true).put("replayDoesNotSave",true).toString(2))
        val uri=FileProvider.getUriForFile(context,"${context.packageName}.meal-tickets",file)
        inst.uiAutomation.executeShellCommand("run-as ${inst.context.packageName} rm -f files/received-ticket.png").close()
        context.startActivity(Intent(Intent.ACTION_SEND).setClassName(inst.context.packageName,TicketShareReceiver::class.java.name).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION).apply{clipData=ClipData.newRawUri("ticket",uri)})
        var received=byteArrayOf()
        val deadline=System.currentTimeMillis()+10000
        while(System.currentTimeMillis()<deadline){
            received=android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("run-as ${inst.context.packageName} cat files/received-ticket.png")).use{it.readBytes()}
            if(received.size>8&&received[0]==0x89.toByte())break
            Thread.sleep(100)
        }
        assertArrayEquals("Separate test APK must read shared URI",file.readBytes(),received)
        File(evidence,"share-receiver.txt").writeText("Separate APK read image/png URI; received PNG equals source byte for byte.")
    }
}
