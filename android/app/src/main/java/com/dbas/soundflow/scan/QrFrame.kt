package com.dbas.soundflow.scan

import java.nio.ByteBuffer

/** 仅保存有效的亮度像素，不带相机行尾填充或色度数据。 */
internal data class QrFrame(val width: Int, val height: Int, val luminance: ByteArray) {
    init {
        require(width > 0 && height > 0 && luminance.size == width * height)
    }

    companion object {
        /** buffer.position() 是平面起点；绝对下标同时处理裁剪、行步长和像素步长。 */
        fun fromPlane(
            buffer: ByteBuffer, rowStride: Int, pixelStride: Int,
            left: Int, top: Int, width: Int, height: Int
        ): QrFrame {
            require(rowStride > 0 && pixelStride > 0 && left >= 0 && top >= 0)
            val data = ByteArray(width * height)
            val source = buffer.duplicate()
            val start = source.position()
            for (row in 0 until height) {
                val offset = start + (top + row) * rowStride + left * pixelStride
                if (pixelStride == 1) {
                    source.position(offset)
                    source.get(data, row * width, width)
                } else {
                    for (col in 0 until width) data[row * width + col] = source.get(offset + col * pixelStride)
                }
            }
            return QrFrame(width, height, data)
        }
    }
}
