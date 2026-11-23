package com.yanxu.api.ops

import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException

data class WorkspaceIdentity(val accountId: Long, val workspaceId: Long)

@Service
class PersonalWorkspaces(private val accounts: OperationsAccounts, private val jdbc: JdbcTemplate) {
    @Transactional
    fun requireWorkspace(sessionToken: String?): WorkspaceIdentity {
        val account = accounts.authorize(sessionToken)
        if (account.role != "USER") {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "请使用个人账号登录宴序")
        }
        val existing = find(account.id)
        if (existing != null) {
            ensurePreferences(existing)
            return WorkspaceIdentity(account.id, existing)
        }
        jdbc.update(
            """INSERT INTO personal_workspaces(account_id, kind) VALUES (?, 'PERSONAL')
                ON DUPLICATE KEY UPDATE account_id = personal_workspaces.account_id""",
            account.id,
        )
        val id = jdbc.queryForObject(
            "SELECT id FROM personal_workspaces WHERE account_id=? AND kind='PERSONAL' FOR UPDATE",
            Long::class.java, account.id,
        ) ?: error("Personal workspace was not provisioned")
        ensurePreferences(id)
        return WorkspaceIdentity(account.id, id)
    }

    private fun ensurePreferences(workspaceId: Long) {
        jdbc.update("""INSERT IGNORE INTO user_preferences(workspace_id,region_code,region_name,channel,default_occasion,fresh_days,stale_days,version)
            SELECT ?,region_code,region_name,channel,default_occasion,fresh_days,stale_days,0 FROM user_preferences WHERE workspace_id=1
            """, workspaceId)
    }

    private fun find(accountId: Long): Long? = jdbc.query(
        "SELECT id FROM personal_workspaces WHERE account_id=? AND kind='PERSONAL'",
        { rs, _ -> rs.getLong(1) }, accountId,
    ).firstOrNull()
}
