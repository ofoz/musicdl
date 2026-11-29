package com.dbas.soundflow.scan

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONTokener
import java.util.concurrent.atomic.AtomicBoolean

/** 本地解码器，不展示网页、不访问网络，也不向页面暴露原生 JS 桥。 */
@SuppressLint("SetJavaScriptEnabled")
internal class JsQrDecoder(
    context: Context,
    private val onResult: (String) -> Unit,
    private val onError: (String) -> Unit,
    private val onReady: () -> Unit = {}
) {
    private val handler = Handler(Looper.getMainLooper())
    private val ready = AtomicBoolean(false)
    private val busy = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val webView = WebView(context).apply {
        settings.javaScriptEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.blockNetworkLoads = true
        webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                if (closed.get()) return
                view.evaluateJavascript("typeof decodeLuminance === 'function' && typeof jsQR === 'function'") { value ->
                    if (!closed.get()) {
                        ready.set(value == "true")
                        if (ready.get()) onReady() else onError("备用识别引擎加载失败，请重新打开扫码页")
                    }
                }
            }
        }
        loadUrl("file:///android_asset/qr_decoder.html")
    }

    private val timeout = Runnable {
        if (!closed.get() && busy.get()) {
            // 超时后停止接收新帧，防止旧设备渲染进程积压请求。
            ready.set(false)
            onError("备用识别引擎响应超时，请重新打开扫码页")
        }
    }

    /** 至多处理一帧；执行完毕前，新帧直接丢弃。可从相机分析线程调用。 */
    fun submit(frame: QrFrame): Boolean {
        if (closed.get() || !ready.get() || !busy.compareAndSet(false, true)) return false
        val base64 = Base64.encodeToString(frame.luminance, Base64.NO_WRAP)
        handler.post {
            if (closed.get()) { busy.set(false); return@post }
            handler.postDelayed(timeout, 5000)
            webView.evaluateJavascript("decodeLuminance('$base64',${frame.width},${frame.height})") { value ->
                handler.removeCallbacks(timeout)
                busy.set(false)
                if (!closed.get()) {
                    val decoded = runCatching { JSONTokener(value).nextValue() as? String }.getOrNull()
                    if (!decoded.isNullOrBlank()) onResult(decoded)
                }
            }
        }
        return true
    }

    /** 必须在主线程关闭；晚到的初始化、解码回调都不能继续修改界面。 */
    fun close() {
        closed.set(true)
        ready.set(false)
        handler.removeCallbacksAndMessages(null)
        webView.stopLoading()
        webView.destroy()
    }
}
