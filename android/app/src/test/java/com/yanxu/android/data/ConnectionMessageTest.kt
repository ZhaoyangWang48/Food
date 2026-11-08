package com.yanxu.android.data

import com.yanxu.android.ui.main.readableError
import java.net.ConnectException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class ConnectionMessageTest{
    @Test fun stoppedServiceExplainsHowToRecover(){
        val message=readableError(ConnectException("Connection refused"))
        assertTrue(message.contains("服务器是否运行"))
        assertTrue(message.contains("连接与版本"))
    }
    @Test fun unknownWriteResultDoesNotInviteBlindRepeat(){
        val message=readableError(SocketTimeoutException())
        assertTrue(message.contains("结果待确认"))
        assertTrue(message.contains("先刷新"))
    }
    @Test fun brokenResponseRequiresVerificationRatherThanRepeat(){
        assertTrue(readableError(java.net.ProtocolException()).contains("避免重复提交"))
    }
    @Test fun revokedPermissionPointsToSettings(){
        assertTrue(readableError(SecurityException()).contains("系统应用设置"))
    }
}

