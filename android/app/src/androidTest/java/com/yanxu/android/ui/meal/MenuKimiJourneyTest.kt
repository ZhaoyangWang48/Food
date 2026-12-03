package com.yanxu.android.ui.meal

import android.os.Build
import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.MainActivity
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.io.File

class MenuKimiJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()

    @Test fun createMealRequestsKimiAndShowsTheResultAboveThreeDishes() {
        val expected = InstrumentationRegistry.getArguments().getString("menuKimiExpected")
        assumeTrue(expected in setOf("READY", "FAILED", "UNAVAILABLE", "IDLE"))
        val useAi = expected != "IDLE"
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".review"))
        ApiEndpoint.initialize(context)
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        if (Build.VERSION.SDK_INT >= 37) instrument.uiAutomation.grantRuntimePermission(context.packageName, "android.permission.ACCESS_LOCAL_NETWORK")
        val store = AccountSessionStore(context)
        val previous = runBlocking {
            try { store.load()?.let { AccountApi().restore(it) } }
            catch (e: ApiException) { if (e.status == 401) null else throw e }
        }
        try {
            val profiles = runBlocking {
                val session = AccountApi().register("menu-${UUID.randomUUID().toString().take(12)}", "menu-review-test")
                store.save(session)
                LocalApi.setAccountSession(session.token)
                ApiEndpoint.setAccountScope(session.account.id)
                LocalApi.objectRequest("POST", "/kitchens", JSONObject().put("name", "家庭厨房").put("stoveBurners", 2)
                    .put("woks", 1).put("steamers", 1).put("riceCookers", 1).put("ovens", 1))
                listOf("小满", "阿禾").map { name -> LocalApi.objectRequest("POST", "/profiles",
                    JSONObject().put("displayName", name).put("ageGroup", "成人")).getLong("id") }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                click(hasText("新建聚餐"))
                click(hasTestTag("meal-people-picker"))
                for (profile in profiles) {
                    val person = hasTestTag("people-profile-$profile")
                    node(hasTestTag("meal-people-grid")).performScrollToNode(person)
                    click(person)
                }
                click(hasTestTag("people-confirm"))
                node(hasText("自己搭") and isEnabled()).assertIsDisplayed()
                ui.onNodeWithText("请 Kimi 搭配").assertDoesNotExist()
                if (expected == "READY") acceptanceEvidence("menu-01-create-kimi")
                click(hasText(if (useAi) "AI搭" else "自己搭"))
                node(hasText("这一桌吃什么")).assertIsDisplayed()
                // Drive the Compose frame clock through navigation, session creation and polling.
                // A synchronous HTTP loop here leaves the guest list's transition on its first frame.
                try {
                    ui.waitUntil(110_000) {
                        (!useAi || ui.onAllNodesWithTag("menu-kimi-status").fetchSemanticsNodes().isNotEmpty()) &&
                            ui.onAllNodes(hasText("就做这一桌") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                    }
                } catch (error: ComposeTimeoutException) {
                    throw AssertionError("等待 Kimi 菜单结束时的界面\n" + ui.onRoot().printToString(), error)
                }
                val mealId = runBlocking { LocalApi.arrayRequest("/meals").getJSONObject(0).getLong("id") }
                val draft = runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId/menu-sessions/latest") }
                assertEquals(draft.str("message"), expected, draft.str("runStatus"))
                val dishes = draft.list("items")
                assertEquals(3, dishes.size)
                if (useAi) node(hasText(draft.getString("message"))).assertIsDisplayed()
                else ui.onNodeWithTag("menu-kimi-status").assertDoesNotExist()
                node(hasContentDescription("${dishes.first().str("name")}，详情")).assertIsDisplayed()
                node(hasText("就做这一桌") and isEnabled()).assertIsDisplayed()
                ui.onNodeWithText("菜单已调整").assertDoesNotExist()
                acceptanceEvidence("menu-02-${expected!!.lowercase()}")
                val last = node(hasContentDescription("${dishes.last().str("name")}，详情"))
                if (!last.isDisplayed()) last.performScrollTo()
                last.assertIsDisplayed()
                if (expected == "READY") checkPhotoAndUsage(context, mealId)
                if (expected == "IDLE") {
                    click(hasText("调整搭配"))
                    node(hasText("这次想怎么调整？")).assertIsDisplayed()
                    acceptanceEvidence("menu-07-adjust-options")
                    click(hasText("便宜些"))
                    node(hasTestTag("menu-apply-adjustment") and isEnabled()).assertIsDisplayed()
                    node(hasText("AI搭") and isEnabled()).assertIsDisplayed()
                    acceptanceEvidence("menu-08-adjust-preview")
                    click(hasTestTag("menu-apply-adjustment"))
                    ui.waitUntil(20_000) {
                        ui.onAllNodesWithText("调整建议预览").fetchSemanticsNodes().isEmpty() &&
                            runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId/menu-sessions/latest")
                                .getLong("version") > draft.getLong("version") }
                    }
                    val adjusted = runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId/menu-sessions/latest") }
                    val first = adjusted.list("items").first()
                    node(hasContentDescription("${first.str("name")}，详情")).performScrollTo().assertIsDisplayed()
                    acceptanceEvidence("menu-09-adjust-applied")
                }
                if (expected == "FAILED") {
                    click(hasText("重试"))
                    ui.waitUntil(110_000) {
                        ui.onAllNodes(hasTestTag("menu-kimi-status") and hasAnyDescendant(hasText("AI搭")))
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    val recovered = runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId/menu-sessions/latest") }
                    assertEquals("READY", recovered.str("runStatus"))
                    node(hasText(recovered.getString("message"))).performScrollTo().assertIsDisplayed()
                    acceptanceEvidence("menu-03-retry-ready")
                }
                if (expected == "UNAVAILABLE") node(hasText("重试")).assertExists()
            }
        } finally {
            runBlocking {
                if (previous == null) store.clear() else store.save(previous)
                LocalApi.setAccountSession(previous?.token)
                ApiEndpoint.setAccountScope(previous?.account?.id)
            }
        }
    }

    private fun checkPhotoAndUsage(context: Context, mealId: Long) {
        click(hasText("就做这一桌"))
        click(hasText("确认菜单，去采购"))
        node(hasText("采购清单")).assertIsDisplayed()
        val file = File.createTempFile("menu-photo-", ".jpg", context.cacheDir)
        val photoId = try {
            context.assets.open("recipe_photos/tomato_egg.jpg").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            runBlocking { LocalApi.uploadPhoto(context, mealId, Uri.fromFile(file)).getLong("id") }
        } finally { file.delete() }
        click(hasContentDescription("返回"))
        node(hasText("查看采购清单"))
        click(hasContentDescription("返回"))
        click(hasText("更多本餐操作"))
        click(hasText("照片与营养"))
        click(hasText("照片 1"))
        click(hasText("开始识图"))
        val fill = node(hasText("填入"))
        fill.performScrollTo().assertIsDisplayed()
        val analysis = runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId/photos/$photoId/analysis") }
        assertEquals("READY", analysis.str("status"))
        acceptanceEvidence("menu-04-fenced-vision")
        fill.performClick()
        click(hasText("1 份"))
        click(hasText("保存记录"))
        node(hasText("查看本餐营养")).performScrollTo().assertIsDisplayed()
        val nutrition = runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId/nutrition") }
        assertEquals(analysis.getLong("candidateRecipeId"), nutrition.list("entries").single().getLong("recipeId"))
        acceptanceEvidence("menu-05-filled-photo")

        click(hasContentDescription("返回"))
        click(hasText("我的"))
        click(hasText("帮助与连接"))
        click(hasText("识图与建议用量"))
        node(hasText("累计使用")).assertIsDisplayed()
        node(hasText("今日使用")).assertIsDisplayed()
        ui.onAllNodesWithText("2 次").assertCountEquals(2)
        val usage = runBlocking { LocalApi.objectRequest("GET", "/ai/usage") }
        assertEquals(2, usage.getInt("recordedRequests"))
        assertEquals(2, usage.getJSONObject("today").getInt("recordedRequests"))
        assertTrue(usage.getLong("promptTokens") > 0L)
        assertEquals(usage.getLong("promptTokens"), usage.getJSONObject("today").getLong("promptTokens"))
        acceptanceEvidence("menu-06-combined-usage")
    }

    private fun node(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(matcher).onLast()
    }

    private fun click(matcher: SemanticsMatcher) {
        val item = node(matcher and hasClickAction() and isEnabled())
        if (!item.isDisplayed()) item.performScrollTo()
        item.performClick()
    }
}
