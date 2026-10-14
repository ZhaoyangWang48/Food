package com.yanxu.api

import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import com.yanxu.api.phasetwo.MenuInput
import com.yanxu.api.phasetwo.MenuItemInput
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.util.UUID

@SpringBootTest
@Transactional
class MenuFamilyIntegrationTests @Autowired constructor(private val jdbc: JdbcTemplate, private val meals: MealService) {
    private fun versions(): Pair<Long, Long> {
        val suffix = UUID.randomUUID().toString()
        jdbc.update("INSERT INTO ingredients(name,category,base_unit) VALUES(?,'蔬果','克')", "家族验收食材 $suffix")
        val ingredient = jdbc.queryForObject("SELECT id FROM ingredients WHERE name=?", Long::class.java, "家族验收食材 $suffix")!!
        fun recipe(name: String, version: Int, parent: Long?): Long {
            jdbc.update("INSERT INTO recipes(name,category,cuisine,flavor_tags,difficulty,servings,status,catalog_origin,version_number,parent_recipe_id) VALUES(?,'热菜','家常','','初级',1,'USABLE','TEST_FIXTURE',?,?)", name, version, parent)
            val id = jdbc.queryForObject("SELECT id FROM recipes WHERE name=?", Long::class.java, name)!!
            jdbc.update("INSERT INTO recipe_ingredients(recipe_id,ingredient_id,display_name,quantity,unit,optional_item) VALUES(?,?,?,1,'克',FALSE)", id, ingredient, "家族验收食材 $suffix")
            jdbc.update("INSERT INTO recipe_steps(recipe_id,step_order,instruction_text,duration_seconds,active_cook) VALUES(?,1,'核对并制作',60,TRUE)", id)
            return id
        }
        val older = recipe("历史菜名 $suffix", 1, null)
        return older to recipe("新版本改名 $suffix", 2, older)
    }

    @Test fun retainedHistoricalVersionRemainsValidEvenWhenANewerPublishedVersionExists() {
        val (older, _) = versions()
        val made = meals.createMeal(MealInput("保留旧配方", "家庭聚餐", restrictionsConfirmed = true))
        val saved = meals.saveMenu(made.id, MenuInput(made.version, listOf(MenuItemInput(older, BigDecimal.ONE))))
        assertEquals(older, saved.items.single().recipeId)
        assertEquals(made.version + 1, saved.version)
    }

    @Test fun twoVersionsOfOneFamilyAreRejectedBeforeChangingExistingMenuOrVersion() {
        val (older, newer) = versions()
        val made = meals.createMeal(MealInput("不同版本不可重复", "家庭聚餐", restrictionsConfirmed = true))
        val original = meals.saveMenu(made.id, MenuInput(made.version, listOf(MenuItemInput(older, BigDecimal.ONE))))
        val rejection = assertThrows(IllegalArgumentException::class.java) {
            meals.saveMenu(made.id, MenuInput(original.version, listOf(MenuItemInput(older, BigDecimal.ONE), MenuItemInput(newer, BigDecimal.ONE))))
        }
        assertTrue(rejection.message!!.contains("不同版本"))
        val after = meals.getMeal(made.id)
        assertEquals(original.version, after.version)
        assertEquals(listOf(older), after.items.map { it.recipeId })
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM menu_items WHERE meal_id=?", Int::class.java, made.id))
    }
}
