package com.yanxu.api

import org.junit.jupiter.api.Assertions.*
import com.yanxu.api.ops.OperationsAccounts
import com.yanxu.api.ops.PersonalWorkspaces
import com.yanxu.api.ops.WorkspaceRequestContext
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import java.util.UUID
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
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ApiJsonFramingIntegrationTests @Autowired constructor(
    private val accounts: OperationsAccounts, private val workspaces: PersonalWorkspaces, private val meals: MealService,
) {
    private lateinit var token: String
    private var mealId = 0L

    @BeforeAll fun createWorkspaceFixture() {
        token = accounts.register("framing-" + UUID.randomUUID().toString().take(12), "framing-check-password").token
        WorkspaceRequestContext.install(workspaces.requireWorkspace(token))
        try {
            mealId = meals.createMeal(MealInput("中文响应测试", "家庭聚餐", restrictionsConfirmed = true)).id
        } finally {
            WorkspaceRequestContext.install(null)
        }
    }

    private fun request(path: String) = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
        .header("Authorization", "Bearer $token")

    @LocalServerPort private var port:Int=0
    private val client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).version(HttpClient.Version.HTTP_1_1).build()
    private val mapper=JsonMapper.builder().build()

    @Test fun repeatedLargeChineseJsonHasExactByteLengthAndNoChunkedTransfer() {
        repeat(40) { index ->
            val response=client.send(request("/api/v1/framing-check?sequence=$index").timeout(Duration.ofSeconds(10)).GET().build(),HttpResponse.BodyHandlers.ofByteArray())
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
            val response=client.send(request(path).GET().build(),HttpResponse.BodyHandlers.ofByteArray())
            assertFalse(response.body().isEmpty())
            assertEquals(response.body().size.toLong(),response.headers().firstValueAsLong("Content-Length").orElseThrow())
            assertTrue(response.headers().firstValue("Transfer-Encoding").isEmpty)
            mapper.readTree(response.body())
        }
    }

    @Test fun asyncJsonAndPrivatePhotoBinaryRemainReadableWithoutJsonBuffering() {
        val async=client.send(request("/api/v1/framing-async").GET().build(),HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(200,async.statusCode())
        assertEquals("异步不缓存",mapper.readTree(async.body()).path("label").asText())
        val binary=client.send(request("/api/v1/meals/$mealId/photos/456").GET().build(),HttpResponse.BodyHandlers.ofByteArray())
        assertEquals(200,binary.statusCode())
        assertEquals("image/jpeg",binary.headers().firstValue("Content-Type").orElseThrow())
        assertArrayEquals(byteArrayOf(1,2,3,4),binary.body())
    }

    @TestConfiguration
    class FramingEndpoints { @Bean fun framingController()=FramingController() }
    @RestController
    class FramingController {
        @GetMapping("/api/v1/framing-async") fun async()=java.util.concurrent.Callable { mapOf("label" to "异步不缓存") }
        @GetMapping("/api/v1/meals/{mealId}/photos/456", produces=["image/jpeg"]) fun photo()=byteArrayOf(1,2,3,4)
        @GetMapping("/api/v1/framing-check") fun large()=mapOf("label" to "采购与做饭步骤·中文数据","items" to (0 until 400).map { "步骤$it：准备工具，检查顺序与人员限制。" })
    }
}
