package com.yanxu.android

import android.content.Intent
import android.content.ClipData
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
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
    private fun enabledButton(text: String): SemanticsNodeInteraction {
        val matches = ui.onAllNodes(hasText(text) and hasClickAction() and isEnabled())
        ui.waitUntil("可以点击 $text", 20000) { matches.fetchSemanticsNodes().isNotEmpty() }
        return matches.onLast().also { if (!it.isDisplayed()) it.performScrollTo() }
    }
    private fun click(text:String) { enabledButton(text).performClick() }
    private fun editField(label: String, value: String) {
        val matches = ui.onAllNodes(hasSetTextAction() and hasText(label) and isEnabled())
        try {
            ui.waitUntil("编辑态已显示 $label", 20000) { matches.fetchSemanticsNodes().isNotEmpty() }
        } catch (failure: Throwable) {
            shot("editor-input-failure.png")
            File(evidence,"editor-input-failure.txt").writeText(ui.onRoot(useUnmergedTree=true).printToString())
            throw failure
        }
        matches.onLast().also { if (!it.isDisplayed()) it.performScrollTo() }.performTextReplacement(value)
    }
    private fun captureSystemSharePanel() {
        var shareActivity=""
        var visibleTargets=emptyList<String>()
        ui.waitUntil("Android系统分享目标已载入",30000) {
            shareActivity=android.os.ParcelFileDescriptor.AutoCloseInputStream(
                inst.uiAutomation.executeShellCommand("dumpsys activity activities")
            ).bufferedReader().use { input -> input.lineSequence().filter {
                it.contains("ResumedActivity") || it.contains("topResumedActivity")
            }.joinToString("\n") }
            val root=inst.uiAutomation.rootInActiveWindow
            visibleTargets=if(root?.packageName?.toString()=="com.android.intentresolver") {
                listOf("Copy","Gmail","Bluetooth","Quick Share","Messages","Drive","Photos").filter {
                    root.findAccessibilityNodeInfosByText(it).any { node -> node.isVisibleToUser }
                }
            } else emptyList()
            (shareActivity.contains("ChooserActivity") || shareActivity.contains("ResolverActivity")) && visibleTargets.isNotEmpty()
        }
        Thread.sleep(700)
        shot("04-share-panel.png")
        File(evidence,"system-share-panel.txt").writeText(shareActivity+"\nLoaded targets: "+visibleTargets.joinToString())
    }
    @Test fun systemSharePanelFromSavedTicket() {
        val args=InstrumentationRegistry.getArguments()
        Assume.assumeTrue(args.getString("farmhouseStage3")=="true")
        KitchenSecrets.configure(context)
        assertEquals("http://127.0.0.1:8089/api/v1",ApiEndpoint.restBaseUrl)
        val id=checkNotNull(args.getString("mealId")).toLong()
        val document=get("/meals/$id/ticket").getJSONObject("document")
        val title=document.getJSONObject("source").getString("title")
        assertTrue(title.startsWith("阶段三饭票演练"))
        ActivityScenario.launch<MealTicketActivity>(Intent(context,MealTicketActivity::class.java).putExtra("mealId",id)).use {
            ui.waitUntil(20000) { ui.onAllNodes(hasContentDescription(title+"的完整像素饭票")).fetchSemanticsNodes().isNotEmpty() }
            click("分享饭票")
            captureSystemSharePanel()
        }
    }
    @Test fun realTicketEditSaveReopenExportAndShare() {
        val args = InstrumentationRegistry.getArguments()
        val farmhouse = args.getString("farmhouseStage3") == "true"
        if (farmhouse) {
            KitchenSecrets.configure(context)
            assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        }
        else assertTrue(ApiEndpoint.restBaseUrl.contains(":8086/"))
        inst.uiAutomation.executeShellCommand("pm grant ${context.packageName} android.permission.ACCESS_LOCAL_NETWORK").close()
        val id = if (farmhouse) {
            val target = checkNotNull(args.getString("mealId")).toLong()
            assertTrue(get("/meals/$target").str("title").startsWith("阶段三饭票演练"))
            target
        } else runBlocking{LocalApi.arrayRequest("/history")}.getJSONObject(0).getJSONObject("meal").getLong("id")
        val path="/meals/$id/ticket"
        val old=get(path)
        val ticketImage=hasContentDescription(old.getJSONObject("document").getJSONObject("source").getString("title")+"的完整像素饭票")
        fun awaitTicketImage() {
            ui.waitUntil("饭票图片已渲染",20000) { ui.onAllNodes(ticketImage).fetchSemanticsNodes().isNotEmpty() }
        }
        val full=JSONObject(old.getJSONObject("document").getJSONObject("options").toString())
        full.put("dishes",JSONArray(old.getJSONObject("document").getJSONObject("source").list("dishes").map{it.getLong("id")}))
        runBlocking{LocalApi.objectRequest("PUT",path,JSONObject().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",old.getLong("revision")).put("options",full))}
        val before=get(path).getLong("revision")
        val intent=Intent(context,MealTicketActivity::class.java).putExtra("mealId",id)
        ActivityScenario.launch<MealTicketActivity>(intent).use{scenario->
            ui.waitUntil(20000){ui.onAllNodesWithText("再次编辑").fetchSemanticsNodes().isNotEmpty()}
            awaitTicketImage()
            click("再次编辑")
            editField("给这一顿写句话（选填）", "第一次给家里做六道菜，最后大家一起收了桌子。😊")
            editField("下次想吃什么（选填，30字）", "糖醋排骨")
            shot("01-editor.png")
            androidx.test.espresso.Espresso.closeSoftKeyboard()
            val print = enabledButton("点击出票")
            ui.mainClock.autoAdvance=false
            try {
                print.performClick()
                repeat(50) { frame ->
                    ui.mainClock.advanceTimeBy(100); Thread.sleep(100)
                    if (frame == 9) {
                        ui.onNodeWithText("YANXU  /  记忆打印机").assertExists()
                        shot("01b-printing.png")
                    }
                }
            } finally { ui.mainClock.autoAdvance=true }
            ui.waitUntil(20000){ui.onAllNodesWithText("选一枚章，亲手盖上").fetchSemanticsNodes().isNotEmpty()}
            enabledButton("下次再聚") // Reveal the stamp choices without choosing or saving one.
            shot("01c-stamp-selection.png")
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
            awaitTicketImage()
            shot("03-reopened.png")
            click("分享饭票")
            captureSystemSharePanel()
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
        val sourcePeople = src.list("people")
        val sourceDishes = src.list("dishes")
        repeat(16){i->people.put(JSONObject(sourcePeople[i%sourcePeople.size].toString()).put("key","stress-$i").put("name","同名来宾与长长的称呼$i"))}
        repeat(20){i->dishes.put(JSONObject(sourceDishes[i%sourceDishes.size].toString()).put("id",1000+i).put("name","家常风味·长名称菜品（少盐版）$i"))}
        src.put("people",people).put("dishes",dishes)
        options.put("people",JSONArray((0..15).map{"stress-$it"})).put("namedPeople",JSONArray((0..15).map{"stress-$it"})).put("dishes",JSONArray((1000..1019).toList())).put("message","😊".repeat(100))
        val longBitmap=TicketRenderer.render(context,long).bitmap
        assertTrue(longBitmap.height>rendered.bitmap.height)
        File(evidence,"long-stress.png").outputStream().use{longBitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
        File(evidence,"results.json").writeText(JSONObject().put("mealId",id).put("revision",before+1).put("regularHeight",rendered.bitmap.height).put("longHeight",longBitmap.height).put("galleryPixelEquality",true).put("replayDoesNotSave",true).toString(2))
        val uri=FileProvider.getUriForFile(context,"${context.packageName}.meal-tickets",file)
        val outputName="received-ticket-${UUID.randomUUID().toString().replace("-", "")}.png"
        val expected=file.readBytes()
        context.startActivity(Intent(Intent.ACTION_SEND).setClassName(inst.context.packageName,TicketShareReceiver::class.java.name)
            .setType("image/png").putExtra(Intent.EXTRA_STREAM,uri).putExtra(TicketShareReceiver.EXTRA_OUTPUT_NAME,outputName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .apply{clipData=ClipData.newRawUri("ticket",uri)})
        var received=byteArrayOf()
        val deadline=System.currentTimeMillis()+10000
        while(System.currentTimeMillis()<deadline){
            // The nonce path does not exist until the receiver atomically publishes its complete PNG.
            received=android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand("run-as ${inst.context.packageName} cat files/$outputName")).use{it.readBytes()}
            if(received.size>8&&received[0]==0x89.toByte())break
            Thread.sleep(100)
        }
        val sourceAfter=file.readBytes()
        fun sha256(bytes:ByteArray)=java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 0xff)}
        File(evidence,"share-receiver-diagnostics.json").writeText(JSONObject().put("outputName",outputName)
            .put("expectedBytes",expected.size).put("receivedBytes",received.size).put("sourceAfterBytes",sourceAfter.size)
            .put("expectedSha256",sha256(expected)).put("receivedSha256",sha256(received)).put("sourceAfterSha256",sha256(sourceAfter)).toString(2))
        assertArrayEquals("Source export must remain unchanged during receiver read",expected,sourceAfter)
        assertArrayEquals("Separate test APK must read shared URI",sourceAfter,received)
        File(evidence,"share-receiver.txt").writeText("Separate APK read image/png URI into $outputName; received PNG equals unchanged source byte for byte.")
    }
}
