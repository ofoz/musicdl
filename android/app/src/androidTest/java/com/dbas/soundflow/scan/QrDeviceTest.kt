package com.dbas.soundflow.scan

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dbas.soundflow.data.Playlist
import com.dbas.soundflow.data.PlaylistStore
import com.dbas.soundflow.data.SyncQrContent
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class QrDeviceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    private fun decodeInWebView(frame: QrFrame): String? {
        val ready = CountDownLatch(1)
        val result = CountDownLatch(1)
        val decoded = AtomicReference<String>()
        val error = AtomicReference<String>()
        lateinit var decoder: JsQrDecoder
        instrumentation.runOnMainSync {
            decoder = JsQrDecoder(context,
                onResult = { decoded.set(it); result.countDown() },
                onError = { error.set(it); ready.countDown(); result.countDown() },
                onReady = { ready.countDown() })
        }
        try {
            assertTrue("本地 jsQR 初始化超时", ready.await(15, TimeUnit.SECONDS))
            assertNull(error.get())
            assertTrue("本地 jsQR 应接收首帧", decoder.submit(frame))
            result.await(10, TimeUnit.SECONDS)
            assertNull(error.get())
            return decoded.get()
        } finally {
            instrumentation.runOnMainSync { decoder.close() }
        }
    }

    @Test fun localWebDecoderReadsNormalAndInvertedQrWithoutGms() {
        val text = "https://music.dbas.fun/#sync=123456abcdef"
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 400, 400)
        val pixels = ByteArray(400 * 400) { if (matrix[it % 400, it / 400]) 0 else 255.toByte() }
        assertEquals(text, decodeInWebView(QrFrame(400, 400, pixels)))
        assertEquals(text, decodeInWebView(QrFrame(400, 400, ByteArray(pixels.size) { (255 - (pixels[it].toInt() and 255)).toByte() })))
    }

    @Test fun importIsDurableAndMergesPlaylists() {
        val name = "qr_device_test"
        val prefs = context.getSharedPreferences(name, 0)
        prefs.edit().clear().commit()
        try {
            val content = SyncQrContent.parse("""{"playlists":[{"name":"测试歌单","tracks":[]}]}""") as SyncQrContent.Backup
            PlaylistStore(context, name).upsertAll(content.payload.playlists)
            PlaylistStore(context, name).upsert(Playlist("第二个歌单"))
            PlaylistStore(context, name).upsertAll(listOf(Playlist("测试歌单")))
            assertEquals(2, PlaylistStore(context, name).load().size)
            val file = File(context.applicationInfo.dataDir, "shared_prefs/$name.xml")
            assertTrue("成功返回前必须写入磁盘", file.readText().contains("playlists"))
        } finally {
            prefs.edit().clear().commit()
        }
    }

    /** 仅按 adb 参数读取设备本地帧，不将真实相机图像提交到仓库或上传。 */
    @Test fun replayCameraFrameWhenProvided() {
        if (InstrumentationRegistry.getArguments().getString("cameraFrame") != "true") return
        val bytes = File(context.cacheDir, "qr-replay.yuv").readBytes()
        val start = bytes.indexOf(10.toByte()) + 1
        val size = String(bytes, 0, start - 1).split(' ').map { it.toInt() }
        val frame = QrFrame(size[0], size[1], bytes.copyOfRange(start, start + size[0] * size[1]))
        val text = ZxingQrDecoder().decode(frame) ?: decodeInWebView(frame)
        assertNotNull("实际相机帧应能解码", text)
        SyncQrContent.parse(text!!)
    }
}
