package com.yanxu.api.phasethree

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

/** The pre-existing anonymous task and meal mutations cannot bypass dual-kitchen ownership. */
@Component
class DualKitchenLegacyGuard(private val jdbc: JdbcTemplate, private val kitchens: DualKitchenService) : OncePerRequestFilter() {
    private val mealPath = Regex("^/api/v1/meals/([0-9]+)(/.*)?$")
    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val match = mealPath.matchEntire(request.requestURI) ?: return chain.doFilter(request, response)
        val mealId = match.groupValues[1].toLongOrNull() ?: return chain.doFilter(request, response)
        val suffix = match.groupValues[2]
        if (suffix == "/kitchen" || suffix.startsWith("/kitchen/")) return chain.doFilter(request, response)
        val mode = jdbc.query("SELECT cooking_mode FROM meals WHERE id=?", { rs, _ -> rs.getString(1) }, mealId).firstOrNull()
        if (mode != "DUAL") return chain.doFilter(request, response)
        val postMealWrite = suffix == "/ticket" || suffix == "/photos" || suffix.startsWith("/photos/") || suffix.matches(Regex("^/menu-items/[0-9]+/(?:participants/[0-9]+/)?feedback$"))
        if (request.method !in setOf("GET", "HEAD") && !postMealWrite) {
            response.sendError(HttpServletResponse.SC_CONFLICT, "双人厨房请使用协作操作入口")
            return
        }
        val header = request.getHeader("Authorization")
        val secret = header?.takeIf { it.startsWith("Bearer ") }?.substring(7)
        try { kitchens.memberFor(mealId, secret) } catch (_: Exception) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "请先恢复厨房成员身份")
            return
        }
        chain.doFilter(request, response)
    }
}
