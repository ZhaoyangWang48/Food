package com.yanxu.android.data

import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class InterruptedReadRecoveryTest {
    @Test fun getReconnectsOnceAfterTruncatedResponse() {
        var calls=0
        val value=recoverInterruptedRead("GET") { calls++; if(calls==1)throw ProtocolException("unexpected end of stream"); "ready" }
        assertEquals("ready",value); assertEquals(2,calls)
    }
    @Test fun getRecoversHeaderEof() {
        var calls=0
        assertEquals(32,recoverInterruptedRead("GET") { calls++; if(calls==1)throw IOException("unexpected end of stream on http://127.0.0.1:8080/...");32 })
        assertEquals(2,calls)
    }
    @Test fun mutationIsNeverReplayed() {
        for(method in listOf("POST","PUT","PATCH","DELETE")) {
            var calls=0
            try {recoverInterruptedRead(method){calls++;throw EOFException()};fail("Expected failed mutation")}
            catch(expected:EOFException){assertEquals(1,calls)}
        }
    }
    @Test fun secondFailureIsReturnedWithoutThirdAttempt() {
        var calls=0
        try {recoverInterruptedRead("GET"){calls++;throw EOFException()};fail("Expected EOF")}
        catch(expected:EOFException){assertEquals(2,calls)}
    }
    @Test fun timeoutAndUnavailableServerAreNotRetried() {
        for(error in listOf(SocketTimeoutException("timeout"),ConnectException("refused"),IOException("disk error"))) {
            var calls=0
            try {recoverInterruptedRead("GET"){calls++;throw error};fail("Expected failure")}
            catch(actual:IOException){assertSame(error,actual);assertEquals(1,calls)}
        }
    }
    @Test fun serverRejectionAndInvalidJsonAreNotRetried() {
        for(error in listOf(ApiException(503,"unavailable"),IllegalArgumentException("invalid JSON"))) {
            var calls=0
            try {recoverInterruptedRead("GET"){calls++;throw error};fail("Expected failure")}
            catch(actual:RuntimeException){assertSame(error,actual);assertEquals(1,calls)}
        }
    }
}