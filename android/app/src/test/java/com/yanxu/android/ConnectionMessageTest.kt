package com.yanxu.android

import com.yanxu.android.ui.main.readableError
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionMessageTest {
    @Test fun interruptedResponseHasReadableMessage() {
        assertEquals("服务连接已中断，请重新连接。", readableError(IOException("unexpected end of stream on http://127.0.0.1:8080/...")))
    }
    @Test fun unrelatedIoFailureKeepsItsDetail() {
        assertEquals("读取照片失败", readableError(IOException("读取照片失败")))
    }
}