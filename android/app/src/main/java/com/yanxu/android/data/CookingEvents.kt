package com.yanxu.android.data

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/** Push is advisory; CookingScreen always reloads the authoritative REST state. */
object CookingEvents {
    private val client = OkHttpClient.Builder().pingInterval(10, TimeUnit.SECONDS).build()

    fun connect(mealId: Long, onEvent: () -> Unit, onDisconnect: () -> Unit, secret: String? = null, onConnected: () -> Unit = {}): WebSocket {
        val builder = Request.Builder().url(ApiEndpoint.webSocketUrl(mealId))
        LocalApi.accountTokenForSocket()?.let { builder.header("Authorization", "Bearer $it") }
        if (secret != null) builder.header("X-Yanxu-Kitchen-Secret", secret)
        val request = builder.build()
        return client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { onConnected() }
            override fun onMessage(webSocket: WebSocket, text: String) { onEvent() }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { onDisconnect() }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { onDisconnect() }
        })
    }
}
