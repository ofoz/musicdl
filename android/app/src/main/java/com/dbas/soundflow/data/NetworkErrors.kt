package com.dbas.soundflow.data

import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException

/** 网络异常仅展示统一文案，不把域名、IP、DNS 或底层连接信息带到界面。 */
object NetworkErrors {
    const val MESSAGE = "网络连接失败"

    private val details = listOf(
        "unable to resolve host", "unknownhostexception", "failed host lookup",
        "no address associated with hostname", "name or service not known",
        "temporary failure in name resolution", "failed to connect to",
        "network is unreachable", "network is down", "no route to host",
        "connection refused", "connection reset", "connection aborted",
        "socket closed", "socket is closed", "broken pipe", "timed out",
        "timeout", "enetunreach", "ehostunreach", "econnrefused", "econnreset"
    )

    fun isConnectionFailure(value: String?): Boolean {
        if (value == null) return false
        val lower = value.lowercase(Locale.ROOT)
        return value.contains(MESSAGE) || details.any { it in lower }
    }

    fun isConnectionFailure(error: Throwable): Boolean {
        if (error is CancellationException) return false
        return generateSequence(error) { it.cause }.take(16).any {
            it is UnknownHostException || it is SocketException ||
                it is SocketTimeoutException || it is SSLException || isConnectionFailure(it.message)
        }
    }

    fun message(value: String): String = if (isConnectionFailure(value)) MESSAGE else value

    fun message(error: Throwable, fallback: String): String {
        // 页面离开或用户取消请求不应触发网络失败提示。
        if (error is CancellationException) throw error
        return if (isConnectionFailure(error)) MESSAGE
        else message(error.message?.takeIf { it.isNotBlank() } ?: fallback)
    }
}
