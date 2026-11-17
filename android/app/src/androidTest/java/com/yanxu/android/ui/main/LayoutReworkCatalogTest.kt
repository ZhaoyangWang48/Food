package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.MainActivity
import com.yanxu.android.data.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class LayoutReworkCatalogTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun checkEnvironment() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage2") == "true")
        assumeTrue(ApiEndpoint.restBaseUrl == "http://127.0.0.1:8089/api/v1")
    }

    private fun available(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        try { ui.waitUntil(30_000) { ui.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() } }
        catch (failure:Throwable) {
            val output=File(instrumentation.targetContext.getExternalFilesDir(null),"layout-rework-stage2").apply { mkdirs() }
            File(output,"catalog-failure.txt").writeText("$matcher\n"+ui.onRoot().printToString())
            instrumentation.uiAutomation.takeScreenshot()?.let { frame -> File(output,"catalog-failure.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG,100,it) } }
            throw failure
        }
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
        ui.waitUntil(30_000) {
            ui.onAllNodes(hasText("正在提交",substring=true)).fetchSemanticsNodes().isEmpty()
        }
        ui.waitForIdle()
        Thread.sleep(600)
        val output = File(instrumentation.targetContext.getExternalFilesDir(null), "layout-rework-stage2").apply { mkdirs() }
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
            click("全部菜谱")
            fill("搜索菜名", "没有匹配的菜谱-${UUID.randomUUID()}")
            available(hasText("当前范围没有匹配菜谱。")).assertExists()
            screenshot("06-empty-catalog-search")
            fill("搜索菜名", name)
            assertTrue(original.str("assetKey").isBlank())
            available(hasText(name) and isEnabled()).assertExists()
            screenshot("06-long-recipe-fallback")
            click(name)
            fill("菜名", "$name 已修改")
            click("核对")
            available(hasText("食材清单")).assertExists()
            screenshot("08-recipe-review")
            click("保存菜谱草稿")
            available(hasText("发布已保存的菜谱") and isEnabled()).assertExists()
            val saved = runBlocking { LocalApi.objectRequest("GET", "/recipes/$id") }
            assertEquals("$name 已修改", saved.getString("name"))
            assertEquals("DRAFT", saved.getString("status"))
            assertTrue(saved.getLong("version") > original.getLong("version"))

            click("版本与管理")
            click("查看历史版本")
            available(hasText("历史版本")).assertExists()
            val versions = runBlocking { LocalApi.arrayRequest("/recipes/$id/versions").objects() }
            assertEquals(listOf(id), versions.map { it.getLong("id") })
            available(hasText("版本 ${versions.single().optInt("versionNumber")} · 草稿") and hasClickAction()).assertExists()
            screenshot("07-recipe-versions")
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
        available(hasText("更新后 $expected $unit")).assertExists()
        screenshot("09-inventory-adjustment")
        click("返回库存")
        click("返回库存")
        back()

        click("食材行情")
        fill("搜索食材", "番茄")
        click("番茄")
        available(hasText("季节参考", substring = true)).assertExists()
        screenshot("10-market-source")
    }

    @Test fun profileAvatarAndUnifiedRestrictionsPreserveLegacySources() {
        checkEnvironment()
        val suffix = UUID.randomUUID().toString().take(6)
        val name = "整改二期人员-$suffix"
        val ingredients = runBlocking { LocalApi.arrayRequest("/ingredients").objects() }
        val tomato = ingredients.first { it.str("name") == "番茄" }
        val egg = ingredients.first { it.str("name") == "鸡蛋" }
        val original = runBlocking { LocalApi.objectRequest("POST", "/profiles", JSONObject()
            .put("displayName", name).put("ageGroup", "成人").put("gender", "UNSPECIFIED").put("avatarMode", "AUTO")
            .put("allergies", JSONArray(listOf("花生"))).put("dietaryRestrictions", JSONArray(listOf("猪肉")))
            .put("dislikedIngredientIds", JSONArray(listOf(tomato.getLong("id"))))) }
        val id = original.getLong("id")
        click("我的")
        click("人员档案")
        if (ui.onAllNodes(hasContentDescription("搜索称呼") and hasSetTextAction()).fetchSemanticsNodes().isNotEmpty()) {
            fill("搜索称呼", name)
        }
        val card = available(hasTestTag("profile-$id") and hasClickAction())
        if (!card.isDisplayed()) card.performScrollTo()
        screenshot("04-profile-list")
        card.performClick()
        click("禁食")
        available(hasText("过敏：花生")).assertExists()
        available(hasText("明确禁食：猪肉")).assertExists()
        screenshot("04-profile-details")
        click("编辑档案")
        fill("称呼", "$name 已编辑")
        click("换头像")
        click("自己选")
        val avatarKey = personAvatarChoices.keys.last()
        val avatar = available(hasTestTag(avatarKey) and hasClickAction())
        if (!avatar.isDisplayed()) avatar.performScrollTo()
        avatar.performClick()
        screenshot("05-avatar-picker")
        click("使用这个头像")
        click("禁食")
        // The ingredient tile is not composed until its lazy-grid item is in view.
        // Wait for the loaded catalog header before resolving the stable ingredient key.
        available(hasText("常见") and hasClickAction())
        available(hasTestTag("restriction-catalog")).performScrollToKey(egg.getLong("id"))
        val eggChoice = available(hasTestTag("restriction-ingredient-${egg.getLong("id")}") and hasClickAction())
        eggChoice.performClick()
        screenshot("05-restriction-picker")
        available(hasTestTag("restriction-catalog")).performScrollToIndex(0)
        click("已选与手动填写")
        available(hasText("不喜欢（软偏好）")).assertExists()
        screenshot("05-restriction-sources")
        click("完成")
        click("保存禁食")
        click("更多偏好")
        fill("菜系偏好（逗号分隔）", "家常菜")
        fill("口味偏好（逗号分隔）", "清淡")
        screenshot("04-profile-editor")
        click("保存档案")
        fun readProfile() = runBlocking { LocalApi.arrayRequest("/profiles").objects().first { it.getLong("id") == id } }
        ui.waitUntil(30_000) { readProfile().str("displayName") == "$name 已编辑" }
        val saved = readProfile()
        assertEquals(listOf("花生"), saved.personTextValues("allergies"))
        assertEquals(setOf("猪肉", "鸡蛋"), saved.personTextValues("dietaryRestrictions").toSet())
        assertEquals(listOf(tomato.getLong("id")), saved.longList("dislikedIngredientIds"))
        assertEquals("MANUAL", saved.str("avatarMode")); assertEquals(avatarKey, saved.str("avatarKey"))
        assertEquals(listOf("清淡"), saved.personTextValues("flavorPreferences"))
        assertTrue(saved.getLong("version") > original.getLong("version"))
        receipt("profile-roundtrip", JSONObject().put("profileId", id).put("saved", saved))
        available(hasText("新建档案") and hasClickAction()).assertIsDisplayed()
        // API commit can precede the editor's successful-close frame.
        ui.waitUntil(30_000) {
            ui.onAllNodes(hasContentDescription("称呼") and hasSetTextAction()).fetchSemanticsNodes().isEmpty() &&
                ui.onAllNodes(hasText("编辑档案") and hasClickAction()).fetchSemanticsNodes().isEmpty()
        }
        available(hasContentDescription("返回") and hasClickAction()).performClick()
        click("用餐偏好")
        available(hasText("默认场合")).assertExists()
        screenshot("16-meal-preferences")
    }

    @Test fun libraryAddsPublishedCustomRecipeToChosenMealDraftOnly() {
        checkEnvironment()
        val suffix = UUID.randomUUID().toString().take(6)
        val recipeName = "整改二期自定义家常鸡蛋-$suffix"
        val mealName = "整改二期从菜谱加入-$suffix"
        val recipe = runBlocking {
            val egg = LocalApi.arrayRequest("/ingredients").objects().first { it.str("name") == "鸡蛋" }
            val part = JSONObject().put("ingredientId", egg.getLong("id")).put("displayName", "鸡蛋")
                .put("quantity", 1).put("unit", egg.str("baseUnit"))
            val step = JSONObject().put("stepOrder", 1).put("shortTitle", "核对后装盘")
                .put("instructionText", "核对食材后装盘").put("durationSeconds", 60).put("activeCook", true)
                .put("dependsOnOrders", JSONArray())
            val draft = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", recipeName).put("servings", 2)
                .put("ingredients", JSONArray(listOf(part))).put("steps", JSONArray(listOf(step))))
            LocalApi.objectRequest("POST", "/recipes/${draft.getLong("id")}/publish")
        }
        val meal = runBlocking { LocalApi.objectRequest("POST", "/meals", JSONObject().put("title", mealName)
            .put("occasion", "家庭聚餐").put("serveAt", LocalDate.now().plusDays(1).atTime(18, 30).toString())
            .put("restrictionsConfirmed", true).put("targetDishCount", 2)
            .put("guests", JSONArray(listOf("阿禾", "小满").map { JSONObject().put("displayName", it).put("ageGroup", "成人") }))) }
        click("菜谱"); click("全部菜谱"); fill("搜索菜名", recipeName); click(recipeName)
        click("加入本餐")
        click(mealName)
        screenshot("06-select-meal-for-recipe")
        click("加入菜单草稿")
        available(hasText("就做这一桌") and isEnabled()).assertExists()
        val id = meal.getLong("id")
        val draft = runBlocking { LocalApi.objectRequest("GET", "/meals/$id/menu-sessions/latest") }
        assertEquals("ALL", draft.str("recipeScope"))
        assertEquals(listOf(recipe.getLong("id")), draft.list("items").map { it.getLong("recipeId") })
        assertFalse(draft.list("items").single().optBoolean("locked"))
        assertTrue(runBlocking { LocalApi.objectRequest("GET", "/meals/$id") }.list("items").isEmpty())
        screenshot("06-library-added-menu-draft")
        receipt("library-add-draft", JSONObject().put("mealId", id).put("recipeId", recipe.getLong("id")).put("draft", draft).put("formalMenuEmpty", true))
    }

    private fun receipt(name: String, json: JSONObject) {
        val output = File(instrumentation.targetContext.getExternalFilesDir(null), "layout-rework-stage2").apply { mkdirs() }
        File(output, "$name.json").writeText(json.toString(2))
    }

    @Test fun settingsCheckTheActualEndpointAndRevealHelp() {
        checkEnvironment()
        fun back() = available(hasContentDescription("返回") and hasClickAction()).performClick()
        click("我的")
        screenshot("12-my")
        click("帮助与连接")
        click("连接与版本")
        click("检测填写的地址")
        available(hasText("连接正常")).assertExists()
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        screenshot("12-connection")
        back()
        click("AI 助手用量")
        available(hasText("累计使用")).assertExists()
        screenshot("12-ai-usage")
        back()
        click("使用帮助与隐私")
        click("如何安排一顿聚餐")
        available(hasText("确认人员与用餐安排", substring = true)).assertExists()
        screenshot("12-help")
    }
}
