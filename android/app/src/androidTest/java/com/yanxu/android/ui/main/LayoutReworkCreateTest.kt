package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
        val ids = runBlocking { LocalApi.arrayRequest("/profiles").objects().take(2).map { it.getLong("id") } }
        assertEquals(2, ids.size)
        click("新建聚餐")
        click(hasTestTag("meal-people-picker"))
        ui.waitUntil(30_000) { ui.onNodeWithTag("meal-people-grid").fetchSemanticsNode().children.isNotEmpty() }
        ids.forEach { id ->
            val match = hasTestTag("people-profile-$id")
            ui.onNodeWithTag("meal-people-grid").performScrollToNode(match)
            click(match)
        }
        click(hasTestTag("people-confirm"))
        click("聚餐名称，具体时间，预算？")
        val title = "创建耗时验证-${UUID.randomUUID().toString().take(6)}"
        val field = node(hasContentDescription("聚餐名称") and hasSetTextAction())
        if (!field.isDisplayed()) field.performScrollTo()
        field.performTextReplacement(title)
        Espresso.closeSoftKeyboard()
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
        val names = listOf("小王", "阿宁", "外婆", "小禾", "小李", "阿敏", "外公", "阿梅", "长称呼同名适配来宾")
        val genders = listOf("MALE", "FEMALE", "FEMALE", "MALE", "MALE", "FEMALE", "MALE", "FEMALE", "UNSPECIFIED")
        val ids = runBlocking { names.mapIndexed { index, name ->
            LocalApi.objectRequest("POST", "/profiles", JSONObject().put("displayName", name)
                .put("ageGroup", if (index == 2 || index == 6) "长者" else if (index == 3) "儿童" else "成人")
                .put("gender", genders[index]).put("avatarMode", "AUTO")).getLong("id")
        } }
        click("新建聚餐")
        node(hasTestTag("meal-day-tomorrow")).assertIsDisplayed()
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
            if (count <= 8) node(hasTestTag("meal-day-tomorrow")).assertIsDisplayed()
            shot("create-$count-people")
            selected = count
        }
        click("下一桌")
        shot("create-second-table")
        click(hasTestTag("meal-day-tomorrow"))
        click("聚餐名称，具体时间，预算？")
        val title = "整改一期创建-${UUID.randomUUID().toString().take(6)}"
        val field = node(hasContentDescription("聚餐名称") and hasSetTextAction())
        if (!field.isDisplayed()) field.performScrollTo()
        field.performClick()
        field.performTextReplacement(title)
        ui.waitUntil(15_000) {
            ViewCompat.getRootWindowInsets(ui.activity.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) == true
        }
        field.performScrollTo()
        shot("create-keyboard")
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
        File(evidence, "created-meal.json").writeText(meal.toString(2))
    }
}
