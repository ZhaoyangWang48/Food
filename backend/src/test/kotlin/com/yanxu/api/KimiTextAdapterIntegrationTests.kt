package com.yanxu.api

import com.sun.net.httpserver.HttpServer
import com.yanxu.api.foodcatalog.FoodCatalogService
import com.yanxu.api.menusession.*
import com.yanxu.api.phasefour.*
import com.yanxu.api.phasetwo.GuestInput
import com.yanxu.api.phasetwo.MealInput
import com.yanxu.api.phasetwo.MealService
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets.UTF_8
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(properties = ["spring.ai.model.chat=none", "yanxu.ai.menu-mock-timeout-ms=1200"])
@ActiveProfiles("menu-loopback")
@Transactional
class KimiTextAdapterIntegrationTests @Autowired constructor(
    private val model: AgentModel,
    private val json: JsonMapper,
    private val jdbc: JdbcTemplate,
    private val meals: MealService,
    private val planning: MenuPlanningTools,
    private val foodCatalog: FoodCatalogService,
    private val nutrition: NutritionService, private val transactions: PlatformTransactionManager,
    private val usage: AiUsageService,
) {
    private val service get() = MenuPlanningService(jdbc, meals, planning, model, AgentUsageBudget(jdbc, 100),
        json, foodCatalog, Executor { it.run() })

    @BeforeEach fun reset() {
        received.clear()
        answer.set { Reply(content = """{"ok":true}""", delayMs = 40) }
    }

    @Test
    fun textAdapterSendsConfiguredModelToTheChatEndpoint() {
        assertTrue(model.available())
        val response = model.completeWithUsage("返回 JSON", "菜单搭配测试")
        assertEquals("""{"ok":true}""", response.content)
        assertEquals(11, response.promptTokens)
        assertEquals(7, response.completionTokens)
        val request = received.single()
        assertEquals("/v1/chat/completions", request.first)
        val body = json.readTree(request.second)
        assertEquals("kimi-k3", body.path("model").asText())
        assertEquals("low", body.path("reasoning_effort").asText())
        assertEquals(2048, body.path("max_tokens").intValue())
        assertFalse(body.has("thinking"))
        assertEquals("菜单搭配测试", body.path("messages").path(1).path("content").asText())
    }

    @Test fun nonReasoningModelDisablesThinkingAndAResponseWithOnlyReasoningCannotBecomeAMenu() {
        val conventional = SpringAiKimiModel(json, true, "local-test", "http://127.0.0.1:${server.address.port}",
            "kimi-k2.6", 1200, loopback = true)
        answer.set { Reply(content = "") }
        val empty = assertThrows(AgentOutputInvalid::class.java) { conventional.completeWithUsage("系统", "本餐") }
        assertEquals(7, empty.reply?.completionTokens)
        val body = json.readTree(received.single().second)
        assertEquals("disabled", body.path("thinking").path("type").asText())
        assertFalse(body.has("reasoning_effort"))
        assertEquals(1024, body.path("max_tokens").intValue())
    }

    @Test fun oversizedChunkedReplyIsRejectedBeforeItCanBecomeAMenu() {
        answer.set { Reply(content = "菜".repeat(30_000), chunked = true) }
        assertThrows(AgentOutputInvalid::class.java) { model.completeWithUsage("系统", "本餐") }
        assertEquals(1, received.size)
    }

    @Test fun disabledProviderAndOffHostMockConfigurationCannotSendRequests() {
        val disabled = SpringAiKimiModel(json, false, "local-test", "http://127.0.0.1:${server.address.port}",
            "kimi-k3", 1200, loopback = true)
        assertFalse(disabled.available())
        assertThrows(AgentUnavailable::class.java) { disabled.complete("系统", "本餐") }
        assertThrows(IllegalArgumentException::class.java) {
            SpringAiKimiModel(json, true, "local-test", "https://api.moonshot.cn/v1", "kimi-k3", 1200, loopback = true)
        }
        assertTrue(received.isEmpty())
    }

    @Test fun visionAcceptsBothOfficialEndpointFormsWithoutSendingAnythingToThem() {
        for (base in listOf("https://api.moonshot.cn", "https://api.moonshot.ai/v1/")) {
            assertTrue(KimiPhotoVisionModel(json, "openai", "unused", base, "kimi-k3").available())
            assertThrows(IllegalArgumentException::class.java) {
                KimiPhotoVisionModel(json, "openai", "unused", base, "kimi-k3", loopback = true)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            KimiPhotoVisionModel(json, "openai", "unused", "http://127.0.0.1:${server.address.port}", "kimi-k3")
        }
        assertTrue(received.isEmpty())
    }

    @Test fun visionReturnsSpecificFailuresAndAcceptsOneFencedResultOnAnExplicitRetry() {
        val base = "http://127.0.0.1:${server.address.port}"
        val vision = KimiPhotoVisionModel(json, "openai", "local-test", base, "KiMi-K3", timeoutMs = 1200, loopback = true)
        val storage = object : PrivatePhotoStore {
            private val files = mutableMapOf<String, ByteArray>()
            override fun put(key: String, bytes: ByteArray, mimeType: String) { files[key] = bytes }
            override fun get(key: String) = files.getValue(key)
            override fun delete(key: String) { files.remove(key) }
        }
        val photos = PhotoService(jdbc, meals, storage)
        val analysis = PhotoAnalysisService(jdbc, meals, photos, nutrition, vision, json, 100, "KiMi-K3", transactions)
        val meal = meals.createMeal(MealInput("餐桌识图", "家庭"))
        val bytes = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
        val photo = photos.upload(meal.id, MockMultipartFile("file", "dish.jpg", "image/jpeg", bytes))
        val fullContent = """{"foodVisible":false,"candidateRecipeId":null,"visibleObservations":[],"needsReview":[]}"""
        for ((mock, code) in listOf(
            Reply(content = fullContent, finishReason = "length") to "INVALID_OUTPUT",
            Reply(content = "菜".repeat(30_000), chunked = true) to "INVALID_OUTPUT",
            Reply(status = 429) to "PROVIDER_BUSY",
            Reply(status = 403) to "PROVIDER_REJECTED",
            Reply(delayMs = 3200) to "PROVIDER_TIMEOUT",
        )) {
            answer.set { mock }
            val result = analysis.analyze(meal.id, photo.id)
            assertEquals("FAILED", result.status)
            assertEquals(code, result.errorCode)
            if (mock.finishReason == "length") assertEquals(7, result.completionTokens)
        }
        answer.set { Reply(content = "```JSON\n$fullContent\n```") }
        assertEquals("UNKNOWN", analysis.analyze(meal.id, photo.id).status)
        assertEquals("UNKNOWN", analysis.analyze(meal.id, photo.id).status)
        assertEquals(6, received.size)
        val (path, request) = received.first()
        assertEquals("/v1/chat/completions", path)
        val body = json.readTree(request)
        assertEquals(2048, body.path("max_tokens").asInt())
        assertEquals("low", body.path("reasoning_effort").asText())
        assertTrue(body.path("messages").path(1).path("content").path(1).path("image_url").path("url")
            .asText().startsWith("data:image/jpeg;base64,"))
        val conventional = KimiPhotoVisionModel(json, "openai", "local-test", "$base/v1/", "kimi-k2.6", timeoutMs = 1200, loopback = true)
        conventional.analyzePurchase(bytes, "青菜")
        assertEquals("/v1/chat/completions", received.last().first)
        assertEquals(1024, json.readTree(received.last().second).path("max_tokens").asInt())
    }

    private fun runMenu(): MenuSessionView {
        val meal = meals.createMeal(MealInput("周末午餐", "家庭聚餐", targetDishCount = 3,
            guests = listOf(GuestInput("家人", "成人")), restrictionsConfirmed = true))
        val s = service
        var view = s.create(meal.id, CreateMenuSessionInput(UUID.randomUUID().toString(), meal.version))
        fun turn(action: String = "ANSWER", id: Long? = null, ai: Boolean = false) {
            view = s.turn(meal.id, view.id, MenuTurnInput(UUID.randomUUID().toString(), view.version, action, recipeId = id, useAi = ai))
        }
        turn()
        turn()
        turn("SELECT_ANCHOR", view.candidates.first().recipeId)
        val previous = TransactionSynchronizationManager.getSynchronizations().toSet()
        turn(ai = true)
        assertEquals("RUNNING", view.runStatus)
        TransactionSynchronizationManager.getSynchronizations().filter { it !in previous }.forEach { it.afterCommit() }
        return s.get(meal.id, view.id)
    }

    @Test fun repairedFencedMenuKeepsTheLockedServingAndRequestedCount() {
        val contexts = mutableListOf<JsonNode>()
        answer.set { body ->
            val context = json.readTree(body.path("messages").path(1).path("content").asText())
            contexts.add(context)
            val locked = context.path("protectedItems").single()
            val rest = context.path("candidates").filter { it.path("recipeId") != locked.path("recipeId") }.take(2)
            val choices = (listOf(locked) + rest).mapIndexed { index, dish -> mapOf(
                "recipeId" to dish.path("recipeId").longValue(),
                "servings" to if (index == 0 && contexts.size == 1) 9 else if (index == 0) locked.path("servings").decimalValue() else 1,
                "reason" to "口味清淡",
            ) }
            val menu = json.writeValueAsString(mapOf("recommendations" to choices, "summary" to "三道菜有荤有素，也保留了你选的菜。"))
            Reply(content = "  ```json\r\n$menu\r\n```  ")
        }
        val before = usage.usage()
        val ready = runMenu()
        assertEquals("READY", ready.runStatus, ready.message)
        assertEquals("三道菜有荤有素，也保留了你选的菜。", ready.message)
        assertEquals(3, ready.items.size)
        assertEquals(1, ready.items.single { it.locked }.servings.intValueExact())
        assertEquals(2, received.size)
        assertEquals(3, contexts.first().path("targetDishCount").intValue())
        assertFalse(contexts.first().path("candidates").first().has("warnings"))
        assertEquals(listOf("INVALID_OUTPUT", "SUCCEEDED"), attempts(ready))
        val after = usage.usage()
        assertEquals(2, after.recordedRequests - before.recordedRequests)
        assertEquals(2, after.today.recordedRequests - before.today.recordedRequests)
        assertEquals(22L, after.promptTokens - before.promptTokens)
        assertEquals(14L, after.today.completionTokens - before.today.completionTokens)
        assertTrue(after.models.any { it.model == "kimi-k3" })
    }

    @Test fun shortageUsesTheSameFeasibleCountInThePromptAndTheValidator() {
        val availableId = jdbc.queryForObject("""SELECT id FROM recipes WHERE catalog_key='recipe.tomato_egg'
            AND status='USABLE' AND catalog_origin='BUILTIN' ORDER BY id DESC LIMIT 1""", Long::class.java)!!
        jdbc.update("UPDATE recipes SET status='DRAFT' WHERE id<>?", availableId)
        answer.set { body ->
            val context = json.readTree(body.path("messages").path(1).path("content").asText())
            val count = context.path("targetDishCount").intValue()
            val locked = context.path("protectedItems").single()
            val dish = mapOf("recipeId" to locked.path("recipeId").longValue(), "servings" to locked.path("servings").decimalValue(), "reason" to "保留主菜")
            Reply(content = json.writeValueAsString(mapOf("recommendations" to List(count) { dish }, "summary" to "先保留这一道。")))
        }
        val ready = runMenu()
        assertEquals("READY", ready.runStatus, ready.message)
        assertEquals(1, ready.items.size)
        assertTrue(ready.review.warnings.any { it.contains("不足目标 3 道") })
        assertEquals(1, received.size)
    }

    @Test fun providerErrorsAndTimeoutsUseAtMostOneBudgetedRetryAndKeepTheLocalMenu() {
        for ((reply, message) in listOf(Reply(status = 503) to "暂时没连上", Reply(delayMs = 3200) to "等得有点久")) {
            received.clear()
            answer.set { reply }
            val failed = runMenu()
            assertEquals("FAILED", failed.runStatus)
            assertTrue(failed.message.orEmpty().contains(message), failed.message)
            assertEquals(3, failed.items.size)
            assertTrue(failed.items.any { it.locked })
            assertEquals(2, received.size)
            assertEquals(2, attempts(failed).size)
        }
    }

    private fun attempts(view: MenuSessionView): List<String> = jdbc.query(
        "SELECT status FROM ai_provider_attempts WHERE run_id=? ORDER BY attempt_number", { row, _ -> row.getString(1) }, view.runId)

    private data class Reply(val content: String = "", val status: Int = 200, val delayMs: Long = 0,
        val chunked: Boolean = false, val finishReason: String = "stop")

    companion object {
        private val received = CopyOnWriteArrayList<Pair<String, String>>()
        private val answer = AtomicReference<(JsonNode) -> Reply>()
        private val mapper = JsonMapper.builder().build()
        private val workers = Executors.newVirtualThreadPerTaskExecutor()
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = workers
            createContext("/") { exchange ->
                exchange.use {
                    val request = exchange.requestBody.readAllBytes().toString(UTF_8)
                    received.add(exchange.requestURI.path to request)
                    val reply = answer.get().invoke(mapper.readTree(request))
                    val body = mapper.writeValueAsBytes(mapOf(
                        "choices" to listOf(mapOf("finish_reason" to reply.finishReason, "message" to mapOf("role" to "assistant",
                            "reasoning_content" to "这不是最终菜单", "content" to reply.content))),
                        "usage" to mapOf("prompt_tokens" to 11, "completion_tokens" to 7)))
                    try {
                        exchange.responseHeaders.set("Content-Type", "application/json")
                        exchange.sendResponseHeaders(reply.status, if (reply.chunked) 0L else body.size.toLong())
                        if (reply.delayMs > 0) Thread.sleep(reply.delayMs)
                        exchange.responseBody.write(body)
                    } catch (_: IOException) { /* A timed-out caller has already closed its loopback socket. */ }
                }
            }
            start()
        }

        @DynamicPropertySource
        @JvmStatic
        fun localProvider(registry: DynamicPropertyRegistry) {
            registry.add("yanxu.ai.menu-mock-base-url") { "http://127.0.0.1:${server.address.port}/v1" }
        }

        @AfterAll
        @JvmStatic
        fun closeProvider() {
            server.stop(0)
            workers.shutdownNow()
        }
    }
}
