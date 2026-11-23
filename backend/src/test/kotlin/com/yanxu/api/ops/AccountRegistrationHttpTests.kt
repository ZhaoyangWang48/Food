package com.yanxu.api.ops

import org.junit.jupiter.api.Assertions.assertEquals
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["yanxu.ops.allow-loopback-http=true", "yanxu.accounts.require-workspace=true"],
)
class AccountRegistrationHttpTests @Autowired constructor(
    private val jdbc: JdbcTemplate,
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
            "SELECT id, role, status, password_hash FROM app_accounts WHERE username=?",
            username,
        )
        assertEquals("USER", stored["role"])
        assertEquals("ACTIVE", stored["status"])
        assertTrue((stored["password_hash"] as String).contains(':'))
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
