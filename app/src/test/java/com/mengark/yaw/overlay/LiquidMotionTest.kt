package com.mengark.yaw.overlay

import com.mengark.yaw.data.IslandMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「墨滴」液态动效的纯数学约束：
 * 轴判定与矩形重建自洽、内容错峰不越界且必达 1.0、液桥随间隙收窄至脱落、
 * 圆角永远合法、两档弹簧的过冲强弱关系成立。
 */
class LiquidMotionTest {

    private val dot = 33f // 11dp × 3 密度

    @Test
    fun targetsFollowCardBelowDot() {
        val t = liquidTargets(540f, 18f, dot, left = 372f, top = 80f, right = 708f, bottom = 550f)
        assertEquals(LiquidAxis.DOWN, t.axis)
        assertEquals(550f, t.farTarget, 0.01f)
        assertEquals(80f, t.nearTarget, 0.01f)
        // 融合期列宽 0.72×孔半径：侧壁深居孔轮廓内部，smin 无近平行曲面可建颈。
        assertEquals(540f - dot * 0.72f, t.crossAStart, 0.01f)
        assertEquals(540f + dot * 0.72f, t.crossBStart, 0.01f)
        assertEquals(372f, t.crossATarget, 0.01f)
        assertEquals(708f, t.crossBTarget, 0.01f)

        // 起始矩形完全藏在黑点轮廓内，终态矩形就是目标卡片。
        val start = t.rect(t.farStart, t.nearStart, t.crossAStart, t.crossBStart)
        assertEquals(540f - dot * 0.72f, start.left, 0.01f)
        assertEquals(18f, start.top, 0.01f)
        assertEquals(18f, start.bottom, 0.01f)
        val final = t.rect(t.farTarget, t.nearTarget, t.crossATarget, t.crossBTarget)
        assertEquals(372f, final.left, 0.01f)
        assertEquals(80f, final.top, 0.01f)
        assertEquals(550f, final.bottom, 0.01f)
    }

    @Test
    fun horizontalCardUsesHorizontalAxis() {
        val t = liquidTargets(14f, 540f, dot, left = 90f, top = 300f, right = 700f, bottom = 780f)
        assertEquals(LiquidAxis.RIGHT, t.axis)
        assertEquals(700f, t.farTarget, 0.01f)
        assertEquals(90f, t.nearTarget, 0.01f)
        assertEquals(540f - dot * 0.72f, t.crossAStart, 0.01f)
        assertEquals(700f, t.rect(t.farTarget, t.nearTarget, t.crossATarget, t.crossBTarget).right, 0.01f)
    }

    @Test
    fun originDeltaMapsToCorrectAxis() {
        val vertical = liquidTargets(540f, 18f, dot, left = 372f, top = 80f, right = 708f, bottom = 550f)
        assertEquals(7f, vertical.primaryDelta(3f, 7f), 0.01f)
        assertEquals(3f, vertical.crossDelta(3f, 7f), 0.01f)
        val horizontal = liquidTargets(14f, 540f, dot, left = 90f, top = 300f, right = 700f, bottom = 780f)
        assertEquals(3f, horizontal.primaryDelta(3f, 7f), 0.01f)
        assertEquals(7f, horizontal.crossDelta(3f, 7f), 0.01f)
    }

    @Test
    fun staggerCascadesAndCompletes() {
        for (count in listOf(1, 2, 3, 4)) {
            for (index in 0 until count) {
                for (i in 0..20) {
                    val p = i / 20f
                    val a = staggerAlphaAt(p, index, count)
                    assertTrue("alpha out of range at p=$p index=$index: $a", a in 0f..1f)
                }
                assertEquals(0f, staggerAlphaAt(0f, index, count), 0.0001f)
                assertEquals(1f, staggerAlphaAt(1f, index, count), 0.0001f)
            }
        }
        // 同一进度下，靠前的子项不晚于靠后的子项。
        assertTrue(staggerAlphaAt(0.5f, 0, 3) >= staggerAlphaAt(0.5f, 1, 3))
        assertTrue(staggerAlphaAt(0.5f, 1, 3) >= staggerAlphaAt(0.5f, 2, 3))
    }

    @Test
    fun neckThinsContinuouslyToZeroAtSettle() {
        val settle = neckSettleGapPx(nearStart = 18f, nearTarget = 81f, dotRadius = dot)
        assertEquals(63f - dot, settle, 0.01f)
        // 间隙刚张开时颈丝接近满宽，落位时恰好为零，全程单调变细。
        assertEquals(dot * 0.85f, neckHalfWidthAt(1f, settle, dot), 1.5f)
        assertEquals(0f, neckHalfWidthAt(0f, settle, dot), 0.0001f)
        assertEquals(0f, neckHalfWidthAt(settle, settle, dot), 0.0001f)
        assertEquals(0f, neckHalfWidthAt(settle + 10f, settle, dot), 0.0001f)
        assertEquals(0f, neckHalfWidthAt(-5f, settle, dot), 0.0001f)
        assertTrue(neckHalfWidthAt(8f, settle, dot) > neckHalfWidthAt(20f, settle, dot))
        assertTrue("mid-gap neck must be visible", neckHalfWidthAt(settle * 0.5f, settle, dot) > 1f)
        // 退化参数安全。
        assertEquals(0f, neckHalfWidthAt(5f, 0f, dot), 0.0001f)
    }

    @Test
    fun neckAlphaFadesInWithGap() {
        assertEquals(0f, neckAlphaAt(0f, dot), 0.0001f)
        assertEquals(0f, neckAlphaAt(-1f, dot), 0.0001f)
        assertEquals(1f, neckAlphaAt(dot * 0.55f, dot), 0.0001f)
        assertEquals(1f, neckAlphaAt(dot, dot), 0.0001f)
        val a = neckAlphaAt(dot * 0.275f, dot)
        assertTrue("mid-gap alpha should be partial: $a", a in 0.4f..0.6f)
    }

    @Test
    fun fusedReachShrinksWithCardExtent() {
        // 收起收敛后卡片只剩孔内细条：触距不随 primary 收缩会被 smin 桥接成
        // 2R+2×k/4 的横向透镜（真机 62px 点被撑到 75px，窗口移除瞬间闪回圆点）。
        val reach = liquidReachPx(28f, dot)
        assertEquals(reach, fusedReachPx(reach, cardPrimaryExtentPx = 300f, dotRadiusPx = dot), 0.01f)
        assertEquals(reach, fusedReachPx(reach, cardPrimaryExtentPx = 2f * dot, dotRadiusPx = dot), 0.01f)
        assertEquals(0f, fusedReachPx(reach, cardPrimaryExtentPx = 0f, dotRadiusPx = dot), 0.001f)
        // 半尺度时触距减半：收敛路径单调、连续、无跳变。
        assertEquals(reach / 2f, fusedReachPx(reach, cardPrimaryExtentPx = dot, dotRadiusPx = dot), 0.01f)
    }

    @Test
    fun sminReachPinsPinchBeforeSettle() {
        // API 33+ 液态渲染：断滴点 = k/2 必须严格早于落位间隙（k=2×settle 会让静止时
        // 两形点接触，AA 渲染成永久灰桥——真机已踩过）。取 k=1.3×min(settle, 半径)：
        // 颈丝物理尺度锚定黑点；监控卡 settle(28px@2.8125) < 半径，取值与旧式一致。
        val settle = neckSettleGapPx(nearStart = 18f, nearTarget = 81f, dotRadius = dot)
        assertEquals(settle * 1.3f, liquidReachPx(settle, dot), 0.01f)
        assertTrue("pinch point must precede the resting gap", liquidReachPx(settle, dot) / 2f < settle)
        // 落位间隙 ≤ 0（卡片贴合黑点）时触距为 0 → 硬并集、无液桥。
        assertEquals(0f, liquidReachPx(0f, dot), 0.0001f)
        assertEquals(0f, liquidReachPx(-3f, dot), 0.0001f)
    }

    @Test
    fun sminReachCapsAtDotScale() {
        // 目的卡落位间隙 41dp（真机 115px）：旧式 k=1.3×settle 会把触距吹到 53dp，
        // 间隙 < k/2 的整段行程黑点与卡片融成肥团（首尾大圆 + 尾段眼睛闪现）。
        // 封顶后触距不超过 1.3×孔半径，与监控卡同尺度。
        val promptSettle = 52f * 3f - dot // 52dp 行程 − 孔半径（3 密度）
        val reach = liquidReachPx(promptSettle, dot)
        assertEquals(dot * 1.3f, reach, 0.01f)
        assertTrue("capped pinch must still precede the resting gap", reach / 2f < promptSettle)
        assertTrue("capped neck must not exceed dot scale", reach < promptSettle / 2f)
    }

    @Test
    fun shoulderGuardClampsFlatWideCard() {
        // 收尾最险帧：卡片塌扁（h=40 < 2R=66）而横宽仍是 336dp 级别——
        // 未经钳制就是横躺的眼睛；钳制后横宽 1.44R，侧壁深居孔轮廓内部。
        val flat = LiquidRect(67.5f, 48f, 1012.5f, 88f)
        val guarded = shoulderSafeRect(flat, LiquidAxis.DOWN, dotCx = 540f, dotCy = 48f, dotRadiusPx = dot)
        assertEquals(540f - dot * 0.72f, guarded.left, 0.01f)
        assertEquals(540f + dot * 0.72f, guarded.right, 0.01f)
        // primary 塌到 2R 时上限恰好是 0.72×孔半径（连续边界）。
        val at2R = LiquidRect(0f, 48f, 1080f, 48f + 2f * dot)
        val g2 = shoulderSafeRect(at2R, LiquidAxis.DOWN, 540f, 48f, dot)
        assertEquals(2f * dot * 0.72f, g2.width, 0.01f)
    }

    @Test
    fun shoulderGuardNeverTouchesNormalShapes() {
        // 监控卡静止态（336×156dp@3 密度，卡片居中于孔）：上限远大于卡片半宽，完全不介入。
        val rest = LiquidRect(36f, 107f, 1044f, 575f)
        assertEquals(rest, shoulderSafeRect(rest, LiquidAxis.DOWN, 540f, 48f, dot))
        // 目的卡静止态（344×178dp@3 密度、落位 52dp）：同样无钳制。
        val prompt = LiquidRect(24f, 207f, 1056f, 741f)
        assertEquals(prompt, shoulderSafeRect(prompt, LiquidAxis.DOWN, 540f, 51f, dot))
        // 横轴卡片同理。
        val side = LiquidRect(90f, 300f, 700f, 780f)
        assertEquals(side, shoulderSafeRect(side, LiquidAxis.RIGHT, 14f, 540f, dot))
        // 塌扁横向卡被钳到 0.72R（axis=RIGHT 时钳的是纵向）。
        val flatSide = LiquidRect(60f, 300f, 100f, 780f)
        val gs = shoulderSafeRect(flatSide, LiquidAxis.RIGHT, 14f, 540f, dot)
        assertEquals(540f - dot * 0.72f, gs.top, 0.01f)
        assertEquals(540f + dot * 0.72f, gs.bottom, 0.01f)
    }

    @Test
    fun bridgeGapMeasuresAlongAxis() {
        assertEquals(10f, bridgeGapPx(LiquidAxis.DOWN, 18f + dot + 10f, 540f, 18f, dot), 0.001f)
        assertEquals(6f, bridgeGapPx(LiquidAxis.RIGHT, 14f + dot + 6f, 14f, 540f, dot), 0.001f)
        assertEquals(4f, bridgeGapPx(LiquidAxis.UP, 540f - dot - 4f, 100f, 540f, dot), 0.001f)
    }

    @Test
    fun cornerRadiusClampsToHalfMinSide() {
        val r = cornerRadiusAt(baseRadiusPx = 72f, dotRadiusPx = dot, settle = 0f, widthPx = 100f, heightPx = 100f)
        assertTrue("radius must clamp to half side: $r", r <= 50f)
        // 落定后就是目标圆角（有足够空间时无鼓度、无夹取）。
        assertEquals(72f, cornerRadiusAt(72f, dot, 1f, 600f, 300f), 0.01f)
        // 极小矩形时被夹到半宽，不会越界。
        assertEquals(5f, cornerRadiusAt(72f, dot, 1f, 10f, 10f), 0.01f)
    }

    @Test
    fun fusedCapIsTighterThanDot() {
        // 列阶段/塌扁段：卡片顶帽弧必须比孔缘弧紧（0.55R）——两弧相交才不会在
        // smin 腰部鼓出「眼睛」（真机实测同半径平行弧把 62px 点撑到 81px 透镜）。
        assertEquals(dot * 0.55f, cornerRadiusAt(73f, dot, 0f, 2f * dot, 400f), 0.01f)
        assertEquals(dot * 0.55f, cornerRadiusAt(73f, dot, 0f, 2f * dot, 2f * dot), 0.01f)
        // 塌扁收尾同样紧帽。
        assertTrue(cornerRadiusAt(73f, dot, 0.1f, 2f * dot, 90f) < dot)
        // 形状长过黑点尺度后水滴头鼓度恢复，头部比孔缘更圆。
        val head = cornerRadiusAt(73f, dot, 0f, 300f, 400f)
        assertTrue("drop head must exceed dot radius: $head", head > dot)
        assertTrue(head <= 300f / 2f)
    }

    @Test
    fun springProfileBounceOrdering() {
        val spring = liquidProfileFor(IslandMotion.SPRING)
        val soft = liquidProfileFor(IslandMotion.SOFT)
        assertTrue(spring.farDamping < soft.farDamping)
        assertTrue(spring.farStiffness > soft.farStiffness)
    }

    @Test
    fun springIsDecisivelyFasterThanSoft() {
        // 灵动 = 高速且迅捷：刚度与轻柔拉开数量级，近边早释放、内容早入场、退出快收。
        val spring = liquidProfileFor(IslandMotion.SPRING)
        val soft = liquidProfileFor(IslandMotion.SOFT)
        assertTrue("spring needs much higher stiffness", spring.farStiffness >= soft.farStiffness * 3f)
        assertTrue("spring spring width must also be faster", spring.widthStiffness >= soft.widthStiffness * 3f)
        assertTrue("spring near must release early", spring.nearReleaseMs <= 90)
        assertTrue("soft near must stay late", soft.nearReleaseMs >= 200)
        assertTrue("spring content appears early", spring.contentDelayMs <= 100)
        assertTrue("soft content stays late", soft.contentDelayMs >= 170)
        assertTrue("spring exit starts immediately", spring.exitStartDelayMs < soft.exitStartDelayMs)
        assertTrue(spring.exitFuseStiffness > soft.exitFuseStiffness)
        assertTrue(spring.exitWidthStiffness > soft.exitWidthStiffness)
        assertTrue(spring.exitFarStiffness > soft.exitFarStiffness)
        assertTrue(spring.exitFarDelayMs < soft.exitFarDelayMs)
        assertTrue(spring.exitCornerMs < soft.exitCornerMs)
        assertTrue("spring stretch snap is quicker", spring.stretchMs < soft.stretchMs)
    }

    @Test
    fun panelHeightsCoverContent() {
        assertTrue(PanelMetrics.monitorHeightDp() >= PanelMetrics.PAD_V * 2 + PanelMetrics.STATUS + PanelMetrics.TITLE_LINE * 2)
        assertTrue(PanelMetrics.plainHeightDp(3) > PanelMetrics.plainHeightDp(1))
        assertTrue(PanelMetrics.promptHeightDp(true) > PanelMetrics.promptHeightDp(false))
    }
}
