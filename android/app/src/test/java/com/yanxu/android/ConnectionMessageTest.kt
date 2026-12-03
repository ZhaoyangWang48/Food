package com.yanxu.android

import com.yanxu.android.ui.main.readableError
import com.yanxu.android.data.ApiException
import com.yanxu.android.data.userMessage
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionMessageTest {
    @Test fun interruptedResponseHasReadableMessage() {
        assertEquals("服务连接已中断，请重新连接", readableError(IOException("unexpected end of stream on http://127.0.0.1:8080/...")))
    }
    @Test fun unrelatedIoFailureKeepsItsDetail() {
        assertEquals("读取照片失败", readableError(IOException("读取照片失败")))
    }

    @Test fun ChineseBusinessMessagesRetainRecoveryStepsAndSupportedFormats() {
        for (message in listOf("账号或密码错误", "请上传不超过 2 MB 的 JPEG 照片", "AI搭尚未开启，可以手动选菜")) {
            assertEquals(message, userMessage(message, "操作未完成"))
            assertEquals(message, ApiException(400, message).message)
        }
    }

    @Test fun diagnosticAddressesCredentialsAndStackFramesStayOutOfUiErrors() {
        val diagnostics = listOf("connection reset", "读取失败 http://192.0.2.1/test", "连接 192.0.2.5:8080 失败",
            "连接 [2001:db8::1] 失败", "错误：Bearer EXAMPLE_ONLY", "密钥：12345", "照片异常\n at example.Reader.read(Reader.kt:15)",
            "请求失败 sk-example-only-test", "接口错误 example.invalid", "照片失败 " + "a".repeat(500))
        for (message in diagnostics) {
            assertEquals("操作未完成，请重试", readableError(IllegalStateException(message)))
            assertEquals("服务连接中断，请重试", readableError(IOException(message)))
            assertEquals("服务暂时无法完成请求，请稍后再试", ApiException(500, message).message)
        }
    }
}
