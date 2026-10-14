package com.yanxu.api.market

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Configuration
@EnableScheduling
class MarketSchedulingConfiguration

data class FgwMapping(val ingredientId: Long, val code: String, val expectedName: String, val requiredSpec: String?, val notes: String)
data class ParsedFgwQuote(val channel: String, val quote: ImportQuote)

/** Parses only the public food-price JSON used by the official page itself. */
object BeijingFgwParser {
    fun parse(json: JsonNode, mapping: FgwMapping, today: LocalDate): List<ParsedFgwQuote> {
        require(json.isArray && json.size() >= 1) { "北京行情结构已变化" }
        val head = json[0]
        require(head.path("ItemName").asText() == mapping.expectedName) { "外部品名与已核对映射不同" }
        val specification = head.path("ItemLevel").asText("")
        require(mapping.requiredSpec == null || specification.contains(mapping.requiredSpec)) { "外部规格不匹配" }
        val rows = if (json.size() >= 3 && json[2].path("tableList").isArray) json[2].path("tableList").toList().take(31) else listOf(head)
        val fields = mapOf("FARMERS_RETAIL" to "Price03", "SUPERMARKET_RETAIL" to "Price04", "WHOLESALE_REFERENCE" to "Price02")
        return rows.flatMap { row ->
            require(row.path("ItemName").asText() == mapping.expectedName) { "历史报价品名不匹配" }
            val spec = row.path("ItemLevel").asText(specification)
            require(mapping.requiredSpec == null || spec.contains(mapping.requiredSpec)) { "历史报价规格不匹配" }
            val date = runCatching { LocalDate.parse(row.path("PriceDate").asText()) }.getOrNull()
            // Monthly data requires a separate adapter, never label month averages as daily observations.
            if (date == null || date.isAfter(today)) emptyList() else fields.mapNotNull { (channel,field) ->
                val value = row.path(field).asText().toBigDecimalOrNull()
                if (value == null || value.signum() <= 0) null else ParsedFgwQuote(channel, ImportQuote(mapping.ingredientId,mapping.code,spec,row.path("ItemUnit").asText(),value,date,"官方相应渠道监测均价；${mapping.notes}".take(460)))
            }
        }
    }
}

data class RefreshAttempt(val status: String, val triggerType: String, val ageSeconds: Long)
enum class RefreshDecision { NONE, CATCH_UP, RECOVERY, MARK_INTERRUPTED }

/** Input is this period's attempts, newest first. Ages and lease activity come from the database clock. */
object RefreshRecoveryPolicy {
    const val LEASE_SECONDS = 900L
    fun decide(attempts: List<RefreshAttempt>, leaseActive: Boolean): RefreshDecision {
        if (leaseActive) return RefreshDecision.NONE
        if (attempts.isEmpty()) return RefreshDecision.CATCH_UP
        val expiredRunning = attempts.any { it.status == "RUNNING" && it.ageSeconds >= LEASE_SECONDS }
        if (!expiredRunning) return RefreshDecision.NONE
        val latest = attempts.first()
        val alreadyRecovered = attempts.any { it.triggerType == "RECOVERY" }
        return if (latest.status == "RUNNING" && latest.ageSeconds >= LEASE_SECONDS && !alreadyRecovered)
            RefreshDecision.RECOVERY else RefreshDecision.MARK_INTERRUPTED
    }
    fun scheduledPeriod(now: LocalDateTime): LocalDate {
        val monday=now.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return if (now.isBefore(monday.atTime(6,0))) monday.minusWeeks(1) else monday
    }
}

@Component
class WeeklyMarketRefresh(private val jdbc: JdbcTemplate, private val prices: MarketPriceService, private val mapper: ObjectMapper, transactionManager: PlatformTransactionManager, @Value("\${yanxu.market.refresh.enabled:true}") private val enabled: Boolean) {
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r,"market-refresh").apply { isDaemon=true } }
    private val requested = AtomicBoolean(false)
    private val transactions = TransactionTemplate(transactionManager)
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).followRedirects(HttpClient.Redirect.NEVER).build()

    @Scheduled(cron="\${yanxu.market.refresh.cron:0 0 6 * * MON}",zone="Asia/Shanghai")
    fun weekly() { if (enabled) requestRefresh("SCHEDULED") }

    @Scheduled(initialDelay=45000,fixedDelay=900000)
    fun catchUp() {
        if (!enabled) return
        val period = scheduledPeriod()
        val leaseActive = (jdbc.queryForObject("SELECT COUNT(*) FROM market_job_locks WHERE lock_name='weekly-prices' AND locked_until>CURRENT_TIMESTAMP",Int::class.java) ?: 0) > 0
        val decision = RefreshRecoveryPolicy.decide(attempts(period),leaseActive)
        if (decision != RefreshDecision.NONE) requestRefresh(decision.name)
    }

    fun requestRefresh(trigger: String="MANUAL"): Map<String,Any> {
        require(trigger in setOf("MANUAL","SCHEDULED","CATCH_UP","RECOVERY","MARK_INTERRUPTED"))
        if (!requested.compareAndSet(false,true)) return mapOf("accepted" to false,"message" to "价格更新正在进行")
        executor.submit { try { refresh(trigger) } finally { requested.set(false) } }
        return mapOf("accepted" to true,"message" to "已开始更新；可在刷新记录查看结果")
    }

    fun refresh(trigger: String): RefreshRun? {
        val owner = UUID.randomUUID().toString()
        val locked = jdbc.update("UPDATE market_job_locks SET locked_until=DATE_ADD(CURRENT_TIMESTAMP,INTERVAL 15 MINUTE),owner_token=? WHERE lock_name='weekly-prices' AND (locked_until IS NULL OR locked_until<=CURRENT_TIMESTAMP)",owner)
        if (locked != 1) return prices.latestRun()
        var runId: Long? = null
        try {
            // Reserve the recovery attempt and mark the old run in one short transaction. A crash
            // between these operations must not lose the recovery or spend its budget twice.
            runId = transactions.execute {
                val period=scheduledPeriod()
                // Re-evaluate after taking the database lease, including callbacks queued elsewhere.
                if (trigger != "MANUAL") {
                    val decision=RefreshRecoveryPolicy.decide(attempts(period),false)
                    val expected=if(trigger=="SCHEDULED") RefreshDecision.CATCH_UP else RefreshDecision.valueOf(trigger)
                    if (decision != expected) return@execute null
                }
                val interruptedMessage=if(trigger=="MARK_INTERRUPTED") "上次进程中断；本周期不再自动重试，可手动更新，已保存行情保留" else "上次进程中断，保留已保存行情"
                jdbc.update("UPDATE price_refresh_runs SET status='INTERRUPTED',completed_at=CURRENT_TIMESTAMP,message=? WHERE status='RUNNING' AND started_at<=DATE_SUB(CURRENT_TIMESTAMP,INTERVAL 15 MINUTE)",interruptedMessage)
                if (trigger == "MARK_INTERRUPTED") return@execute null
                jdbc.update("INSERT INTO price_refresh_runs(period_start,trigger_type,status) VALUES(?,?,'RUNNING')",period,trigger)
                // The database lock owns the sole running writer.
                jdbc.queryForObject("SELECT MAX(id) FROM price_refresh_runs",Long::class.java)
            }
            if (runId == null) return prices.latestRun()
            val mappings = jdbc.query("SELECT ingredient_id,external_code,expected_name,required_spec,notes FROM price_product_mappings WHERE source_id='BEIJING_FGW' AND EXISTS(SELECT 1 FROM price_sources ps WHERE ps.id=source_id AND ps.enabled=TRUE) ORDER BY ingredient_id", { rs, _ -> FgwMapping(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4),rs.getString(5)) })
            var imported=0; var skipped=0; val errors=mutableListOf<String>()
            require(mappings.isNotEmpty()) { "官方行情源已停用或尚无已核实映射" }
            mappings.forEach { mapping ->
                try {
                    val url="https://project.fgw.beijing.gov.cn/bmcx/${mapping.code}/data.json"
                    require(mapping.code.matches(Regex("[A-Z0-9]+")))
                    val json = OfficialMarketReader.readJson(mapper) {
                        val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofSeconds(10)).header("Accept","application/json").header("User-Agent","Yanxu-Food-Reference/1.5 (weekly public-price reader)").GET().build()
                        val response = http.send(request, OfficialMarketReader.bodyHandler())
                        OfficialMarketPayload(response.statusCode(), response.headers().firstValue("Content-Type").orElse(null), response.body())
                    }
                    val parsed=BeijingFgwParser.parse(json,mapping,LocalDate.now(marketZone))
                    require(parsed.isNotEmpty()) { "来源未返回有效日行情" }
                    parsed.groupBy { it.channel }.forEach { (channel,values) ->
                        val result=prices.importQuotes("BEIJING_FGW","110000",channel,"北京市发展改革委·北京价格",url,values.map { it.quote })
                        imported+=result.imported; skipped+=result.unchanged
                    }
                } catch(e:InterruptedException) { Thread.currentThread().interrupt(); throw e }
                catch(e:Exception) { errors += "${mapping.expectedName}: ${(e.message ?: "读取失败").take(90)}" }
            }
            val status=if(errors.isEmpty()) "SUCCEEDED" else if(imported+skipped>0) "PARTIAL" else "FAILED"
            jdbc.update("UPDATE price_refresh_runs SET completed_at=CURRENT_TIMESTAMP,status=?,imported_count=?,skipped_count=?,error_count=?,message=? WHERE id=?",status,imported,skipped,errors.size,if(errors.isEmpty()) "已同步公开映射品种；其他食材仍可能缺价，原行情日期保持不变" else ("更新失败的品种保留旧报价和原日期；缺价不补零，可手动重试或等待下周。" + errors.joinToString("；")).take(1900),runId)
        } catch(e:Exception) {
            runId?.let { jdbc.update("UPDATE price_refresh_runs SET completed_at=CURRENT_TIMESTAMP,status='FAILED',error_count=error_count+1,message=? WHERE id=?",("更新失败，已保存行情及原日期保留；可手动重试或等待下周。" + (e.message ?: "读取失败")).take(1900),it) }
        } finally {
            jdbc.update("UPDATE market_job_locks SET locked_until=NULL,owner_token=NULL WHERE lock_name='weekly-prices' AND owner_token=?",owner)
        }
        return prices.latestRun()
    }

    private fun attempts(period: LocalDate): List<RefreshAttempt> = jdbc.query(
        "SELECT status,trigger_type,TIMESTAMPDIFF(SECOND,started_at,CURRENT_TIMESTAMP) AS age_seconds FROM price_refresh_runs WHERE period_start=? ORDER BY id DESC",
        { rs, _ -> RefreshAttempt(rs.getString("status"),rs.getString("trigger_type"),rs.getLong("age_seconds")) },period)

    fun scheduledPeriod(now: LocalDateTime=LocalDateTime.now(marketZone)): LocalDate = RefreshRecoveryPolicy.scheduledPeriod(now)
}

@RestController
@RequestMapping("/api/v1/market")
class MarketRefreshController(private val refresh: WeeklyMarketRefresh) {
    @PostMapping("/refresh") fun refresh()=refresh.requestRefresh()
}
