package com.dbas.soundflow.data

import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException
import org.junit.Assert.*
import org.junit.Test

class NetworkErrorsTest {
    @Test fun connectionExceptionsHideAllTechnicalDetails() {
        listOf(
            UnknownHostException(), UnknownHostException("Unable to resolve host music.example"),
            ConnectException("192.0.2.1:443"), SocketException("连接已关闭"),
            SocketTimeoutException(), SSLException("证书握手中断"),
            IOException("请求失败", UnknownHostException("music.example"))
        ).forEach {
            assertTrue(NetworkErrors.isConnectionFailure(it))
            assertEquals("网络连接失败", NetworkErrors.message(it, "加载失败"))
        }
    }

    @Test fun apiAndPersistedErrorsAreSanitizedRegardlessOfCase() {
        listOf(
            "Unable to resolve host music.example: No address associated with hostname",
            "java.net.UnknownHostException: music.example",
            "FAILED TO CONNECT TO /192.0.2.1 (port 443)",
            "Network is unreachable", "Connection reset", "Read timed out",
            "同步失败：Failed host lookup: music.example", "网络连接失败"
        ).forEach { assertEquals("网络连接失败", NetworkErrors.message(it)) }
    }

    @Test fun businessAndStorageFailuresKeepTheirUsefulMessages() {
        listOf(
            IOException("歌单保存失败，请检查手机存储空间后重试"),
            IOException("同步码已过期，请重新生成"),
            IllegalStateException("账号服务暂时不可用")
        ).forEach {
            assertFalse(NetworkErrors.isConnectionFailure(it))
            assertEquals(it.message, NetworkErrors.message(it, "操作失败"))
        }
        assertEquals("加载失败", NetworkErrors.message(IllegalStateException(), "加载失败"))
    }

    @Test fun cancellationDoesNotBecomeNetworkFailure() {
        val cancelled = CancellationException("timeout").apply { initCause(UnknownHostException()) }
        assertFalse(NetworkErrors.isConnectionFailure(cancelled))
        try {
            NetworkErrors.message(cancelled, "加载失败")
            fail("取消请求必须继续向上传播")
        } catch (actual: CancellationException) { assertSame(cancelled, actual) }
    }
}
