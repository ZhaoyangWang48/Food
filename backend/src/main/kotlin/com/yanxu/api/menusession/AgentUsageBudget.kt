package com.yanxu.api.menusession

import com.yanxu.api.phasefour.AgentCompletion
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Statement
import java.time.LocalDate
import java.time.ZoneId
import com.yanxu.api.ops.WorkspaceRequestContext

/** Shared by the legacy one-shot workflow and menu sessions. A retry is another actual attempt. */
@Service
class AgentUsageBudget(
    private val jdbc: JdbcTemplate,
    @Value("\${yanxu.ai.daily-call-limit:20}") private val dailyLimit: Int = 20,
) {
    fun view(): ProviderUsageView {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val workspaceId=WorkspaceRequestContext.workspaceId()
        val numbers = jdbc.query("""SELECT attempts,prompt_tokens,completion_tokens FROM ai_provider_daily_usage
            WHERE usage_day=? AND workspace_id=?""", { r, _ -> Triple(r.getInt(1), r.getLong(2), r.getLong(3)) },
            day, workspaceId).firstOrNull() ?: Triple(0, 0L, 0L)
        val unknown = jdbc.queryForObject("""SELECT COUNT(*) FROM ai_provider_attempts WHERE usage_day=? AND workspace_id=?
            AND (prompt_tokens IS NULL OR completion_tokens IS NULL)""", Int::class.java, day, workspaceId) ?: 0
        return ProviderUsageView(day.toString(), dailyLimit = dailyLimit.coerceAtLeast(0), attempts = numbers.first,
            remainingAttempts = (dailyLimit - numbers.first).coerceAtLeast(0), promptTokens = numbers.second,
            completionTokens = numbers.third, unknownTokenAttempts = unknown)
    }

    @Transactional
    fun reserve(ownerType: String, ownerId: Long, runId: String, attempt: Int, modelName: String? = null): Long? {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val workspaceId = WorkspaceRequestContext.workspaceId()
        jdbc.update("""INSERT INTO ai_provider_daily_usage(workspace_id,usage_day) VALUES(?,?)
            ON DUPLICATE KEY UPDATE attempts=attempts""", workspaceId, day)
        if (jdbc.update("UPDATE ai_provider_daily_usage SET attempts=attempts+1 WHERE workspace_id=? AND usage_day=? AND attempts<?",
            workspaceId, day, dailyLimit.coerceAtLeast(0)) != 1) return null
        val holder = GeneratedKeyHolder()
        jdbc.update({ c -> c.prepareStatement("INSERT INTO ai_provider_attempts(usage_day,owner_type,owner_id,run_id,attempt_number,workspace_id,model_name) VALUES(?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS).apply {
            setObject(1, day); setString(2, ownerType); setLong(3, ownerId); setString(4, runId); setInt(5, attempt); setLong(6, workspaceId); setString(7, modelName)
        } }, holder)
        return requireNotNull(holder.key).toLong()
    }

    @Transactional
    fun complete(id: Long, status: String, reply: AgentCompletion? = null) {
        val prompt = reply?.promptTokens?.coerceAtLeast(0)
        val completion = reply?.completionTokens?.coerceAtLeast(0)
        // Compare-and-set makes duplicate completion reporting harmless.
        val changed = jdbc.update("UPDATE ai_provider_attempts SET status=?,prompt_tokens=?,completion_tokens=?,completed_at=CURRENT_TIMESTAMP(3) WHERE id=? AND status='RESERVED'", status, prompt, completion, id)
        if (changed == 1) jdbc.update("""UPDATE ai_provider_daily_usage d JOIN ai_provider_attempts a
            ON a.workspace_id=d.workspace_id AND a.usage_day=d.usage_day
            SET d.prompt_tokens=d.prompt_tokens+?,d.completion_tokens=d.completion_tokens+? WHERE a.id=?""", prompt ?: 0, completion ?: 0, id)
    }
}

