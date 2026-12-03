package com.yanxu.api.ops

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.dao.DuplicateKeyException
import org.springframework.http.HttpStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.security.MessageDigest
import java.security.SecureRandom
import java.sql.ResultSet
import java.time.Instant
import java.util.Base64
import java.util.HexFormat
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

data class AccountView(
    val id: Long, val username: String, val role: String, val status: String,
    val createdAt: Instant, val lastLoginAt: Instant?,
)
data class AccountSession(val token: String, val account: AccountView)
data class AccountAudit(val actor: String, val target: String, val action: String, val at: Instant)
data class OperationsMetrics(
    val pendingAccounts: Long, val activeAccounts: Long, val disabledAccounts: Long,
    val photoResults: Map<String, Long>,
)

private const val ACCOUNT_COLUMNS = """a.id, a.username, a.role, a.status,
    UNIX_TIMESTAMP(a.created_at) AS created_epoch, UNIX_TIMESTAMP(a.last_login_at) AS login_epoch"""

@Service
class OperationsAccounts(private val jdbc: JdbcTemplate) {
    @Transactional
    fun seedOperator(username: String, password: String) {
        val name = normalizeName(username)
        check(namePattern.matches(name)) { "Invalid operations administrator username" }
        check(password.length in 12..128) { "Operations administrator password must contain 12–128 characters" }
        val existing = accountByName(name)
        if (existing != null) {
            check(existing.role == "OPERATOR") { "Operations administrator username conflicts with a user account" }
            return
        }
        try {
            jdbc.update(
                "INSERT INTO app_accounts(username, role, status, password_hash) VALUES(?, 'OPERATOR', 'ACTIVE', ?)",
                name, AccountCrypto.passwordHash(password),
            )
        } catch (error: DuplicateKeyException) {
            // Another instance may have initialized the same operator.
            check(accountByName(name, lock = true)?.role == "OPERATOR") { "Operations administrator username conflict" }
        }
    }

    @Transactional
    fun register(username: String, password: String): AccountSession {
        val name = normalizeName(username)
        if (!namePattern.matches(name)) reject(HttpStatus.BAD_REQUEST, "账号名须包含 3–40 位字母、数字、点、连字符或下划线")
        if (password.length !in 12..128) reject(HttpStatus.BAD_REQUEST, "密码须为 12–128 个字符")
        try {
            jdbc.update(
                "INSERT INTO app_accounts(username, role, status, password_hash) VALUES(?, 'USER', 'ACTIVE', ?)",
                name, AccountCrypto.passwordHash(password),
            )
        } catch (_: DuplicateKeyException) {
            reject(HttpStatus.CONFLICT, "账号名已使用")
        }
        val account = accountByName(name, lock = true) ?: error("Newly registered account disappeared")
        record(account.id, account.id, "REGISTER")
        return startSession(account)
    }

    @Transactional
    fun login(username: String, password: String): AccountSession {
        val name = normalizeName(username)
        if (!namePattern.matches(name) || password.length !in 1..128) {
            reject(HttpStatus.UNAUTHORIZED, "账号或密码错误")
        }
        val row = jdbc.query("SELECT $ACCOUNT_COLUMNS, a.password_hash FROM app_accounts a WHERE a.username=? FOR UPDATE",
            { rs, _ -> view(rs) to rs.getString("password_hash") }, name).firstOrNull()
        val verified = AccountCrypto.verify(password, row?.second)
        val account = row?.first
        if (!verified || account?.status != "ACTIVE") reject(HttpStatus.UNAUTHORIZED, "账号或密码错误")
        return startSession(account)
    }

    fun authorize(token: String?, adminOnly: Boolean = false): AccountView {
        if (token == null || !tokenPattern.matches(token)) reject(HttpStatus.UNAUTHORIZED, "请先登录")
        val account = jdbc.query(
            """SELECT $ACCOUNT_COLUMNS FROM app_account_sessions s JOIN app_accounts a ON a.id=s.account_id
               WHERE s.token_hash=? AND s.expires_at>CURRENT_TIMESTAMP AND a.status='ACTIVE'""",
            { rs, _ -> view(rs) }, AccountCrypto.digest(token),
        ).firstOrNull() ?: reject(HttpStatus.UNAUTHORIZED, "会话已失效，请重新登录")
        if (adminOnly && account.role != "OPERATOR") reject(HttpStatus.FORBIDDEN, "仅运营管理员可访问")
        return account
    }

    fun logout(token: String?) {
        if (token != null && tokenPattern.matches(token)) {
            jdbc.update("DELETE FROM app_account_sessions WHERE token_hash=?", AccountCrypto.digest(token))
        }
    }

    fun list(search: String): List<AccountView> {
        val text = normalizeName(search.take(40))
        return jdbc.query(
            """SELECT $ACCOUNT_COLUMNS FROM app_accounts a WHERE a.role='USER' AND LOCATE(?, a.username)>0 ORDER BY a.id DESC LIMIT 100""",
            { rs, _ -> view(rs) }, text,
        )
    }

    @Transactional
    fun setActive(actorId: Long, id: Long, active: Boolean): AccountView {
        val account = jdbc.query(
            "SELECT $ACCOUNT_COLUMNS FROM app_accounts a WHERE a.id=? AND a.role='USER' FOR UPDATE", { rs, _ -> view(rs) }, id,
        ).firstOrNull() ?: reject(HttpStatus.NOT_FOUND, "账号不存在")
        if (account.status == "PENDING") reject(HttpStatus.CONFLICT, "账号尚未开通")
        val status = if (active) "ACTIVE" else "DISABLED"
        if (account.status == status) return account
        jdbc.update("UPDATE app_accounts SET status=? WHERE id=?", status, id)
        if (!active) jdbc.update("DELETE FROM app_account_sessions WHERE account_id=?", id)
        record(actorId, id, if (active) "ENABLE" else "DISABLE")
        return account.copy(status = status)
    }

    fun audit(): List<AccountAudit> = jdbc.query(
        """SELECT actor.username, target.username, audit.action, UNIX_TIMESTAMP(audit.created_at) AS audit_epoch FROM ops_account_audit audit
           JOIN app_accounts actor ON actor.id=audit.actor_id JOIN app_accounts target ON target.id=audit.target_id
           ORDER BY audit.id DESC LIMIT 100""",
    ) { rs, _ -> AccountAudit(rs.getString(1), rs.getString(2), rs.getString(3), Instant.ofEpochSecond(rs.getLong("audit_epoch"))) }

    fun metrics(): OperationsMetrics {
        val counts = jdbc.query(
            "SELECT status, COUNT(*) FROM app_accounts WHERE role='USER' GROUP BY status",
        ) { rs, _ -> rs.getString(1) to rs.getLong(2) }.toMap()
        val photos = jdbc.query(
            """SELECT status, COUNT(*) FROM photo_analyses
               WHERE created_at>=CURRENT_TIMESTAMP - INTERVAL 7 DAY GROUP BY status""",
        ) { rs, _ -> rs.getString(1) to rs.getLong(2) }.toMap()
        return OperationsMetrics(counts["PENDING"] ?: 0, counts["ACTIVE"] ?: 0, counts["DISABLED"] ?: 0, photos)
    }

    private fun accountByName(name: String, lock: Boolean = false): AccountView? = jdbc.query(
        "SELECT $ACCOUNT_COLUMNS FROM app_accounts a WHERE a.username=?" + if (lock) " FOR UPDATE" else "",
        { rs, _ -> view(rs) }, name,
    ).firstOrNull()

    @Scheduled(initialDelay = 60_000, fixedDelay = 3_600_000)
    fun removeExpiredSessions() {
        jdbc.update("DELETE FROM app_account_sessions WHERE expires_at<=CURRENT_TIMESTAMP")
    }

    private fun startSession(account: AccountView): AccountSession {
        val token = AccountCrypto.token()
        jdbc.update(
            """INSERT INTO app_account_sessions(token_hash, account_id, expires_at)
               VALUES (?, ?, CURRENT_TIMESTAMP + INTERVAL 8 HOUR)""",
            AccountCrypto.digest(token), account.id,
        )
        jdbc.update("UPDATE app_accounts SET last_login_at=CURRENT_TIMESTAMP WHERE id=?", account.id)
        return AccountSession(token, checkNotNull(accountByName(account.username)) { "Updated account disappeared" })
    }

    private fun record(actor: Long, target: Long, action: String) {
        jdbc.update("INSERT INTO ops_account_audit(actor_id, target_id, action) VALUES(?, ?, ?)", actor, target, action)
    }

    private fun view(rs: ResultSet) = AccountView(
        rs.getLong("id"), rs.getString("username"), rs.getString("role"), rs.getString("status"),
        Instant.ofEpochSecond(rs.getLong("created_epoch")),
        rs.getLong("login_epoch").takeUnless { rs.wasNull() }?.let { Instant.ofEpochSecond(it) },
    )

    private fun normalizeName(value: String) = value.trim().lowercase(Locale.ROOT)
    private val namePattern = Regex("[a-z0-9][a-z0-9_.-]{2,39}")
    private val tokenPattern = Regex("[A-Za-z0-9_-]{43}")
}

private object AccountCrypto {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun token(): String = encoder.encodeToString(ByteArray(32).also(random::nextBytes))
    fun digest(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

    fun passwordHash(password: String): String {
        val salt = ByteArray(16).also(random::nextBytes)
        return encoder.encodeToString(salt) + ":" + encoder.encodeToString(derive(password, salt))
    }

    fun verify(password: String, stored: String?): Boolean {
        val parts = stored?.split(':', limit = 2)
        val salt = parts?.get(0)?.let(decoder::decode) ?: ByteArray(16)
        val expected = parts?.get(1)?.let(decoder::decode) ?: ByteArray(32)
        return MessageDigest.isEqual(derive(password, salt), expected) && stored != null
    }

    private fun derive(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, 600_000, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}

internal fun reject(status: HttpStatus, message: String): Nothing = throw ResponseStatusException(status, message)

@Component
class OperationsBootstrap(
    private val accounts: OperationsAccounts,
    @Value("\${yanxu.ops.admin-username:operator}") private val username: String,
    @Value("\${yanxu.ops.admin-password:}") private val password: String,
) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        if (password.isNotEmpty()) accounts.seedOperator(username, password)
    }
}
