package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.MainActivity
import com.yanxu.android.data.ApiEndpoint
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.numberText
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class FarmhouseCatalogStageTwoTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun checkEnvironment() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("farmhouseStage2") == "true")
        assumeTrue(ApiEndpoint.restBaseUrl == "http://127.0.0.1:8089/api/v1")
    }

    private fun available(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(matcher).onLast()
    }

    private fun click(text: String) {
        val node = available(hasText(text) and hasClickAction() and isEnabled())
        if (!node.isDisplayed()) node.performScrollTo()
        node.performClick()
    }

    private fun fill(label: String, value: String) {
        val field = available(hasContentDescription(label) and hasSetTextAction())
        if (!field.isDisplayed()) field.performScrollTo()
        field.performTextReplacement(value)
        Espresso.closeSoftKeyboard()
    }

    private fun screenshot(name: String) {
        ui.waitForIdle()
        Thread.sleep(250)
        val output = File(instrumentation.targetContext.getExternalFilesDir(null), "farmhouse-stage2").apply { mkdirs() }
        val image = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(output, "$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun recipeDetailsAndSavedDraftUseRealCatalogVersions() {
        checkEnvironment()
        val name = "春日厨房里的慢火家常菜与自定义长菜名分行验证-${UUID.randomUUID().toString().take(8)}"
        val original = runBlocking { LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", name)) }
        val id = original.getLong("id")
        try {
            click("菜谱")
            click("番茄炒蛋")
            click("做法")
            available(hasText("完成判断", substring = true)).assertExists()
            screenshot("06-recipe-detail")
            available(hasContentDescription("返回") and hasClickAction()).performClick()

            click("管理菜谱")
            click("全部")
            fill("搜索菜名", "没有匹配的菜谱-${UUID.randomUUID()}")
            available(hasText("当前范围没有匹配菜谱")).assertExists()
            screenshot("06-empty-catalog-search")
            available(hasContentDescription("清空搜索") and hasClickAction()).performClick()
            ui.onNodeWithContentDescription("清空搜索").assertDoesNotExist()
            fill("搜索菜名", name)
            assertTrue(original.str("assetKey").isBlank())
            available(hasText(name) and isEnabled()).assertExists()
            screenshot("06-long-recipe-fallback")
            click(name)
            fill("菜名", "$name 已修改")
            click("核对")
            available(hasText("发布前核对")).assertExists()
            screenshot("08-recipe-review")
            click("保存菜谱草稿")
            available(hasText("发布已保存的菜谱") and isEnabled()).assertExists()
            val saved = runBlocking { LocalApi.objectRequest("GET", "/recipes/$id") }
            assertEquals("$name 已修改", saved.getString("name"))
            assertEquals("DRAFT", saved.getString("status"))
            assertTrue(saved.getLong("version") > original.getLong("version"))

            click("菜谱管理")
            click("查看修改记录")
            available(hasText("草稿 · 正在查看") and hasClickAction()).assertExists()
            val versions = runBlocking { LocalApi.arrayRequest("/recipes/$id/versions").objects() }
            assertEquals(listOf(id), versions.map { it.getLong("id") })
        } finally {
            runBlocking { LocalApi.objectRequest("DELETE", "/recipes/$id") }
        }
    }

    @Test fun kitchenIngredientInventoryAndMarketReadTheLiveCatalog() {
        checkEnvironment()
        val ingredient = runBlocking { LocalApi.arrayRequest("/ingredients").objects().first { it.str("name") == "番茄" } }
        val stock = runBlocking { LocalApi.arrayRequest("/inventory").objects().first { it.getLong("ingredientId") == ingredient.getLong("id") } }
        val unit = stock.str("unit")
        val expected = numberText(stock.str("quantity").toBigDecimal().plus(java.math.BigDecimal.ONE).toPlainString())
        fun back() = available(hasContentDescription("返回") and hasClickAction()).performClick()

        click("我的")
        click("我的厨房")
        available(hasContentDescription("增加灶眼")).assertExists()
        screenshot("09-kitchen")
        back()

        click("标准食材")
        fill("搜索名称或别名", "番茄")
        click("番茄")
        available(hasText("基础单位 · ${ingredient.str("baseUnit")}")).assertExists()
        screenshot("08-standard-ingredient")
        back()
        back()

        click("食材库存")
        fill("搜索库存食材", "番茄")
        click("番茄")
        fill("调整数量（$unit）", "1")
        fill("调整原因", "核对库存预览")
        available(hasText("$expected $unit")).assertExists()
        screenshot("09-inventory-adjustment")
        click("返回库存")
        click("返回库存")
        back()

        click("食材行情")
        click("渠道")
        click("超市零售")
        fill("搜索食材", "番茄")
        click("番茄")
        available(hasText("季节参考", substring = true)).assertExists()
        screenshot("10-market-source")
    }

    @Test fun settingsCheckTheActualEndpointAndRevealHelp() {
        checkEnvironment()
        fun back() = available(hasContentDescription("返回") and hasClickAction()).performClick()
        click("我的")
        click("连接与版本")
        click("检测填写的地址")
        available(hasText("连接正常")).assertExists()
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        screenshot("12-connection")
        back()
        click("AI 助手用量")
        click("查看参考用量")
        available(hasText("累计已记录", substring = true)).assertExists()
        screenshot("12-ai-usage")
        back()
        click("使用帮助与隐私")
        click("如何安排一顿聚餐")
        available(hasText("确认人员与用餐安排", substring = true)).assertExists()
        screenshot("12-help")
    }
}
