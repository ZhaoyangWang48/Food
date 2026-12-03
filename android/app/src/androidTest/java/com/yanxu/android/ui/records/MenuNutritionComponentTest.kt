package com.yanxu.android.ui.records

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.yanxu.android.acceptanceEvidence
import com.yanxu.android.data.list
import com.yanxu.android.theme.FarmColors
import com.yanxu.android.theme.FarmhouseTheme
import com.yanxu.android.ui.components.FarmHeader
import com.yanxu.android.ui.components.FarmPage
import com.yanxu.android.ui.components.farmScreenInsets
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MenuNutritionComponentTest {
    @get:Rule val ui = createComposeRule()

    private fun dish(id: Long, name: String, servings: Int, kcal: Int, protein: Int, fat: Int, carbs: Int) =
        JSONObject().put("recipeId", id).put("recipeName", name).put("servings", servings).put("status", "ESTIMATED")
            .put("kcal", kcal).put("proteinGrams", protein).put("fatGrams", fat).put("carbsGrams", carbs)

    private fun menu() = JSONObject().put("dishCount", 2).put("status", "ESTIMATED")
        .put("kcal", 480).put("proteinGrams", 30).put("fatGrams", 20).put("carbsGrams", 45)
        .put("dishes", JSONArray().put(dish(1, "家常豆腐", 2, 360, 27, 15, 30))
            .put(dish(2, "清炒青菜", 1, 120, 3, 5, 15)))

    private fun intake() = JSONObject().put("knownKcalSubtotal", 90).put("calculatedEntryCount", 1)
        .put("entries", JSONArray().put(JSONObject().put("recipeId", 1).put("consumedServings", 0.5)
            .put("nutrition", dish(1, "家常豆腐", 1, 90, 6, 4, 8))))

    private fun show(response: JSONObject, photoCount: Int) {
        ui.setContent {
            FarmhouseTheme {
                Column(Modifier.fillMaxSize().background(FarmColors.Paper).farmScreenInsets()) {
                    FarmHeader("照片与营养")
                    FarmPage { NutritionOverview(emptyList(), response, response.list("entries"), photoCount) {} }
                }
            }
        }
    }

    @Test fun noPhotosStillShowsTheWholeTableAndItsPortionedDishes() {
        show(JSONObject().put("menu", menu()), 0)
        ui.onNodeWithText("合计 480 kcal").assertIsDisplayed()
        listOf("30 g", "20 g", "45 g").forEach { ui.onNodeWithText(it).assertIsDisplayed() }
        ui.onNodeWithText("暂无食用记录").assertExists()
        ui.onNodeWithText("查看逐菜明细").performClick()
        ui.onNodeWithText("2 份 · 360 kcal").assertIsDisplayed()
        ui.onNodeWithText("1 份 · 120 kcal").assertIsDisplayed()
        ui.onNodeWithText("蛋白质 27 g · 脂肪 15 g · 碳水 30 g").assertExists()
        acceptanceEvidence("39-menu-nutrition-no-photos")
    }

    @Test fun incompleteMenuShowsKnownSubtotalAndPhotoIntakeKeepsItsOwnValues() {
        val table = menu().put("status", "PARTIAL").put("dishCount", 3).put("unknownDishCount", 1)
        table.getJSONArray("dishes").getJSONObject(1).put("status", "PARTIAL")
            .put("missingIngredients", JSONArray().put("香油（少许）"))
        table.getJSONArray("dishes").put(JSONObject().put("recipeName", "酱汁").put("servings", 1).put("status", "UNKNOWN"))
        table.put("missingIngredients", JSONArray().put("香油（少许）").put("酱汁用量"))
        show(intake().put("menu", table), 1)
        ui.onNodeWithText("已知合计 480 kcal").assertIsDisplayed()
        ui.onNodeWithText("1 道菜暂无法估算").assertExists()
        ui.onNodeWithText("照片摄入").assertExists()
        ui.onNodeWithText("90").assertExists()
        ui.onNodeWithText("已记录 1 / 1 张照片").assertExists()
        acceptanceEvidence("40-menu-nutrition-photo-intake")
        ui.onNodeWithText("查看逐菜明细").performClick()
        ui.onNodeWithText("1 份 · 已知 120 kcal").assertExists()
        ui.onNodeWithText("该菜暂缺：香油（少许）").assertExists()
        ui.onNodeWithText("1 份 · 暂无法估算").performScrollTo().assertIsDisplayed()
        acceptanceEvidence("41-menu-nutrition-missing")
    }

    @Test fun olderServerKeepsPhotoIntakeWithoutRelabellingItAsTheWholeMeal() {
        show(intake(), 1)
        ui.onNodeWithText("当前服务尚未提供整桌估算").assertExists()
        ui.onNodeWithText("合计 90 kcal").assertDoesNotExist()
        ui.onNodeWithText("已记录的摄入热量").assertExists()
        ui.onNodeWithText("90").assertExists()
    }

    @Test fun unmeasuredDishDoesNotTurnIntoAZeroCalorieMeal() {
        val table = JSONObject().put("status", "UNKNOWN").put("dishCount", 1).put("unknownDishCount", 1)
            .put("kcal", JSONObject.NULL).put("dishes", JSONArray().put(JSONObject()
                .put("recipeName", "自制蘸料").put("status", "UNKNOWN").put("servings", 1)))
        show(JSONObject().put("menu", table), 0)
        ui.onNodeWithText("整桌热量暂无法估算").assertIsDisplayed()
        ui.onAllNodesWithText("—").assertCountEquals(3)
        ui.onNodeWithText("合计 0 kcal").assertDoesNotExist()
        val knownZero = JSONObject().put("kcal", 0).put("proteinGrams", 0)
            .put("fatGrams", 0).put("carbsGrams", 0).menuEstimate()
        assertEquals(NutritionAmounts("0", "0", "0", "0"), knownZero.amounts)
    }

    @Test fun journalUsesMenuAmountsWhilePreservingTheLabelOfOlderRecordedTotals() {
        val source = JSONObject().put("title", "周末家常饭").put("people", 2)
            .put("nutrition", JSONObject().put("basis", "RECORDED").put("kcal", 90)
                .put("protein", 6).put("fat", 4).put("carbs", 8))
        val old = readMealJournal(source)
        assertEquals("按已记录食用份量", old.nutrition.basis)
        assertEquals("90", old.nutrition.kcal)
        val journal = readMealJournal(source.put("menuNutrition", menu()))
        assertEquals("480", journal.nutrition.kcal)
        assertEquals("30", journal.nutrition.protein)
        assertEquals("90", journal.recordedNutrition?.kcal)
        assertEquals(listOf("2 份", "1 份"), journal.nutritionDishes.map { it.servingLabel })
    }
}
