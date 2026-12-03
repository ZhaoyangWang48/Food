package com.yanxu.api.ops

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["yanxu.ops.allow-loopback-http=true", "yanxu.accounts.require-workspace=true"],
)
class AccountRegistrationHttpTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
    private val accounts: OperationsAccounts,
) {
    @LocalServerPort
    private var port: Int = 0

    @Test
    fun registrationCreatesAnActiveUserSessionAndPersonalWorkspace() {
        val username = "signup-${UUID.randomUUID().toString().take(12)}"
        val password = "registration-password-12"
        val response = request("POST", "/api/v1/accounts/register", mapOf("username" to username.uppercase(), "password" to password))
        assertEquals(200, response.statusCode())
        val body = mapper.readValue(response.body(), Map::class.java)
        assertEquals(username, body["account"].asAccount()["username"])
        assertEquals("USER", body["account"].asAccount()["role"])
        val token = body["token"] as String
        assertEquals(43, token.length)

        val profiles = request("GET", "/api/v1/profiles", token = token)
        assertEquals(200, profiles.statusCode())
        assertTrue(mapper.readValue(profiles.body(), List::class.java).isEmpty())

        val stored = jdbc.queryForMap(
            """SELECT id, role, status, password_hash, UNIX_TIMESTAMP(created_at) AS created_epoch,
               UNIX_TIMESTAMP(last_login_at) AS login_epoch FROM app_accounts WHERE username=?""",
            username,
        )
        assertEquals("USER", stored["role"])
        assertEquals("ACTIVE", stored["status"])
        assertTrue((stored["password_hash"] as String).contains(':'))
        val me = request("GET", "/api/v1/accounts/me", token = token)
        assertEquals(200, me.statusCode())
        val profile = mapper.readTree(me.body())
        for ((field, column) in mapOf("createdAt" to "created_epoch", "lastLoginAt" to "login_epoch")) {
            val expected = Instant.ofEpochSecond((stored.getValue(column) as Number).toLong())
            assertEquals(expected, Instant.parse(profile.get(field).asText()))
            assertEquals(expected, Instant.parse(body["account"].asAccount()[field] as String))
        }
        val accountId = stored["id"] as Long
        val workspaceCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM personal_workspaces WHERE account_id=? AND kind='PERSONAL'",
            Int::class.java,
            accountId,
        )
        assertEquals(1, workspaceCount)
        val auditCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM ops_account_audit WHERE target_id=? AND action='REGISTER'",
            Int::class.java,
            accountId,
        )
        assertEquals(1, auditCount)

        val duplicate = request("POST", "/api/v1/accounts/register", mapOf("username" to username.uppercase(), "password" to password))
        assertEquals(409, duplicate.statusCode())
        val invalid = request("POST", "/api/v1/accounts/register", mapOf("username" to username + "!", "password" to "short"))
        assertEquals(400, invalid.statusCode())
    }

    @Test
    @Transactional
    fun accountAndAuditTimesRetainTheirInstantsAcrossDatabaseSessionTimeZones() {
        val username = "clock-${UUID.randomUUID().toString().take(12)}"
        val password = "registration-password-12"
        val session = accounts.register(username, password)
        val id = session.account.id
        val created = Instant.parse("2024-03-01T01:23:45Z")
        val lastLogin = created.plusSeconds(600)
        val audited = created.plusSeconds(8)
        jdbc.update("UPDATE app_accounts SET created_at=FROM_UNIXTIME(?), last_login_at=FROM_UNIXTIME(?) WHERE id=?",
            created.epochSecond, lastLogin.epochSecond, id)
        jdbc.update("UPDATE ops_account_audit SET created_at=FROM_UNIXTIME(?) WHERE target_id=? AND action='REGISTER'",
            audited.epochSecond, id)

        val previousZone = requireNotNull(jdbc.queryForObject("SELECT @@session.time_zone", String::class.java))
        try {
            for (zone in listOf("+00:00", "+08:00")) {
                jdbc.update("SET SESSION time_zone=?", zone)
                val current = accounts.authorize(session.token)
                assertEquals(created, current.createdAt)
                assertEquals(lastLogin, current.lastLoginAt)
                assertEquals(current, accounts.list(username).single())
                assertEquals(audited, accounts.audit().single { it.target == username && it.action == "REGISTER" }.at)
            }
            jdbc.update("UPDATE app_accounts SET last_login_at=NULL WHERE id=?", id)
            assertNull(accounts.list(username).single().lastLoginAt)
            val loggedIn = accounts.login(username, password)
            val loginEpoch = requireNotNull(jdbc.queryForObject("SELECT UNIX_TIMESTAMP(last_login_at) FROM app_accounts WHERE id=?", Long::class.java, id))
            assertEquals(Instant.ofEpochSecond(loginEpoch), loggedIn.account.lastLoginAt)
            assertEquals(loggedIn.account, accounts.authorize(loggedIn.token))
        } finally {
            jdbc.update("SET SESSION time_zone=?", previousZone)
        }
    }

    @Test
    fun registrationCannotClaimALegacyPendingUsername() {
        val username = "legacy-${UUID.randomUUID().toString().take(12)}"
        jdbc.update("INSERT INTO app_accounts(username, role, status) VALUES(?, 'USER', 'PENDING')", username)

        val response = request("POST", "/api/v1/accounts/register", mapOf("username" to username.uppercase(), "password" to "registration-password-12"))

        assertEquals(409, response.statusCode())
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM app_accounts WHERE username=?", String::class.java, username))
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ops_account_audit WHERE target_id=(SELECT id FROM app_accounts WHERE username=?) AND action='REGISTER'", Int::class.java, username))
    }

    @Test
    fun registrationUsesThePerAccountAttemptLimit() {
        val username = "limited-${UUID.randomUUID().toString().take(8)}"
        repeat(12) {
            assertEquals(400, request("POST", "/api/v1/accounts/register", mapOf("username" to username, "password" to "short")).statusCode())
        }
        val limited = request("POST", "/api/v1/accounts/register", mapOf("username" to username, "password" to "short"))
        assertEquals(429, limited.statusCode())
    }

    @Test
    fun concurrentRegistrationForTheSameNameCreatesOnlyOneAccount() {
        val username = "race-${UUID.randomUUID().toString().take(12)}"
        val gate = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val attempts = List(2) {
                workers.submit<HttpResponse<String>> {
                    gate.await()
                    request("POST", "/api/v1/accounts/register", mapOf("username" to username, "password" to "registration-password-12"))
                }
            }
            gate.countDown()
            val statuses = attempts.map { it.get().statusCode() }.sorted()

            assertEquals(listOf(200, 409), statuses)
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM app_accounts WHERE username=? AND role='USER' AND status='ACTIVE'", Int::class.java, username))
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM ops_account_audit WHERE target_id=(SELECT id FROM app_accounts WHERE username=?) AND action='REGISTER'", Int::class.java, username))
        } finally {
            workers.shutdownNow()
        }
    }

    @Test
    fun menuReportsExpiredAccountSessionsInChinese() {
        val response = request("GET", "/api/v1/meals/1/menu-sessions/latest", token = "x".repeat(43))
        assertEquals(401, response.statusCode())
        assertEquals("Bearer realm=\"yanxu-account\"", response.headers().firstValue("WWW-Authenticate").orElse(""))
        assertEquals("会话已失效，请重新登录", mapper.readTree(response.body()).get("message").asText())
    }

    private val client = HttpClient.newHttpClient()
    private val mapper = jacksonObjectMapper()

    private fun request(method: String, path: String, payload: Any? = null, token: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
        if (payload != null) builder.header("Content-Type", "application/json")
        if (token != null) builder.header("Authorization", "Bearer $token")
        val body = payload?.let(mapper::writeValueAsString) ?: ""
        val request = builder.method(method, if (payload == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body)).build()
        return client.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun Any?.asAccount(): Map<*, *> = this as Map<*, *>
}
