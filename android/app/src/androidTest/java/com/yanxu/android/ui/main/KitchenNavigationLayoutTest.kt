package com.yanxu.android.ui.main

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.*
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.RecipePhoto
import com.yanxu.android.ui.cooking.ScheduleScreen
import com.yanxu.android.ui.cooking.CookingSpace
import com.yanxu.android.ui.meal.MealOverview
import com.yanxu.android.ui.settings.SettingsScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class KitchenNavigationLayoutTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private val store = ViewModelStore()

    private fun model(plan: ScheduleData? = null, dishes: List<MenuItem> = emptyList(), stockShortage: Boolean = false): FoodViewModel {
        val meal = MealData(17, "周末家宴", "家宴", "", null, "READY", 1, true, emptyList(), dishes,
            MealCapabilities(false, "", false, "", !stockShortage, "", plan?.state == "ACTIVE" && !stockShortage,
                if (stockShortage) "库存不足" else "请先生成并采用排程", stockShortage))
        val repo = object : FoodRepository() {
            override suspend fun meals() = listOf(meal)
            override suspend fun meal(id: Long) = meal
            override suspend fun shopping(id: Long) = ShoppingData(null, "OPEN", emptyList(), null, 0, false)
            override suspend fun schedule(id: Long) = plan ?: ScheduleData(id, 1, null, null, "", "", "NONE", null, "", "", null, emptyList())
        }
        lateinit var vm: FoodViewModel
        ui.runOnUiThread {
            vm = FoodViewModel(ui.activity.application as Application, repo)
            store.put("kitchen-nav", vm)
        }
        ui.waitUntil(5000) { vm.state.meal?.id == 17L }
        return vm
    }

    @After fun dispose() { ui.runOnUiThread { store.clear() } }

    @Test fun readyMealActionsStayVisibleOnAShortPhone() {
        val vm = model()
        var destination = ""
        ui.setContent { FarmhouseTheme { Box(Modifier.size(320.dp, 390.dp)) { MealOverview(vm) { destination = it.page } } } }
        ui.onNodeWithText("安排做饭").assertIsDisplayed()
        ui.onNodeWithText("邀请搭档做饭").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals("dual", destination) }
        ui.onNodeWithText("更多本餐操作").assertIsDisplayed().performClick()
        ui.onNodeWithText("本餐操作").assertIsDisplayed()
        ui.onNodeWithText("新建聚餐").performClick()
        ui.runOnIdle { assertEquals("create", destination) }
    }

    @Test fun kitchenAndAccountSettingsAreReachableFromFixedTabs() {
        val vm = model()
        var destination = ""
        ui.setContent { FarmhouseTheme { Box(Modifier.size(320.dp, 420.dp)) {
            SettingsScreen(vm, onNavigate = { destination = it })
        } } }
        ui.onNodeWithText("我的厨房").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals("kitchen", destination) }
        ui.onNodeWithText("账号").performClick()
        ui.onNodeWithText("退出登录").assertIsDisplayed()
    }

    @Test fun adoptedPlanOpensActiveRehearsalFromTheSchedule() {
        val task = CookingTask(1, "凉拌黄瓜", 1, "洗切黄瓜", 60, 60, true, "", "", "NOT_STARTED", 0, "", 0, 60)
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val plan = ScheduleData(17, 1, 41, 1, "SIMPLE", "OPTIMAL", "ACTIVE", 60,
            "${today}T18:29:00", "${today}T18:30:00", null, listOf(task))
        val vm = model(plan)
        var destination: Pair<Long, Boolean>? = null
        ui.setContent { FarmhouseTheme {
            ScheduleScreen(vm, preview = { id, proposal -> destination = id to proposal },
                openPlan = {}, dual = {}, editKitchen = {}, enter = {})
        } }
        ui.onNodeWithText("18:30").assertIsDisplayed()
        ui.onNodeWithText("18:29").assertIsDisplayed()
        ui.onNodeWithText("开饭彩排").performScrollTo().performClick()
        ui.runOnIdle { assertEquals(41L to false, destination) }
    }

    @Test fun scheduleOpensDualKitchenDirectlyAndKeepsSoloEntryAfterChoosingAnotherStrategy() {
        val plan = ScheduleData(17, 1, 41, 1, "SIMPLE", "OPTIMAL", "ACTIVE", 60, "", "", null, emptyList())
        val vm = model(plan)
        var destination = ""
        ui.setContent { FarmhouseTheme {
            ScheduleScreen(vm, preview = { _, _ -> }, openPlan = {}, dual = { destination = "dual" },
                editKitchen = {}, enter = { destination = "solo" })
        } }
        ui.onNodeWithText("开启双人厨房").performScrollTo().performClick()
        ui.runOnIdle { assertEquals("dual", destination) }
        ui.onNodeWithText("更多安排").assertDoesNotExist()
        ui.onNodeWithText("重新选择安排方式").performScrollTo().performClick()
        ui.onNodeWithText("省时优先").performClick()
        ui.onNodeWithText("选好").performClick()
        ui.onNodeWithText("进入做饭空间").performScrollTo().performClick()
        ui.runOnIdle { assertEquals("solo", destination) }
    }

    @Test fun schedulingStrategyTitleAndExplanationAreCentered() {
        val plan = ScheduleData(17, 1, 41, 1, "SIMPLE", "OPTIMAL", "ACTIVE", 60, "", "", null, emptyList())
        val vm = model(plan)
        ui.setContent { FarmhouseTheme {
            ScheduleScreen(vm, preview = { _, _ -> }, openPlan = {}, dual = {}, editKitchen = {}, enter = {})
        } }
        fun textLayout(text: String): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            ui.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single()
        }
        ui.onNodeWithText("重新选择安排方式").performScrollTo()
        assertEquals(TextAlign.Center, textLayout("重新选择安排方式").layoutInput.style.textAlign)
        ui.onNodeWithText("重新选择安排方式").performClick()
        assertEquals(TextAlign.Center, textLayout("选择安排").layoutInput.style.textAlign)
        ui.onNodeWithText("省时优先").performClick()
        val quality = ui.onNodeWithText("品质优先").fetchSemanticsNode().boundsInRoot
        val summary = ui.onNodeWithText("优先尽快完成所有任务", substring = true)
        assertTrue(summary.fetchSemanticsNode().boundsInRoot.top >= quality.bottom)
        ui.onNodeWithText("优先尽快完成所有任务").assertIsDisplayed()
        assertEquals(TextAlign.Center, textLayout("优先尽快完成所有任务").layoutInput.style.textAlign)
        acceptanceEvidence("01-arrangement")
    }

    @Test fun everydayRecipeShowsItsFinishedDishSprite() {
        val description = "南瓜小米粥"
        ui.setContent { FarmhouseTheme { RecipePhoto("南瓜小米粥", Modifier.size(120.dp), "dish.pumpkin_millet") } }
        ui.waitUntil(5000) { ui.onAllNodesWithContentDescription(description).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription(description).assertIsDisplayed()
    }

    @Test fun readyToCookHelpEndsWithoutAPeriod() {
        val plan = ScheduleData(17, 1, 41, 1, "SIMPLE", "OPTIMAL", "ACTIVE", 60, "", "", null, emptyList())
        val vm = model(plan)
        ui.setContent { FarmhouseTheme { CookingSpace(vm, exit = {}, navigate = {}) } }
        ui.onNodeWithText("准备做饭").assertIsDisplayed()
        ui.onNodeWithText("0 / 0 步").assertDoesNotExist()
        ui.onNodeWithText("开始后会按本餐用量扣减库存，并启动第一步").assertIsDisplayed()
        acceptanceEvidence("02-ready-to-cook")
    }

    @Test fun staleActivePlanOffersShoppingWhenStockIsShort() {
        val plan = ScheduleData(17, 1, 41, 1, "SIMPLE", "OPTIMAL", "ACTIVE", 60, "", "", null, emptyList())
        val vm = model(plan, stockShortage = true)
        var destination = ""
        ui.setContent { FarmhouseTheme { CookingSpace(vm, exit = {}, navigate = { destination = it }) } }
        ui.onNodeWithTag("cook-start").assertDoesNotExist()
        ui.onNodeWithText("食材与计划已备好").assertDoesNotExist()
        ui.onNodeWithText("查看采购清单").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals("shopping", destination) }
    }

    @Test fun prepShowsTheRealPlanCountAndFirstTwoScheduledSteps() {
        fun step(id: Long, title: String, start: Int) = CookingTask(id, "醋拌黄瓜片", id.toInt(), title,
            60, 60, true, "", "", "NOT_STARTED", 0, "", start, start + 60)
        val plan = ScheduleData(17, 1, 41, 1, "SIMPLE", "OPTIMAL", "ACTIVE", 180, "", "", null,
            listOf(step(3, "装盘", 120), step(2, "切黄瓜", 60), step(1, "洗黄瓜", 0)))
        val vm = model(plan, listOf(MenuItem(1, "醋拌黄瓜片", "2", true, "dish.cucumber_vinegar")))
        ui.setContent { FarmhouseTheme { CookingSpace(vm, exit = {}, navigate = {}) } }
        ui.onNodeWithText("0 / 3 步").assertExists()
        ui.onNodeWithText("单人厨房").assertExists()
        ui.onNodeWithText("预计用时 3 分钟").assertExists()
        val first = ui.onNodeWithText("洗黄瓜").fetchSemanticsNode().boundsInRoot
        val second = ui.onNodeWithText("切黄瓜").fetchSemanticsNode().boundsInRoot
        assertTrue(first.top < second.top)
        ui.onNodeWithText("装盘").assertDoesNotExist()
        ui.waitUntil(5000) { ui.onAllNodesWithContentDescription("醋拌黄瓜片").fetchSemanticsNodes().size == 1 }
        acceptanceEvidence("02b-ready-to-cook-with-plan")
    }
}
