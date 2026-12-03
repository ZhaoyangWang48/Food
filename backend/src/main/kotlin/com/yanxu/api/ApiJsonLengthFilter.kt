package com.yanxu.api

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter
import org.springframework.web.method.HandlerMethod
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping
import org.springframework.web.util.ContentCachingResponseWrapper

/** Frame completed synchronous REST JSON using its encoded byte length, before committing it. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
class ApiJsonLengthFilter(
    @Qualifier("requestMappingHandlerMapping") private val mappings: ObjectProvider<RequestMappingHandlerMapping>,
) : OncePerRequestFilter() {
    private val binaryPhotoPath = Regex("^/api/v1/meals/[0-9]+/photos/[0-9]+(?:/thumbnail)?$")

    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        if (!path.startsWith("/api/v1/") || request.isAsyncStarted ||
            request.getHeader("Upgrade").equals("websocket", ignoreCase = true) ||
            request.getHeader("Accept").orEmpty().contains("text/event-stream") ||
            (request.method in setOf("GET", "HEAD") && binaryPhotoPath.matches(path))) return true
        // Resolve declared async/streaming handlers before wrapping; MVC retains its response across dispatches.
        val method = try { mappings.getObject().getHandler(request)?.handler as? HandlerMethod } catch (_: Exception) { null }
        val signature = method?.returnType?.genericParameterType?.typeName.orEmpty()
        return listOf("Callable", "DeferredResult", "CompletionStage", "CompletableFuture", "WebAsyncTask", "Publisher", "Flux", "Mono", "StreamingResponseBody", "ResponseBodyEmitter", "SseEmitter").any(signature::contains)
    }

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val cached = ContentCachingResponseWrapper(response)
        chain.doFilter(request, cached)
        val type = cached.contentType.orEmpty().substringBefore(';')
        if ((type == "application/json" || type.endsWith("+json")) && !response.isCommitted && !request.isAsyncStarted) {
            cached.setContentLengthLong(cached.contentSize.toLong())
        }
        cached.copyBodyToResponse()
    }
}
