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
    private val current = ThreadLocal<Long?>()
    fun workspaceId(): Long = current.get() ?: 1L // direct service tests exercise the demo workspace
    private fun setWorkspace(id: Long?) { if (id == null) current.remove() else current.set(id) }
    internal fun install(identity: WorkspaceIdentity?) = setWorkspace(identity?.workspaceId)

    internal fun <T> withWorkspace(workspaceId: Long, action: () -> T): T {
        val original = current.get()
        setWorkspace(workspaceId)
        return try { action() } finally { setWorkspace(original) }
    }
}

@Component
@ConditionalOnProperty(prefix = "yanxu.accounts", name = ["require-workspace"], havingValue = "true", matchIfMissing = true)
class WorkspaceRequestFilter(
    private val workspaces: PersonalWorkspaces,
    private val jdbc: JdbcTemplate,
    private val json: tools.jackson.databind.ObjectMapper,
) : OncePerRequestFilter() {
    private val mealPath = Regex("^/api/v1/meals/([0-9]+)(/.*)?$")
    private val nutritionIngredientPath = Regex("^/api/v1/nutrition/ingredients/[0-9]+$")
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return path == "/api/status" || path.startsWith("/api/v1/accounts/") ||
            path == "/api/v1/accounts" || path == "/api/v1/ops" || path.startsWith("/api/v1/ops/") ||
            !path.startsWith("/api/v1/")
    }

    private fun writeError(response: HttpServletResponse, status: Int, message: String) {
        response.status = status
        response.contentType = "application/json; charset=UTF-8"
        response.outputStream.write(json.writeValueAsBytes(mapOf("message" to message)))
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val header = request.getHeader("Authorization")
        val token = header?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)
        val identity = try {
            workspaces.requireWorkspace(token)
        } catch (error: org.springframework.web.server.ResponseStatusException) {
            if (error.statusCode.value() == HttpServletResponse.SC_UNAUTHORIZED) {
                response.setHeader("WWW-Authenticate", "Bearer realm=\"yanxu-account\"")
            }
            writeError(response, error.statusCode.value(), error.reason ?: "请先登录")
            return
        }

        val path = request.requestURI.removePrefix(request.contextPath)
        val sharedCatalogWrite = (path == "/api/v1/ingredients" && request.method != "GET") ||
            (nutritionIngredientPath.matches(path) && request.method != "GET")
        if (sharedCatalogWrite) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "标准目录由宴序维护")
            return
        }
        val route = mealPath.matchEntire(path)
        val mealId = route?.groupValues?.get(1)?.toLongOrNull()
        val mealSection = route?.groupValues?.get(2).orEmpty()
        // Kitchen members can belong to a different workspace. The controller checks their room credentials.
        val kitchenMemberRoute = mealSection.startsWith("/kitchen/") || (mealSection == "/kitchen" && request.method == "GET")
        if (mealId != null && !kitchenMemberRoute) {
            val owned = jdbc.query(
                "SELECT 1 FROM meals WHERE id=? AND workspace_id=?",
                { _, _ -> true }, mealId, identity.workspaceId,
            ).firstOrNull() == true
            if (!owned) {
                writeError(response, HttpServletResponse.SC_NOT_FOUND, "聚餐不存在")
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
