package com.yanxu.api

import com.yanxu.api.ops.WorkspaceRequestContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.context.WebApplicationContext
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.LocalDateTime
import java.util.UUID

@SpringBootTest
@Transactional
class MealJournalIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val json: JsonMapper,
    context: WebApplicationContext,
) {
    private val mvc = MockMvcBuilders.webAppContextSetup(context).build()
    private val scheduled = LocalDateTime.of(2026, 8, 12, 18, 30)

    @Test
    fun usesTheSelectedVersionAndMenuServingsForIngredientsIncludingSeasonings() {
        val meal = meal()
        val first = recipe("老版本汤", 2)
        val second = recipe("拌菜", 4)
        val salt = ingredient("手账测试食盐", "克", "ingredient.salt")
        val oil = ingredient("手账测试油", "毫升", "ingredient.cooking_oil")
        line(first, salt, "盐", "0.2", "kg")
        line(first, salt, "盐", "1", "撮")
        line(second, salt, "盐", "100", "g")
        line(first, oil, "油", "0.002", "L")
        line(first, null, "未使用的可选食材", "99", "克", used = false)
        menu(meal, first, "3")
        menu(meal, second, "1")
        val replacement = recipe("新版汤", 2)
        jdbc.update("UPDATE recipes SET parent_recipe_id=?,version_number=2 WHERE id=?", first, replacement)
        line(replacement, salt, "盐", "9999", "克")
        jdbc.update("UPDATE recipes SET status='ARCHIVED' WHERE id=?", first)
        for (active in listOf(true, true, false)) {
            jdbc.update("""INSERT INTO meal_participants(meal_id,display_name,age_group,notes,allergies,active)
                VALUES(?,'私人姓名','成人','私人备注','私人过敏项',?)""", meal, active)
        }

        val view = journal(meal)
        assertEquals(setOf("title", "occasion", "servedAt", "plannedTime", "people", "durationMinutes", "dishes",
            "ingredients", "nutrition", "moments", "menuNutrition"), fields(view))
        assertEquals(2, view.path("people").asInt())
        val dishes = view.path("dishes").toList()
        assertEquals(listOf("老版本汤", "拌菜"), dishes.map { it.path("name").asString() })
        assertEquals(listOf(3.0, 1.0), dishes.map { it.path("servings").asDouble() })
        assertTrue(dishes.all { fields(it) == setOf("name", "assetKey", "servings") })
        val ingredients = view.path("ingredients")
        assertTrue(ingredients.all { fields(it) == setOf("name", "assetKey", "quantity", "unit") })
        assertEquals(mapOf(("ingredient.salt" to "克") to 325.0, ("ingredient.salt" to "撮") to 1.5,
            ("ingredient.cooking_oil" to "毫升") to 3.0), ingredients.associate {
            (it.path("assetKey").asString() to it.path("unit").asString()) to it.path("quantity").asDouble()
        })
        assertEquals(setOf("basis", "kcal", "protein", "fat", "carbs", "partial", "missing"), fields(view.path("nutrition")))
        for (privateText in listOf("私人姓名", "私人备注", "私人过敏项", "未使用的可选食材", "新版汤", "98765.43")) {
            assertFalse(view.toString().contains(privateText), privateText)
        }
    }

    @Test
    fun onlyUsesConfirmedSnapshotsWhenTheyCoverEveryMenuDish() {
        val meal = meal()
        val first = recipe("汤", 2)
        val second = recipe("热菜", 2)
        val grain = ingredient("手账营养谷物", "克", "ingredient.rice")
        nutrients(grain)
        line(first, grain, "谷物", "100", "克")
        line(second, grain, "谷物", "100", "克")
        menu(meal, first, "3")
        menu(meal, second, "1")
        confirmed(meal, first, true)
        confirmed(meal, second, true, photoStatus = "DELETED")
        val secondPhoto = confirmed(meal, second, false)

        val estimated = journal(meal).path("nutrition")
        assertEquals("MENU", estimated.path("basis").asString())
        assertEquals(listOf(200.0, 20.0, 10.0, 40.0), totals(estimated))
        assertFalse(estimated.path("partial").asBoolean())

        jdbc.update("""UPDATE photo_food_entries SET nutrition_status='ESTIMATED',kcal=12,protein_grams=1,
            fat_grams=2,carbs_grams=3 WHERE photo_id=?""", secondPhoto)
        val view = journal(meal)
        val recorded = view.path("nutrition")
        assertEquals("RECORDED", recorded.path("basis").asString())
        assertEquals(listOf(43.0, 5.0, 7.0, 9.0), totals(recorded))
        val table = view.path("menuNutrition")
        assertEquals(listOf(200.0, 20.0, 10.0, 40.0), menuTotals(table))
        assertEquals(table, mealReport(meal).path("menu"))
        assertFalse(recorded.path("partial").asBoolean())
        assertFalse(view.toString().contains("private-photo"))
    }

    @Test
    fun wholeTableUsesActualRecipeVersionsAndServingsWithoutAnyPhotos() {
        val meal = meal()
        val empty = mealReport(meal).path("menu")
        assertEquals(0, empty.path("dishCount").asInt())
        assertEquals("UNKNOWN", empty.path("status").asString())
        assertTrue(empty.path("kcal").isNull)
        val grain = ingredient("整桌谷物", "克", "ingredient.rice")
        nutrients(grain)
        val first = recipe("老版饭", 2)
        line(first, grain, "谷物", "100", "克")
        val second = recipe("新添汤", 4)
        line(second, grain, "谷物", "200", "克")
        menu(meal, first, "1.5")
        menu(meal, second, "3")
        val replacement = recipe("新版饭", 1)
        jdbc.update("UPDATE recipes SET parent_recipe_id=?,version_number=2 WHERE id=?", first, replacement)
        line(replacement, grain, "谷物", "9999", "克")
        jdbc.update("UPDATE recipes SET status='ARCHIVED' WHERE id=?", first)

        val report = mealReport(meal)
        assertTrue(report.path("entries").isEmpty)
        assertEquals(0.0, report.path("knownKcalSubtotal").asDouble())
        val table = report.path("menu")
        val dishes = table.path("dishes").toList()
        assertEquals(listOf("老版饭","新添汤"), dishes.map { it.path("recipeName").asString() })
        assertEquals(listOf(1.5,3.0), dishes.map { it.path("servings").asDouble() })
        assertEquals(listOf(225.0,22.5,11.3,45.0), menuTotals(table))
        assertEquals("ESTIMATED", table.path("status").asString())
        assertEquals(2, table.path("calculatedDishCount").asInt())
        assertEquals(table, journal(meal).path("menuNutrition"))

        line(second, null, "香料", "1", "撮")
        menu(meal, recipe("未记录配方"), "2")
        val partial = mealReport(meal).path("menu")
        assertEquals("PARTIAL", partial.path("status").asString())
        assertEquals(3, partial.path("dishCount").asInt())
        assertEquals(2, partial.path("calculatedDishCount").asInt())
        assertEquals(1, partial.path("partialDishCount").asInt())
        assertEquals(1, partial.path("unknownDishCount").asInt())
        assertEquals(listOf(225.0,22.5,11.3,45.0), menuTotals(partial))
        assertTrue(partial.path("missingIngredients").any { "香料（撮）" == it.asString() })
        jdbc.update("DELETE FROM ingredient_nutrition WHERE ingredient_id=?", grain)
        val unknown = mealReport(meal).path("menu")
        assertEquals("UNKNOWN", unknown.path("status").asString())
        assertTrue(listOf("kcal","proteinGrams","fatGrams","carbsGrams").all { unknown.path(it).isNull })
    }

    @Test
    fun partialMenuNutritionHasAMissingListAndEntirelyUnknownTotalsStayNull() {
        val meal = meal()
        val first = recipe("杂粮饭", 2)
        val grain = ingredient("手账营养谷物", "克", "ingredient.rice")
        nutrients(grain)
        line(first, grain, "谷物", "100", "克")
        line(first, null, "未核实香料", "1", "撮")
        menu(meal, first, "1")

        val partial = journal(meal).path("nutrition")
        assertEquals("MENU", partial.path("basis").asString())
        assertEquals(listOf(50.0, 5.0, 2.5, 10.0), totals(partial))
        assertTrue(partial.path("partial").asBoolean())
        assertTrue(partial.path("missing").any { "未核实香料" in it.asString() })

        jdbc.update("DELETE FROM ingredient_nutrition WHERE ingredient_id=?", grain)
        val unknown = journal(meal).path("nutrition")
        assertTrue(unknown.path("partial").asBoolean())
        assertTrue(listOf("kcal", "protein", "fat", "carbs").all { unknown.path(it).isNull })
    }

    @Test
    fun estimatesLargePersistedMenuPortionsAndMarksUnusableOldPortions() {
        val meal = meal()
        val dish = recipe("大锅米饭", 2)
        val grain = ingredient("手账营养谷物", "克", "ingredient.rice")
        nutrients(grain)
        line(dish, grain, "谷物", "100", "克")
        val item = menu(meal, dish, "1001")

        val large = journal(meal).path("nutrition")
        assertEquals(50050.0, large.path("kcal").asDouble())
        assertFalse(large.path("partial").asBoolean())

        jdbc.update("UPDATE menu_items SET servings=0 WHERE id=?", item)
        val unmeasured = journal(meal)
        assertTrue(unmeasured.path("ingredients").isEmpty)
        assertTrue(unmeasured.path("nutrition").path("kcal").isNull)
        assertTrue(unmeasured.path("nutrition").path("missing").any { "大锅米饭" in it.asString() })
    }

    @Test
    fun cookingMomentsUseActualDishFinishesAndWallClockTimeAcrossMidnight() {
        val meal = meal()
        val start = LocalDateTime.of(2026, 8, 11, 23, 50)
        repeat(7) { i ->
            val dish = recipe("时间菜${i + 1}")
            val item = menu(meal, dish, "1")
            if (i == 0) task(meal, item, dish, 1, start, start.plusMinutes(3))
            task(meal, item, dish, 2, start.plusMinutes(4 + i.toLong()), start.plusMinutes(11 + i * 5L))
        }

        val view = journal(meal)
        assertFalse(view.path("plannedTime").asBoolean())
        assertEquals(start.plusMinutes(41), LocalDateTime.parse(view.path("servedAt").asString()))
        assertEquals(41, view.path("durationMinutes").asInt())
        val moments = view.path("moments").toList()
        assertTrue(moments.size in 3..6)
        assertTrue(moments.all { fields(it) == setOf("at", "caption") })
        val times = moments.map { LocalDateTime.parse(it.path("at").asString()) }
        assertEquals(times.sorted(), times)
        assertEquals(start, times.first())
        assertEquals(start.plusMinutes(41), times.last())
        assertTrue(times.drop(1).all { time -> (0..6).any { time == start.plusMinutes(11 + it * 5L) } })
        assertFalse(view.toString().contains("私人步骤提示"))
    }

    @Test
    fun legacyMealsWithoutExecutionTimesRetainAnExplicitPlannedDateOrUnknowns() {
        val meal = meal()
        val legacy = journal(meal)
        assertTrue(legacy.path("plannedTime").asBoolean())
        assertEquals(scheduled, LocalDateTime.parse(legacy.path("servedAt").asString()))
        assertTrue(legacy.path("durationMinutes").isNull)
        assertTrue(legacy.path("moments").isEmpty)
        assertTrue(legacy.path("dishes").isEmpty)
        assertTrue(legacy.path("ingredients").isEmpty)
        assertTrue(legacy.path("nutrition").path("kcal").isNull)
        assertTrue(legacy.path("nutrition").path("partial").asBoolean())
        jdbc.update("UPDATE meals SET serve_at=NULL WHERE id=?", meal)
        val undated = journal(meal)
        assertTrue(undated.path("servedAt").isNull)
        assertFalse(undated.path("plannedTime").asBoolean())
        WorkspaceRequestContext.withWorkspace(999999L) { journal(meal, status = 404) }
        jdbc.update("UPDATE meals SET status='DRAFT' WHERE id=?", meal)
        journal(meal, status = 400)
    }

    @Test
    fun aDishWithAnUndatedFinalStepHasNoInventedServingMoment() {
        val meal = meal()
        val dish = recipe("旧菜谱")
        val item = menu(meal, dish, "1")
        task(meal, item, dish, 1, scheduled, scheduled.plusMinutes(8))
        task(meal, item, dish, 2, scheduled.plusMinutes(9), null)
        jdbc.update("UPDATE cooking_tasks SET short_title='热锅炝香' WHERE meal_id=? AND step_order=1", meal)
        val view = journal(meal)
        assertEquals(scheduled.plusMinutes(8), LocalDateTime.parse(view.path("servedAt").asString()))
        assertEquals("旧菜谱 · 热锅炝香", view.path("moments").toList().last().path("caption").asString())
        assertFalse(view.path("moments").any { "上菜" in it.path("caption").asString() || "做好" in it.path("caption").asString() })
    }

    private fun journal(meal: Long, status: Int = 200): JsonNode {
        val response = mvc.perform(get("/api/v1/history/$meal/journal")).andReturn().response
        assertEquals(status, response.status, response.contentAsString)
        return json.readTree(response.contentAsByteArray)
    }

    private fun fields(node: JsonNode) = node.properties().map { it.key }.toSet()
    private fun mealReport(meal: Long): JsonNode {
        val response = mvc.perform(get("/api/v1/meals/$meal/nutrition")).andReturn().response
        assertEquals(200, response.status, response.contentAsString)
        return json.readTree(response.contentAsByteArray)
    }
    private fun menuTotals(node: JsonNode) = listOf("kcal", "proteinGrams", "fatGrams", "carbsGrams").map { node.path(it).asDouble() }
    private fun totals(node: JsonNode) = listOf("kcal", "protein", "fat", "carbs").map { node.path(it).asDouble() }

    private fun insert(sql: String, vararg params: Any?): Long {
        jdbc.update(sql, *params)
        return requireNotNull(jdbc.queryForObject("SELECT LAST_INSERT_ID()", Long::class.java))
    }

    private fun meal() = insert("""INSERT INTO meals(title,occasion,status,serve_at,budget_amount)
        VALUES('秋日晚餐','朋友聚餐','COMPLETED',?,98765.43)""", scheduled)

    private fun recipe(name: String, servings: Int = 1) = insert("""INSERT INTO recipes(name,category,cuisine,
        difficulty,servings,status) VALUES(?,'热菜','家常','初级',?,'USABLE')""", name, servings)

    private fun menu(meal: Long, recipe: Long, servings: String) =
        insert("INSERT INTO menu_items(meal_id,recipe_id,servings) VALUES(?,?,?)", meal, recipe, servings)

    private fun ingredient(name: String, unit: String, art: String) =
        insert("INSERT INTO ingredients(name,category,base_unit,asset_key) VALUES(?,'调味料',?,?)", name, unit, art)

    private fun line(recipe: Long, ingredient: Long?, name: String, quantity: String, unit: String, used: Boolean = true) {
        jdbc.update("""INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item,used_in_recipe)
            VALUES(?,?,?,?,?,?,?)""", recipe, ingredient, name, quantity, unit, !used, used)
    }

    private fun nutrients(ingredient: Long) {
        jdbc.update("""INSERT INTO ingredient_nutrition(ingredient_id,source_system,source_food_id,source_release,
            source_description,reference_unit,grams_per_unit,kcal_per_100g,protein_per_100g,fat_per_100g,carbs_per_100g)
            VALUES(?,'USDA_FDC','999999','fixture','测试谷物','克',1,100,10,5,20)""", ingredient)
    }

    private fun confirmed(meal: Long, recipe: Long, known: Boolean, photoStatus: String = "ACTIVE"): Long {
        val photo = insert("""INSERT INTO meal_photos(meal_id,object_key,mime_type,byte_size,sha256,status)
            VALUES(?,?,'image/jpeg',100,REPEAT('a',64),?)""", meal, "private-photo/${UUID.randomUUID()}", photoStatus)
        jdbc.update("""INSERT INTO photo_food_entries(photo_id,meal_id,recipe_id,consumed_servings,nutrition_status,
            kcal,protein_grams,fat_grams,carbs_grams,missing_json,sources_json) VALUES(?,?,?,0.5,?,?,?,?,?,'[]','[]')""",
            photo, meal, recipe, if (known) "ESTIMATED" else "UNKNOWN", if (known) 31 else null,
            if (known) 4 else null, if (known) 5 else null, if (known) 6 else null)
        return photo
    }

    private fun task(meal: Long, item: Long, recipe: Long, order: Int, started: LocalDateTime, ended: LocalDateTime?) {
        val step = insert("""INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook)
            VALUES(?,?,'私人步骤提示',90,TRUE)""", recipe, order)
        jdbc.update("""INSERT INTO cooking_tasks(meal_id,menu_item_id,recipe_id,recipe_step_id,step_order,dish_name,
            instruction_text,duration_seconds,active_cook,state,actual_started_at,actual_completed_at)
            SELECT ?,?,?,?, ?,name,'私人步骤提示',90,TRUE,'COMPLETED',?,? FROM recipes WHERE id=?""",
            meal, item, recipe, step, order, started, ended, recipe)
    }
}
