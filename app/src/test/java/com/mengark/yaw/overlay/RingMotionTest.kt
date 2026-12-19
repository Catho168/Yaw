package com.mengark.yaw.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 呼吸/旋转只依赖单调时钟，抽成纯函数后可以锁住两个视觉约束：
 * 亮度不越界，以及半环循环处不跳变。
 */
class RingMotionTest {

    @Test
    fun breathStaysInUnitRangeAndLoops() {
        for (ms in 0L..5_000L step 37L) {
            val value = breathAt(ms)
            assertTrue("breath out of range at $ms: $value", value in 0f..1f)
        }
        assertEquals(breathAt(0L), breathAt(2_400L), 0.0001f)
    }

    @Test
    fun judgingAngleAdvancesAndWrapsWithoutJump() {
        var previous = judgingAngleAt(0L)
        for (ms in 7L..1_493L step 7L) {
            val current = judgingAngleAt(ms)
            assertTrue("angle should advance at $ms", current > previous)
            previous = current
        }
        // 终点接近 360°，下一圈从 0° 接上，方向连续。
        assertTrue(judgingAngleAt(1_499L) > 355f)
        assertEquals(0f, judgingAngleAt(1_500L), 0.001f)
    }
}
