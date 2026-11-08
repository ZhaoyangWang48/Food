package com.yanxu.android.data

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.ServerSocket
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class ServerConnectionTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun restartEndpoint() {
        val field=ApiEndpoint::class.java.getDeclaredField("current")
        field.isAccessible=true; field.set(null,null); ApiEndpoint.initialize(context)
    }
    @After fun cleanup(){ context.getSharedPreferences("server-connection",0).edit().clear().commit(); restartEndpoint() }
    @Test fun savedSettingsAndSecretsStayWithTheirServer() {
        context.getSharedPreferences("server-connection",0).edit().clear().commit(); restartEndpoint()
        KitchenSecrets.configure(context)
        val original=ApiEndpoint.restBaseUrl
        KitchenSecrets.save("test-pending-stage1","pending-original")
        val originalScope=ApiEndpoint.scopedName("current-meal")
        assertTrue(ApiEndpoint.saveForNextLaunch(context,"http://192.0.2.31:8087"))
        assertEquals(original,ApiEndpoint.restBaseUrl) // pinned until process restart
        restartEndpoint()
        assertEquals("http://192.0.2.31:8087/api/v1",ApiEndpoint.restBaseUrl)
        assertNull(KitchenSecrets.load("test-pending-stage1"))
        assertNotEquals(originalScope,ApiEndpoint.scopedName("current-meal"))
        KitchenSecrets.save("test-pending-stage1","pending-other")
        assertTrue(ApiEndpoint.saveForNextLaunch(context,original)); restartEndpoint()
        assertEquals("pending-original",KitchenSecrets.load("test-pending-stage1"))
        KitchenSecrets.remove("test-pending-stage1")
        assertTrue(ApiEndpoint.saveForNextLaunch(context,"http://192.0.2.31:8087")); restartEndpoint()
        assertEquals("pending-other",KitchenSecrets.load("test-pending-stage1"))
        KitchenSecrets.remove("test-pending-stage1")
    }
    @Test fun candidateProbeDoesNotChangeActiveEndpoint() = runBlocking {
        val before=ApiEndpoint.restBaseUrl
        ServerSocket(0).use { server ->
            val worker=thread {
                server.accept().use { socket ->
                    val reader=socket.getInputStream().bufferedReader()
                    val first=reader.readLine()
                    while (!reader.readLine().isNullOrEmpty()) { }
                    check(first.startsWith("GET /api/v1/kitchens "))
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n[]".toByteArray())
                }
            }
            LocalApi.checkConnection("http://127.0.0.1:${server.localPort}")
            worker.join(3000)
            assertEquals(before,ApiEndpoint.restBaseUrl)
        }
        assertTrue(runCatching { LocalApi.checkConnection("http://127.0.0.1:1") }.isFailure)
        assertEquals(before,ApiEndpoint.restBaseUrl)
    }
}
