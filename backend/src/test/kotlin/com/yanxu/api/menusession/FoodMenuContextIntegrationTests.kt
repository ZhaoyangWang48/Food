package com.yanxu.api.menusession

import com.yanxu.api.foodcatalog.FoodCatalogCuration
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.phasetwo.GuestInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest
@Transactional
class FoodMenuContextIntegrationTests @Autowired constructor(private val planning: MenuPlanningTools,
    private val meals: MealService, private val catalog: FoodCatalogService, private val curation: FoodCatalogCuration,
    private val jdbc: JdbcTemplate) {
    @Test fun changedFoodFactsInvalidateMenuReviewWithoutErasingDraft() {
        val meal = meals.createMeal(MealInput("版本测试-${UUID.randomUUID()}", "家常便饭", guests = listOf(GuestInput("测试", "成人"))))
        val state = planning.recompute(MenuSessionState(), meal)
        assertEquals(catalog.catalogVersion(), state.context.foodCatalogVersion)
        assertNull(planning.contextChangeReason(state, meal))
        val shrimp = catalog.search("虾", "CATEGORY", 0, 30).items.single { it.name == "虾" }
        val alias = "版本审核-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO food_concept_aliases(concept_id,alias_name,status) VALUES(?,?,'DRAFT')", shrimp.id, alias)
        val id = jdbc.queryForObject("SELECT id FROM food_concept_aliases WHERE concept_id=? AND alias_name=?", Long::class.java, shrimp.id, alias)!!
        curation.publishAlias(id, "目录核对测试", "测试审核人")
        assertEquals("食材资料已更新，请同步条件后重新核对", planning.contextChangeReason(state, meal))
        assertTrue(state.items.isEmpty())
    }
}
