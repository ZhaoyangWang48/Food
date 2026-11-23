package com.yanxu.api.ops

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.web.server.ResponseStatusException
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.util.UUID

@EnabledIfEnvironmentVariable(named = "YANXU_OPS_VERIFY", matches = "true")
@SpringBootTest(properties = [
    "yanxu.ops.admin-password=integration-admin-password",
])
class OperationsAccountTests @Autowired constructor(private val accounts: OperationsAccounts, private val workspaces: PersonalWorkspaces) {
    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun isolatedDataSource(registry: DynamicPropertyRegistry) {
            val url = System.getenv("YANXU_OPS_TEST_URL").orEmpty()
            require(Regex("""jdbc:mysql://127\.0\.0\.1:[0-9]+/yanxu_test_ops_[0-9]{17}(?:\?.*)?""").matches(url)) {
                "OperationsAccountTests requires an isolated loopback yanxu_test_ops_* database"
            }
            registry.add("spring.datasource.url") { url }
        }
    }

    @Test
    fun `registered users are isolated and disabling revokes sessions even after reenable`() {
        val admin = accounts.login("operator", "integration-admin-password")
        val operator = accounts.authorize(admin.token, adminOnly = true)
        val username = "tester-" + UUID.randomUUID().toString().take(8)
        val user = accounts.register(username, "integration-user-password")
        val principal = accounts.authorize(user.token)
        assertEquals(username, principal.username)
        assertEquals(403, assertThrows(ResponseStatusException::class.java) {
            accounts.authorize(user.token, adminOnly = true)
        }.statusCode.value())
        assertEquals(409, assertThrows(ResponseStatusException::class.java) {
            accounts.register(username.uppercase(), "a-different-password")
        }.statusCode.value())
        assertTrue(accounts.list(username).any { it.id == principal.id && it.status == "ACTIVE" })
        accounts.setActive(operator.id, principal.id, false)
        assertEquals(401, assertThrows(ResponseStatusException::class.java) {
            accounts.authorize(user.token)
        }.statusCode.value())
        assertEquals(401, assertThrows(ResponseStatusException::class.java) {
            accounts.login(username, "integration-user-password")
        }.statusCode.value())
        accounts.setActive(operator.id, principal.id, true)
        assertEquals(401, assertThrows(ResponseStatusException::class.java) {
            accounts.authorize(user.token)
        }.statusCode.value())
        val fresh = accounts.login(username, "integration-user-password")
        assertEquals(principal.id, accounts.authorize(fresh.token).id)
        accounts.logout(fresh.token)
        assertThrows(ResponseStatusException::class.java) { accounts.authorize(fresh.token) }
        assertTrue(accounts.audit().any { it.target == username && it.action == "DISABLE" })
        assertTrue(accounts.metrics().activeAccounts > 0)
    }

    @Test
    fun workspacesAreUniqueStableAndNeverTheDemo() {
        val admin = accounts.login("operator", "integration-admin-password")
        val operator = accounts.authorize(admin.token, adminOnly = true)
        val firstName = "workspace-" + UUID.randomUUID().toString().take(8)
        val secondName = "workspace-" + UUID.randomUUID().toString().take(8)
        val first = accounts.register(firstName, "integration-user-password")
        val second = accounts.register(secondName, "integration-user-password")
        val firstWorkspace = workspaces.requireWorkspace(first.token)
        val secondWorkspace = workspaces.requireWorkspace(second.token)
        assertEquals(first.account.id, firstWorkspace.accountId)
        assertEquals(second.account.id, secondWorkspace.accountId)
        assertNotEquals(firstWorkspace.workspaceId, secondWorkspace.workspaceId)
        assertNotEquals(1L, firstWorkspace.workspaceId)
        val renewed = accounts.login(firstName, "integration-user-password")
        assertEquals(firstWorkspace, workspaces.requireWorkspace(renewed.token))
        accounts.setActive(operator.id, first.account.id, false)
        assertEquals(401, assertThrows(ResponseStatusException::class.java) {
            workspaces.requireWorkspace(first.token)
        }.statusCode.value())
    }
}
