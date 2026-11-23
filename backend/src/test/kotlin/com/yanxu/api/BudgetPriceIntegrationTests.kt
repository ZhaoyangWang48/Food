package com.yanxu.api

import com.yanxu.api.market.ImportPricesRequest
import com.yanxu.api.market.ImportQuote
import com.yanxu.api.market.MarketPriceService
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@SpringBootTest
@Transactional
class BudgetPriceIntegrationTests @Autowired constructor(
    private val market: MarketPriceService,
    private val jdbc: JdbcTemplate,
) {
    @Test fun budgetPricesCoverExistingIngredientsWithoutInventingMarketDates() {
        val unpricedName = "无预算基线-${UUID.randomUUID()}"
        jdbc.update("INSERT INTO ingredients(name, category, base_unit) VALUES (?,'蔬果','克')", unpricedName)
        val items = market.priceList("999999", "FARMERS_RETAIL").items
        val baselineIds = jdbc.queryForList("SELECT ingredient_id FROM ingredient_budget_prices", Long::class.java).toSet()
        val budgeted = items.filter { it.ingredientId in baselineIds }
        assertTrue(budgeted.size >= 45)
        assertEquals(baselineIds, budgeted.map { it.ingredientId }.toSet())
        assertTrue(budgeted.all { it.unitPrice != null && it.unitPrice > BigDecimal.ZERO })
        assertTrue(budgeted.all { it.status == "BUDGET" && it.observedAt == null && it.sourceUrl == null })
        val unpriced = items.single { it.name == unpricedName }
        assertEquals("MISSING", unpriced.status)
        assertNull(unpriced.unitPrice)
        assertNull(unpriced.observedAt)
    }

    @Test fun matchingQuoteTakesPriorityAndOtherRegionsKeepTheirBudgetBasis() {
        val id = jdbc.queryForObject("SELECT id FROM ingredients WHERE name='番茄'", Long::class.java)!!
        market.importManual(ImportPricesRequest(
            UUID.randomUUID().toString(), "110000", "FARMERS_RETAIL", "采购录入", "",
            listOf(ImportQuote(id, "budget-priority-test", "普通", "元/500克", BigDecimal("3.50"), LocalDate.now())),
        ))
        val quote = market.quote(id, "110000", "FARMERS_RETAIL")
        assertEquals(0, quote.unitPrice!!.compareTo(BigDecimal("0.007")))
        assertEquals("采购录入", quote.sourceName)
        assertEquals("BUDGET", market.quote(id, "310000", "FARMERS_RETAIL").status)
    }

    @Test fun builtinRecipesHaveCompleteCostEstimates() {
        val recipes = jdbc.queryForList(
            "SELECT DISTINCT r.id FROM recipes r JOIN recipe_ingredients ri ON ri.recipe_id=r.id WHERE r.catalog_origin='BUILTIN' AND r.status='USABLE'",
            Long::class.java,
        )
        assertTrue(recipes.isNotEmpty())
        recipes.forEach { id ->
            val cost = market.estimate(mapOf(requireNotNull(id) to BigDecimal.ONE), "110000", "FARMERS_RETAIL")
            assertTrue(cost.missingIngredientIds.isEmpty(), "Recipe $id has missing prices")
        }
    }
}
