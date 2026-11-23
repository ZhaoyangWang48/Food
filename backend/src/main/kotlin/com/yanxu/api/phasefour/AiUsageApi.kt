package com.yanxu.api.phasefour

import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.math.BigDecimal
import java.math.RoundingMode
import com.yanxu.api.ops.WorkspaceRequestContext

data class AiUsageView(val model: String, val recordedRequests: Int, val unmeteredRequests: Int,
    val promptTokens: Long, val completionTokens: Long, val estimatedKnownCostCny: BigDecimal?,
    val priceReference: String = "https://platform.kimi.com/ (K2.6 standard, uncached price checked 2026-10-01)",
    val caution: String = "仅估算已返回 token 用量的本应用请求；供应商账单、缓存价格及其他应用调用不在此内")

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
        data class Usage(val count: Int, val missing: Int, val prompt: Long, val completion: Long)
        val workspaceId=WorkspaceRequestContext.workspaceId()
        val text = jdbc.queryForObject("""SELECT COUNT(*),COALESCE(SUM(CASE WHEN d.status<>'RUNNING' AND (d.prompt_tokens IS NULL OR d.completion_tokens IS NULL) THEN 1 ELSE 0 END),0),
            COALESCE(SUM(d.prompt_tokens),0),COALESCE(SUM(d.completion_tokens),0) FROM ai_agent_drafts d JOIN meals m ON m.id=d.meal_id WHERE d.model_name='kimi-k2.6' AND m.workspace_id=?""", { rs, _ ->
            Usage(rs.getInt(1), rs.getInt(2), rs.getLong(3), rs.getLong(4))
        }, workspaceId)!!
        val photos = jdbc.queryForObject("""SELECT COUNT(*),COALESCE(SUM(CASE WHEN p.status<>'RUNNING' AND (p.prompt_tokens IS NULL OR p.completion_tokens IS NULL) THEN 1 ELSE 0 END),0),
            COALESCE(SUM(p.prompt_tokens),0),COALESCE(SUM(p.completion_tokens),0) FROM photo_analyses p JOIN meals m ON m.id=p.meal_id WHERE p.model_name='kimi-k2.6' AND m.workspace_id=?""", { rs, _ ->
            Usage(rs.getInt(1), rs.getInt(2), rs.getLong(3), rs.getLong(4))
        }, workspaceId)!!
        val prompt = text.prompt + photos.prompt
        val completion = text.completion + photos.completion
        val cost = BigDecimal(prompt).multiply(inputRate).add(BigDecimal(completion).multiply(outputRate))
            .divide(BigDecimal(1_000_000), 4, RoundingMode.HALF_UP)
        return AiUsageView("kimi-k2.6", text.count + photos.count, text.missing + photos.missing, prompt, completion, cost)
    }
}
