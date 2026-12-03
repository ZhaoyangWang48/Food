package com.yanxu.android.ui.records

import android.content.ContentUris
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.SystemClock
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.theme.useWarmSystemBars
import com.yanxu.android.ui.components.farmScreenInsets
import com.yanxu.android.ui.cooking.CookingSpace
import com.yanxu.android.ui.main.FoodViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** The cooking page launches its own ticket Activity. All subsequent input uses Android accessibility. */
@SdkSuppress(minSdkVersion = 29)
class CookingTicketAccessibilityTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val automation = inst.uiAutomation
    private val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    @Test fun completedKitchenIssuesSavesAndSharesTicketThenReceivesBack() {
        assumeTrue(args.getString("ticketAccessibility") == "true")
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".review"))
        KitchenSecrets.configure(context)
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        val mealId = requireNotNull(args.getString("journalMealId")).toLong()
        val ticketPath = "/meals/$mealId/ticket"
        val meal = runBlocking {
            val session = AccountApi().login(requireNotNull(args.getString("journalUser")), requireNotNull(args.getString("journalPassword")))
            AccountSessionStore(context).save(session)
            ApiEndpoint.setAccountScope(session.account.id)
            LocalApi.setAccountSession(session.token)
            LocalApi.objectRequest("GET", "/meals/$mealId")
        }
        assertEquals("COMPLETED", meal.str("status"))
        val prior = runBlocking {
            try { LocalApi.objectRequest("GET", ticketPath) }
            catch (e: ApiException) { if (e.status == 404) null else throw e }
        }
        val initial = prior?.getJSONObject("document")?.getJSONObject("options")?.getString("date")
            ?: runBlocking { LocalApi.objectRequest("GET", "$ticketPath/source") }.str("serveDate")
        val month = initial.takeIf(String::isNotBlank)?.let(LocalDate::parse) ?: LocalDate.now()
        val newDay = if (month.dayOfMonth == 15) 16 else 15
        val date = month.withDayOfMonth(newDay).toString()
        val before = albumRows(mealId)
        try {
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { host ->
                    host.useWarmSystemBars()
                    val vm = ViewModelProvider(host)[FoodViewModel::class.java]
                    vm.select(mealId)
                    host.setContent {
                        FarmhouseTheme { Box(Modifier.fillMaxSize().farmScreenInsets()) { CookingSpace(vm, {}, {}) } }
                    }
                }
                find("聚餐已完成")
                click("制作像素饭票")
                find("返回做饭空间")
                if (prior != null) click("再次编辑")
                click("选日期")
                find("确定")
                click(newDay.toString(), calendarDay = newDay)
                acceptanceEvidence("11-system-ticket-calendar")
                click("确定")
                find(date)
                click("点击出票")
                click("家常好味")
                find("饭票已保存在本餐记录中")
                val saved = runBlocking { LocalApi.objectRequest("GET", ticketPath) }
                assertEquals((prior?.getLong("revision") ?: 0L) + 1, saved.getLong("revision"))
                val document = saved.getJSONObject("document")
                assertEquals(date, document.getJSONObject("options").getString("date"))
                assertEquals("家常好味", document.getJSONObject("options").getString("stamp"))
                click("保存图片")
                find("已保存到相册 · Pictures/宴序")
                acceptanceEvidence("12-system-ticket-saved")
                val row = (albumRows(mealId) - before).single()
                val uri = ContentUris.withAppendedId(collection, row)
                val original = TicketRenderer.render(context, document).bitmap
                try {
                    val options = BitmapFactory.Options()
                    val decoded = context.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, options) }!!
                    try {
                        assertEquals("image/png", options.outMimeType)
                        assertTrue("Saved album pixels must match the issued ticket", original.sameAs(decoded))
                    } finally { decoded.recycle() }
                } finally { original.recycle() }
                if (args.getString("acceptanceEvidence") == "true") {
                    val folder = File(context.getExternalFilesDir(null), "acceptance-records").apply { mkdirs() }
                    context.contentResolver.openInputStream(uri)!!.use { input ->
                        File(folder, "ticket-original.png").outputStream().use(input::copyTo)
                    }
                }
                click("分享饭票")
                checkImageSharesheet("12a-system-ticket-share")
                click("返回做饭空间")
                find("聚餐已完成")
                find("制作像素饭票")
                acceptanceEvidence("12b-system-ticket-return")
            }
        } finally {
            (albumRows(mealId) - before).forEach { id -> context.contentResolver.delete(ContentUris.withAppendedId(collection, id), null, null) }
        }
    }

    private fun albumRows(mealId: Long): Set<Long> = context.contentResolver.query(collection, arrayOf("_id"),
        "_display_name LIKE ? AND relative_path = ? AND mime_type = ? AND is_pending = 0",
        arrayOf("yanxu-$mealId-v%.png", "Pictures/宴序/", "image/png"), null)!!.use { rows ->
        buildSet { while (rows.moveToNext()) add(rows.getLong(0)) }
    }

    private fun tree(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(root)
        for (i in 0 until root.childCount) root.getChild(i)?.let { yieldAll(tree(it)) }
    }

    private fun find(label: String, forClick: Boolean = false, calendarDay: Int? = null): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + 30_000L
        var forward = true
        var lastScroll = 0L
        var visible = emptyList<String>()
        while (SystemClock.elapsedRealtime() < deadline) {
            val root = automation.rootInActiveWindow
            if (root != null && root.packageName?.toString() == context.packageName) {
                val nodes = tree(root).toList()
                fun matches(node: AccessibilityNodeInfo) = listOf(node.text, node.contentDescription)
                    .filterNotNull().any { it.toString().lineSequence().any { line ->
                        line.trim() == label || (calendarDay != null &&
                            (line.contains("${calendarDay}日") || line.contains(Regex("\\b${calendarDay}\\b"))))
                    } }
                nodes.firstOrNull { it.isVisibleToUser && (!forClick || it.isEnabled) && matches(it) }?.let { return it }
                visible = nodes.filter { it.isVisibleToUser }.mapNotNull { (it.text ?: it.contentDescription)?.toString() }.take(16)
                if (SystemClock.elapsedRealtime() - lastScroll > 450) {
                    val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                    val moved = nodes.any { n -> n.isScrollable && n.actionList.any { it.id == action } && n.performAction(action) }
                    if (!moved) forward = !forward
                    lastScroll = SystemClock.elapsedRealtime()
                }
            }
            SystemClock.sleep(120)
        }
        throw AssertionError("找不到「$label」，当前可见控件：$visible")
    }

    private fun click(label: String, calendarDay: Int? = null) {
        val node = find(label, forClick = true, calendarDay = calendarDay)
        val button = generateSequence(node) { it.parent }.firstOrNull { it.isEnabled && it.isClickable }
        if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
            val rect = Rect().also(node::getBoundsInScreen)
            assertFalse("控件不可点击：$label", rect.isEmpty)
            automation.executeShellCommand("input tap ${rect.centerX()} ${rect.centerY()}").close()
        }
        SystemClock.sleep(230)
    }
}
