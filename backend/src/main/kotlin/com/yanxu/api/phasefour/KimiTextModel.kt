package com.yanxu.api.phasefour

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.ExecutionException
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Configuration
class KimiTextConfiguration {
    @Bean
    @Profile("!menu-loopback")
    fun kimiTextModel(json: JsonMapper, @Value("\${spring.ai.model.chat:none}") provider: String,
        @Value("\${spring.ai.openai.api-key:}") key: String, @Value("\${spring.ai.openai.base-url}") baseUrl: String,
        @Value("\${spring.ai.openai.chat.model}") model: String, @Value("\${yanxu.ai.text-timeout-ms:40000}") timeoutMs: Long,
    ): AgentModel = SpringAiKimiModel(json, provider == "openai", key, baseUrl, model, timeoutMs)

    @Bean
    @Profile("menu-loopback")
    fun loopbackMenuModel(json: JsonMapper, @Value("\${yanxu.ai.menu-mock-base-url}") baseUrl: String,
        @Value("\${yanxu.ai.menu-mock-timeout-ms:40000}") timeoutMs: Long,
    ): AgentModel = SpringAiKimiModel(json, true, "local-menu-test", baseUrl, "kimi-k3", timeoutMs, loopback = true)
}

class KimiCallFailure(val code: String, val retryable: Boolean) : RuntimeException(code)

/** Each invocation sends one non-streaming chat request. The menu workflow owns retries and accounting. */
class SpringAiKimiModel(
    private val json: JsonMapper, private val enabled: Boolean, private val key: String,
    baseUrl: String, private val model: String, timeoutMs: Long, loopback: Boolean = false,
) : AgentModel {
    private val chat = KimiChatClient(json, enabled, key, baseUrl, model, timeoutMs, loopback)

    override val usageModelName get() = model
    override fun available() = chat.available()
    override fun complete(system: String, user: String) = completeWithUsage(system, user).content
    override fun completeWithUsage(system: String, user: String) = chat.complete(system, user)
}

/** Text and vision use the same host policy, time limit and bounded response envelope. */
internal class KimiChatClient(
    private val json: JsonMapper, private val enabled: Boolean, private val key: String,
    baseUrl: String, private val model: String, timeoutMs: Long, loopback: Boolean = false,
) {
    private val endpoint = if (!enabled) null else {
        val base = try { URI.create(baseUrl.trim().trimEnd('/')) }
        catch (_: IllegalArgumentException) { throw IllegalArgumentException("Kimi 地址格式无效") }
        val host = base.host?.lowercase()
        val allowed = if (loopback) base.scheme == "http" && host in setOf("127.0.0.1", "[::1]")
            else base.scheme == "https" && host in setOf("api.moonshot.cn", "api.moonshot.ai") && base.port in setOf(-1, 443)
        require(allowed && base.userInfo == null && base.rawQuery == null && base.rawFragment == null &&
            base.rawPath in setOf("", "/v1")) { "Kimi 地址与当前运行模式不符" }
        base.resolve("/v1/chat/completions")
    }
    private val timeout = Duration.ofMillis(timeoutMs.coerceAtLeast(1))
    private val http by lazy { HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
        .apply { if (loopback) proxy(HttpClient.Builder.NO_PROXY) }
        .followRedirects(HttpClient.Redirect.NEVER).version(HttpClient.Version.HTTP_1_1).build() }

    fun available() = enabled && key.isNotBlank() && model.isNotBlank()

    fun complete(system: String, user: Any): AgentCompletion {
        if (!available()) throw AgentUnavailable("AI 服务尚未开启")
        val options = if (model.startsWith("kimi-k3", ignoreCase = true))
            mapOf("reasoning_effort" to "low", "max_tokens" to 2048)
        else mapOf("thinking" to mapOf("type" to "disabled"), "max_tokens" to 1024)
        val body = json.writeValueAsString(options + mapOf("model" to model, "stream" to false,
            "messages" to listOf(mapOf("role" to "system", "content" to system), mapOf("role" to "user", "content" to user))))
        val request = HttpRequest.newBuilder(requireNotNull(endpoint)).timeout(timeout)
            .header("Authorization", "Bearer ${key.trim()}").header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build()
        val exchange = http.sendAsync(request) { KimiResponseBody() }
        val response = try { exchange.get(timeout.toMillis(), TimeUnit.MILLISECONDS) }
        catch (_: TimeoutException) {
            exchange.cancel(true)
            throw KimiCallFailure("PROVIDER_TIMEOUT", true)
        } catch (error: ExecutionException) {
            val causes = generateSequence(error.cause) { it.cause }
            causes.filterIsInstance<AgentOutputInvalid>().firstOrNull()?.let { throw it }
            throw KimiCallFailure(if (causes.any { it is HttpTimeoutException }) "PROVIDER_TIMEOUT" else "PROVIDER_ERROR", true)
        } catch (_: InterruptedException) {
            exchange.cancel(true)
            Thread.currentThread().interrupt()
            throw KimiCallFailure("INTERRUPTED", false)
        }
        when (response.statusCode()) {
            in 200..299 -> Unit
            408, 504 -> throw KimiCallFailure("PROVIDER_TIMEOUT", true)
            429 -> throw KimiCallFailure("PROVIDER_BUSY", false)
            in 500..599 -> throw KimiCallFailure("PROVIDER_ERROR", true)
            else -> throw KimiCallFailure("PROVIDER_REJECTED", false)
        }
        val root = try { json.readTree(response.body()) } catch (_: Exception) { throw AgentOutputInvalid("Kimi 回复格式异常") }
        if (root?.isObject != true) throw AgentOutputInvalid("Kimi 回复格式异常")
        val usage = root.path("usage")
        fun tokens(field: String) = usage.path(field).takeIf { it.isIntegralNumber && it.canConvertToInt() && it.intValue() >= 0 }?.intValue()
        val choice = root.path("choices").path(0)
        val content = choice.path("message").path("content")
        val reply = AgentCompletion(if (content.isString) content.asString() else "", tokens("prompt_tokens"), tokens("completion_tokens"))
        if (reply.content.isBlank() || choice.path("finish_reason").asText() == "length") {
            throw AgentOutputInvalid("Kimi 尚未给出完整答复", reply)
        }
        return reply
    }
}

/** Limit the entire envelope, including reasoning and error pages, even for chunked responses. */
private class KimiResponseBody : HttpResponse.BodySubscriber<String> {
    private val delegate = HttpResponse.BodySubscribers.ofString(Charsets.UTF_8)
    private lateinit var subscription: Flow.Subscription
    private var bytesRemaining = 64L * 1024

    override fun getBody() = delegate.body
    override fun onSubscribe(subscription: Flow.Subscription) {
        this.subscription = subscription
        delegate.onSubscribe(subscription)
    }
    override fun onNext(buffers: List<ByteBuffer>) {
        bytesRemaining -= buffers.sumOf { it.remaining().toLong() }
        if (bytesRemaining < 0) {
            delegate.onError(AgentOutputInvalid("Kimi 回复过长"))
            subscription.cancel()
        } else delegate.onNext(buffers)
    }
    override fun onError(error: Throwable) = delegate.onError(error)
    override fun onComplete() = delegate.onComplete()
}

private val jsonFence = Regex("""```(?:json)?\s*(\{.*})\s*```""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

internal fun readAgentObject(json: JsonMapper, raw: String, maxLength: Int): JsonNode {
    if (raw.length > maxLength) throw AgentOutputInvalid("回复过长")
    val trimmed = raw.trim()
    val content = jsonFence.matchEntire(trimmed)?.groupValues?.get(1) ?: trimmed
    val root = try { json.reader().with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
        DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY).readTree(content) }
    catch (_: Exception) { throw AgentOutputInvalid("回复中没有完整的 JSON 对象") }
    if (root?.isObject != true) throw AgentOutputInvalid("回复应为单个 JSON 对象")
    return root
}
