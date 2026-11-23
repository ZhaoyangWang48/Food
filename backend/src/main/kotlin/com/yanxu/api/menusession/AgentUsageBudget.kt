package com.yanxu.api.menusession

import com.yanxu.api.phasefour.AgentCompletion
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.support.GeneratedKeyHolder
import org.springframework.stereotype.Service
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
        val numbers = jdbc.query("""SELECT COUNT(*),COALESCE(SUM(a.prompt_tokens),0),COALESCE(SUM(a.completion_tokens),0)
            FROM ai_provider_attempts a WHERE a.usage_day=? AND (
              (a.owner_type='LEGACY_DRAFT' AND EXISTS (SELECT 1 FROM ai_agent_drafts d JOIN meals m ON m.id=d.meal_id WHERE d.id=a.owner_id AND m.workspace_id=?)) OR
              (a.owner_type='MENU_SESSION' AND EXISTS (SELECT 1 FROM menu_planning_sessions s JOIN meals m ON m.id=s.meal_id WHERE s.id=a.owner_id AND m.workspace_id=?))
            )""", { r, _ -> Triple(r.getInt(1), r.getLong(2), r.getLong(3)) }, day, workspaceId, workspaceId).firstOrNull() ?: Triple(0, 0L, 0L)
        val unknown = jdbc.queryForObject("""SELECT COUNT(*) FROM ai_provider_attempts a WHERE a.usage_day=? AND (a.prompt_tokens IS NULL OR a.completion_tokens IS NULL) AND (
              (a.owner_type='LEGACY_DRAFT' AND EXISTS (SELECT 1 FROM ai_agent_drafts d JOIN meals m ON m.id=d.meal_id WHERE d.id=a.owner_id AND m.workspace_id=?)) OR
              (a.owner_type='MENU_SESSION' AND EXISTS (SELECT 1 FROM menu_planning_sessions s JOIN meals m ON m.id=s.meal_id WHERE s.id=a.owner_id AND m.workspace_id=?))
            )""", Int::class.java, day, workspaceId, workspaceId) ?: 0
        return ProviderUsageView(day.toString(), dailyLimit = dailyLimit.coerceAtLeast(0), attempts = numbers.first,
            remainingAttempts = (dailyLimit - numbers.first).coerceAtLeast(0), promptTokens = numbers.second,
            completionTokens = numbers.third, unknownTokenAttempts = unknown)
    }

    fun reserve(ownerType: String, ownerId: Long, runId: String, attempt: Int): Long? {
        val day = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        jdbc.update("INSERT IGNORE INTO ai_provider_daily_usage(usage_day) VALUES(?)", day)
        if (jdbc.update("UPDATE ai_provider_daily_usage SET attempts=attempts+1 WHERE usage_day=? AND attempts<?", day, dailyLimit.coerceAtLeast(0)) != 1) return null
        val holder = GeneratedKeyHolder()
        jdbc.update({ c -> c.prepareStatement("INSERT INTO ai_provider_attempts(usage_day,owner_type,owner_id,run_id,attempt_number) VALUES(?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS).apply {
            setObject(1, day); setString(2, ownerType); setLong(3, ownerId); setString(4, runId); setInt(5, attempt)
        } }, holder)
        return requireNotNull(holder.key).toLong()
    }

    fun complete(id: Long, status: String, reply: AgentCompletion? = null) {
        val prompt = reply?.promptTokens?.coerceAtLeast(0)
        val completion = reply?.completionTokens?.coerceAtLeast(0)
        // Compare-and-set makes duplicate completion reporting harmless.
        val changed = jdbc.update("UPDATE ai_provider_attempts SET status=?,prompt_tokens=?,completion_tokens=?,completed_at=CURRENT_TIMESTAMP(3) WHERE id=? AND status='RESERVED'", status, prompt, completion, id)
        if (changed == 1) jdbc.update("UPDATE ai_provider_daily_usage SET prompt_tokens=prompt_tokens+?,completion_tokens=completion_tokens+? WHERE usage_day=(SELECT usage_day FROM ai_provider_attempts WHERE id=?)", prompt ?: 0, completion ?: 0, id)
    }
}

