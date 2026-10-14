package com.yanxu.api

import com.yanxu.api.market.*
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.charset.Charset

class OfficialMarketReaderTests {
    private val mapper = JsonMapper.builder().build()
    private val text = "[{\"ItemName\":\"西红柿\",\"ItemUnit\":\"元／500克\"}]"
    @Test fun unlabelledGbkAndExplicitGbkDecodeWithoutReplacingChineseCharacters() {
        val body=text.toByteArray(Charset.forName("GB18030"))
        assertEquals(text,OfficialMarketReader.decode(body,"application/json"))
        assertEquals(text,OfficialMarketReader.decode(body,"text/plain; charset=GB2312"))
        assertEquals(text,OfficialMarketReader.decode(body,"text/plain; Charset=\"GBK\""))
    }
    @Test fun utf8StillWorksAndExplicitWrongEncodingIsRejected() {
        assertEquals(text,OfficialMarketReader.decode(text.toByteArray(),"application/json; charset=utf-8"))
        assertThrows(java.nio.charset.CharacterCodingException::class.java) { OfficialMarketReader.decode(text.toByteArray(Charset.forName("GB18030")),"application/json; charset=UTF-8") }
        assertThrows(IllegalArgumentException::class.java) { OfficialMarketReader.decode(text.toByteArray(),"application/json; charset=untrusted") }
    }
    @Test fun transientTransportAnd503AreRetriedAtMostOnce() {
        var calls=0
        val json=OfficialMarketReader.readJson(mapper) {
            calls++
            if(calls==1) throw IOException("TLS EOF")
            OfficialMarketPayload(200,null,text.toByteArray())
        }
        assertEquals(2,calls); assertEquals("西红柿",json[0].path("ItemName").asText())
        calls=0
        OfficialMarketReader.readJson(mapper) { calls++; OfficialMarketPayload(if(calls==1)503 else 200,null,text.toByteArray()) }
        assertEquals(2,calls)
        calls=0
        assertThrows(IOException::class.java) { OfficialMarketReader.readJson(mapper) { calls++; throw IOException("offline") } }
        assertEquals(2,calls)
    }
    @Test fun structuralErrorsAndPermanentHttpErrorsAreNotRetried() {
        var calls=0
        assertThrows(IllegalArgumentException::class.java) { OfficialMarketReader.readJson(mapper) { calls++; OfficialMarketPayload(404,null,text.toByteArray()) } }
        assertEquals(1,calls)
        calls=0
        assertThrows(Exception::class.java) { OfficialMarketReader.readJson(mapper) { calls++; OfficialMarketPayload(200,null,"not-json".toByteArray()) } }
        assertEquals(1,calls)
    }
    @Test fun oversizedPayloadIsRejectedAndStreamIsClosed() {
        var closed=false
        val stream=object: ByteArrayInputStream(ByteArray(OfficialMarketReader.MAX_BYTES+1)) { override fun close() { closed=true; super.close() } }
        assertThrows(IllegalArgumentException::class.java) { OfficialMarketReader.readLimited(stream) }
        assertTrue(closed)
    }
    @Test fun streamingSubscriberCancelsOversizedResponsesBeforeBufferingThem() {
        var cancelled=false
        val subscriber=OfficialMarketReader.bodyHandler().apply(null)
        subscriber.onSubscribe(object: java.util.concurrent.Flow.Subscription {
            override fun request(n:Long) {}
            override fun cancel() { cancelled=true }
        })
        subscriber.onNext(listOf(java.nio.ByteBuffer.wrap(ByteArray(OfficialMarketReader.MAX_BYTES+1))))
        assertTrue(cancelled)
        val failure=assertThrows(java.util.concurrent.ExecutionException::class.java) { subscriber.body.toCompletableFuture().get() }
        assertTrue(failure.cause is IllegalArgumentException)
    }

    @Test fun interruptedFetchPreservesInterruptAndDoesNotRetry() {
        var calls=0
        try {
            assertThrows(InterruptedException::class.java) { OfficialMarketReader.readJson(mapper) { calls++; throw InterruptedException("shutdown") } }
            assertEquals(1,calls); assertTrue(Thread.currentThread().isInterrupted)
        } finally { Thread.interrupted() }
    }
}
