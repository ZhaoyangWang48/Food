package com.yanxu.android.data

import com.yanxu.android.BuildConfig

/** A single build-time endpoint for REST and advisory WebSocket events. */
object ApiEndpoint {
    val restBaseUrl: String = BuildConfig.API_BASE_URL

    fun webSocketUrl(mealId: Long): String = webSocketUrl(restBaseUrl, mealId)

    internal fun webSocketUrl(restBaseUrl: String, mealId: Long): String {
        val origin = restBaseUrl.removeSuffix("/api/v1")
        val socketOrigin = when {
            origin.startsWith("https://") -> "wss://${origin.removePrefix("https://")}"
            origin.startsWith("http://") -> "ws://${origin.removePrefix("http://")}"
            else -> error("Unsupported API URL")
        }
        return "$socketOrigin/ws/meals/$mealId"
    }
}
