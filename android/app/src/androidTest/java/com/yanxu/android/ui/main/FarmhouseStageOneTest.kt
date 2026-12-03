package com.yanxu.android.ui.main

import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.MainActivity
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.list
import com.yanxu.android.data.longList
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import com.yanxu.android.data.textList
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDateTime

@RunWith(AndroidJUnit4::class)
class FarmhouseStageOneTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val evidence get() = File(instrumentation.targetContext.getExternalFilesDir(null), "farmhouse-stage1").apply { mkdirs() }

    private fun checkEnvironment() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("farmhouseLive") == "true")
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, com.yanxu.android.data.ApiEndpoint.restBaseUrl)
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

    private fun tapTag(tag: String) = available(hasTestTag(tag) and hasClickAction() and isEnabled()).performClick()
    private fun pickerChoice(tag: String) {
        val matcher = hasTestTag(tag) and hasClickAction()
        ui.onNodeWithTag("meal-people-grid").performScrollToNode(matcher)
        available(matcher).performClick()
    }

    private fun fill(label: String, value: String) {
        val field = available(hasContentDescription(label) and hasSetTextAction())
        if (!field.isDisplayed()) field.performScrollTo()
        field.performTextReplacement(value)
    }

    private fun screenshot(name: String) {
        ui.waitForIdle()
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        File(evidence, "$name.png").outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun profile(name: String, age: String, gender: String, allergies: List<String> = emptyList(),
        dietary: List<String> = emptyList(), dislikes: List<Long> = emptyList()): Long = runBlocking {
        LocalApi.objectRequest("POST", "/profiles", JSONObject()
            .put("displayName", name).put("ageGroup", age).put("gender", gender).put("avatarMode", "AUTO")
            .put("allergies", JSONArray(allergies)).put("dietaryRestrictions", JSONArray(dietary))
            .put("dislikedIngredientIds", JSONArray(dislikes))).getLong("id")
    }

    private fun meal(id: Long) = runBlocking { LocalApi.objectRequest("GET", "/meals/$id") }
    private fun meals() = runBlocking { LocalApi.arrayRequest("/meals").objects() }
    private fun back() = available(hasContentDescription("返回") and hasClickAction()).performClick()
    private fun awaitHome() {
        try {
            available(hasText("全部聚餐") and hasClickAction()).assertIsDisplayed()
        } catch (error: Throwable) {
            runCatching { File(evidence, "failed-save-ui.txt").writeText(ui.onRoot().printToString()) }
            runCatching { screenshot("failed-save") }
            throw error
        }
    }

    @Test
    fun createThenEditRealRosterByIdentity() {
        checkEnvironment()
        val suffix = System.currentTimeMillis().toString().takeLast(6)
        val title = "重构验收聚餐-$suffix"
        val sameName = "同名人员-$suffix"
        val longName = "使用很长称呼来核对圆桌姓名牌和人员选择-$suffix"
        val ingredientId = runBlocking { LocalApi.arrayRequest("/ingredients").objects().first().getLong("id") }
        val first = profile(sameName, "未指定", "UNSPECIFIED", listOf("花生", "自定义旧食材"), listOf("猪肉"), listOf(ingredientId))
        val second = profile(sameName, "青年", "OTHER", listOf("虾"))
        val third = profile(longName, "长者", "FEMALE")
        val more = (1..6).map { profile("聚餐人员$it-$suffix", if (it % 2 == 0) "儿童" else "成人", "UNSPECIFIED") }
        if (meals().isEmpty()) {
            available(hasText("还没有聚餐")).assertIsDisplayed()
            screenshot("01-empty")
        }

        click("新建聚餐")
        tapTag("meal-occasion-duo")
        click("时间、预算与菜数")
        fill("聚餐名称（可选）", title)
        Espresso.closeSoftKeyboard()
        click("应用安排")
        click("调整人员")
        pickerChoice("people-profile-$first")
        pickerChoice("people-profile-$second")
        tapTag("people-confirm")
        screenshot("02-create-two")

        click("选择用餐人员")
        tapTag("people-add-more")
        pickerChoice("people-profile-$third")
        tapTag("people-add-guest")
        fill("称呼", "临时客人-$suffix")
        Espresso.closeSoftKeyboard()
        tapTag("guest-save")
        tapTag("people-confirm")
        click("保留 4 位")
        screenshot("03-create-four")
        tapTag("meal-submit")
        awaitHome()

        val id = meals().single { it.str("title") == title }.getLong("id")
        val created = meal(id)
        val original = created.list("participants")
        assertEquals(4, original.size)
        assertEquals(4, original.map { it.str("participantKey") }.filter(String::isNotBlank).distinct().size)
        assertEquals("双人晚餐", created.str("occasion"))
        assertTrue(LocalDateTime.parse(created.str("serveAt")).isAfter(LocalDateTime.now()))
        assertTrue(created.isNull("targetDishCount"))
        screenshot("04-home-four")

        click("全部聚餐")
        screenshot("05-meal-list")
        tapTag("meal-card-$id")
        click("本餐人员")
        tapTag("people-add-more")
        more.take(5).forEach { pickerChoice("people-profile-$it") }
        tapTag("people-confirm")
        available(hasText("已分 2 桌")).assertExists()
        screenshot("06-nine-two-tables")
        tapTag("meal-submit")
        tapTag("meal-edit-confirm")
        awaitHome()
        assertEquals(9, meal(id).list("participants").size)

        click("编辑本餐")
        click("调整人员")
        val removed = meal(id).list("participants").filter { it.optLong("profileId") !in setOf(first, second) }
        removed.forEach { person ->
            val tag = if (person.isNull("profileId")) "people-guest-${person.str("participantKey")}"
                else "people-profile-${person.getLong("profileId")}"
            pickerChoice(tag)
        }
        tapTag("people-confirm")
        back()
        available(hasText("保存修改？")).assertExists()
        click("继续编辑")
        ui.activityRule.scenario.recreate()
        available(hasText("选择用餐人员") and hasClickAction()).assertExists()
        tapTag("meal-submit")
        tapTag("meal-edit-confirm")
        awaitHome()
        val actual = meal(id).list("participants")
        assertEquals(listOf(first, second), actual.map { it.getLong("profileId") })
        original.filter { it.optLong("profileId") in setOf(first, second) }.zip(actual).forEach { (before, after) ->
            assertEquals(before.str("participantKey"), after.str("participantKey"))
            assertEquals(before.str("ageGroup"), after.str("ageGroup"))
            assertEquals(before.str("gender"), after.str("gender"))
            assertEquals(before.textList("allergies"), after.textList("allergies"))
            assertEquals(before.textList("dietaryRestrictions"), after.textList("dietaryRestrictions"))
            assertEquals(before.longList("dislikedIngredientIds"), after.longList("dislikedIngredientIds"))
        }
        File(evidence, "meal-id.txt").writeText(id.toString())
        screenshot("07-home-two")
        click("菜谱")
        available(hasText("管理菜谱") and hasClickAction()).assertExists()
        click("我的")
        click("人员档案")
        available(hasText("新建档案") and hasClickAction()).assertExists()
        screenshot("08-profiles")
    }

    @Test
    fun compactLayoutKeepsKeyboardAndActionsUsable() {
        checkEnvironment()
        click("新建聚餐")
        click("添加一位")
        available(hasTestTag("people-confirm")).assertIsDisplayed()
        tapTag("people-add-guest")
        val name = available(hasContentDescription("称呼") and hasSetTextAction())
        if (!name.isDisplayed()) name.performScrollTo()
        name.performClick()
        name.performTextInput("小屏大字验证")
        available(hasTestTag("guest-save")).assertIsDisplayed()
        screenshot("09-compact-keyboard")
        tapTag("guest-save")
        tapTag("people-confirm")
        available(hasTestTag("meal-submit")).assertIsDisplayed()
        screenshot("10-compact-create")
        back()
        click("放弃修改")
        available(hasText("我的") and hasClickAction()).assertExists()
    }
}
