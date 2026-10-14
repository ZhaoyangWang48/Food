package com.yanxu.android.data

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Push is advisory; CookingScreen always reloads the authoritative REST state. */
object CookingEvents {
    private val client = OkHttpClient()

    fun connect(mealId: Long, onEvent: () -> Unit, onDisconnect: () -> Unit): WebSocket {
        val request = Request.Builder().url(ApiEndpoint.webSocketUrl(mealId)).build()
        return client.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { onEvent() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { onDisconnect() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { onDisconnect() }
        })
    }
}
