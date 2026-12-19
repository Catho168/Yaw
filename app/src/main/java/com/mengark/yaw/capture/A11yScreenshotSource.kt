package com.mengark.yaw.capture

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityService.ScreenshotResult
import android.accessibilityservice.AccessibilityService.TakeScreenshotCallback
import android.graphics.Bitmap
import android.hardware.HardwareBuffer
import android.os.Build
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 无障碍截图封装。调用方必须先隐藏自己的悬浮层（规格 5.3）。
 * 失败一律返回 null，由引擎当作"本轮作废"，不计 streak、不提示用户。
 */
class A11yScreenshotSource(
    private val service: AccessibilityService,
    private val executor: Executor,
    private val timeoutMs: Long,
) {

    suspend fun grab(): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val hardware = takeScreenshot() ?: return null
        return try {
            val bitmap = Bitmap.wrapHardwareBuffer(hardware, null) ?: return null
            try {
                val software = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return null
                try {
                    ImageEncoder.toJpeg(software)
                } finally {
                    software.recycle()
                }
            } finally {
                bitmap.recycle()
            }
        } finally {
            hardware.close()
        }
    }

    private suspend fun takeScreenshot(): HardwareBuffer? = withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            service.takeScreenshot(
                android.view.Display.DEFAULT_DISPLAY,
                executor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(result: ScreenshotResult) {
                        if (cont.isActive) cont.resume(result.hardwareBuffer) else result.hardwareBuffer.close()
                    }

                    override fun onFailure(errorCode: Int) {
                        if (cont.isActive) cont.resume(null)
                    }
                },
            )
        }
    }
}
