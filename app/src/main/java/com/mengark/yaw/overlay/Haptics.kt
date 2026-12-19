package com.mengark.yaw.overlay

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import kotlin.math.roundToInt

/**
 * 覆盖层触感。用系统 Vibrator 而不是 View 的 haptic feedback：
 * 无障碍悬浮窗没有稳定焦点，`performHapticFeedback` 在部分 ROM 上会被吞掉。
 *
 * 波形都很短（< 150ms），只做“确认/提醒”，不替代系统通知。
 */
class Haptics(context: Context, private val enabled: () -> Boolean) {

    enum class Cue {
        TAP,
        EXPAND,
        COLLAPSE,
        PROMPT,
        SUBMIT,
        WARNING,
        LOCKED,
        ERROR,
        PULSE,
    }

    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.applicationContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager)
                .defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.applicationContext.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
    }.getOrNull()

    private val supported: Boolean = vibrator?.hasVibrator() == true

    fun play(cue: Cue) {
        if (!supported || !enabled()) return
        val effect = effectFor(cue) ?: return
        runCatching { vibrate(effect) }
            .onFailure { Log.w(TAG, "haptic failed: $cue", it) }
    }

    private fun vibrate(effect: VibrationEffect) {
        val v = vibrator ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            v.vibrate(
                effect,
                VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH),
            )
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(effect, android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
        }
    }

    private fun effectFor(cue: Cue): VibrationEffect? = when (cue) {
        Cue.TAP -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        Cue.EXPAND -> waveform(0, 8, 22, 10, amplitudes = intArrayOf(0, 70, 0, 110))
        Cue.COLLAPSE -> waveform(0, 9, amplitudes = intArrayOf(0, 80))
        Cue.PROMPT -> waveform(0, 12, 36, 15, amplitudes = intArrayOf(0, 80, 0, 120))
        Cue.SUBMIT -> waveform(0, 9, 32, 8, amplitudes = intArrayOf(0, 100, 0, 70))
        Cue.WARNING -> waveform(0, 24, 56, 34, amplitudes = intArrayOf(0, 140, 0, 185))
        Cue.LOCKED -> waveform(0, 38, 58, 64, amplitudes = intArrayOf(0, 210, 0, 255))
        Cue.ERROR -> waveform(0, 14, 50, 14, amplitudes = intArrayOf(0, 85, 0, 65))
        Cue.PULSE -> waveform(0, 22, 38, 18, amplitudes = intArrayOf(0, 150, 0, 110))
    }

    private fun waveform(
        vararg timings: Long,
        amplitudes: IntArray,
    ): VibrationEffect =
        VibrationEffect.createWaveform(timings, amplitudes.map { it.coerceIn(0, 255) }.toIntArray(), -1)

    private companion object {
        const val TAG = "YawHaptics"
    }
}

/** 把 dp 转成整型 px，覆盖层里用得多。 */
internal fun Context.px(dp: Float): Int =
    (dp * resources.displayMetrics.density).roundToInt()

internal fun Context.dp(px: Int): Float =
    px / resources.displayMetrics.density
