package com.mengark.yaw.overlay

import com.mengark.yaw.data.IslandMotion
import kotlin.math.abs
import kotlin.math.pow

/**
 * 「墨滴」液态动效的纯数学层：轴判定、四边起止、液桥几何、内容错峰与内容度量。
 * 不依赖 Android/Compose，全部可单测；Compose 侧只在 OverlayUi 里消费这些值。
 *
 * 设计参考：
 * - Apple Dynamic Island：容器先形变，内容延后约 150–200ms 渐显，内容曲线比容器更缓，
 *   弹簧阻尼 0.7–0.9 之间取值（见调研：UISpringTimingParameters / SwiftUI spring）；
 * - 液桥本体（API 33+）：黑点与卡片画成同一张 SDF 的 smooth-min 平滑并集（见 LiquidSdf），
 *   颈丝是两形融合的自然产物，间隙到达 k/2 时恰好断滴；四轴贝塞尔写法已整体退役，
 *   下面 neck/bridge 系列只服务 API < 33 的回退路径。
 */

/** 拉伸主轴：卡片相对黑点的方位决定先冲哪条边。 */
enum class LiquidAxis { DOWN, UP, RIGHT, LEFT }

data class LiquidRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
}

/**
 * 四条边的动画起止（窗口坐标 px）。
 * far = 远离黑点的主轴边（先冲刺）；near = 贴近黑点的主轴边（最后脱出，液桥发生在这里）；
 * crossA/crossB = 另一轴的两条边（决定宽度舒张）。
 * 起始宽度收紧到 0.72×孔半径：若列宽恰好等于黑点直径，列的竖直侧壁与黑点最宽处的
 * 竖直切线同位平行，smin 必然在这对近平行曲面间建颈，把腰部撑成 2R+2×k/4 的横向
 * 透镜（真机实测 62px 点被撑到 81px「眼睛」，入出场首尾各现一次）；侧壁从点轮廓
 * 内部穿出后两弧相交，鼓包口袋不存在。终止值即收起落点，塌扁段同样受益。
 */
data class LiquidTargets(
    val axis: LiquidAxis,
    val farStart: Float,
    val farTarget: Float,
    val nearStart: Float,
    val nearTarget: Float,
    val crossAStart: Float,
    val crossATarget: Float,
    val crossBStart: Float,
    val crossBTarget: Float,
) {
    /** 由当前四条边值重建卡片矩形。 */
    fun rect(far: Float, near: Float, crossA: Float, crossB: Float): LiquidRect = when (axis) {
        LiquidAxis.DOWN -> LiquidRect(crossA, near, crossB, far)
        LiquidAxis.UP -> LiquidRect(crossA, far, crossB, near)
        LiquidAxis.RIGHT -> LiquidRect(near, crossA, far, crossB)
        LiquidAxis.LEFT -> LiquidRect(far, crossA, near, crossB)
    }

    /** 近边的总行程；减去孔半径就是液桥的落位间隙。 */
    val nearTravel: Float get() = abs(nearTarget - nearStart)

    /** 窗口原点位移中，主轴边（far/near）需要平移的分量。 */
    fun primaryDelta(dx: Float, dy: Float): Float =
        if (axis == LiquidAxis.RIGHT || axis == LiquidAxis.LEFT) dx else dy

    /** 窗口原点位移中，cross 边需要平移的分量。 */
    fun crossDelta(dx: Float, dy: Float): Float =
        if (axis == LiquidAxis.RIGHT || axis == LiquidAxis.LEFT) dy else dx
}

fun liquidTargets(
    dotCx: Float,
    dotCy: Float,
    dotRadius: Float,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
): LiquidTargets {
    val dx = (left + right) / 2f - dotCx
    val dy = (top + bottom) / 2f - dotCy
    val axis = if (abs(dx) > abs(dy)) {
        if (dx >= 0f) LiquidAxis.RIGHT else LiquidAxis.LEFT
    } else {
        if (dy >= 0f) LiquidAxis.DOWN else LiquidAxis.UP
    }
    return when (axis) {
        LiquidAxis.DOWN -> LiquidTargets(
            axis,
            farStart = dotCy, farTarget = bottom,
            nearStart = dotCy, nearTarget = top,
            crossAStart = dotCx - dotRadius * 0.72f, crossATarget = left,
            crossBStart = dotCx + dotRadius * 0.72f, crossBTarget = right,
        )

        LiquidAxis.UP -> LiquidTargets(
            axis,
            farStart = dotCy, farTarget = top,
            nearStart = dotCy, nearTarget = bottom,
            crossAStart = dotCx - dotRadius * 0.72f, crossATarget = left,
            crossBStart = dotCx + dotRadius * 0.72f, crossBTarget = right,
        )

        LiquidAxis.RIGHT -> LiquidTargets(
            axis,
            farStart = dotCx, farTarget = right,
            nearStart = dotCx, nearTarget = left,
            crossAStart = dotCy - dotRadius * 0.72f, crossATarget = top,
            crossBStart = dotCy + dotRadius * 0.72f, crossBTarget = bottom,
        )

        LiquidAxis.LEFT -> LiquidTargets(
            axis,
            farStart = dotCx, farTarget = left,
            nearStart = dotCx, nearTarget = right,
            crossAStart = dotCy - dotRadius * 0.72f, crossATarget = top,
            crossBStart = dotCy + dotRadius * 0.72f, crossBTarget = bottom,
        )
    }
}

/**
 * 弹簧与延时编排。
 *
 * SPRING（灵动）：高速且迅捷——高刚度、轻过冲（远边阻尼 0.64，视觉上有明显“弹”），
 * 近边 70ms 就脱出黑点，内容 90ms 开始显形，展开全程约 300ms；退出同一节奏快收。
 * SOFT（轻柔）：低刚度、无过冲、晚释放，动作慢慢铺开，全程约 600ms。
 * 两档必须在手感上拉开数量级差距，否则设置里的切换没有意义。
 * OFF 走 reduce 直接落位，占位值不参与动画。
 */
data class LiquidProfile(
    val farStiffness: Float,
    val farDamping: Float,
    val widthStiffness: Float,
    val widthDamping: Float,
    val widthDelayMs: Int,
    val nearStiffness: Float,
    val nearDamping: Float,
    val nearReleaseMs: Int,
    val cornerMs: Int,
    val contentDelayMs: Int,
    val contentMs: Int,
    val exitContentMs: Int,
    val stretchMs: Int,
    val stretchStiffness: Float,
    val stretchDamping: Float,
    val exitStartDelayMs: Int,
    val exitFuseStiffness: Float,
    val exitFuseDamping: Float,
    val exitWidthStiffness: Float,
    val exitWidthDamping: Float,
    val exitFarDelayMs: Int,
    val exitFarStiffness: Float,
    val exitFarDamping: Float,
    val exitCornerMs: Int,
)

fun liquidProfileFor(motion: IslandMotion): LiquidProfile = when (motion) {
    IslandMotion.SPRING -> LiquidProfile(
        farStiffness = 1400f,
        farDamping = 0.64f,
        widthStiffness = 1000f,
        widthDamping = 0.72f,
        widthDelayMs = 20,
        // 近边几乎立刻脱出：液桥快速拉断，卡片的冲刺感和展开同步。
        nearStiffness = 650f,
        nearDamping = 0.78f,
        nearReleaseMs = 70,
        cornerMs = 150,
        contentDelayMs = 90,
        contentMs = 120,
        exitContentMs = 50,
        stretchMs = 45,
        stretchStiffness = 700f,
        stretchDamping = 0.5f,
        exitStartDelayMs = 10,
        exitFuseStiffness = 1500f,
        exitFuseDamping = 0.8f,
        exitWidthStiffness = 1200f,
        exitWidthDamping = 0.75f,
        exitFarDelayMs = 50,
        exitFarStiffness = 900f,
        exitFarDamping = 0.9f,
        exitCornerMs = 110,
    )

    IslandMotion.SOFT -> LiquidProfile(
        farStiffness = 300f,
        farDamping = 0.96f,
        widthStiffness = 240f,
        widthDamping = 0.98f,
        widthDelayMs = 50,
        nearStiffness = 100f,
        nearDamping = 0.98f,
        nearReleaseMs = 240,
        cornerMs = 260,
        contentDelayMs = 180,
        contentMs = 190,
        exitContentMs = 100,
        stretchMs = 70,
        stretchStiffness = 240f,
        stretchDamping = 0.55f,
        exitStartDelayMs = 30,
        exitFuseStiffness = 500f,
        exitFuseDamping = 0.95f,
        exitWidthStiffness = 480f,
        exitWidthDamping = 0.9f,
        exitFarDelayMs = 90,
        exitFarStiffness = 230f,
        exitFarDamping = 0.92f,
        exitCornerMs = 200,
    )

    // OFF 时由 reduce 分支直接落位，这里只是占位值，不参与动画。
    IslandMotion.OFF -> LiquidProfile(
        farStiffness = 1f, farDamping = 1f,
        widthStiffness = 1f, widthDamping = 1f, widthDelayMs = 0,
        nearStiffness = 1f, nearDamping = 1f, nearReleaseMs = 0,
        cornerMs = 1, contentDelayMs = 0, contentMs = 1, exitContentMs = 1,
        stretchMs = 1, stretchStiffness = 1f, stretchDamping = 1f,
        exitStartDelayMs = 0, exitFuseStiffness = 1f, exitFuseDamping = 1f,
        exitWidthStiffness = 1f, exitWidthDamping = 1f,
        exitFarDelayMs = 0, exitFarStiffness = 1f, exitFarDamping = 1f, exitCornerMs = 1,
    )
}

/**
 * 内容子项的错峰淡入：同一全局进度下，越靠后的子项越晚出现，
 * 且最后一个子项恰好在进度 1.0 时完全显现，不会出现“最后一项永远半透明”。
 */
internal fun staggerAlphaAt(progress: Float, index: Int, count: Int): Float {
    if (count <= 1) return progress.coerceIn(0f, 1f)
    val lead = 0.24f
    val span = 1f - lead * (count - 1)
    val t = (progress - lead * index) / span
    return t.coerceIn(0f, 1f)
}

/** 近边与黑点边缘沿主轴的间隙；负值表示仍与黑点贴合（并集连续，不需要桥）。 */
internal fun bridgeGapPx(
    axis: LiquidAxis,
    nearValue: Float,
    dotCx: Float,
    dotCy: Float,
    dotRadius: Float,
): Float = when (axis) {
    LiquidAxis.DOWN -> nearValue - (dotCy + dotRadius)
    LiquidAxis.UP -> (dotCy - dotRadius) - nearValue
    LiquidAxis.RIGHT -> nearValue - (dotCx + dotRadius)
    LiquidAxis.LEFT -> (dotCx - dotRadius) - nearValue
}

/**
 * 液桥的落位间隙：近边从黑点中心走到目标位后，与孔缘之间剩余的空隙。
 * smin 触距以它为锚：间隙走完时，颈丝恰好细到零。
 */
internal fun neckSettleGapPx(nearStart: Float, nearTarget: Float, dotRadius: Float): Float =
    abs(nearTarget - nearStart) - dotRadius

/**
 * smin 触距 k（API 33+ 液态渲染）：间隙达到 k/2 时两形颈部收成一点（断滴）。
 *
 * 断滴点必须落在**落位间隙之前**：若 k/2 恰好等于落位间隙（k=2×settle），
 * 静止时两形恰好点接触，AA 会把接触点渲染成一条永久的灰桥——真机实测翻过这个车。
 * 触距的**物理尺度锚定黑点半径**：k = 1.3×min(落位间隙, 孔半径)。落位间隙只该决定
 * 卡片滑多远，不该决定颈丝多肥——目的卡落位在孔心下方 52dp（间隙 41dp），
 * 旧式 k=1.3×settle 把触距吹到 53dp，间隙 < k/2 的整段行程里黑点与卡片融成
 * 一团远大于孔径的肥 blob（真机上「首尾圆形特别大」），收尾整团缩回圆点时
 * 就成了「眼睛状闪回圆形」。封顶后任何卡片的液桥都与监控卡同尺度；
 * 监控卡 settle(28px) < 半径(31px)，取值与旧式完全一致。
 * 依旧没有独立计时器：颈丝生死完全由间隙与这份纯几何触距推出。
 * 落位间隙 ≤ 0（卡片贴合黑点）时触距为 0，即硬并集、无液桥。
 */
internal fun liquidReachPx(settleGapPx: Float, dotRadiusPx: Float): Float =
    (settleGapPx.coerceAtMost(dotRadiusPx) * 1.3f).coerceAtLeast(0f)

/**
 * 融合期触距收缩：卡片主轴尺度塌到孔径以下时，smin 触距线性归零。
 *
 * 收起收敛后卡片只剩一条藏在孔轮廓内的细条，但它的距离场仍延伸到孔缘附近——
 * 多项式 smin 会在「点弧 ↔ 细条侧壁」这对近平行曲面间建颈，把静止黑点撑成
 * 2R+2×k/4 的横向透镜（真机实测 62px 点被撑到 75-76px，退场尾段静止 ~250ms，
 * 窗口移除瞬间露出真圆点 = 「眼睛状闪回圆形」）。触距随 primary/2R 线性收缩后，
 * 收敛态（primary→0）退化为硬并集：孔内残影对轮廓零贡献，静止必是纯正圆。
 * primary ≥ 2R 时取满值，正常液桥/断滴行为不变。
 */
internal fun fusedReachPx(reachPx: Float, cardPrimaryExtentPx: Float, dotRadiusPx: Float): Float =
    reachPx * (cardPrimaryExtentPx / (2f * dotRadiusPx)).coerceIn(0f, 1f)

/**
 * 「肩角/眼睛」兜底钳制（纯几何，展开与收起都生效）。
 *
 * 眼睛状轮廓的几何条件：卡片沿主轴已塌扁（primary 接近 2R）而 cross 向仍比黑点宽。
 * 收起编排（宽度边严格先于远边到位）在理想时间轴上不触发，但真机帧抖动会侵蚀余量；
 * 这里直接把 cross 半宽钳到 0.72R + max(0, primary − 2R)×1.5——primary 塌到 2R 时
 * 卡片横宽只有 1.44R，侧壁深居孔轮廓内部，smin 无近平行曲面可建颈；正常行程里
 * 该上限远大于卡片半宽，完全不介入（监控卡/目的卡静止态均验证无钳制）。
 * 钳制对 primary 连续，不存在跳变帧。
 */
internal fun shoulderSafeRect(
    rect: LiquidRect,
    axis: LiquidAxis,
    dotCx: Float,
    dotCy: Float,
    dotRadiusPx: Float,
): LiquidRect = when (axis) {
    LiquidAxis.DOWN, LiquidAxis.UP -> {
        val maxHalf = dotRadiusPx * 0.72f + (rect.height - 2f * dotRadiusPx).coerceAtLeast(0f) * 1.5f
        rect.copy(
            left = rect.left.coerceAtLeast(dotCx - maxHalf),
            right = rect.right.coerceAtMost(dotCx + maxHalf),
        )
    }

    LiquidAxis.RIGHT, LiquidAxis.LEFT -> {
        val maxHalf = dotRadiusPx * 0.72f + (rect.width - 2f * dotRadiusPx).coerceAtLeast(0f) * 1.5f
        rect.copy(
            top = rect.top.coerceAtLeast(dotCy - maxHalf),
            bottom = rect.bottom.coerceAtMost(dotCy + maxHalf),
        )
    }
}

/**
 * 液桥半宽（仅 API < 33 回退路径）：纯几何，随间隙从满宽（0.85 倍孔半径）连续细到零。
 * 没有独立计时器、没有脱落截断——颈丝的生死的就是近边运动本身，
 * 不可能出现在某一帧凭空消失的失同步。
 */
internal fun neckHalfWidthAt(gapPx: Float, settleGapPx: Float, dotRadius: Float): Float {
    if (gapPx <= 0f || settleGapPx <= 0f || dotRadius <= 0f) return 0f
    val t = (gapPx / settleGapPx).coerceIn(0f, 1f)
    return dotRadius * 0.85f * (1f - t).pow(1.2f)
}

/** 液桥淡入（仅 API < 33 回退路径）：间隙刚张开时桥从零透明度长出来。 */
internal fun neckAlphaAt(gapPx: Float, dotRadius: Float): Float =
    if (gapPx <= 0f || dotRadius <= 0f) 0f
    else (gapPx / (dotRadius * 0.55f)).coerceIn(0f, 1f)

/** 液桥贝塞尔控制柄长度（仅 API < 33 回退路径）：间隙越大，桥的弧度越舒展。 */
internal fun bridgeHandleAt(gapPx: Float, dotRadius: Float): Float =
    (gapPx * 0.85f + dotRadius * 0.25f).coerceAtLeast(dotRadius * 0.15f)

/**
 * 形变中的圆角：从「紧帽」长向目标圆角，形状长过黑点尺度后保留更大的「水滴头」鼓度；
 * 永远夹到 min(w,h)/2 以内，避免圆角超过半宽出现绘制异常。
 *
 * 顶帽弧必须**比孔缘弧更紧**（0.55R）：黑点与卡片列阶段融合时，两条同半径（R）的
 * 平行圆弧相距 <k，smin 必然把腰部撑到 2R+2×k/4——真机实测黑点被撑成 81px 宽的
 * 横向透镜（62px 点 + 每侧 10px 鼓包），入场头 90ms、退场最后一刻都呈现「眼睛状」。
 * 收紧后两弧相交，鼓包口袋不存在；鼓度项只在 min(w,h) 超过 2.6R 后生效，
 * 列阶段（宽≈2R）保持紧帽，展开水滴头形态不变。
 */
internal fun cornerRadiusAt(
    baseRadiusPx: Float,
    dotRadiusPx: Float,
    settle: Float,
    widthPx: Float,
    heightPx: Float,
): Float {
    val s = settle.coerceIn(0f, 1f)
    val overDot = (minOf(widthPx, heightPx) - 2.6f * dotRadiusPx).coerceAtLeast(0f)
    val bulge = (1f - s) * overDot * 0.22f
    val base = dotRadiusPx * 0.55f
    val raw = base + (baseRadiusPx - base) * s + bulge
    return raw.coerceIn(0f, minOf(widthPx, heightPx) / 2f)
}

/**
 * 面板内容度量（dp）。Compose 布局与窗口几何共用同一套常数，
 * 保证 IslandHost 算出的「黑点 + 卡片」窗口并集总能装下内容。
 */
object PanelMetrics {
    const val PAD_H = 18f
    const val PAD_V = 16f
    const val STATUS = 18f
    const val GAP_STATUS_TITLE = 8f
    const val GAP_BODY_ACTION = 12f
    const val TITLE_LINE = 26f
    const val BODY_LINE = 20f
    const val PILL = 42f
    const val GHOST = 34f
    const val PROMPT_PAD_H = 20f
    const val PROMPT_PAD_V = 18f
    const val PROMPT_INPUT = 46f
    const val PROMPT_PILL = 44f
    const val PROMPT_RECENTS = 30f
    const val PROMPT_GAP = 12f

    // 偏航卡（灵动岛式）：左侧 Y 岔路标 + 右侧两行，底部整宽胶囊。
    const val FORK = 52f
    const val GAP_ICON_TEXT = 12f
    const val LABEL_LINE = 25f
    const val SUB_LINE = 17f
    const val GAP_TITLE_SUB = 3f
    const val GAP_HEADER_ACTION = 14f

    /** 监控卡：状态行 + 大标题（默认两行）+ 底部操作行。 */
    fun monitorHeightDp(titleLines: Int = 2): Float =
        PAD_V * 2 + STATUS + GAP_STATUS_TITLE + TITLE_LINE * titleLines + GAP_BODY_ACTION + GHOST

    /** 警告卡：Y 标 + 标题/原目的两行 + 整宽胶囊。 */
    fun warningHeightDp(): Float =
        PAD_V * 2 + maxOf(FORK, LABEL_LINE + GAP_TITLE_SUB + SUB_LINE) +
            GAP_HEADER_ACTION + PILL

    /** 拦截卡：同警告卡，原目的与锁定正文同块紧凑换行，预留两行。 */
    fun interceptHeightDp(): Float =
        PAD_V * 2 + maxOf(
            FORK,
            LABEL_LINE + GAP_TITLE_SUB + SUB_LINE * 3,
        ) + GAP_HEADER_ACTION + PILL

    /** 其余卡：状态行 + 正文 + 整宽按钮。 */
    fun plainHeightDp(bodyLines: Int): Float =
        PAD_V * 2 + STATUS + 6f + BODY_LINE * bodyLines + GAP_BODY_ACTION + PILL

    /** 目的卡高度；有最近目的时多一行胶囊。 */
    fun promptHeightDp(hasRecents: Boolean): Float {
        val base = PROMPT_PAD_V * 2 + TITLE_LINE + PROMPT_GAP + PROMPT_INPUT + 14f + PROMPT_PILL
        return if (hasRecents) base + PROMPT_GAP + PROMPT_RECENTS else base
    }
}
