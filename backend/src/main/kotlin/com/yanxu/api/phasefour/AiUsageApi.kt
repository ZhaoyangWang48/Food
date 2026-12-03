package com.yanxu.api.phasefour

import com.yanxu.api.ops.WorkspaceRequestContext
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.ZoneId

data class AiModelUsageView(val model: String, val recordedRequests: Int, val unmeteredRequests: Int,
    val promptTokens: Long, val completionTokens: Long, val estimatedKnownCostCny: BigDecimal?, val priceReference: String?)
data class AiDayUsageView(val day: String, val recordedRequests: Int, val unmeteredRequests: Int,
    val promptTokens: Long, val completionTokens: Long)
data class AiUsageView(val model: String, val recordedRequests: Int, val unmeteredRequests: Int,
    val promptTokens: Long, val completionTokens: Long, val estimatedKnownCostCny: BigDecimal?,
    val priceReference: String?, val models: List<AiModelUsageView>, val today: AiDayUsageView,
    val caution: String = "费用小计仅含已返回 token 且有参考单价的模型。实际费用以供应商账单为准")

@RestController
@RequestMapping("/api/v1/ai")
class AiUsageController(private val service: AiUsageService) {
    @GetMapping("/usage") fun usage() = service.usage()
}

@Service
class AiUsageService(
    private val jdbc: JdbcTemplate,
    @Value("\${yanxu.ai.k26.input-cny-per-million:6.5}") private val inputRate: BigDecimal,
    @Value("\${yanxu.ai.k26.output-cny-per-million:27}") private val outputRate: BigDecimal,
) {
    fun usage(): AiUsageView {
        val workspaceId = WorkspaceRequestContext.workspaceId()
        val zone = ZoneId.of("Asia/Shanghai")
        val day = LocalDate.now(zone)
        val from = day.atStartOfDay(zone).toEpochSecond()
        val until = day.plusDays(1).atStartOfDay(zone).toEpochSecond()
        val rows = jdbc.query("""SELECT model_name,COUNT(*) AS recorded_requests,
            SUM(missing_usage) AS unmetered_requests,
            SUM(is_today) AS today_requests,SUM(is_today * missing_usage) AS today_unmetered,
            SUM(IF(is_today,prompt_tokens,0)) AS today_prompt,SUM(IF(is_today,completion_tokens,0)) AS today_completion,
            SUM(prompt_tokens) AS prompt_tokens,SUM(completion_tokens) AS completion_tokens
            FROM (SELECT usage_rows.*, (status NOT IN ('RUNNING','RESERVED') AND
                    (prompt_tokens IS NULL OR completion_tokens IS NULL)) AS missing_usage FROM (
                SELECT COALESCE(a.model_name,'unknown') AS model_name,a.status,a.prompt_tokens,a.completion_tokens,
                    (a.usage_day=?) AS is_today
                FROM ai_provider_attempts a WHERE a.workspace_id=? AND a.owner_type IN ('MENU_SESSION','LEGACY_DRAFT')
                UNION ALL
                SELECT d.model_name,d.status,d.prompt_tokens,d.completion_tokens,
                    (UNIX_TIMESTAMP(d.created_at)>=? AND UNIX_TIMESTAMP(d.created_at)<?) AS is_today
                FROM ai_agent_drafts d JOIN meals m ON m.id=d.meal_id WHERE m.workspace_id=?
                    AND d.status<>'RUNNING' AND COALESCE(d.error_code,'') NOT IN ('SCHEDULING_ERROR','BUDGET_EXHAUSTED')
                    AND NOT EXISTS (SELECT 1 FROM ai_provider_attempts a WHERE a.owner_type='LEGACY_DRAFT' AND a.owner_id=d.id)
                UNION ALL
                SELECT model_name,status,prompt_tokens,completion_tokens,
                    (UNIX_TIMESTAMP(created_at)>=? AND UNIX_TIMESTAMP(created_at)<?) AS is_today
                FROM photo_analysis_attempts WHERE workspace_id=?
            ) usage_rows) counted GROUP BY model_name ORDER BY model_name""", { rs, _ ->
            val model = rs.getString("model_name")
            val prompt = rs.getLong("prompt_tokens").takeUnless { rs.wasNull() }
            val completion = rs.getLong("completion_tokens").takeUnless { rs.wasNull() }
            val priceReference = "https://platform.kimi.com/ (K2.6 standard, uncached price checked 2026-10-01)".takeIf { model == "kimi-k2.6" }
            val cost = if (priceReference != null && (prompt != null || completion != null)) {
                BigDecimal(prompt ?: 0).multiply(inputRate).add(BigDecimal(completion ?: 0).multiply(outputRate))
                    .divide(BigDecimal(1_000_000), 4, RoundingMode.HALF_UP)
            } else null
            val all = AiModelUsageView(model, rs.getInt("recorded_requests"), rs.getInt("unmetered_requests"), prompt ?: 0, completion ?: 0, cost, priceReference)
            val today = AiDayUsageView(day.toString(), rs.getInt("today_requests"), rs.getInt("today_unmetered"),
                rs.getLong("today_prompt"), rs.getLong("today_completion"))
            all to today
        }, day, workspaceId, from, until, workspaceId, from, until, workspaceId)
        val models = rows.map { it.first }
        val today = AiDayUsageView(day.toString(), rows.sumOf { it.second.recordedRequests }, rows.sumOf { it.second.unmeteredRequests },
            rows.sumOf { it.second.promptTokens }, rows.sumOf { it.second.completionTokens })
        val pricedCosts = models.mapNotNull { it.estimatedKnownCostCny }
        return AiUsageView(models.singleOrNull()?.model ?: "all", models.sumOf { it.recordedRequests }, models.sumOf { it.unmeteredRequests },
            models.sumOf { it.promptTokens }, models.sumOf { it.completionTokens },
            pricedCosts.takeIf { it.isNotEmpty() }?.fold(BigDecimal.ZERO, BigDecimal::add), models.firstNotNullOfOrNull { it.priceReference }, models, today)
    }
}
