package com.yanxu.api

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties=["yanxu.market.refresh.enabled=false"])
@Import(ApiJsonFramingIntegrationTests.FramingEndpoints::class)
class ApiJsonFramingIntegrationTests {
    @LocalServerPort private var port:Int=0
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build()
    private val mapper=JsonMapper.builder().build()

    @Test fun repeatedLargeChineseJsonHasExactByteLengthAndNoChunkedTransfer() {
        repeat(40) { index ->
            val response=client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/framing-check?sequence=$index")).timeout(Duration.ofSeconds(10)).GET().build(),HttpResponse.BodyHandlers.ofByteArray())
            assertEquals(200,response.statusCode())
            assertTrue(response.body().size>8192)
            assertEquals(response.body().size.toLong(),response.headers().firstValueAsLong("Content-Length").orElseThrow())
            assertTrue(response.headers().firstValue("Transfer-Encoding").isEmpty)
            val json=mapper.readTree(response.body())
            assertEquals("采购与做饭步骤·中文数据",json.path("label").asText())
            assertEquals(400,json.path("items").size())
            assertEquals("步骤399：准备工具，检查顺序与人员限制。",json.path("items")[399].asText())
        }
    }

    @Test fun ordinaryApiSuccessAndHandledErrorAreCompleteJsonResponses() {
        listOf("/api/v1/recipes","/api/v1/meals/999999999").forEach { path ->
            val response=client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).GET().build(),HttpResponse.BodyHandlers.ofByteArray())
            assertFalse(response.body().isEmpty())
            assertEquals(response.body().size.toLong(),response.headers().firstValueAsLong("Content-Length").orElseThrow())
            assertTrue(response.headers().firstValue("Transfer-Encoding").isEmpty)
            mapper.readTree(response.body())
        }
    }

    @Test fun asyncJsonAndPrivatePhotoBinaryRemainReadableWithoutJsonBuffering() {
        val async=client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/framing-async")).GET().build(),HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(200,async.statusCode())
        assertEquals("异步不缓存",mapper.readTree(async.body()).path("label").asText())
        val binary=client.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/meals/123/photos/456")).GET().build(),HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(200,binary.statusCode())
        assertEquals("image/jpeg",binary.headers().firstValue("Content-Type").orElseThrow())
        assertArrayEquals(byteArrayOf(1,2,3,4),binary.body())
    }

    @TestConfiguration
    class FramingEndpoints { @Bean fun framingController()=FramingController() }
    @RestController
    class FramingController {
        @GetMapping("/api/v1/framing-async") fun async()=java.util.concurrent.Callable { mapOf("label" to "异步不缓存") }
        @GetMapping("/api/v1/meals/123/photos/456", produces=["image/jpeg"]) fun photo()=byteArrayOf(1,2,3,4)
        @GetMapping("/api/v1/framing-check") fun large()=mapOf("label" to "采购与做饭步骤·中文数据","items" to (0 until 400).map { "步骤$it：准备工具，检查顺序与人员限制。" })
    }
}
