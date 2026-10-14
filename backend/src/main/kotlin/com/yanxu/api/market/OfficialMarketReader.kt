package com.yanxu.api.market

import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.io.InputStream
import java.net.http.HttpResponse
import java.util.concurrent.CompletionStage
import java.util.concurrent.Flow
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/** Public official responses only; a failed read never substitutes a made-up quote. */
data class OfficialMarketPayload(val status: Int, val contentType: String?, val body: ByteArray)

object OfficialMarketReader {
    const val MAX_BYTES = 1_000_000
    fun bodyHandler(): HttpResponse.BodyHandler<ByteArray> = HttpResponse.BodyHandler {
        val delegate = HttpResponse.BodySubscribers.ofByteArray()
        object : HttpResponse.BodySubscriber<ByteArray> {
            private var bytes = 0L
            private var upstream: Flow.Subscription? = null
            override fun getBody(): CompletionStage<ByteArray> = delegate.body
            override fun onSubscribe(subscription: Flow.Subscription) { upstream = subscription; delegate.onSubscribe(subscription) }
            override fun onNext(items: List<ByteBuffer>) {
                bytes += items.sumOf { it.remaining().toLong() }
                if (bytes > MAX_BYTES) {
                    upstream?.cancel()
                    delegate.onError(IllegalArgumentException("行情响应超过允许大小"))
                } else delegate.onNext(items)
            }
            override fun onError(error: Throwable) = delegate.onError(error)
            override fun onComplete() = delegate.onComplete()
        }
    }

    fun readLimited(stream: InputStream): ByteArray = stream.use {
        val bytes = it.readNBytes(MAX_BYTES + 1)
        require(bytes.size <= MAX_BYTES) { "行情响应超过允许大小" }
        bytes
    }

    fun decode(body: ByteArray, contentType: String?): String {
        require(body.size <= MAX_BYTES) { "行情响应超过允许大小" }
        val declared = Regex("charset\\s*=\\s*[\"']?([^;\\s\"']+)", RegexOption.IGNORE_CASE)
            .find(contentType.orEmpty())?.groupValues?.get(1)?.lowercase()
        fun strict(name: String): String = Charset.forName(name).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(body)).toString().removePrefix("\uFEFF")
        return when (declared) {
            "utf-8", "utf8" -> strict("UTF-8")
            "gb18030", "gbk", "gb2312" -> strict("GB18030")
            null -> try { strict("UTF-8") } catch (_: java.nio.charset.CharacterCodingException) { strict("GB18030") }
            else -> throw IllegalArgumentException("行情响应编码不支持：$declared")
        }
    }

    /** Two attempts for transient transport/HTTP failures; schema and decoding failures are terminal. */
    fun readJson(mapper: ObjectMapper, fetch: () -> OfficialMarketPayload): JsonNode {
        repeat(2) { attempt ->
            val response = try {
                fetch()
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw error
            } catch (error: IOException) {
                if (attempt == 1) throw error
                return@repeat
            }
            run {
                if (response.status in setOf(429, 502, 503, 504) && attempt == 0) return@repeat
                require(response.status == 200) { "行情源暂不可用（HTTP ${response.status}）" }
                return mapper.readTree(decode(response.body, response.contentType))
            }
        }
        throw IOException("官方行情读取失败")
    }
}
