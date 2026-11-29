package com.dbas.soundflow.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class QrDecoderTest {
    @Test fun readsCroppedPaddedPlaneWithoutChangingBufferPosition() {
        val bytes = ByteArray(3 + 5 * 12) { 99 }
        for (y in 0 until 5) for (x in 0 until 5) bytes[3 + y * 12 + x * 2] = (y * 10 + x).toByte()
        val buffer = ByteBuffer.wrap(bytes).apply { position(3) }
        val frame = QrFrame.fromPlane(buffer, 12, 2, 1, 2, 3, 2)
        assertArrayEquals(byteArrayOf(21, 22, 23, 31, 32, 33), frame.luminance)
        assertEquals(3, buffer.position())
    }

    @Test fun readsContiguousRowsWithPadding() {
        val frame = QrFrame.fromPlane(ByteBuffer.wrap(byteArrayOf(0,1,2,99,3,4,5)), 4, 1, 1, 0, 2, 2)
        assertArrayEquals(byteArrayOf(1,2,4,5), frame.luminance)
    }

    @Test fun decodesNormalInvertedRotatedAndRepeatedFrames() {
        val text = "https://music.dbas.fun/#sync=123456abcdef"
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 360, 360)
        val data = ByteArray(360 * 360) { if (matrix[it % 360, it / 360]) 0 else 255.toByte() }
        val decoder = ZxingQrDecoder()
        for (inverted in listOf(false, true)) {
            var pixels = if (inverted) ByteArray(data.size) { (255 - (data[it].toInt() and 255)).toByte() } else data
            repeat(4) {
                assertEquals(text, decoder.decode(QrFrame(360, 360, pixels)))
                val before = pixels
                pixels = ByteArray(before.size) { i -> before[(359 - i % 360) * 360 + i / 360] }
            }
        }
        assertNull(decoder.decode(QrFrame(360, 360, ByteArray(data.size))))
        assertEquals(text, decoder.decode(QrFrame(360, 360, data)))
    }
}
