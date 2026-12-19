package com.mengark.yaw.capture

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

object ImageEncoder {
    const val MAX_LONG_EDGE = 768
    const val JPEG_QUALITY = 65

    /** 长边缩放到 [maxLongEdge]，短边等比；不放大。 */
    fun scaledSize(width: Int, height: Int, maxLongEdge: Int = MAX_LONG_EDGE): Pair<Int, Int> {
        val longEdge = max(width, height)
        if (longEdge <= maxLongEdge || longEdge <= 0) return width to height
        val ratio = maxLongEdge.toDouble() / longEdge
        return max(1, (width * ratio).roundToInt()) to max(1, (height * ratio).roundToInt())
    }

    /** 缩放并编码为 JPEG；不写入任何 EXIF。调用方负责回收源图。 */
    fun toJpeg(source: Bitmap): ByteArray {
        val (width, height) = scaledSize(source.width, source.height)
        val scaled = if (width == source.width && height == source.height) {
            source
        } else {
            Bitmap.createScaledBitmap(source, width, height, true)
        }
        return try {
            ByteArrayOutputStream().use { out ->
                scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                out.toByteArray()
            }
        } finally {
            if (scaled !== source) scaled.recycle()
        }
    }
}
