package com.yanxu.android.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ApiEndpointTest {
    @Test fun localHttpUsesWebSocket() {
        assertEquals("ws://10.0.2.2:8080/ws/meals/7", ApiEndpoint.webSocketUrl("http://10.0.2.2:8080/api/v1", 7))
    }

    @Test fun secureApiUsesSecureWebSocket() {
        assertEquals("wss://example.test/ws/meals/42", ApiEndpoint.webSocketUrl("https://example.test/api/v1", 42))
    }
}
