package com.yanxu.api.phasethree

import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.TextMessage
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.handler.TextWebSocketHandler
import org.springframework.http.HttpStatus
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.server.ServerHttpRequest
import org.springframework.http.server.ServerHttpResponse
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.server.HandshakeInterceptor
import org.springframework.jdbc.core.JdbcTemplate
import java.util.concurrent.ConcurrentHashMap
import com.yanxu.api.ops.PersonalWorkspaces

@Component
class CookingEvents(private val jdbc: JdbcTemplate) : TextWebSocketHandler() {
    private val listeners = ConcurrentHashMap<Long, MutableSet<WebSocketSession>>()

    override fun afterConnectionEstablished(session: WebSocketSession) {
        val mealId = session.uri?.path?.substringAfterLast('/')?.toLongOrNull() ?: run { session.close(CloseStatus.BAD_DATA); return }
        listeners.computeIfAbsent(mealId) { ConcurrentHashMap.newKeySet() }.add(session)
        synchronized(session) { session.sendMessage(TextMessage("{\"mealId\":$mealId,\"event\":\"REFRESH\"}")) }
        if (session.attributes["kitchenMemberId"] != null) presenceChanged(mealId)
    }

    override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
        val mealId = session.uri?.path?.substringAfterLast('/')?.toLongOrNull()
        if (mealId != null) {
            listeners[mealId]?.remove(session)
            if (session.attributes["kitchenMemberId"] != null) presenceChanged(mealId)
        }
    }

    fun memberConnected(mealId: Long, memberId: Long): Boolean = listeners[mealId]?.any { it.isOpen && it.attributes["kitchenMemberId"] == memberId } == true
    private fun presenceChanged(mealId: Long) {
        jdbc.update("UPDATE kitchen_sessions SET revision=revision+1 WHERE open_meal_id=?", mealId)
        publishAfterCommit(mealId, "KITCHEN_CHANGED")
    }

    /** Existing anonymous solo listeners must not remain subscribed after switching to dual mode. */
    fun disconnectAfterCommit(mealId: Long) {
        val disconnect = { listeners[mealId]?.toList()?.forEach { session ->
            try { synchronized(session) { if (session.isOpen) session.close(CloseStatus.POLICY_VIOLATION) } } catch (_: Exception) { }
        } }
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { disconnect() }
        }) else disconnect()
    }

    /** Events are hints only. REST is the authority and recovers missed events. */
    fun publishAfterCommit(mealId: Long, event: String) {
        require(event in setOf("PLAN_PROPOSED", "PLAN_ADOPTED", "TASK_STARTED", "TASK_COMPLETED", "TASK_ADVANCED", "KITCHEN_CHANGED", "STOCK_CHANGED"))
        val emit = {
            listeners[mealId]?.toList()?.forEach { session ->
                try {
                    if (session.isOpen) {
                        synchronized(session) {
                            session.sendMessage(TextMessage("{\"mealId\":$mealId,\"event\":\"$event\"}"))
                        }
                    }
                } catch (_: Exception) {
                    listeners[mealId]?.remove(session)
                }
            }
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCommit() { emit() }
            })
        } else emit()
    }
}

@Configuration
@EnableWebSocket
class CookingWebSocketConfig(
    private val events: CookingEvents,
    private val kitchens: DualKitchenService,
    private val jdbc: JdbcTemplate,
    private val workspaces: PersonalWorkspaces,
    @Value("\${yanxu.accounts.require-workspace:true}") private val requireWorkspace: Boolean,
) : WebSocketConfigurer {
    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry.addHandler(events, "/ws/meals/*").addInterceptors(object : HandshakeInterceptor {
            override fun beforeHandshake(request: ServerHttpRequest, response: ServerHttpResponse, wsHandler: WebSocketHandler, attributes: MutableMap<String, Any>): Boolean {
                val mealId = request.uri.path.substringAfterLast('/').toLongOrNull() ?: return false
                val authorization = request.headers.getFirst("Authorization")
                val token = authorization?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }?.substring(7)
                val identity = if (requireWorkspace) try { workspaces.requireWorkspace(token) } catch (_: Exception) { response.setStatusCode(HttpStatus.UNAUTHORIZED); return false } else null
                val meal = jdbc.query("SELECT cooking_mode,workspace_id FROM meals WHERE id=?", { rs, _ -> rs.getString(1) to rs.getLong(2) }, mealId).firstOrNull()
                    ?: run { response.setStatusCode(HttpStatus.NOT_FOUND); return false }
                if (meal.first != "DUAL") {
                    if (identity != null && meal.second != identity.workspaceId) { response.setStatusCode(HttpStatus.NOT_FOUND); return false }
                    attributes["workspaceId"] = identity?.workspaceId ?: meal.second
                    return true
                }
                val secret = request.headers.getFirst("X-Yanxu-Kitchen-Secret")
                return try { attributes["kitchenMemberId"] = kitchens.memberFor(mealId, secret); attributes["workspaceId"] = identity?.workspaceId ?: meal.second; true } catch (_: Exception) { response.setStatusCode(HttpStatus.UNAUTHORIZED); false }
            }
            override fun afterHandshake(request: ServerHttpRequest, response: ServerHttpResponse, wsHandler: WebSocketHandler, exception: Exception?) = Unit
        })
    }
}

