package com.yanxu.api

import com.yanxu.api.market.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@SpringBootTest(properties=["yanxu.market.refresh.enabled=false"])
@Transactional
class MarketSourceStateIntegrationTests @Autowired constructor(
    private val jdbc: JdbcTemplate, private val prices: MarketPriceService, private val refresh: WeeklyMarketRefresh,
) {
    @Test fun disabledOfficialSourceDoesNotFetchAndFailureKeepsOldPriceAndObservationDate() {
        val id=jdbc.queryForObject("SELECT id FROM ingredients WHERE name='番茄'",Long::class.java)!!
        val date=LocalDate.now(marketZone).minusDays(3)
        prices.importManual(ImportPricesRequest("failure-${UUID.randomUUID()}","110000","FARMERS_RETAIL","隔离价格","",listOf(ImportQuote(id,"retained","测试规格","元/500克",BigDecimal("2.85"),date))))
        val old=prices.quote(id,"110000","FARMERS_RETAIL")
        jdbc.update("UPDATE price_sources SET enabled=FALSE WHERE id='BEIJING_FGW'")
        val failed=refresh.refresh("MANUAL")!!
        assertEquals("FAILED",failed.status)
        assertEquals(0,failed.importedCount)
        assertTrue(failed.message!!.contains("已保存行情及原日期保留"))
        assertTrue(failed.message!!.contains("已停用"))
        val now=prices.quote(id,"110000","FARMERS_RETAIL")
        assertEquals(old.unitPrice,now.unitPrice)
        assertEquals(old.observedAt,now.observedAt)
        assertEquals(old.fetchedAt,now.fetchedAt)
        assertEquals(failed,prices.priceList("110000","FARMERS_RETAIL").latestRun)
    }
}
