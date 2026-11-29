package com.dbas.soundflow.scan

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** 每个分析线程独占一个实例；二维码定位本身支持旋转，无需复制四次整帧。 */
internal class ZxingQrDecoder {
    private val reader = QRCodeReader()
    private val hints = mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.CHARACTER_SET to "UTF-8")

    fun decode(frame: QrFrame): String? {
        val source = PlanarYUVLuminanceSource(
            frame.luminance, frame.width, frame.height, 0, 0, frame.width, frame.height, false
        )
        // 深色模式或显示器反色会产生白码深底，必须显式尝试反色。
        for (candidate in listOf<LuminanceSource>(source, source.invert())) {
            for (global in listOf(false, true)) {
                try {
                    val binarizer = if (global) GlobalHistogramBinarizer(candidate) else HybridBinarizer(candidate)
                    return reader.decode(BinaryBitmap(binarizer), hints).text
                } catch (_: ReaderException) {
                    // 普通未识别不是异常状态，继续尝试另一种二值化或下一帧。
                } finally {
                    reader.reset()
                }
            }
        }
        return null
    }
}
