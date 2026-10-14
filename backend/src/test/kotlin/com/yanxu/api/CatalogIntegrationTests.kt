package com.yanxu.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate

@SpringBootTest
class CatalogIntegrationTests @Autowired constructor(private val jdbc: JdbcTemplate) {
    @Test
    fun starterCatalogHasThirtyCompleteUsableRecipes() {
        val usable = jdbc.queryForObject("SELECT COUNT(*) FROM recipes WHERE status='USABLE'", Int::class.java)!!
        assertTrue(usable >= 30, "首批可排程菜谱不足 30 道")
        val incomplete = jdbc.queryForObject("""SELECT COUNT(*) FROM recipes r WHERE r.status='USABLE' AND
            (NOT EXISTS (SELECT 1 FROM recipe_ingredients ri WHERE ri.recipe_id=r.id AND ri.ingredient_id IS NOT NULL AND ri.quantity>0)
             OR NOT EXISTS (SELECT 1 FROM recipe_steps rs WHERE rs.recipe_id=r.id AND rs.duration_seconds>0))""", Int::class.java)!!
        assertEquals(0, incomplete)
        val methods = jdbc.queryForList("SELECT DISTINCT equipment_type FROM recipe_steps WHERE equipment_type IS NOT NULL", String::class.java).toSet()
        assertTrue(methods.containsAll(setOf("炒锅", "蒸锅", "电饭煲", "烤箱")))
    }
}
