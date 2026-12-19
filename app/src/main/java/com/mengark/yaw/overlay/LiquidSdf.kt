package com.mengark.yaw.overlay

import android.graphics.Color
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * 「墨滴」液态渲染（API 33+）：黑点与卡片不再是「两块形状 + 一条贝塞尔液桥」三件拼装，
 * 而是同一张 AGSL 有符号距离场的 **smooth-min 平滑并集**——
 * 液桥不是独立形状，而是两形靠近时自然鼓出的液体融合面。
 *
 * 这样选择的原因：
 * - 轮廓处处切线连续（smin 的产物在数学上不存在尖角），旧贝塞尔桥 45° 附着点的切线断裂
 *   与落点折角从根上消失；
 * - 颈丝生死完全由两形位置（间隙）推出：间隙达到 k/2 时颈部收成一点自然断滴，
 *   k = 1.3×min(落位间隙, 孔半径)（见 [liquidReachPx]，尺度锚定黑点）——没有任何
 *   独立计时器或 alpha 补偿，不存在「凭空出现/消失」的失同步帧；
 * - 轴向无关：smin 各向同性，卡片在黑点下方/上方/左右、卡片间切换、旋转，
 *   都由同一份距离场自动给出正确的液态形态，四轴分支整体删除。
 *
 * 视觉走现代平面设计语言：单色纯黑实心，**无投影、无光晕、无描边**。
 *
 * 参考：iq「Polynomial smooth minimum」（iquilezles.org/articles/smin）的多项式 smin；
 * Android 官方 AGSL/RuntimeShader（developer.android.com/develop/ui/views/graphics/agsl）。
 */
object LiquidSdf {

    /** 一次性创建 AGSL 着色器；API < 33 返回 null，走旧路径渲染。 */
    fun newShaderOrNull(): Shader? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) RuntimeShader(SDSL) else null

    /** 每帧由 Canvas 调一次；uniform 原地更新，不产生分配。 */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun draw(
        shader: Shader,
        canvas: android.graphics.Canvas,
        paint: Paint,
        width: Float,
        height: Float,
        dotCx: Float,
        dotCy: Float,
        dotRadius: Float,
        stretch: Float,
        card: LiquidRect,
        cardRadius: Float,
        reachPx: Float,
    ) {
        val rs = shader as RuntimeShader
        rs.setFloatUniform("uDotCenter", dotCx, dotCy)
        rs.setFloatUniform("uDotHalf", dotRadius * stretch, dotRadius)
        rs.setFloatUniform("uDotRadius", dotRadius)
        rs.setFloatUniform("uCard", card.left, card.top, card.right, card.bottom)
        rs.setFloatUniform("uCardRadius", cardRadius)
        rs.setFloatUniform("uReach", reachPx)
        rs.setColorUniform("uColor", Color.BLACK)
        paint.shader = rs
        canvas.drawRect(0f, 0f, width, height, paint)
    }

    private const val SDSL = """
uniform float2 uDotCenter;   // 黑点中心（窗口 px）
uniform float2 uDotHalf;     // 黑点半尺寸：(半径×绷紧, 半径)，绷紧只横向拉伸
uniform float uDotRadius;    // 黑点半径（体育场圆角 = min 半边）
uniform float4 uCard;        // 卡片矩形 l,t,r,b（窗口 px），动画中的实时位置
uniform float uCardRadius;   // 卡片圆角（已夹取 ≤ min 边/2）
uniform float uReach;        // smin 触距 k；间隙到达 k/2 时液桥断滴
layout(color) uniform vec4 uColor;

float sdRoundRect(float2 p, float2 halfSize, float r) {
    float2 q = abs(p) - halfSize + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
}

// iq 多项式 smooth minimum：两形靠得比 k 近时鼓出液桥，间隙达 k/2 恰好收成一点。
float smin(float a, float b, float k) {
    float h = clamp(0.5 + 0.5 * (b - a) / k, 0.0, 1.0);
    return mix(b, a, h) - k * h * (1.0 - h);
}

half4 main(float2 p) {
    float2 cc = (uCard.xy + uCard.zw) * 0.5;
    float2 hs = max((uCard.zw - uCard.xy) * 0.5, float2(0.0));
    float dDot = sdRoundRect(p - uDotCenter, uDotHalf, uDotRadius);
    float dCard = sdRoundRect(p - cc, hs, uCardRadius);
    float d = smin(dDot, dCard, max(uReach, 0.001));
    float a = clamp(0.5 - d / 1.5, 0.0, 1.0);
    return half4(uColor.rgb, uColor.a * half(a));
}
"""
}
