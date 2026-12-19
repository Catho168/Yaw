package com.mengark.yaw.capture

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint

/**
 * 设置页“测试”用的合成图：白底 + 正中红色圆形。
 * 只在本机生成，不读屏、不落盘。
 */
object TestImage {
    fun create(size: Int = 320): ByteArray {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(220, 40, 40) }
            canvas.drawCircle(size / 2f, size / 2f, size * 0.28f, paint)
            return ImageEncoder.toJpeg(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}
