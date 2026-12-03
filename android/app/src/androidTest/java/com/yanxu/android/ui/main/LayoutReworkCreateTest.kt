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
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LayoutReworkCreateTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrument = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrument.targetContext.getExternalFilesDir(null), "layout-rework-create").apply { mkdirs() }
    private fun node(m: SemanticsMatcher): SemanticsNodeInteraction {
        ui.waitUntil(30_000) { ui.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() }
        return ui.onAllNodes(m).onLast()
    }
    private fun click(m: SemanticsMatcher) {
        val n = node(m and hasClickAction() and isEnabled())
        if (!n.isDisplayed()) n.performScrollTo()
        n.performClick()
    }
    private fun click(text: String) = click(hasText(text))
    private fun openCreation() {
        val create = hasText("新建聚餐") and hasClickAction()
        val more = (hasText("更多本餐操作") or hasContentDescription("更多本餐操作")) and hasClickAction()
        node(create or more)
        if (ui.onAllNodes(create).fetchSemanticsNodes().isEmpty()) click(more)
        click(create)
    }
    private fun restoreLocalAccount() = runBlocking {
        val saved = AccountSessionStore(instrument.targetContext).load() ?: return@runBlocking
        val session = AccountApi().restore(saved)
        ApiEndpoint.setAccountScope(session.account.id)
        LocalApi.setAccountSession(session.token)
    }
    private fun shot(name: String) {
        ui.waitForIdle()
        instrument.waitForIdleSync()
        Thread.sleep(300) // Allow the emulator's compositor to present the stable Compose frame.
        val bitmap = checkNotNull(instrument.uiAutomation.takeScreenshot())
        File(evidence, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    @Test fun existingPeopleCreateAndLoadMenuWithoutLosingTheNewMeal() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage1") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        restoreLocalAccount()
        val ids = runBlocking { LocalApi.arrayRequest("/profiles").objects().take(2).map { it.getLong("id") } }
        assertEquals(2, ids.size)
        openCreation()
        click(hasTestTag("meal-people-picker"))
        ui.waitUntil(30_000) { ui.onNodeWithTag("meal-people-grid").fetchSemanticsNode().children.isNotEmpty() }
        ids.forEach { id ->
            val match = hasTestTag("people-profile-$id")
            ui.onNodeWithTag("meal-people-grid").performScrollToNode(match)
            click(match)
        }
        click(hasTestTag("people-confirm"))
        click("时间、预算与菜数")
        val title = "创建耗时验证-${UUID.randomUUID().toString().take(6)}"
        val field = node(hasContentDescription("聚餐名称（可选）") and hasSetTextAction())
        if (!field.isDisplayed()) field.performScrollTo()
        field.performTextReplacement(title)
        Espresso.closeSoftKeyboard()
        click("应用安排")
        val started = android.os.SystemClock.elapsedRealtime()
        click(hasTestTag("meal-submit"))
        node(hasText("这一桌吃什么"))
        val navigationMs = android.os.SystemClock.elapsedRealtime() - started
        node(hasText("就做这一桌"))
        val readyMs = android.os.SystemClock.elapsedRealtime() - started
        val created = runBlocking { LocalApi.arrayRequest("/meals").objects().single { it.str("title") == title } }
        val meal = runBlocking { LocalApi.objectRequest("GET", "/meals/${created.getLong("id")}") }
        assertEquals(2, meal.list("participants").size)
        File(evidence, "create-timing.json").writeText(JSONObject().put("mealId", created.getLong("id"))
            .put("navigationMs", navigationMs).put("menuReadyMs", readyMs).toString(2))
        shot("create-timing-ready")
    }
    @Test fun peopleCountsDateKeyboardAndCreateContinueToMenu() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("layoutReworkStage1") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        restoreLocalAccount()
        val names = listOf("小王", "阿宁", "外婆", "小禾", "小李", "阿敏", "外公", "阿梅", "长称呼同名适配来宾")
        val genders = listOf("MALE", "FEMALE", "FEMALE", "MALE", "MALE", "FEMALE", "MALE", "FEMALE", "UNSPECIFIED")
        val ids = runBlocking { names.mapIndexed { index, name ->
            LocalApi.objectRequest("POST", "/profiles", JSONObject().put("displayName", name)
                .put("ageGroup", if (index == 2 || index == 6) "长者" else if (index == 3) "儿童" else "成人")
                .put("gender", genders[index]).put("avatarMode", "AUTO")).getLong("id")
        } }
        openCreation()
        node(hasTestTag("meal-more-arrangements")).assertIsDisplayed()
        node(hasTestTag("meal-submit")).assertIsDisplayed()
        shot("01-create-empty")
        var selected = 0
        for (count in listOf(1, 4, 8, 9)) {
            click(hasTestTag("meal-people-picker"))
            if (selected > 0) click(hasTestTag("people-add-more"))
            ui.waitUntil(30_000) {
                ui.onNodeWithTag("meal-people-grid").fetchSemanticsNode().children.isNotEmpty()
            }
            for (index in selected until count) {
                val match = hasTestTag("people-profile-${ids[index]}")
                ui.onNodeWithTag("meal-people-grid").performScrollToNode(match)
                click(match)
            }
            shot("picker-$count")
            click(hasTestTag("people-confirm"))
            node(hasText("$count 位 · 添加或调整")).assertIsDisplayed()
            node(hasTestTag("meal-submit")).assertIsDisplayed()
            node(hasTestTag("meal-more-arrangements")).assertIsDisplayed()
            shot("create-$count-people")
            selected = count
        }
        click("下一桌")
        shot("create-second-table")
        click("时间、预算与菜数")
        click(hasTestTag("meal-day-tomorrow"))
        val title = "整改一期创建-${UUID.randomUUID().toString().take(6)}"
        val field = node(hasContentDescription("聚餐名称（可选）") and hasSetTextAction())
        if (!field.isDisplayed()) field.performScrollTo()
        field.performClick()
        field.performTextReplacement(title)
        field.performScrollTo()
        ui.onNodeWithText("应用安排").assertIsDisplayed()
        shot("create-keyboard")
        Espresso.closeSoftKeyboard()
        val budget = node(hasContentDescription("预算（元，可不填）") and hasSetTextAction())
        budget.performScrollTo().performTextReplacement("88.50")
        Espresso.closeSoftKeyboard()
        repeat(4) { click(hasTestTag("meal-dishes-increase")) }
        click("应用安排")
        val back = node(hasContentDescription("返回") and hasClickAction())
        ui.waitUntil(15_000) { back.isDisplayed() }
        back.performClick()
        node(hasText("保存修改？")).assertIsDisplayed()
        node(hasText("放弃修改")).assertIsDisplayed()
        shot("create-unsaved")
        click("继续编辑")
        click(hasTestTag("meal-submit"))
        node(hasText("这一桌吃什么")).assertIsDisplayed()
        val created = runBlocking { LocalApi.arrayRequest("/meals").objects().single { it.str("title") == title } }
        val meal = runBlocking { LocalApi.objectRequest("GET", "/meals/${created.getLong("id")}") }
        assertEquals(9, meal.list("participants").size)
        assertEquals(names, meal.list("participants").map { it.str("displayName") })
        assertEquals(0, "88.50".toBigDecimal().compareTo(meal.str("budgetAmount").toBigDecimal()))
        assertEquals(4, meal.getInt("targetDishCount"))
        assertTrue(meal.str("serveAt").startsWith(java.time.LocalDate.now().plusDays(1).toString()))
        File(evidence, "created-meal.json").writeText(meal.toString(2))
    }
}
