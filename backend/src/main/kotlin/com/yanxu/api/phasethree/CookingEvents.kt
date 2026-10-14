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
import java.util.concurrent.ConcurrentHashMap

@Component
class CookingEvents : TextWebSocketHandler() {
    private val listeners = ConcurrentHashMap<Long, MutableSet<WebSocketSession>>()

    override fun afterConnectionEstablished(session: WebSocketSession) {
        val mealId = session.uri?.path?.substringAfterLast('/')?.toLongOrNull() ?: run { session.close(CloseStatus.BAD_DATA); return }
        listeners.computeIfAbsent(mealId) { ConcurrentHashMap.newKeySet() }.add(session)
        synchronized(session) { session.sendMessage(TextMessage("{\"mealId\":$mealId,\"event\":\"REFRESH\"}")) }
    }

    override fun afterConnectionClosed(session: WebSocketSession, status: CloseStatus) {
        listeners.values.forEach { it.remove(session) }
    }

    /** Events are hints only. REST is the authority and recovers missed events. */
    fun publishAfterCommit(mealId: Long, event: String) {
        require(event in setOf("PLAN_PROPOSED", "PLAN_ADOPTED", "TASK_STARTED", "TASK_COMPLETED", "TASK_ADVANCED"))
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
class CookingWebSocketConfig(private val events: CookingEvents) : WebSocketConfigurer {
    override fun registerWebSocketHandlers(registry: WebSocketHandlerRegistry) {
        registry.addHandler(events, "/ws/meals/*")
    }
}

