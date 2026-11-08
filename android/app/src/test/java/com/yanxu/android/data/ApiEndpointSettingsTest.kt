package com.yanxu.android.data

import org.junit.Assert.*
import org.junit.Test

class ApiEndpointSettingsTest {
    @Test fun normalizeAndUseSameOriginForWebSocket() {
        val base=ApiEndpoint.normalize(" HTTP://192.168.1.10:8087/ ")
        assertEquals("http://192.168.1.10:8087/api/v1",base)
        assertEquals("ws://192.168.1.10:8087/ws/meals/42",ApiEndpoint.webSocketUrl(base,42))
        assertEquals("wss://example.com/ws/meals/2",ApiEndpoint.webSocketUrl(ApiEndpoint.normalize("https://example.com/api/v1/"),2))
    }
    @Test fun rejectAmbiguousOrUnsafeAddresses() {
        listOf("192.168.1.10:8087", "http://user:pass@example.com", "http://example.com/other", "http://example.com?x=1", "http://example.com:99999").forEach {
            assertTrue(it,runCatching { ApiEndpoint.normalize(it) }.isFailure)
        }
    }
}
