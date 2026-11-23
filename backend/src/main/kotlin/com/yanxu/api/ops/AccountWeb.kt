package com.yanxu.api.ops

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.stereotype.Component
import org.springframework.stereotype.Controller
import org.springframework.web.bind.annotation.*
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.server.ResponseStatusException

data class AccountLoginRequest(val username: String, val password: String)
data class AccountRegisterRequest(val username: String, val password: String)
data class AccountStatusRequest(val active: Boolean?)

@RestController
@RequestMapping(path = ["/api/v1/accounts"], produces = [MediaType.APPLICATION_JSON_VALUE])
class AccountController(private val accounts: OperationsAccounts, private val limits: AccountAttemptLimits) {
    @PostMapping("/register", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun register(@RequestBody body: AccountRegisterRequest, request: HttpServletRequest): AccountSession {
        return limits.authenticate(request.remoteAddr, "register", body.username) {
            accounts.register(body.username, body.password)
        }
    }

    @PostMapping("/login", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun login(@RequestBody body: AccountLoginRequest, request: HttpServletRequest): AccountSession {
        return limits.authenticate(request.remoteAddr, "login", body.username) {
            accounts.login(body.username, body.password)
        }
    }

    @GetMapping("/me")
    fun me(request: HttpServletRequest) = accounts.authorize(request.bearer())

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(request: HttpServletRequest) = accounts.logout(request.bearer())
}

@RestController
@RequestMapping(path = ["/api/v1/ops"], produces = [MediaType.APPLICATION_JSON_VALUE])
class OperationsController(private val accounts: OperationsAccounts) {
    @GetMapping("/accounts")
    fun list(@RequestParam(defaultValue = "") q: String, request: HttpServletRequest): List<AccountView> {
        operator(request)
        return accounts.list(q)
    }

    @PutMapping("/accounts/{id}/status", consumes = [MediaType.APPLICATION_JSON_VALUE])
    fun status(@PathVariable id: Long, @RequestBody body: AccountStatusRequest, request: HttpServletRequest) =
        accounts.setActive(operator(request).id, id, body.active ?: reject(HttpStatus.BAD_REQUEST, "请选择账号状态"))

    @GetMapping("/audit")
    fun audit(request: HttpServletRequest): List<AccountAudit> {
        operator(request)
        return accounts.audit()
    }

    @GetMapping("/metrics")
    fun metrics(request: HttpServletRequest): OperationsMetrics {
        operator(request)
        return accounts.metrics()
    }

    private fun operator(request: HttpServletRequest) = accounts.authorize(request.bearer(), adminOnly = true)
}

private fun HttpServletRequest.bearer(): String? {
    val header = getHeader("Authorization") ?: return null
    return header.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)
}

@RestControllerAdvice(assignableTypes = [AccountController::class, OperationsController::class])
class AccountErrors {
    @ExceptionHandler(ResponseStatusException::class)
    fun status(error: ResponseStatusException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(error.statusCode).body(mapOf("message" to (error.reason ?: "操作未完成")))
}

@Controller
class AccountPages {
    @GetMapping("/ops", "/ops/")
    fun operations() = "redirect:/ops/index.html"

    @GetMapping("/account", "/account/")
    fun account() = "redirect:/account/index.html"
}

@Component
class AccountWebHeaders(
    @Value("\${yanxu.ops.allow-loopback-http:false}") private val allowLoopbackHttp: Boolean,
) : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return listOf("/ops", "/account", "/account-ui", "/api/v1/ops", "/api/v1/accounts")
            .none { path == it || path.startsWith("$it/") }
    }

    override fun doFilterInternal(
        request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain,
    ) {
        response.setHeader("Cache-Control", "no-store")
        response.setHeader("X-Content-Type-Options", "nosniff")
        response.setHeader("Referrer-Policy", "no-referrer")
        response.setHeader("Content-Security-Policy",
            "default-src 'self'; script-src 'self'; style-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'")
        val localPreview = allowLoopbackHttp && request.remoteAddr in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1")
        if (!request.isSecure && !localPreview) {
            response.sendError(403, "Use HTTPS")
            return
        }
        chain.doFilter(request, response)
    }
}

@Component
class AccountAttemptLimits {
    private var window = Long.MIN_VALUE
    private val clients = mutableMapOf<String, Int>()
    private val accounts = mutableMapOf<String, Int>()
    private val passwordWorkers = java.util.concurrent.Semaphore(4)

    fun <T> authenticate(address: String, operation: String, username: String? = null, action: () -> T): T {
        if (!passwordWorkers.tryAcquire()) busy()
        return try {
            check(address, operation, username)
            action()
        } finally {
            passwordWorkers.release()
        }
    }

    @Synchronized
    private fun check(address: String, operation: String, username: String?) {
        val now = Math.floorDiv(System.nanoTime(), 60_000_000_000L)
        if (window != now) {
            window = now
            clients.clear()
            accounts.clear()
        }
        val clientKey = "$operation:$address"
        val clientAttempts = clients[clientKey] ?: 0
        if (clientAttempts >= 60 || (clients.size >= 4096 && clientAttempts == 0)) busy()
        if (username != null) {
            val accountKey = "$address:${username.trim().take(40).lowercase(java.util.Locale.ROOT)}"
            val accountAttempts = accounts[accountKey] ?: 0
            if (accountAttempts >= 12 || (accounts.size >= 8192 && accountAttempts == 0)) busy()
            accounts[accountKey] = accountAttempts + 1
        }
        clients[clientKey] = clientAttempts + 1
    }

    private fun busy(): Nothing = reject(HttpStatus.TOO_MANY_REQUESTS, "尝试次数过多，请稍后重试")
}
