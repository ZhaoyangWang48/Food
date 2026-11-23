package com.yanxu.api.ops

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.web.filter.OncePerRequestFilter

/** Request identity is installed only after the account session is verified. */
object WorkspaceRequestContext {
    private val current = ThreadLocal<WorkspaceIdentity?>()
    fun workspaceId(): Long = current.get()?.workspaceId ?: 1L // direct service tests exercise the demo workspace
    internal fun install(identity: WorkspaceIdentity?) { if (identity == null) current.remove() else current.set(identity) }
}

@Component
@ConditionalOnProperty(prefix = "yanxu.accounts", name = ["require-workspace"], havingValue = "true", matchIfMissing = true)
class WorkspaceRequestFilter(
    private val workspaces: PersonalWorkspaces,
    private val jdbc: JdbcTemplate,
) : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return path == "/api/status" || path.startsWith("/api/v1/accounts/") ||
            path == "/api/v1/accounts" || path == "/api/v1/ops" || path.startsWith("/api/v1/ops/") ||
            !path.startsWith("/api/v1/")
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val header = request.getHeader("Authorization")
        val token = header?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)
        val identity = try {
            workspaces.requireWorkspace(token)
        } catch (error: org.springframework.web.server.ResponseStatusException) {
            response.status = error.statusCode.value()
            response.contentType = "application/json"
            response.writer.write("{\"message\":\"${error.reason ?: "请先登录"}\"}")
            return
        }

        val path = request.requestURI.removePrefix(request.contextPath)
        val sharedCatalogWrite = (path == "/api/v1/ingredients" && request.method != "GET") ||
            (path.matches(Regex("^/api/v1/nutrition/ingredients/[0-9]+$")) && request.method != "GET")
        if (sharedCatalogWrite) {
            response.status = HttpServletResponse.SC_FORBIDDEN
            response.contentType = "application/json"
            response.writer.write("{\"message\":\"标准目录由宴序维护\"}")
            return
        }
        val mealId = Regex("^/api/v1/meals/([0-9]+)(?:/|$)").find(path)?.groupValues?.get(1)?.toLongOrNull()
        if (mealId != null && !path.contains("/kitchen")) {
            val owned = jdbc.query(
                "SELECT 1 FROM meals WHERE id=? AND workspace_id=?",
                { _, _ -> true }, mealId, identity.workspaceId,
            ).firstOrNull() == true
            if (!owned) {
                response.status = HttpServletResponse.SC_NOT_FOUND
                response.contentType = "application/json"
                response.writer.write("{\"message\":\"聚餐不存在\"}")
                return
            }
        }

        WorkspaceRequestContext.install(identity)
        try {
            chain.doFilter(request, response)
        } finally {
            WorkspaceRequestContext.install(null)
        }
    }
}
