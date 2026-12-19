package com.mengark.yaw.overlay

import android.view.Surface
import com.mengark.yaw.data.IslandAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandGeometryTest {

    private val d = 3f

    @Test
    fun autoUsesCutoutCenterAndRoundDot() {
        val screen = ScreenFrame(
            widthPx = 1080,
            heightPx = 2400,
            density = d,
            rotation = Surface.ROTATION_0,
            cutout = Bounds(480f, 0f, 600f, 36f),
            statusBarPx = 72,
        )
        val dot = resolveCameraDot(screen, IslandAnchor.AUTO, 0, 0, 16)
        assertEquals(540f, dot.centerX, 0.01f)
        assertEquals(18f, dot.centerY, 0.01f)
        assertTrue(dot.autoDetected)
        assertFalse(dot.fallback)
        // 宽挖孔也统一按短边画圆：12dp + 4dp，不变成胶囊。
        assertEquals(16f, dot.widthDp, 0.01f)
        assertEquals(16f, dot.heightDp, 0.01f)
    }

    @Test
    fun manualOffsetsShiftAnchorAndClamp() {
        val screen = ScreenFrame(1080, 2400, d, Surface.ROTATION_0, null, 72)
        val dot = resolveCameraDot(screen, IslandAnchor.TOP_CENTER, 12, -40, 16)
        assertEquals(540f + 36f, dot.centerX, 0.01f)
        // 圆心被限制在屏幕内，负数偏移只会到 0。
        assertEquals(0f, dot.centerY, 0.01f)

        val clamped = resolveCameraDot(screen, IslandAnchor.TOP_CENTER, -9999, 9999, 16)
        assertEquals(0f, clamped.centerX, 0.01f)
        assertEquals(2400f, clamped.centerY, 0.01f)
    }

    @Test
    fun autoWithoutCutoutFollowsLandscapeRotation() {
        val landscapeLeft = ScreenFrame(2400, 1080, d, Surface.ROTATION_90, null, 72)
        val left = resolveCameraDot(landscapeLeft, IslandAnchor.AUTO, 0, 0, 16)
        assertEquals(14f * d, left.centerX, 0.01f)
        assertEquals(540f, left.centerY, 0.01f)
        assertTrue(left.fallback)

        val landscapeRight = ScreenFrame(2400, 1080, d, Surface.ROTATION_270, null, 72)
        val right = resolveCameraDot(landscapeRight, IslandAnchor.AUTO, 0, 0, 16)
        assertEquals(2400f - 14f * d, right.centerX, 0.01f)
    }

    @Test
    fun presetsUseCurrentOrientation() {
        val screen = ScreenFrame(2400, 1080, d, Surface.ROTATION_90, null, 72)
        val topRight = resolveCameraDot(screen, IslandAnchor.TOP_RIGHT, 0, 0, 16)
        assertEquals(2400f - 24f * d, topRight.centerX, 0.01f)
        assertEquals(36f, topRight.centerY, 0.01f)

        val bottom = resolveCameraDot(screen, IslandAnchor.BOTTOM_CENTER, 0, 0, 16)
        assertEquals(1200f, bottom.centerX, 0.01f)
        assertEquals(1080f - 36f, bottom.centerY, 0.01f)
    }

    @Test
    fun dotWindowIsCenteredOnCameraAndMayGoOffScreen() {
        val screen = ScreenFrame(1080, 2400, d, Surface.ROTATION_0, null, 72)
        val dot = resolveCameraDot(screen, IslandAnchor.TOP_CENTER, 0, 0, 16)
        val window = dotWindow(screen, dot)
        val pose = dotWindowPose(dot, CapsuleMount.BELOW)
        // 宽度保持 96dp 的点击手感；高度只包住「黑点 + 环 + 留白」，不再是 96dp 方窗。
        assertEquals(96 * 3, window.widthPx)
        assertTrue("portrait window must be flatter than 96dp", window.heightPx < window.widthPx)
        assertEquals(pose.heightDp * d, window.heightPx.toFloat(), 1f)
        assertEquals((dot.centerX - window.widthPx / 2f).toInt(), window.x)
        assertEquals(dot.centerY - pose.dotYDp * d, window.y.toFloat(), 1f)
        assertTrue(window.y < 0)
        // 窗口下缘贴近环：旧 96dp 方窗会伸到黑点下方 40dp+，覆盖应用搜索框。
        assertTrue(window.y + window.heightPx <= dot.centerY + 26f * d)
        // 竖屏黑点在水平中点：胶囊挂在环下，不做侧挂。
        assertEquals(CapsuleMount.BELOW, capsuleMount(screen, dot))
    }

    @Test
    fun portraitWindowHeightFollowsRingAndBadge() {
        val dot = CameraDot(540f, 36f, 22f, 22f, autoDetected = true, fallback = false)
        val plain = dotWindowPose(dot, CapsuleMount.BELOW, ringReach = 5f, badge = false)
        val badge = dotWindowPose(dot, CapsuleMount.BELOW, ringReach = 5f, badge = true)
        // 宽度恒定，高度按环距 + 胶囊算：22 + 2×(5+8) = 48dp；有倒计时才多一段胶囊位。
        assertEquals(96f, plain.widthDp, 0.01f)
        assertEquals(96f, badge.widthDp, 0.01f)
        assertEquals(48f, plain.heightDp, 0.01f)
        assertTrue(badge.heightDp > plain.heightDp)
        assertTrue(plain.heightDp < DOT_WINDOW_DP)
        // 黑点必须完整落在窗口内。
        assertTrue(plain.dotYDp - dot.heightDp / 2f >= 0f)
        assertTrue(plain.dotYDp + dot.heightDp / 2f <= plain.heightDp)
        // 环距拉到最大（5+12dp）时高度增长，但依然不是方窗。
        val wideRing = dotWindowPose(dot, CapsuleMount.BELOW, ringReach = 17f, badge = false)
        assertTrue(wideRing.heightDp > plain.heightDp)
        assertTrue(wideRing.heightDp < DOT_WINDOW_DP)
    }

    @Test
    fun landscapeCameraAtEdgeMountsCapsuleOnDeviceAxis() {
        // 横屏左侧挖孔：胶囊沿对称轴向屏幕内侧（右）横放。
        val left = ScreenFrame(
            widthPx = 2340,
            heightPx = 1080,
            density = d,
            rotation = Surface.ROTATION_90,
            cutout = Bounds(0f, 504f, 72f, 576f),
            statusBarPx = 72,
        )
        val dotL = resolveCameraDot(left, IslandAnchor.AUTO, 0, 0, 16)
        assertEquals(CapsuleMount.RIGHT, capsuleMount(left, dotL))
        val winL = dotWindow(left, dotL, CapsuleMount.RIGHT)
        // 窗口向右加宽，黑点仍在窗口左半的中心。
        assertTrue(winL.widthPx > winL.heightPx)
        assertEquals((dotL.centerX - winL.heightPx / 2f).toInt(), winL.x)
        val poseL = dotWindowPose(dotL, CapsuleMount.RIGHT)
        assertEquals(winL.widthPx.toFloat(), poseL.widthDp * d, 1f)
        // 黑点贴在窗口左半的中心。
        assertEquals(DOT_WINDOW_DP / 2f, poseL.dotXDp, 0.01f)

        // 横屏右侧挖孔：胶囊向左（屏幕内侧）横放。
        val right = ScreenFrame(
            widthPx = 2340,
            heightPx = 1080,
            density = d,
            rotation = Surface.ROTATION_270,
            cutout = Bounds(2268f, 504f, 2340f, 576f),
            statusBarPx = 72,
        )
        val dotR = resolveCameraDot(right, IslandAnchor.AUTO, 0, 0, 16)
        assertEquals(CapsuleMount.LEFT, capsuleMount(right, dotR))
        val winR = dotWindow(right, dotR, CapsuleMount.LEFT)
        assertTrue(winR.widthPx > winR.heightPx)
        // 黑点中心到窗口左缘的距离 = 窗口宽度 - 右半宽。
        assertEquals(
            (dotR.centerX - winR.x).toFloat(),
            (winR.widthPx - winR.heightPx / 2f).toFloat(),
            1f,
        )
        // 黑点在窗口的右半：局部坐标 = 窗口宽 - 半个方窗。
        val poseR = dotWindowPose(dotR, CapsuleMount.LEFT)
        assertEquals(poseR.widthDp - poseR.heightDp / 2f, poseR.dotXDp, 0.01f)
    }

    @Test
    fun panelOpensBelowTopCameraAndStaysInsideWindow() {
        val screen = ScreenFrame(1080, 2400, d, Surface.ROTATION_0, null, 72)
        val dot = resolveCameraDot(screen, IslandAnchor.TOP_CENTER, 0, 0, 16)
        val geometry = placePanel(screen, dot, cardWidthDp = 336f, cardHeightDp = 184f)

        assertEquals(CardSide.BELOW, geometry.side)
        assertTrue(geometry.card.top >= dot.centerY)
        assertTrue(geometry.card.left >= geometry.window.left)
        assertTrue(geometry.card.top >= geometry.window.top)
        assertTrue(geometry.card.right <= geometry.window.right)
        assertTrue(geometry.card.bottom <= geometry.window.bottom)
        assertEquals(geometry.card.left - geometry.window.left, geometry.cardInWindowX, 0.01f)
        assertEquals(geometry.card.top - geometry.window.top, geometry.cardInWindowY, 0.01f)
    }

    @Test
    fun panelOpensInwardWhenCameraIsOnSideEdge() {
        val screen = ScreenFrame(
            widthPx = 2400,
            heightPx = 1080,
            density = d,
            rotation = Surface.ROTATION_90,
            cutout = Bounds(0f, 504f, 36f, 576f),
            statusBarPx = 72,
        )
        val dot = resolveCameraDot(screen, IslandAnchor.AUTO, 0, 0, 16)
        // 横屏下同一个孔旋转成 24×12dp，仍然画正圆而不是胶囊。
        assertEquals(16f, dot.widthDp, 0.01f)
        assertEquals(16f, dot.heightDp, 0.01f)
        val geometry = placePanel(screen, dot, cardWidthDp = 336f, cardHeightDp = 184f)

        assertEquals(CardSide.RIGHT, geometry.side)
        assertTrue(geometry.card.left > dot.centerX)
        assertTrue(geometry.card.right <= screen.widthPx)
        assertTrue(geometry.window.width > geometry.card.width)
    }

    @Test
    fun promptCardIsCenteredAndHangsLikePlainCards() {
        val screen = ScreenFrame(1080, 2400, d, Surface.ROTATION_0, null, 72)
        val dot = resolveCameraDot(screen, IslandAnchor.TOP_CENTER, 0, 0, 16)
        val prompt = placePrompt(screen, dot)
        val panel = placePanel(screen, dot, cardWidthDp = 336f, cardHeightDp = 184f)

        assertEquals(960f, prompt.card.width, 0.01f)
        assertEquals((1080f - prompt.card.width) / 2f, prompt.card.left, 0.01f)
        // 与普通卡片同一悬挂顶缘（黑点下缘 + 10dp 间隙），不再整体偏低。
        assertEquals(panel.card.top, prompt.card.top, 0.01f)
        assertTrue(prompt.card.top > dot.centerY)
        assertEquals(dot.centerX, prompt.dotX, 0.01f)
        assertEquals(dot.centerY, prompt.dotY, 0.01f)
    }

    @Test
    fun promptCardUsesWiderMaxInLandscape() {
        val screen = ScreenFrame(2400, 1080, d, Surface.ROTATION_90, null, 72)
        val dot = resolveCameraDot(screen, IslandAnchor.AUTO, 0, 0, 16)
        val prompt = placePrompt(screen, dot)
        assertEquals(460f * d, prompt.card.width, 0.01f)
        assertTrue(prompt.card.left > 0f)
        assertTrue(prompt.card.top < dot.centerY)
    }

    @Test
    fun wideCutoutEnlargesDotWindow() {
        val screen = ScreenFrame(1080, 2400, d, Surface.ROTATION_0, null, 72)
        val wide = CameraDot(540f, 18f, 120f, 20f, autoDetected = true, fallback = false)
        val window = dotWindow(screen, wide)
        assertTrue(window.widthPx > 96 * 3)
        assertTrue(dotWindowSizeDp(wide) > 96f)
    }
}
