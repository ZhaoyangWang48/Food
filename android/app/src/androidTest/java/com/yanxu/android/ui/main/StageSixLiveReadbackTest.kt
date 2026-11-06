package com.yanxu.android.ui.main

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.MainActivity
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.FileInputStream

/** Production MainActivity readback; opening editable menus may create draft sessions, never apply them. */
class StageSixLiveReadbackTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val evidence get() = File(context.getExternalFilesDir(null), "stage6-readback").apply { mkdirs() }
    private fun api(path: String) = runBlocking { LocalApi.objectRequest("GET", path) }
    private fun ready(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30000) { ui.onAllNodes(matcher and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(matcher and isEnabled()).onFirst().also {
            try { it.performScrollTo() } catch (e: AssertionError) { if (e.message?.contains("no parent layout with a Scroll") != true) throw e }
        }
    }
    private fun click(text: String) = ready(hasText(text) and hasClickAction()).performClick()
    private fun back() = ready(hasContentDescription("返回")).performClick()
    private fun shot(name: String) {
        ui.waitForIdle(); Thread.sleep(300)
        File(evidence, "$name.png").outputStream().use {
            InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
    private fun shell(command: String): String {
        val fd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        return FileInputStream(fd.fileDescriptor).bufferedReader().use { it.readText() }.also { fd.close() }
    }
    private fun chooseMeal(title: String) { click("全部聚餐"); click(title); ready(hasText(title, substring = true)) }

    @Test fun catalogScrollSampleOnly() {
        assertEquals("http://127.0.0.1:8084/api/v1", ApiEndpoint.restBaseUrl)
        click("菜谱与食材"); click("菜谱")
        ready(hasContentDescription("番茄炒蛋，详情"))
        click("全部")
        ready(hasContentDescription("酸辣土豆丝，详情"))
        File(evidence, "catalog-memory-before.txt").writeText(shell("dumpsys meminfo com.yanxu.android"))
        shell("dumpsys gfxinfo com.yanxu.android reset")
        repeat(6) { ui.onRoot().performTouchInput { swipeUp(durationMillis = 350) }; ui.waitForIdle() }
        repeat(6) { ui.onRoot().performTouchInput { swipeDown(durationMillis = 350) }; ui.waitForIdle() }
        File(evidence, "catalog-gfxinfo.txt").writeText(shell("dumpsys gfxinfo com.yanxu.android"))
        File(evidence, "catalog-memory-after.txt").writeText(shell("dumpsys meminfo com.yanxu.android"))
        shot("09-full-catalog-after-scroll")
    }

    @Test fun restoredDinnerSeededFriendsRestrictionsAndCatalogScroll() {
        assertTrue(ApiEndpoint.restBaseUrl == "http://127.0.0.1:8084/api/v1")
        val receipts = File(context.getExternalFilesDir(null), "stage6-real-ui").walkTopDown().filter { it.name == "run-receipt.json" }.toList()
        val receipt = JSONObject(receipts.maxBy { it.lastModified() }.readText())
        val mealId = receipt.getLong("mealId")
        assertEquals(mealId, context.getSharedPreferences("food-ui", 0).getLong("current-meal", -1))
        assertEquals("COOKING", api("/meals/$mealId").str("status"))
        ready(hasText(receipt.getString("title"), substring = true))
        shot("01-process-restored-home")
        click("进入做饭空间")
        ready(hasText("退出做饭空间") and hasClickAction())
        shot("02-process-restored-cooking")
        click("退出做饭空间")

        val meals = runBlocking { LocalApi.arrayRequest("/meals").objects() }
        val friends = meals.single { it.str("title") == "阶段6演示·朋友聚餐" }
        chooseMeal(friends.str("title"))
        click("本餐人员"); shot("03-friends-real-people"); back()
        click("进入做饭空间")
        ready(hasText("退出做饭空间") and hasClickAction())
        shot("04-friends-real-waiting")
        click("退出做饭空间")

        val restriction = meals.single { it.getLong("id") == 3L }
        chooseMeal(restriction.str("title"))
        click("本餐人员")
        api("/meals/3").list("participants").forEachIndexed { index, person ->
            ready(hasContentDescription(person.str("displayName") + "；", substring = true)).performClick()
            ui.onNodeWithTag("dining-selected-person").assertIsDisplayed()
            shot("05-restriction-person-${index + 1}")
        }
        back()
        click("本餐菜单")
        ready(hasText("花生", substring = true)); shot("06-hard-conflicts")
        back()
        val soft = meals.single { it.getLong("id") == 4L }
        chooseMeal(soft.str("title")); click("本餐菜单")
        ready(hasText("干辣椒", substring = true)); shot("07-soft-preference")
        back()
        click("菜谱与食材"); click("菜谱")
        ready(hasContentDescription("番茄炒蛋，详情")); shot("08-featured-catalog")
        click("全部")
        ready(hasContentDescription("酸辣土豆丝，详情"))
        File(evidence, "catalog-memory-before.txt").writeText(shell("dumpsys meminfo com.yanxu.android"))
        shell("dumpsys gfxinfo com.yanxu.android reset")
        repeat(6) { ui.onRoot().performTouchInput { swipeUp(durationMillis = 350) }; ui.waitForIdle() }
        repeat(6) { ui.onRoot().performTouchInput { swipeDown(durationMillis = 350) }; ui.waitForIdle() }
        File(evidence, "catalog-gfxinfo.txt").writeText(shell("dumpsys gfxinfo com.yanxu.android"))
        File(evidence, "catalog-memory-after.txt").writeText(shell("dumpsys meminfo com.yanxu.android"))
        shot("09-full-catalog-after-scroll")
        File(evidence, "readback-receipt.json").writeText(JSONObject().put("status", "PASS").put("restoredMealId", mealId)
            .put("server", ApiEndpoint.restBaseUrl).put("writes", "Mainly reads; opening an editable menu can create a draft menu session; no formal menu, procurement or cooking-step mutations")
            .put("performanceScope", "API37 emulator; 6 up + 6 down swipes in real full catalog; not physical-device benchmarking").toString(2))
    }
}
