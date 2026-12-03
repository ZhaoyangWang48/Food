package com.yanxu.android.ui.cooking

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.yanxu.android.BuildConfig
import com.yanxu.android.MainActivity
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.ApiEndpoint
import com.yanxu.android.data.ApiException
import com.yanxu.android.data.FoodRepository
import com.yanxu.android.data.KitchenSecrets
import com.yanxu.android.data.LocalApi
import com.yanxu.android.data.objects
import com.yanxu.android.data.str
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ReleaseKitchenJourneyTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val repository = FoodRepository()

    @Test
    fun usesHouseholdStockAdoptsThePlanAndFinishesTheMeal() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("releaseKitchenJourney") == "true")
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".review"))
        assertEquals("http://127.0.0.1:8089/api/v1", BuildConfig.API_BASE_URL)
        assertEquals(BuildConfig.API_BASE_URL, ApiEndpoint.restBaseUrl)
        visible(hasText("我的") and hasClickAction())

        val mealId = prepareMeal(withHouseholdStock = true)
        selectMeal(mealId)
        click("查看采购")
        val pending = runBlocking { repository.shopping(mealId) }.lines.single()
        assertTrue(pending.coveredByStockQuantity.toBigDecimal() > BigDecimal.ZERO)
        visible(hasText("库存已有", substring = true) and hasText("还需买", substring = true))
        accept("04-kitchen-purchase")
        click(hasTestTag("shopping-edit-${pending.id}"))
        visible(hasText("家里已有") and hasClickAction())
        val priceField = visible(hasContentDescription("实付单价（元/${pending.unit}，可不填）") and hasSetTextAction())
        priceField.performScrollTo().assertIsDisplayed()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val metrics = ui.activity.windowManager.currentWindowMetrics
            val bottom = metrics.windowInsets.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom
            assertTrue("实付输入应位于系统导航栏上方", priceField.fetchSemanticsNode().boundsInWindow.bottom <= metrics.bounds.height() - bottom + 1f)
        }
        accept("04a-shopping-household-sheet")
        click("家里已有")
        awaitBackend { repository.meal(mealId).status == "READY" && repository.shopping(mealId).lines.isEmpty() }
        val covered = runBlocking { repository.shopping(mealId) }
        assertTrue(covered.purchasedLines.isEmpty())
        assertEquals(pending.ingredientId, covered.inStockLines.single().ingredientId)
        visible(hasText("库存已备齐，无需采购"))
        click("库存已有 · 1 项（免买）")
        visible(hasText(pending.name))
        ui.onNodeWithText("已买实付").assertDoesNotExist()
        ui.onNodeWithText("待买预计").assertDoesNotExist()
        visible(hasTestTag("shopping-plan") and isEnabled())
        accept("04b-shopping-stock-ready")

        click(hasTestTag("shopping-plan"))
        val strategy = hasText("紧凑安排") and hasClickAction()
        visible(strategy or (hasText("选择安排") and hasClickAction()))
        if (ui.onAllNodes(strategy).fetchSemanticsNodes().isEmpty()) click("选择安排")
        click("紧凑安排")
        click("选好")
        click(hasTestTag("schedule-generate"))
        awaitBackend { repository.schedule(mealId).state == "ACTIVE" }
        visible(hasText("进入做饭空间") and hasClickAction() and isEnabled())
        val originalPlanId = runBlocking { repository.schedule(mealId).planId }
        val back = hasContentDescription("返回")
        click(back)
        visible(hasText("采购清单"))
        click(back)
        click("我的")
        click("我的厨房")
        val burnersBefore = runBlocking { LocalApi.arrayRequest("/kitchens").getJSONObject(0).getInt("stoveBurners") }
        val burnerChange = if (burnersBefore < 8) 1 else -1
        click(hasContentDescription(if (burnerChange > 0) "增加灶眼" else "减少灶眼"))
        click("保存厨房")
        awaitBackend {
            LocalApi.arrayRequest("/kitchens").getJSONObject(0).getInt("stoveBurners") == burnersBefore + burnerChange &&
                repository.schedule(mealId).kitchenChanged
        }
        visible(hasText("厨房配置已保存"))
        accept("23-kitchen-settings")
        click(back)
        click("聚餐")
        click("安排做饭")
        visible(hasText("厨具数量已变化", substring = true))
        val speed = hasText("省时优先") and hasClickAction()
        val chooseAgain = (hasText("选择安排") or hasText("重新选择安排方式")) and hasClickAction()
        visible(speed or chooseAgain)
        if (ui.onAllNodes(speed).fetchSemanticsNodes().isEmpty()) click(chooseAgain)
        click("省时优先")
        click("选好")
        click(hasTestTag("schedule-generate"))
        awaitBackend {
            val newPlan = repository.schedule(mealId)
            newPlan.state == "ACTIVE" && newPlan.planId != originalPlanId && !newPlan.kitchenChanged
        }
        val plan = runBlocking { repository.schedule(mealId) }
        val steps = plan.tasks.sortedBy { it.order }
        assertEquals(2, steps.size)
        visible(hasText("预计", substring = true) and hasText("开饭", substring = true))
        accept("05-kitchen-schedule")

        click("开饭彩排")
        visible(hasTestTag("rehearsal-kitchen"))
        visible(hasText("正式计划"))
        accept("06-kitchen-rehearsal")
        assertEquals("READY", runBlocking { repository.meal(mealId) }.status)
        assertTrue(runBlocking { repository.schedule(mealId) }.tasks.all { it.state == "NOT_STARTED" })

        click(hasContentDescription("返回"))
        click("进入做饭空间")
        visible(hasText("0 / 2 步"))
        accept("07-kitchen-preparation")
        click(hasTestTag("cook-start"))
        awaitBackend { repository.schedule(mealId).currentAction?.task?.state == "RUNNING" }
        visible(hasText("剩余时间"))
        accept("08-kitchen-active")

        steps.forEach { step ->
            click(hasTestTag("cook-current-${step.id}") and hasText("这步完成"))
        }
        awaitBackend { repository.meal(mealId).status == "COMPLETED" }
        visible(hasText("聚餐已完成"))
        visible(hasText("制作像素饭票"))
        visible(hasText("照片与营养"))
        accept("09-kitchen-completed")
        checkTicketFromCooking(mealId)
        click("查看餐后记录")
        visible(hasTestTag("history-meal-$mealId"))
        accept("10-kitchen-history")
        click("菜单与份量")
        visible(hasText("2 份"))
        ui.onAllNodesWithText("份 · 版本", substring = true).assertCountEquals(0)
        accept("13-meal-menu")
        click("查看像素饭票")
        visible(hasText("再次编辑"))
        click("返回餐后记录")
        visible(hasTestTag("history-meal-$mealId"))
    }

    @Test
    fun hostRenewsInviteReceivesPartnerAndReturnsToSolo() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("releaseDualJourney") == "true")
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".review"))
        assertEquals("http://127.0.0.1:8089/api/v1", ApiEndpoint.restBaseUrl)
        visible(hasText("我的") and hasClickAction())

        val mealId = prepareMeal()
        selectMeal(mealId)
        click("查看采购")
        val supply = runBlocking { repository.shopping(mealId).lines.single() }
        click(hasContentDescription("${supply.name}，买到了，立即入库"))
        awaitBackend { repository.meal(mealId).status == "READY" }
        click(hasContentDescription("返回"))
        click("邀请搭档做饭")
        visible(hasContentDescription("我的称呼") and hasSetTextAction()).performTextReplacement("阿禾")
        Espresso.closeSoftKeyboard()
        click(hasTestTag("dual-create"))
        val invite = hasTestTag("dual-invite-code")
        fun inviteCode(): String = Regex("\\d{6}").find(
            visible(invite).fetchSemanticsNode().config[SemanticsProperties.Text].joinToString { it.text }
        )?.value ?: error("Six-digit invitation missing")
        val original = inviteCode()
        click(hasTestTag("dual-renew-invite"))
        ui.waitUntil(20_000) {
            ui.onAllNodes(invite).fetchSemanticsNodes().firstOrNull()?.config
                ?.getOrNull(SemanticsProperties.Text)?.any { !it.text.contains(original) } == true
        }
        val replacement = inviteCode()
        accept("24-dual-invite")
        val partner = JSONObject().put("displayName", "阿橙").put("avatarKey", "avatar.adult.neutral")
            .put("deviceSecret", KitchenSecrets.newSecret())
        fun join(code: String) = runBlocking {
            LocalApi.objectRequest("POST", "/kitchens/join", JSONObject().put("code", code).put("identity", partner))
        }
        assertEquals(404, (runCatching { join(original) }.exceptionOrNull() as? ApiException)?.status)
        assertEquals(2, join(replacement).getJSONArray("members").length())
        visible(hasText("阿橙", substring = true))
        accept("25-dual-partner")
        visible(hasTestTag("dual-confirm") and isEnabled())
        runBlocking {
            val partnerSecret = partner.getString("deviceSecret")
            val room = LocalApi.objectRequest("GET", "/meals/$mealId/kitchen/recovery", secret = partnerSecret)
            LocalApi.objectRequest("POST", "/meals/$mealId/kitchen/confirm",
                JSONObject().put("operationKey", UUID.randomUUID().toString())
                    .put("expectedStructureRevision", room.getLong("structureRevision")), partnerSecret)
        }
        click(hasTestTag("dual-confirm"))
        click(hasTestTag("dual-shared-kitchen"))
        visible(hasTestTag("dual-kitchen-board")).performScrollTo()
        accept("25a-dual-shared-kitchen")
        click("改为单人做饭")
        click("确认改为单人做饭")
        awaitBackend { repository.meal(mealId).cookingMode == "SOLO" }
        visible(hasText("准备做饭") or hasText("正在做饭") or hasText("请先生成并确认采用排程"))
        accept("25b-dual-back-to-solo")
    }

    private fun prepareMeal(withHouseholdStock: Boolean = false): Long = runBlocking {
        if (LocalApi.arrayRequest("/kitchens").length() == 0) {
            LocalApi.objectRequest("POST", "/kitchens", JSONObject().put("name", "验收用厨房")
                .put("stoveBurners", 1).put("woks", 1).put("steamers", 1).put("riceCookers", 1).put("ovens", 1))
        }
        val ingredient = LocalApi.arrayRequest("/ingredients").objects().first { it.str("name") == "鸡蛋" }
        val ingredientId = ingredient.getLong("id")
        var inStock = LocalApi.arrayRequest("/inventory").objects().firstOrNull { it.getLong("ingredientId") == ingredientId }
            ?.str("quantity")?.toBigDecimalOrNull() ?: BigDecimal.ZERO
        if (withHouseholdStock && inStock.signum() == 0) {
            LocalApi.objectRequest("POST", "/inventory/adjust", JSONObject().put("ingredientId", ingredientId)
                .put("deltaQuantity", 1).put("operationKey", UUID.randomUUID().toString()).put("note", "验收已有库存"))
            inStock = BigDecimal.ONE
        }
        val recipeIngredient = JSONObject().put("ingredientId", ingredientId).put("displayName", "鸡蛋")
            .put("quantity", inStock + BigDecimal.ONE).put("unit", ingredient.getString("baseUnit"))
        val steps = listOf("打匀鸡蛋", "蒸好装盘").mapIndexed { index, title ->
            JSONObject().put("stepOrder", index + 1).put("shortTitle", title).put("instructionText", title)
                .put("durationSeconds", 30).put("activeCook", true)
                .apply { if (index == 1) put("equipmentType", "蒸锅") }
                .put("dependsOnOrders", JSONArray(if (index == 0) emptyList<Int>() else listOf(index)))
        }
        val recipe = LocalApi.objectRequest("POST", "/recipes", JSONObject().put("name", "蒸蛋羹").put("servings", 2)
            .put("sourceNote", "隔离环境做饭流程验收夹具").put("ingredients", JSONArray(listOf(recipeIngredient))).put("steps", JSONArray(steps)))
        LocalApi.objectRequest("POST", "/recipes/${recipe.getLong("id")}/publish")

        val guest = JSONObject().put("displayName", "小林").put("ageGroup", "成人")
        val target = LocalDateTime.now(ZoneId.of("Asia/Shanghai")).plusMinutes(30).withSecond(0).withNano(0)
        val title = "周末的家常饭"
        val meal = LocalApi.objectRequest("POST", "/meals", JSONObject().put("title", title).put("occasion", "家常便饭")
            .put("serveAt", target.toString()).put("guests", JSONArray(listOf(guest))).put("restrictionsConfirmed", true).put("targetDishCount", 1))
        val mealId = meal.getLong("id")
        val item = JSONObject().put("recipeId", recipe.getLong("id")).put("servings", 2).put("locked", false)
        LocalApi.objectRequest("PUT", "/meals/$mealId/menu", JSONObject().put("expectedVersion", meal.getLong("version"))
            .put("items", JSONArray(listOf(item))))
        LocalApi.objectRequest("POST", "/meals/$mealId/confirm")
        mealId
    }

    private fun checkTicketFromCooking(mealId: Long) {
        val date = runBlocking { repository.meal(mealId) }.serveAt.take(10)
        assertTrue(date.isNotBlank())
        click("制作像素饭票")
        waitForActivity(com.yanxu.android.ui.records.MealTicketActivity::class.java)
        visible(hasText("返回做饭空间"))
        visible(hasText(date) and hasSetTextAction())
        click("选日期")
        visible(hasText("确定") and isEnabled())
        accept("11-kitchen-ticket-calendar")
        click("确定")
        visible(hasText(date) and hasSetTextAction())
        click("点击出票")
        visible(hasText("选一枚章，亲手盖上"))
        click("家常好味")
        visible(hasText("饭票已保存在本餐记录中"))
        val options = runBlocking { LocalApi.objectRequest("GET", "/meals/$mealId/ticket") }
            .getJSONObject("document").getJSONObject("options")
        assertEquals(date, options.getString("date"))
        assertEquals("家常好味", options.getString("stamp"))
        visible(hasText("分享饭票"))
        click("保存图片")
        visible(hasText("已保存到相册 · Pictures/宴序"))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        if (InstrumentationRegistry.getArguments().getString("acceptanceEvidence") == "true") {
            val context = instrumentation.targetContext
            val collection = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val id = context.contentResolver.query(collection, arrayOf("_id"), "_display_name LIKE ?",
                arrayOf("yanxu-$mealId-v%.png"), "_id DESC")!!.use {
                assertTrue("饭票原图应已存入相册", it.moveToFirst())
                it.getLong(0)
            }
            val output = java.io.File(context.getExternalFilesDir(null), "acceptance-records/ticket-original.png")
            context.contentResolver.openInputStream(android.content.ContentUris.withAppendedId(collection, id))!!.use { input ->
                output.outputStream().use(input::copyTo)
            }
        }
        accept("12-kitchen-ticket-saved")
        click("分享饭票")
        com.yanxu.android.ui.records.checkImageSharesheet("12a-ticket-share") { ui.mainClock.advanceTimeByFrame() }
        click("返回做饭空间")
        waitForActivity(MainActivity::class.java)
        visible(hasText("聚餐已完成"))
    }

    private fun waitForActivity(type: Class<out android.app.Activity>) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val deadline = android.os.SystemClock.elapsedRealtime() + 15_000
        do {
            var resumed = false
            instrumentation.runOnMainSync {
                resumed = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
                    .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).any(type::isInstance)
            }
            if (resumed) {
                instrumentation.waitForIdleSync()
                return
            }
            android.os.SystemClock.sleep(100)
        } while (android.os.SystemClock.elapsedRealtime() < deadline)
        error("未显示 ${type.simpleName}")
    }

    private fun awaitBackend(condition: suspend () -> Boolean) = ui.waitUntil(30_000) { runBlocking { condition() } }

    private fun selectMeal(mealId: Long) {
        ui.activityRule.scenario.recreate()
        val allMeals = hasText("全部聚餐") and hasClickAction()
        val chooseMeal = hasText("选择聚餐") and hasClickAction()
        val more = hasText("更多本餐操作") and hasClickAction()
        visible(allMeals or chooseMeal or more)
        when {
            ui.onAllNodes(allMeals).fetchSemanticsNodes().isNotEmpty() -> click(allMeals)
            ui.onAllNodes(chooseMeal).fetchSemanticsNodes().isNotEmpty() -> click(chooseMeal)
            else -> { click(more); click(allMeals) }
        }
        val card = hasTestTag("meal-card-$mealId")
        val list = visible(hasTestTag("meal-list"))
        list.performScrollToNode(card)
        click(card)
    }

    private fun visible(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        val matches = ui.onAllNodes(matcher)
        ui.waitUntil("显示 $matcher", 30_000) {
            try {
                matches.fetchSemanticsNodes().isNotEmpty()
            } catch (e: RuntimeException) {
                // The ticket Activity owns a new root; querying the retiring root can race its final layout.
                val switching = generateSequence<Throwable>(e) { it.cause }.any { cause ->
                    cause.message?.startsWith("No compose hierarchies found") == true ||
                        cause.message == "performMeasureAndLayout called during measure layout"
                }
                if (switching) false else throw e
            }
        }
        return matches.onLast().also { if (!it.isDisplayed()) it.performScrollTo() }
    }

    private fun click(matcher: SemanticsMatcher) = visible(matcher and hasClickAction() and isEnabled()).performClick()

    private fun click(text: String) = click(hasText(text))

    private fun accept(name: String) {
        ui.waitForIdle()
        acceptanceEvidence(name)
    }
}
