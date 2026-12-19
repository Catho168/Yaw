package com.mengark.yaw.overlay

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.Surface
import android.view.WindowInsets
import android.view.WindowManager
import com.mengark.yaw.data.IslandAnchor
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 相机黑点的几何计算。全部是纯函数，方便单测；Android 读数集中在 [IslandScreenReader]。
 *
 * 参考实现：
 * - LiveIslandAndroid 用 DisplayCutout 的 boundingRect 做锚点，并按挖孔最近的边决定展开方向；
 * - Expressive Cutout 用当前 WindowMetrics（而不是 maximumWindowMetrics）在旋转后重算窗口；
 * - SmartIsland / Island Bar 暴露 X/Y offset 与预设，供不同前摄布局微调。
 */
data class Bounds(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val isEmpty: Boolean get() = width <= 0f || height <= 0f
}

data class ScreenFrame(
    val widthPx: Int,
    val heightPx: Int,
    val density: Float,
    val rotation: Int,
    val cutout: Bounds?,
    val statusBarPx: Int,
) {
    val widthDp: Float get() = widthPx / density
    val heightDp: Float get() = heightPx / density
    val landscape: Boolean get() = widthPx > heightPx
    val shortSideDp: Float get() = min(widthDp, heightDp)
}

/** 黑点的实际位置与黑底尺寸；始终是圆点，横竖屏一致。 */
data class CameraDot(
    val centerX: Float,
    val centerY: Float,
    val widthDp: Float,
    val heightDp: Float,
    val autoDetected: Boolean,
    val fallback: Boolean,
)

/** 黑点层窗口：以黑点为中心的小窗；横屏挂侧胶囊时会向屏幕内侧加宽。 */
data class DotWindow(
    val x: Int,
    val y: Int,
    val widthPx: Int,
    val heightPx: Int,
)

/**
 * 倒计时胶囊的挂载方向。竖屏（摄像头在顶边）挂在环下；
 * 横屏摄像头贴左/右边缘时，沿设备对称轴（穿过摄像头的长轴）向屏幕内侧横放。
 */
enum class CapsuleMount { BELOW, RIGHT, LEFT }

fun capsuleMount(screen: ScreenFrame, dot: CameraDot): CapsuleMount = when {
    dot.centerX < screen.widthPx * 0.25f -> CapsuleMount.RIGHT
    dot.centerX > screen.widthPx * 0.75f -> CapsuleMount.LEFT
    else -> CapsuleMount.BELOW
}

/** 黑点窗口的 dp 几何：窗口尺寸与黑点中心在窗口内的位置。Compose 与 WindowManager 共用。 */
data class DotWindowPose(
    val widthDp: Float,
    val heightDp: Float,
    val dotXDp: Float,
    val dotYDp: Float,
)

/** 环外沿超出黑点边缘的距离（环内缘 + 描边）；窗口高度与绘制共用。 */
fun ringReachDp(widthDp: Float, radiusDp: Float): Float =
    radiusDp.coerceIn(0f, 16f) + widthDp.coerceIn(1f, 6f)

/** 竖屏黑点窗口在环境外的上下留白（触摸余量，环融出过冲也吃不满它）。 */
private const val DOT_WINDOW_PAD_DP = 8f

/** 倒计时胶囊：与环的间隙 + 胶囊高度 + 底边留白（胶囊在窗口里贴底布局）。 */
private const val BADGE_GAP_DP = 4f
private const val BADGE_HEIGHT_DP = 20f
private const val BADGE_EDGE_DP = 2f

/**
 * 黑点窗口几何。
 *
 * BELOW（竖屏挂环）：宽度保持不变以维持点击手感，高度只包住「黑点 + 环 + 倒计时胶囊」——
 * 旧实现是无条件 96dp 方窗，窗口下缘比环低 40dp+，点状态栏下方应用搜索框时频繁误触。
 * 无胶囊时 ≈黑点直径 + 2×环距 + 16dp；冷却倒计时出现时在下方多留一段胶囊位。
 * RIGHT/LEFT（横屏侧挂）：胶囊在侧边，不存在顶部误触，保持原方窗尺寸。
 */
fun dotWindowPose(
    dot: CameraDot,
    mount: CapsuleMount,
    ringReach: Float = ringReachDp(2f, 3f),
    badge: Boolean = false,
): DotWindowPose {
    val square = dotWindowSizeDp(dot)
    return when (mount) {
        CapsuleMount.BELOW -> {
            val above = dot.heightDp / 2f + ringReach + DOT_WINDOW_PAD_DP
            val below = dot.heightDp / 2f + ringReach +
                if (badge) BADGE_GAP_DP + BADGE_HEIGHT_DP + BADGE_EDGE_DP else DOT_WINDOW_PAD_DP
            DotWindowPose(square, above + below, dotXDp = square / 2f, dotYDp = above)
        }
        // 右侧挂载：窗口向右（屏幕内侧）加宽，黑点贴住窗口左半。
        CapsuleMount.RIGHT -> DotWindowPose(
            widthDp = square / 2f + CAPSULE_INWARD_DP,
            heightDp = square,
            dotXDp = square / 2f,
            dotYDp = square / 2f,
        )
        // 左侧挂载：窗口向右加宽，黑点贴住窗口右半。
        CapsuleMount.LEFT -> DotWindowPose(
            widthDp = square / 2f + CAPSULE_INWARD_DP,
            heightDp = square,
            dotXDp = CAPSULE_INWARD_DP,
            dotYDp = square / 2f,
        )
    }
}

/**
 * 卡片相对黑点的方向。BELOW = 卡片在黑点下方，RIGHT = 卡片在黑点右侧。
 * 选择方向时优先避开屏幕边缘，保证横屏时卡片往屏幕内侧展开。
 */
enum class CardSide { BELOW, ABOVE, RIGHT, LEFT }

data class PanelGeometry(
    val side: CardSide,
    val window: Bounds,
    val card: Bounds,
    val dotInWindowX: Float,
    val dotInWindowY: Float,
    val cardInWindowX: Float,
    val cardInWindowY: Float,
) {
    val cardWidthPx: Int get() = card.width.roundToInt()
    val cardHeightPx: Int get() = card.height.roundToInt()
}

data class PromptGeometry(
    val card: Bounds,
    val dotX: Float,
    val dotY: Float,
)

const val DOT_WINDOW_DP = 96f

/** 侧挂倒计时胶囊时窗口向屏幕内侧的加宽量（胶囊近边距圆心 26dp + 胶囊宽度余量）。 */
private const val CAPSULE_INWARD_DP = 86f

/** 环外缘到侧挂胶囊近边的空隙。 */
const val CAPSULE_NEAR_GAP_DP = 12f

private const val PANEL_MARGIN_DP = 20f
private const val PANEL_GAP_DP = 10f
private const val PROMPT_MARGIN_DP = 20f
private const val PROMPT_MAX_WIDTH_DP = 380f
private const val PROMPT_MAX_WIDTH_LANDSCAPE_DP = 460f

/**
 * 解析黑点锚点。
 *
 * AUTO 且系统报告了挖孔：跟随挖孔中心，黑底至少比挖孔大 4dp，保证盖住前摄。
 * 其余情况按预设定位；横屏下 AUTO 识别不到挖孔时回落到左侧/右侧居中（物理前摄所在边）。
 * 最后叠加用户 X/Y 微调，只把圆心限制在屏幕内，允许环被屏幕边缘裁掉一部分。
 */
fun resolveCameraDot(
    screen: ScreenFrame,
    anchor: IslandAnchor,
    offsetXDp: Int,
    offsetYDp: Int,
    dotSizeDp: Int,
): CameraDot {
    val density = screen.density
    val cutout = screen.cutout?.takeUnless { it.isEmpty }
    val autoCutout = anchor == IslandAnchor.AUTO && cutout != null
    var widthDp = dotSizeDp.toFloat()
    var heightDp = dotSizeDp.toFloat()
    var x: Float
    var y: Float
    var fallback = false

    if (anchor == IslandAnchor.AUTO && cutout != null) {
        x = cutout.centerX
        y = cutout.centerY
        val cutW = cutout.width / density
        val cutH = cutout.height / density
        // 不管横竖屏都用短边画正圆：Samsung 把挖孔报成 18×34dp 的竖长矩形，
        // 横屏旋转后同一个孔会变成 34×18dp；按宽高画胶囊会得到两套形状。
        // 真遇到宽刘海，用户可以直接把“点大小”调大盖住。
        val diameter = max(dotSizeDp.toFloat(), min(cutW, cutH) + 4f)
        widthDp = diameter
        heightDp = diameter
    } else {
        val preset = if (anchor == IslandAnchor.AUTO) {
            fallback = true
            autoFallback(screen)
        } else {
            anchor
        }
        val topY = (max(screen.statusBarPx, (24f * density).roundToInt()) / 2f)
        when (preset) {
            IslandAnchor.TOP_LEFT -> {
                x = 24f * density
                y = topY
            }

            IslandAnchor.TOP_RIGHT -> {
                x = screen.widthPx - 24f * density
                y = topY
            }

            IslandAnchor.LEFT -> {
                x = 14f * density
                y = screen.heightPx / 2f
            }

            IslandAnchor.RIGHT -> {
                x = screen.widthPx - 14f * density
                y = screen.heightPx / 2f
            }

            IslandAnchor.BOTTOM_CENTER -> {
                x = screen.widthPx / 2f
                y = screen.heightPx - topY
            }

            IslandAnchor.TOP_CENTER, IslandAnchor.AUTO -> {
                x = screen.widthPx / 2f
                y = topY
            }
        }
    }

    x += offsetXDp * density
    y += offsetYDp * density
    return CameraDot(
        centerX = x.coerceIn(0f, screen.widthPx.toFloat()),
        centerY = y.coerceIn(0f, screen.heightPx.toFloat()),
        widthDp = widthDp,
        heightDp = heightDp,
        autoDetected = autoCutout,
        fallback = fallback,
    )
}

private fun autoFallback(screen: ScreenFrame): IslandAnchor = when (screen.rotation) {
    Surface.ROTATION_90 -> IslandAnchor.LEFT
    Surface.ROTATION_270 -> IslandAnchor.RIGHT
    Surface.ROTATION_180 -> IslandAnchor.BOTTOM_CENTER
    else -> IslandAnchor.TOP_CENTER
}

fun dotWindowSizeDp(dot: CameraDot): Float =
    max(DOT_WINDOW_DP, max(dot.widthDp, dot.heightDp) + 28f)

fun dotWindow(
    screen: ScreenFrame,
    dot: CameraDot,
    mount: CapsuleMount = CapsuleMount.BELOW,
    ringReach: Float = ringReachDp(2f, 3f),
    badge: Boolean = false,
): DotWindow {
    val pose = dotWindowPose(dot, mount, ringReach, badge)
    return DotWindow(
        x = (dot.centerX - pose.dotXDp * screen.density).roundToInt(),
        y = (dot.centerY - pose.dotYDp * screen.density).roundToInt(),
        widthPx = (pose.widthDp * screen.density).roundToInt(),
        heightPx = (pose.heightDp * screen.density).roundToInt(),
    )
}

/**
 * 把卡片放在黑点内侧，并把“黑点 + 卡片”的并集作为窗口，避免卡片弹出时被窗口裁掉。
 * 返回的坐标都是屏幕绝对 px，Compose 里再用窗口原点换算。
 */
fun placePanel(
    screen: ScreenFrame,
    dot: CameraDot,
    cardWidthDp: Float,
    cardHeightDp: Float,
    windowDp: Float = dotWindowSizeDp(dot),
): PanelGeometry {
    val density = screen.density
    val margin = PANEL_MARGIN_DP * density
    val gap = PANEL_GAP_DP * density
    val cardW = min(cardWidthDp * density, screen.widthPx - margin * 2)
    val cardH = min(cardHeightDp * density, screen.heightPx - margin * 2)
    val dotHalfW = dot.widthDp * density / 2f
    val dotHalfH = dot.heightDp * density / 2f

    val preferred = when {
        dot.centerX < screen.widthPx * 0.30f -> CardSide.RIGHT
        dot.centerX > screen.widthPx * 0.70f -> CardSide.LEFT
        dot.centerY > screen.heightPx * 0.62f -> CardSide.ABOVE
        else -> CardSide.BELOW
    }

    fun candidate(side: CardSide): Bounds {
        val rawLeft = when (side) {
            CardSide.BELOW, CardSide.ABOVE -> dot.centerX - cardW / 2f
            CardSide.RIGHT -> dot.centerX + dotHalfW + gap
            CardSide.LEFT -> dot.centerX - dotHalfW - gap - cardW
        }
        val rawTop = when (side) {
            CardSide.BELOW -> dot.centerY + dotHalfH + gap
            CardSide.ABOVE -> dot.centerY - dotHalfH - gap - cardH
            CardSide.RIGHT, CardSide.LEFT -> dot.centerY - cardH / 2f
        }
        val left = rawLeft.coerceIn(margin, max(margin, screen.widthPx - cardW - margin))
        val top = rawTop.coerceIn(margin, max(margin, screen.heightPx - cardH - margin))
        return Bounds(left, top, left + cardW, top + cardH)
    }

    val order = listOf(preferred, CardSide.BELOW, CardSide.ABOVE, CardSide.RIGHT, CardSide.LEFT)
    val dotRect = Bounds(
        dot.centerX - dotHalfW - gap,
        dot.centerY - dotHalfH - gap,
        dot.centerX + dotHalfW + gap,
        dot.centerY + dotHalfH + gap,
    )
    var side = preferred
    var card = candidate(preferred)
    var bestOverlap = overlapArea(card, dotRect)
    for (option in order) {
        if (option == preferred) continue
        val c = candidate(option)
        val overlap = overlapArea(c, dotRect)
        if (overlap < bestOverlap) {
            side = option
            card = c
            bestOverlap = overlap
            if (overlap <= 0f) break
        }
    }

    val windowSize = (windowDp * density).roundToInt().toFloat()
    val dotWindowHalf = max(windowSize / 2f, max(dotHalfW, dotHalfH) + 16f * density)
    val union = Bounds(
        left = min(card.left, dot.centerX - dotWindowHalf),
        top = min(card.top, dot.centerY - dotWindowHalf),
        right = max(card.right, dot.centerX + dotWindowHalf),
        bottom = max(card.bottom, dot.centerY + dotWindowHalf),
    )
    val window = Bounds(
        left = (union.left - margin).coerceAtLeast(0f),
        top = (union.top - margin).coerceAtLeast(0f),
        right = (union.right + margin).coerceAtMost(screen.widthPx.toFloat()),
        bottom = (union.bottom + margin).coerceAtMost(screen.heightPx.toFloat()),
    )
    return PanelGeometry(
        side = side,
        window = window,
        card = card,
        dotInWindowX = dot.centerX - window.left,
        dotInWindowY = dot.centerY - window.top,
        cardInWindowX = card.left - window.left,
        cardInWindowY = card.top - window.top,
    )
}

private fun overlapArea(a: Bounds, b: Bounds): Float {
    val w = (min(a.right, b.right) - max(a.left, b.left)).coerceAtLeast(0f)
    val h = (min(a.bottom, b.bottom) - max(a.top, b.top)).coerceAtLeast(0f)
    return w * h
}

/**
 * 目的卡定位。卡片高度来自 PanelMetrics（与 Compose 布局共用同一套常数），
 * 液态形变需要真实矩形才能算出「黑点 → 卡片」的拉伸目标。
 */
fun placePrompt(screen: ScreenFrame, dot: CameraDot, hasRecents: Boolean = false): PromptGeometry {
    val density = screen.density
    val margin = PROMPT_MARGIN_DP * density
    val maxWidth = (if (screen.landscape) PROMPT_MAX_WIDTH_LANDSCAPE_DP else PROMPT_MAX_WIDTH_DP) * density
    val cardW = min(maxWidth, screen.widthPx - margin * 2)
    val cardX = (screen.widthPx - cardW) / 2f
    val cardY = if (screen.landscape) {
        (max(screen.statusBarPx.toFloat(), 24f * density) * 0.5f) + 8f * density
    } else {
        // 与普通卡片（placePanel）保持同一悬挂间距：顶缘紧接黑点下方，
        // 不再额外下沉（旧实现 +52dp 比卡片低约 32dp，整卡视觉上“掉”了一截）。
        val dotHalfH = dot.heightDp * density / 2f
        (dot.centerY + dotHalfH + PANEL_GAP_DP * density)
            .coerceIn(PANEL_MARGIN_DP * density, screen.heightPx * 0.42f)
    }
    val cardH = PanelMetrics.promptHeightDp(hasRecents) * density
    return PromptGeometry(
        card = Bounds(cardX, cardY, cardX + cardW, cardY + cardH),
        dotX = dot.centerX,
        dotY = dot.centerY,
    )
}

/** 从系统读取当前横竖屏、挖孔和状态栏高度；失败时退回资源尺寸。 */
object IslandScreenReader {
    fun read(context: Context): ScreenFrame {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        val density = context.resources.displayMetrics.density
        var widthPx = 0
        var heightPx = 0
        var cutout: Bounds? = null
        var statusBarPx = 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && wm != null) {
            runCatching {
                val metrics = wm.currentWindowMetrics
                widthPx = metrics.bounds.width()
                heightPx = metrics.bounds.height()
                val insets = metrics.windowInsets
                insets.displayCutout
                    ?.boundingRects
                    ?.maxByOrNull { it.width() * it.height() }
                    ?.takeUnless { it.isEmpty }
                    ?.let {
                        cutout = Bounds(
                            it.left.toFloat(),
                            it.top.toFloat(),
                            it.right.toFloat(),
                            it.bottom.toFloat(),
                        )
                    }
                statusBarPx = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            }
        }
        if (widthPx <= 0 || heightPx <= 0) {
            widthPx = context.resources.displayMetrics.widthPixels
            heightPx = context.resources.displayMetrics.heightPixels
        }
        val rotation = runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
            dm.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        }.getOrDefault(Surface.ROTATION_0)

        return ScreenFrame(
            widthPx = widthPx,
            heightPx = heightPx,
            density = density,
            rotation = rotation,
            cutout = cutout,
            statusBarPx = statusBarPx,
        )
    }
}

/** 调试/预览用：判断两个矩形是否几乎一致。 */
fun Bounds.approximately(other: Bounds, tolerance: Float = 1f): Boolean =
    abs(left - other.left) <= tolerance &&
        abs(top - other.top) <= tolerance &&
        abs(right - other.right) <= tolerance &&
        abs(bottom - other.bottom) <= tolerance
