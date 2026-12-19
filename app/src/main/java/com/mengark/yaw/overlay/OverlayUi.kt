package com.mengark.yaw.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.mengark.yaw.data.IslandMotion
import com.mengark.yaw.i18n.LocalYawStrings
import com.mengark.yaw.session.Prompt
import com.mengark.yaw.session.RingTone
import com.mengark.yaw.session.RingVisual
import com.mengark.yaw.session.Timing
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 供 WindowManager 使用的生命周期三件套。 */
class OverlayLifecycleOwner : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    fun attach() {
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    fun detach() {
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        store.clear()
    }
}

object OverlayWindowFactory {

    private val overlayType: Int
        get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }

    private fun cutoutMode(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else {
            0
        }

    /** 相机黑点层：以黑点为中心的小窗，只覆盖前摄附近，不挡其他触摸。 */
    fun dotParams(dotWindow: DotWindow): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            dotWindow.widthPx,
            dotWindow.heightPx,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dotWindow.x
            y = dotWindow.y
            layoutInDisplayCutoutMode = cutoutMode()
        }

    /**
     * 卡片层：窗口 = 黑点 + 卡片的最小并集，卡片弹出时不会被窗口裁掉；
     * WATCH_OUTSIDE_TOUCH 让点卡片外任意位置都能收回。
     */
    fun panelParams(geometry: PanelGeometry): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            geometry.window.width.roundToInt().coerceAtLeast(1),
            geometry.window.height.roundToInt().coerceAtLeast(1),
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = geometry.window.left.roundToInt()
            y = geometry.window.top.roundToInt()
            layoutInDisplayCutoutMode = cutoutMode()
        }

    /**
     * 目的卡：真正铺满全屏的幕布 + 可聚焦输入。
     * 高度必须是 MATCH_PARENT，否则半透明幕布只覆盖卡片高度（旧实现的问题）。
     */
    fun promptParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
            layoutInDisplayCutoutMode = cutoutMode()
        }

    @SuppressLint("ClickableViewAccessibility")
    fun composeView(
        context: Context,
        owner: OverlayLifecycleOwner,
        content: @Composable () -> Unit,
    ): ComposeView = ComposeView(context).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeViewModelStoreOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setContent(content)
    }
}

// ---- 视觉 ----

private val TextPrimary = Color(0xFFF0F0F0)
private val TextMuted = Color(0xFF8E8E8E)
private val Blue = Color(0xFF2F6BFF)
private val Amber = Color(0xFFFFB020)
private val Danger = Color(0xFFFF453A)
private val ErrorGray = Color(0xFF8C8C8C)

private fun ringColor(tone: RingTone): Color = when (tone) {
    RingTone.MONITOR -> Blue
    RingTone.WARNING -> Amber
    RingTone.LOCKED -> Danger
    RingTone.ERROR -> ErrorGray
}

/**
 * 呼吸环样式。`widthDp` 是环的粗细，`radiusDp` 是环内缘到黑点边缘的外扩距离；
 * 两者都来自设置页，默认值保持“细环紧贴黑点”的比例。
 */
data class RingStyle(
    val widthDp: Float = 2f,
    val radiusDp: Float = 0f,
)

private const val BREATH_PERIOD_MS = 2_400L
private const val SPIN_PERIOD_MS = 1_500L

/** 0..1 的余弦呼吸：两端速度慢，亮暗变化更柔和，不像闪烁。 */
internal fun breathAt(clockMs: Long, periodMs: Long = BREATH_PERIOD_MS): Float {
    val t = (clockMs % periodMs).toFloat() / periodMs
    return 0.5f - 0.5f * cos(2f * PI.toFloat() * t)
}

/**
 * 判定中半环的旋转角。基础匀速一圈 1.5s，再叠一个整周期的轻微加减速，
 * 首尾角速度一致，所以循环处不会顿一下。
 */
internal fun judgingAngleAt(clockMs: Long, periodMs: Long = SPIN_PERIOD_MS): Float {
    val t = (clockMs % periodMs).toFloat() / periodMs
    return 360f * t + 12f * sin(2f * PI.toFloat() * t)
}

/** 冷却期重开同一应用时的亮暗脉冲；只改亮度，不改尺寸。 */
private fun pulseAt(clockMs: Long): Float = breathAt(clockMs, 760L)

/**
 * 黑点 + 呼吸环。窗口本身以黑点为中心，所以圆心永远在画布正中。
 *
 * - 黑点用纯黑圆角矩形绘制，宽挖孔自然变成胶囊；
 * - 环是单色细线，只靠亮度呼吸，不做尺寸变化、光晕或描边；
 * - 监控中为蓝色，警告琥珀、拦截红、异常灰；
 * - 判定中整环变成半环旋转，旋转速度周期性轻微加减速，循环处不顿；
 * - 环出现时从黑点里“融出”：半径先过冲再收定，呼应卡片从黑点里拉出的语言；
 * - 冷却时挂一个很短的倒计时：竖屏挂在环下；横屏摄像头贴侧边时，
 *   沿设备对称轴（穿过摄像头的长轴）横放在黑点内侧，与竖屏观感一致。
 */
@Composable
fun CameraDotVisual(
    dot: CameraDot,
    ring: RingVisual?,
    captureHidden: Boolean,
    motion: IslandMotion,
    ringStyle: RingStyle = RingStyle(),
    modifier: Modifier = Modifier,
    onTap: (() -> Unit)? = null,
    mount: CapsuleMount = CapsuleMount.BELOW,
) {
    val density = LocalDensity.current
    // 窗口几何必须与 IslandHost 的 WindowManager 参数一致：环距决定上下留白，
    // 倒计时胶囊在窗口内贴底，出现时窗口下缘随之加高。
    val pose = dotWindowPose(
        dot = dot,
        mount = mount,
        ringReach = ringReachDp(ringStyle.widthDp, ringStyle.radiusDp),
        badge = (ring?.countdownMs ?: 0L) > 0L,
    )
    val dotCx = with(density) { pose.dotXDp.dp.toPx() }
    val dotCy = with(density) { pose.dotYDp.dp.toPx() }
    val dotW = with(density) { dot.widthDp.dp.toPx() }
    val dotH = with(density) { dot.heightDp.dp.toPx() }
    val stroke = with(density) { ringStyle.widthDp.coerceIn(1f, 6f).dp.toPx() }
    val ringInset = with(density) { ringStyle.radiusDp.coerceIn(0f, 16f).dp.toPx() }

    var pressed by remember { mutableStateOf(false) }
    val pressScale by animateFloatAsState(
        targetValue = if (pressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "dotPress",
    )

    val animating = ring != null && !captureHidden && motion != IslandMotion.OFF && !ring.dimmed
    val captureFade = remember { Animatable(1f) }
    LaunchedEffect(captureHidden) {
        if (captureHidden) {
            captureFade.snapTo(0f)
        } else {
            captureFade.animateTo(1f, tween(170))
        }
    }

    // 环的“融出”：从黑点边缘长出来，先过冲再收定；OFF 时直接落位。
    val ringBirth = remember { Animatable(1f) }
    LaunchedEffect(ring != null, motion) {
        if (ring == null) return@LaunchedEffect
        if (motion == IslandMotion.OFF) {
            ringBirth.snapTo(1f)
        } else {
            ringBirth.snapTo(0f)
            ringBirth.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.6f, stiffness = 300f, visibilityThreshold = 0.001f),
            )
        }
    }

    var clockMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(animating, captureHidden) {
        clockMs = SystemClock.elapsedRealtime()
        if (!animating) return@LaunchedEffect
        while (true) {
            clockMs = SystemClock.elapsedRealtime()
            withFrameNanos { }
        }
    }

    val badge = ring?.takeIf { it.countdownMs > 0L && !captureHidden }
    val tapModifier = if (onTap != null) {
        Modifier.pointerInput(onTap) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { onTap() },
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(pose.widthDp.dp, pose.heightDp.dp)
            .then(tapModifier),
    ) {
        // 按压反馈只缩放黑点与环；倒计时胶囊是独立信息，不参与缩放。
        // 缩放原点钉在黑点上：侧挂胶囊的窗口不是方窗，黑点不在窗口正中。
        Canvas(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    transformOrigin = TransformOrigin(
                        dotCx / size.width.coerceAtLeast(1f),
                        dotCy / size.height.coerceAtLeast(1f),
                    )
                    scaleX = pressScale
                    scaleY = pressScale
                },
        ) {
            // 呼吸相位只在这个绘制块里读取，时钟更新只触发重绘，不重组整棵黑点树。
            // 黑点不一定在窗口正中：横屏侧挂胶囊时窗口向屏幕内侧加宽过。
            val cx = dotCx
            val cy = dotCy
            val base = Rect(
                cx - dotW / 2f,
                cy - dotH / 2f,
                cx + dotW / 2f,
                cy + dotH / 2f,
            )
            val baseRadius = dotH / 2f

            drawRoundRect(
                color = Color.Black,
                topLeft = base.topLeft,
                size = base.size,
                cornerRadius = CornerRadius(baseRadius, baseRadius),
            )

            if (ring == null || captureHidden) return@Canvas

            val fade = captureFade.value.coerceIn(0f, 1f)
            val birth = ringBirth.value.coerceIn(0f, 1.35f)
            val birthAlpha = birth.coerceIn(0f, 1f)
            val dim = if (ring.dimmed) 0.22f else 1f
            val color = ringColor(ring.tone)
            val minAlpha = when (ring.tone) {
                RingTone.MONITOR -> 0.28f
                RingTone.WARNING -> 0.36f
                RingTone.LOCKED -> 0.40f
                RingTone.ERROR -> 0.30f
            }
            val alpha = when {
                ring.judging -> 0.92f * dim * fade * birthAlpha
                ring.dimmed || motion == IslandMotion.OFF -> 0.82f * dim * fade * birthAlpha
                else -> {
                    var value = minAlpha + (1f - minAlpha) * breathAt(clockMs)
                    if (ring.pulsing) value = maxOf(value, 0.55f + 0.45f * pulseAt(clockMs))
                    (value * fade * birthAlpha).coerceIn(0f, 1f)
                }
            }

            // ringInset 是环内缘到黑点边缘的距离，描边以路径为中心，所以再加半个线宽。
            // 融出期 birth>1 时半径短暂过冲，随后收定；alpha 同步淡入。
            val pad = (ringInset + stroke / 2f) * birth
            val ringRect = Rect(
                base.left - pad,
                base.top - pad,
                base.right + pad,
                base.bottom + pad,
            )
            val ringCorner = CornerRadius(baseRadius + pad, baseRadius + pad)

            if (ring.judging) {
                val angle = if (motion == IslandMotion.OFF) 0f else judgingAngleAt(clockMs)
                drawRingSegment(ringRect, ringCorner, color.copy(alpha = alpha), stroke, angle)
            } else {
                drawRoundRect(
                    color = color.copy(alpha = alpha),
                    topLeft = ringRect.topLeft,
                    size = ringRect.size,
                    cornerRadius = ringCorner,
                    style = Stroke(width = stroke),
                )
            }
        }

        if (badge != null) {
            Layout(
                content = {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0xE6000000))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = formatCountdown(badge.countdownMs),
                            color = ringColor(badge.tone),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                },
                modifier = Modifier.matchParentSize(),
            ) { measurables, constraints ->
                val pill = measurables.first().measure(Constraints())
                val winW = constraints.maxWidth
                val winH = constraints.maxHeight
                val bottomGap = with(density) { 2.dp.roundToPx() }
                val edge = with(density) { 4.dp.roundToPx() }
                // 侧挂时胶囊近边让出「环外缘 + 空隙」，与竖屏环下间距一致。
                val nearGap = dotW / 2f + ringInset + stroke +
                    with(density) { CAPSULE_NEAR_GAP_DP.dp.toPx() }
                val x: Int
                val y: Int
                when (mount) {
                    CapsuleMount.BELOW -> {
                        x = (dotCx - pill.width / 2f).roundToInt()
                        y = winH - pill.height - bottomGap
                    }

                    CapsuleMount.RIGHT -> {
                        x = (dotCx + nearGap).roundToInt().coerceAtMost(winW - edge - pill.width)
                        y = (dotCy - pill.height / 2f).roundToInt()
                    }

                    CapsuleMount.LEFT -> {
                        x = (dotCx - nearGap - pill.width).roundToInt().coerceAtLeast(edge)
                        y = (dotCy - pill.height / 2f).roundToInt()
                    }
                }
                layout(winW, winH) {
                    pill.place(x, y)
                }
            }
        }
    }
}

/**
 * 沿圆角矩形路径截取半圈并描边。PathMeasure 对圆点和胶囊挖孔都成立；
 * 半环首尾用圆头，旋转时不会有生硬接缝。
 */
private fun DrawScope.drawRingSegment(
    rect: Rect,
    corner: CornerRadius,
    color: Color,
    strokePx: Float,
    startDegrees: Float,
) {
    val path = Path().apply {
        addRoundRect(RoundRect(rect.left, rect.top, rect.right, rect.bottom, corner))
    }
    val measure = PathMeasure().apply { setPath(path, false) }
    val length = measure.length
    if (length <= 0f) return
    val start = length * (((startDegrees % 360f) + 360f) % 360f) / 360f
    val half = length * 0.5f
    val end = start + half
    val segment = Path()
    if (end <= length) {
        measure.getSegment(start, end, segment, true)
    } else {
        measure.getSegment(start, length, segment, true)
        measure.getSegment(0f, end - length, segment, false)
    }
    drawPath(segment, color, style = Stroke(width = strokePx, cap = StrokeCap.Round))
}

// ---- 卡片 ----

sealed interface PanelData {
    val widthDp: Float
    val heightDp: Float

    /** 卡片圆角；偏航卡更矮更扁，用更大的圆角贴近灵动岛比例。 */
    val cornerDp: Float get() = 24f

    data class Monitor(val purpose: String, val elapsedMs: Long, val judging: Boolean) : PanelData {
        override val widthDp = 336f
        override val heightDp = PanelMetrics.monitorHeightDp()
    }

    data class Warning(val purpose: String) : PanelData {
        override val widthDp = 336f
        override val heightDp = PanelMetrics.warningHeightDp()
        override val cornerDp = 28f
    }

    data class Intercept(val purpose: String, val lockMs: Long) : PanelData {
        override val widthDp = 336f
        override val heightDp = PanelMetrics.interceptHeightDp()
        override val cornerDp = 28f
    }

    data class Error(
        val category: String,
        val canRetry: Boolean,
        val blockedEntry: Boolean = false,
    ) : PanelData {
        override val widthDp = 336f
        override val heightDp = PanelMetrics.plainHeightDp(1)
    }

    data class Budget(val text: String) : PanelData {
        override val widthDp = 336f
        override val heightDp = PanelMetrics.plainHeightDp(1)
    }
}

class IslandActions(
    val onChangePurpose: () -> Unit = {},
    val onAcknowledge: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onConfigure: () -> Unit = {},
)

/**
 * 液态形变的动画状态：far/near 是主轴两条边，crossA/crossB 是宽度两条边，
 * corner 是圆角收定进度，content 是内容错峰进度，stretch 是黑点横向绷紧。
 * 液桥没有独立状态：它的宽窄生死完全由近边位置（间隙）几何推出。
 */
private class LiquidState(
    val far: Animatable<Float, AnimationVector1D>,
    val near: Animatable<Float, AnimationVector1D>,
    val crossA: Animatable<Float, AnimationVector1D>,
    val crossB: Animatable<Float, AnimationVector1D>,
    val corner: Animatable<Float, AnimationVector1D>,
    val content: Animatable<Float, AnimationVector1D>,
    val stretch: Animatable<Float, AnimationVector1D>,
)

/**
 * 「墨滴」液态面板：黑点先绷紧，远边带过冲冲向卡片边缘，宽度舒张，
 * 近边最后带着液桥脱出黑点（水滴断落），内容错峰渐显。
 * 收回时反向：内容先撤，卡片被吸回黑点，收拢成圆。
 *
 * 形状渲染分两条路：API 33+ 用一张 AGSL SDF 的 smooth-min 平滑并集画出
 * 黑点+卡片+液桥+投影（见 [LiquidSdf]：轮廓处处切线连续，无尖角；
 * 断滴时机由几何锁定，无独立计时器）；API < 33 回退为
 * 「体育场黑点 + 圆角卡片 + 贝塞尔液桥」拼装。
 * 内容是真实的 Composable（可点击/输入），只在形状落定后渐显，二者不会错位。
 */
@Composable
private fun LiquidSurface(
    targets: LiquidTargets,
    dotCx: Float,
    dotCy: Float,
    dotRadius: Float,
    cornerDp: Float,
    origin: Offset,
    profile: LiquidProfile,
    reduce: Boolean,
    exiting: Boolean,
    onExitSettled: () -> Unit,
    modifier: Modifier = Modifier.fillMaxSize(),
    contentModifier: Modifier = Modifier,
    content: @Composable (progress: () -> Float) -> Unit,
) {
    val density = LocalDensity.current
    val cornerPx = with(density) { cornerDp.dp.toPx() }
    val cornerShape = RoundedCornerShape(cornerDp.dp)
    // API 33+：液态形状走 AGSL SDF smooth-min 并集（LiquidSdf）；低版本走回退路径。
    val liquidShader = remember { LiquidSdf.newShaderOrNull() }
    val liquidPaint = remember { android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG) }

    val state = remember {
        LiquidState(
            far = Animatable(targets.farStart),
            near = Animatable(targets.nearStart),
            crossA = Animatable(targets.crossAStart),
            crossB = Animatable(targets.crossBStart),
            corner = Animatable(0f),
            content = Animatable(0f),
            stretch = Animatable(1f),
        )
    }
    var started by remember { mutableStateOf(false) }
    val lastOrigin = remember { mutableStateOf(origin) }

    LaunchedEffect(exiting, targets, origin, reduce) {
        // 窗口原点变了（卡片类型切换/旋转）：先把动画值平移到新坐标系再重定目标，避免整体跳变。
        val prev = lastOrigin.value
        if (prev != origin) {
            val dx = origin.x - prev.x
            val dy = origin.y - prev.y
            if (started) {
                val dPrimary = targets.primaryDelta(dx, dy)
                val dCross = targets.crossDelta(dx, dy)
                state.far.snapTo(state.far.value + dPrimary)
                state.near.snapTo(state.near.value + dPrimary)
                state.crossA.snapTo(state.crossA.value + dCross)
                state.crossB.snapTo(state.crossB.value + dCross)
            }
            lastOrigin.value = origin
        }

        if (reduce) {
            state.far.snapTo(targets.farTarget)
            state.near.snapTo(targets.nearTarget)
            state.crossA.snapTo(targets.crossATarget)
            state.crossB.snapTo(targets.crossBTarget)
            state.corner.snapTo(1f)
            state.content.snapTo(if (exiting) 0f else 1f)
            state.stretch.snapTo(1f)
            if (exiting) onExitSettled()
            return@LaunchedEffect
        }

        if (exiting) {
            // 收回与展开同一套液态语言：内容先撤 → 近边先贴合黑点（融合），
            // 宽度边与融合同时启动（严格先于远边收拢）：远边抵达挖孔时形状必须已经
            // 缩到黑点宽度——若宽度与远边同时到位，塌扁段卡片仍比黑点宽，
            // 圆点两侧会挤出「肩角」（真机录屏里的眼睛状闪现）。
            // 退出节奏同样由档位决定：灵动整体快收，轻柔慢慢吸回。
            state.content.animateTo(0f, tween(profile.exitContentMs, easing = FastOutLinearInEasing))
            delay(profile.exitStartDelayMs.toLong())
            val fuse = launch {
                state.near.animateTo(
                    targets.nearStart,
                    spring(profile.exitFuseDamping, profile.exitFuseStiffness, 0.3f),
                )
            }
            val width = launch {
                state.crossA.animateTo(
                    targets.crossAStart,
                    spring(profile.exitWidthDamping, profile.exitWidthStiffness, 0.3f),
                )
            }
            launch {
                state.crossB.animateTo(
                    targets.crossBStart,
                    spring(profile.exitWidthDamping, profile.exitWidthStiffness, 0.3f),
                )
            }
            delay(profile.exitFarDelayMs.toLong())
            val jobs = buildList {
                add(fuse)
                add(width)
                add(
                    launch {
                        state.far.animateTo(
                            targets.farStart,
                            spring(profile.exitFarDamping, profile.exitFarStiffness, 0.3f),
                        )
                    },
                )
            }
            state.corner.animateTo(0f, tween(profile.exitCornerMs, easing = FastOutSlowInEasing))
            jobs.joinAll()
            onExitSettled()
            return@LaunchedEffect
        }

        if (!started) {
            started = true
            // 进入：黑点先横向绷紧（有过程，不逐帧跳变；绝不纵向收缩，保证盖住前摄）
            // → 远边冲刺 → 宽度舒张 → 近边晚一点带液桥脱出（先长满再干净断滴）
            // → 圆角长定 → 内容错峰渐显。
            state.far.snapTo(targets.farStart)
            state.near.snapTo(targets.nearStart)
            state.crossA.snapTo(targets.crossAStart)
            state.crossB.snapTo(targets.crossBStart)
            state.corner.snapTo(0f)
            state.content.snapTo(0f)
            state.stretch.snapTo(1f)
            launch {
                state.stretch.animateTo(1.16f, tween(profile.stretchMs, easing = FastOutSlowInEasing))
                state.stretch.animateTo(1f, spring(profile.stretchDamping, profile.stretchStiffness, 0.003f))
            }
            launch {
                state.far.animateTo(
                    targets.farTarget,
                    spring(profile.farDamping, profile.farStiffness, 0.3f),
                )
            }
            delay(profile.widthDelayMs.toLong())
            launch {
                state.crossA.animateTo(
                    targets.crossATarget,
                    spring(profile.widthDamping, profile.widthStiffness, 0.3f),
                )
            }
            launch {
                state.crossB.animateTo(
                    targets.crossBTarget,
                    spring(profile.widthDamping, profile.widthStiffness, 0.3f),
                )
            }
            delay((profile.nearReleaseMs - profile.widthDelayMs).coerceAtLeast(0).toLong())
            launch {
                state.near.animateTo(
                    targets.nearTarget,
                    spring(profile.nearDamping, profile.nearStiffness, 0.3f),
                )
            }
            launch {
                state.corner.animateTo(1f, tween(profile.cornerMs, easing = FastOutSlowInEasing))
            }
            delay((profile.contentDelayMs - profile.nearReleaseMs).coerceAtLeast(0).toLong())
            state.content.animateTo(1f, tween(profile.contentMs, easing = LinearOutSlowInEasing))
        } else {
            // 目标矩形变化（卡片类型切换）：整体液态重排，内容按新数据重放渐显。
            launch {
                state.far.animateTo(targets.farTarget, spring(profile.farDamping, profile.farStiffness, 0.3f))
            }
            launch {
                state.near.animateTo(targets.nearTarget, spring(profile.nearDamping, profile.nearStiffness, 0.3f))
            }
            launch {
                state.crossA.animateTo(targets.crossATarget, spring(profile.widthDamping, profile.widthStiffness, 0.3f))
            }
            launch {
                state.crossB.animateTo(targets.crossBTarget, spring(profile.widthDamping, profile.widthStiffness, 0.3f))
            }
            state.content.snapTo(0f)
            delay(60L)
            state.content.animateTo(1f, tween(profile.contentMs, easing = LinearOutSlowInEasing))
        }
    }

    Box(modifier = modifier) {
        Canvas(Modifier.matchParentSize()) {
            val raw = targets.rect(state.far.value, state.near.value, state.crossA.value, state.crossB.value)
            // 肩角兜底：塌扁段卡片横宽钳到黑点尺度，眼睛状轮廓在渲染层不可能成立。
            val rect = shoulderSafeRect(raw, targets.axis, dotCx, dotCy, dotRadius)
            val w = rect.width
            val h = rect.height
            // 弹簧过冲可能让矩形瞬间退化（h<0 量级 ~0.1px）：退化帧不取圆角，SDF 侧 hs 已夹取。
            val rad = if (w > 1f && h > 1f) cornerRadiusAt(cornerPx, dotRadius, state.corner.value, w, h) else 0f
            val stretch = state.stretch.value

            // API 33+：黑点 + 卡片 + 液桥 = 一张 AGSL SDF 的 smooth-min 平滑并集。
            // 液桥不是拼装件：两形靠近时自然鼓出、间隙拉开时自然收细，
            // 间隙到达触距一半时颈部收成一点、恰好断滴；触距锚定孔半径封顶，
            // 卡片落位再远液桥也是黑点尺度（目的卡 41dp 间隙曾把桥吹成肥团）；
            // 卡片塌进孔内时触距随主轴尺度归零（fusedReachPx），收敛残影不撑大静止圆点。
            // 纯平面：无投影、无光晕、无描边。
            val shader = liquidShader
            if (shader != null) {
                val primaryExtent = when (targets.axis) {
                    LiquidAxis.DOWN, LiquidAxis.UP -> rect.height
                    LiquidAxis.RIGHT, LiquidAxis.LEFT -> rect.width
                }
                val fusedReach = fusedReachPx(
                    reachPx = liquidReachPx(
                        neckSettleGapPx(targets.nearStart, targets.nearTarget, dotRadius),
                        dotRadius,
                    ),
                    cardPrimaryExtentPx = primaryExtent,
                    dotRadiusPx = dotRadius,
                )
                drawIntoCanvas { canvas ->
                    LiquidSdf.draw(
                        shader = shader,
                        canvas = canvas.nativeCanvas,
                        paint = liquidPaint,
                        width = size.width,
                        height = size.height,
                        dotCx = dotCx,
                        dotCy = dotCy,
                        dotRadius = dotRadius,
                        stretch = stretch,
                        card = rect,
                        cardRadius = rad,
                        reachPx = fusedReach,
                    )
                }
            } else {
                // 回退路径（API < 33）：体育场黑点 + 圆角卡片 + 贝塞尔液桥三件拼装。
                val path = Path()
                if (w > 1f && h > 1f) {
                    path.addRoundRect(
                        RoundRect(rect.left, rect.top, rect.right, rect.bottom, CornerRadius(rad, rad)),
                    )
                }

                // 黑点本体：横向绷紧，纵向永不收缩，保证挖孔始终被盖住。
                val dw = dotRadius * 2f * stretch
                val dh = dotRadius * 2f
                path.addRoundRect(
                    RoundRect(
                        dotCx - dw / 2f,
                        dotCy - dh / 2f,
                        dotCx + dw / 2f,
                        dotCy + dh / 2f,
                        CornerRadius(min(dw, dh) / 2f, min(dw, dh) / 2f),
                    ),
                )
                drawPath(path, Color.Black)

                // 液桥单独一层：完全由近边位置（间隙）几何推出——随间隙拉长自然变细，
                // 近边落位时恰好细到零；没有独立计时器，不存在失同步的消失帧。
                // alpha 只负责出现时的间隙淡入。
                if (targets.nearTravel > dotRadius) {
                    val gap = bridgeGapPx(targets.axis, state.near.value, dotCx, dotCy, dotRadius)
                    // 与 AGSL 触距同一条封顶规则：液桥物理尺度锚定黑点，不随落位间隙变肥。
                    val settle = neckSettleGapPx(targets.nearStart, targets.nearTarget, dotRadius)
                        .coerceAtMost(dotRadius)
                    val hw = neckHalfWidthAt(gap, settle, dotRadius)
                    val bridgeAlpha = neckAlphaAt(gap, dotRadius)
                    if (hw > 0.4f && bridgeAlpha > 0.01f) {
                        val bridgePath = Path().apply {
                            addLiquidBridge(
                                path = this,
                                axis = targets.axis,
                                cx = dotCx,
                                cy = dotCy,
                                r = dotRadius,
                                edge = state.near.value,
                                hw = hw,
                                handle = bridgeHandleAt(gap, dotRadius),
                            )
                        }
                        drawPath(bridgePath, Color.Black.copy(alpha = bridgeAlpha))
                    }
                }
            }
        }

        // 内容摆放在最终矩形上，只在形状基本落定后渐显，与画布形状不会错位。
        val finalRect = targets.rect(targets.farTarget, targets.nearTarget, targets.crossATarget, targets.crossBTarget)
        Box(
            modifier = Modifier
                .offset { IntOffset(finalRect.left.roundToInt(), finalRect.top.roundToInt()) }
                .size(
                    with(density) { finalRect.width.toDp() },
                    with(density) { finalRect.height.toDp() },
                )
                .then(contentModifier)
                .clip(cornerShape),
        ) {
            content { state.content.value }
        }
    }
}

/**
 * 「圆 → 直边」的液桥：两个附着点在黑点圆 45° 方向上，两个落点在近边上，
 * 控制柄沿脱出方向伸出，形成先鼓后收的贝塞尔颈部；与黑点、卡片同色同层填充。
 */
private fun addLiquidBridge(
    path: Path,
    axis: LiquidAxis,
    cx: Float,
    cy: Float,
    r: Float,
    edge: Float,
    hw: Float,
    handle: Float,
) {
    val k = 0.7071f
    when (axis) {
        LiquidAxis.DOWN -> {
            val ax = r * k
            val ay = cy + r * k
            path.moveTo(cx - ax, ay)
            path.cubicTo(cx - ax, ay + handle, cx - hw, edge - handle, cx - hw, edge)
            path.lineTo(cx + hw, edge)
            path.cubicTo(cx + hw, edge - handle, cx + ax, ay + handle, cx + ax, ay)
            path.close()
        }

        LiquidAxis.UP -> {
            val ax = r * k
            val ay = cy - r * k
            path.moveTo(cx - ax, ay)
            path.cubicTo(cx - ax, ay - handle, cx - hw, edge + handle, cx - hw, edge)
            path.lineTo(cx + hw, edge)
            path.cubicTo(cx + hw, edge + handle, cx + ax, ay - handle, cx + ax, ay)
            path.close()
        }

        LiquidAxis.RIGHT -> {
            val ax = cx + r * k
            val ay = r * k
            path.moveTo(ax, cy - ay)
            path.cubicTo(ax + handle, cy - ay, edge - handle, cy - hw, edge, cy - hw)
            path.lineTo(edge, cy + hw)
            path.cubicTo(edge - handle, cy + hw, ax + handle, cy + ay, ax, cy + ay)
            path.close()
        }

        LiquidAxis.LEFT -> {
            val ax = cx - r * k
            val ay = r * k
            path.moveTo(ax, cy - ay)
            path.cubicTo(ax - handle, cy - ay, edge + handle, cy - hw, edge, cy - hw)
            path.lineTo(edge, cy + hw)
            path.cubicTo(edge + handle, cy + hw, ax - handle, cy + ay, ax, cy + ay)
            path.close()
        }
    }
}

/** 内容子项的错峰修饰：同一个全局进度，按序号错开淡入并上浮。 */
private fun Modifier.stagger(progress: () -> Float, index: Int, count: Int): Modifier = graphicsLayer {
    val a = staggerAlphaAt(progress(), index, count)
    alpha = a
    translationY = (1f - a) * 7.dp.toPx()
}

/**
 * 卡片层：整窗可点收回，液态画布负责黑点 + 卡片 + 液桥，内容在落定后错峰渐显。
 * 卡片上滑也能收回。
 */
@Composable
fun CameraPanel(
    data: PanelData,
    dot: CameraDot,
    ring: RingVisual?,
    geometry: PanelGeometry,
    motion: IslandMotion,
    exiting: Boolean,
    onCollapse: () -> Unit,
    onExitFinished: () -> Unit,
    actions: IslandActions,
) {
    val density = LocalDensity.current
    val profile = liquidProfileFor(motion)
    val reduce = motion == IslandMotion.OFF
    val dotRadius = with(density) { dot.widthDp.dp.toPx() } / 2f

    val targets = liquidTargets(
        dotCx = geometry.dotInWindowX,
        dotCy = geometry.dotInWindowY,
        dotRadius = dotRadius,
        left = geometry.cardInWindowX,
        top = geometry.cardInWindowY,
        right = geometry.cardInWindowX + geometry.card.width,
        bottom = geometry.cardInWindowY + geometry.card.height,
    )

    var dragY by remember { mutableFloatStateOf(0f) }
    val contentModifier = Modifier
        .clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {},
        )
        .pointerInput(onCollapse) {
            detectVerticalDragGestures(
                onVerticalDrag = { _, dy -> dragY += dy },
                onDragEnd = {
                    if (dragY < -with(density) { 22.dp.toPx() }) onCollapse()
                    dragY = 0f
                },
                onDragCancel = { dragY = 0f },
            )
        }

    Box(Modifier.fillMaxSize()) {
        // 整窗可点：回收到黑点/环，不挡住卡片内部交互。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(onCollapse) { detectTapGestures { onCollapse() } },
        )

        LiquidSurface(
            targets = targets,
            dotCx = geometry.dotInWindowX,
            dotCy = geometry.dotInWindowY,
            dotRadius = dotRadius,
            cornerDp = data.cornerDp,
            origin = Offset(geometry.window.left, geometry.window.top),
            profile = profile,
            reduce = reduce,
            exiting = exiting,
            onExitSettled = onExitFinished,
            contentModifier = contentModifier,
        ) { progress ->
            PanelBody(data = data, ring = ring, actions = actions, progress = progress)
        }
    }
}

@Composable
private fun PanelBody(data: PanelData, ring: RingVisual?, actions: IslandActions, progress: () -> Float) {
    val s = LocalYawStrings.current
    val padH = PanelMetrics.PAD_H.dp
    val padV = PanelMetrics.PAD_V.dp
    when (data) {
        is PanelData.Monitor -> {
            val accent = if (ring?.tone == RingTone.WARNING) Amber else Blue
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = padH, vertical = padV),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .stagger(progress, 0, 3),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(accent)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (data.judging) s.judgingStatus else s.monitorStatus,
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (data.judging) {
                        Spacer(Modifier.width(6.dp))
                        JudgeSpinner(accent)
                    }
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = formatElapsed(data.elapsedMs),
                        color = TextMuted,
                        fontSize = 13.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Spacer(Modifier.height(PanelMetrics.GAP_STATUS_TITLE.dp))
                Text(
                    text = data.purpose,
                    modifier = Modifier
                        .fillMaxWidth()
                        .stagger(progress, 1, 3),
                    color = TextPrimary,
                    fontSize = 19.sp,
                    lineHeight = PanelMetrics.TITLE_LINE.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .stagger(progress, 2, 3),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextAction(label = s.changePurpose, onClick = actions.onChangePurpose)
                }
            }
        }

        is PanelData.Warning -> {
            YawNoticeBody(
                accent = Amber,
                purpose = data.purpose,
                body = null,
                actionLabel = s.acknowledge,
                progress = progress,
                onAction = actions.onAcknowledge,
            )
        }

        is PanelData.Intercept -> {
            YawNoticeBody(
                accent = Danger,
                purpose = data.purpose,
                body = s.interceptBody(formatCountdown(data.lockMs)),
                actionLabel = s.acknowledge,
                progress = progress,
                onAction = actions.onAcknowledge,
            )
        }

        is PanelData.Error -> {
            val accent = if (data.canRetry) Amber else ErrorGray
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = padH, vertical = padV),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .stagger(progress, 0, 3),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StatusDot(accent)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = s.errorTitle(data.category),
                        color = accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = if (data.blockedEntry) s.unavailable else s.notCounted,
                        color = TextMuted,
                        fontSize = 11.sp,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = s.errorAdvice(data.category),
                    modifier = Modifier
                        .fillMaxWidth()
                        .stagger(progress, 1, 3),
                    color = TextPrimary,
                    fontSize = 14.sp,
                    lineHeight = PanelMetrics.BODY_LINE.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .stagger(progress, 2, 3),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (data.canRetry) {
                        AccentPill(
                            label = s.retry,
                            accent = accent,
                            onClick = actions.onRetry,
                            modifier = Modifier.weight(1.5f),
                        )
                        AccentPill(
                            label = s.settings,
                            accent = ErrorGray,
                            onClick = actions.onConfigure,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        AccentPill(
                            label = s.settings,
                            accent = ErrorGray,
                            onClick = actions.onConfigure,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        is PanelData.Budget -> {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = padH, vertical = padV),
            ) {
                StatusHeader(progress = progress, index = 0, accent = ErrorGray, label = s.budgetStopped)
                Spacer(Modifier.height(6.dp))
                Text(
                    text = data.text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .stagger(progress, 1, 3),
                    color = TextPrimary,
                    fontSize = 14.sp,
                    lineHeight = PanelMetrics.BODY_LINE.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.weight(1f))
                AccentPill(
                    label = s.settings,
                    accent = ErrorGray,
                    onClick = actions.onConfigure,
                    modifier = Modifier
                        .fillMaxWidth()
                        .stagger(progress, 2, 3),
                )
            }
        }
    }
}

/**
 * 偏航卡：灵动岛式「左图形 + 右文字列」。字形只给走错的一笔上色——
 * 警告琥珀、连续第二次红；标题与原目的保持白色，靠字重分层。
 */
@Composable
private fun YawNoticeBody(
    accent: Color,
    purpose: String,
    body: String?,
    actionLabel: String,
    progress: () -> Float,
    onAction: () -> Unit,
) {
    val s = LocalYawStrings.current
    Column(
        Modifier
            .fillMaxSize()
            .padding(horizontal = PanelMetrics.PAD_H.dp, vertical = PanelMetrics.PAD_V.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForkGlyph(
                accent = accent,
                modifier = Modifier
                    .size(PanelMetrics.FORK.dp)
                    .stagger(progress, 0, 4),
            )
            Spacer(Modifier.width(PanelMetrics.GAP_ICON_TEXT.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = s.warningTitle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .stagger(progress, 1, 4),
                    color = TextPrimary,
                    fontSize = 19.sp,
                    lineHeight = PanelMetrics.LABEL_LINE.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    text = s.originalPurpose(purpose),
                    modifier = Modifier
                        .fillMaxWidth()
                        .stagger(progress, 2, 4),
                    color = TextPrimary,
                    fontSize = 13.sp,
                    lineHeight = PanelMetrics.SUB_LINE.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (body != null) {
                    Text(
                        text = body,
                        modifier = Modifier
                            .fillMaxWidth()
                            .stagger(progress, 2, 4),
                        color = TextPrimary,
                        fontSize = 13.sp,
                        lineHeight = PanelMetrics.SUB_LINE.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(PanelMetrics.GAP_HEADER_ACTION.dp))
        AccentPill(
            label = actionLabel,
            accent = accent,
            onClick = onAction,
            modifier = Modifier
                .fillMaxWidth()
                .stagger(progress, 3, 4),
        )
    }
}

/**
 * Y 岔路标：主干向上后向右岔出、带箭头——这一笔是「走错的路」，着色；
 * 直行短箭头悬在上方、与岔口留出断口，保持白色。断口即「没走对」的含义。
 */
@Composable
private fun ForkGlyph(accent: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val s = size.minDimension / 56f
        val stroke = Stroke(
            width = 5.2f * s,
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )

        // 直行箭头：与岔口断开的白色一小段。
        val straight = Path().apply {
            moveTo(20f * s, 21f * s)
            lineTo(20f * s, 10f * s)
            moveTo(13.5f * s, 16f * s)
            lineTo(20f * s, 9.5f * s)
            lineTo(26.5f * s, 16f * s)
        }
        drawPath(straight, color = TextPrimary, style = stroke)

        // 走错的一笔：根部向上、在岔点弯向右侧，收一个箭头。
        val wrong = Path().apply {
            moveTo(20f * s, 48f * s)
            lineTo(20f * s, 38f * s)
            cubicTo(20f * s, 30.5f * s, 24f * s, 27f * s, 30f * s, 27f * s)
            lineTo(34f * s, 27f * s)
            moveTo(30.5f * s, 21.5f * s)
            lineTo(36.5f * s, 27f * s)
            lineTo(30.5f * s, 32.5f * s)
        }
        drawPath(wrong, color = accent, style = stroke)
    }
}

@Composable
private fun StatusDot(color: Color) {
    Box(
        modifier = Modifier
            .size(7.dp)
            .clip(CircleShape)
            .background(color),
    )
}

@Composable
private fun StatusHeader(progress: () -> Float, index: Int, accent: Color, label: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .stagger(progress, index, 3),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(accent)
        Spacer(Modifier.width(6.dp))
        Text(
            text = label,
            color = accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 判定中的小转环：与黑点半环同一套旋转函数，语言一致。 */
@Composable
private fun JudgeSpinner(color: Color) {
    var clockMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) {
        while (true) {
            clockMs = SystemClock.elapsedRealtime()
            withFrameNanos { }
        }
    }
    Canvas(Modifier.size(12.dp)) {
        val inset = 1.dp.toPx()
        val arcSize = size.width - inset * 2f
        drawArc(
            color = color,
            startAngle = judgingAngleAt(clockMs),
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = Size(arcSize, arcSize),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun PillButton(
    label: String,
    background: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    heightDp: Float = PanelMetrics.PILL,
) {
    Box(
        modifier = modifier
            .height(heightDp.dp)
            .clip(RoundedCornerShape(percent = 50))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = content,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** 纯文字操作：无底色、无胶囊，只保留点击热区，视觉重量低于主操作。 */
@Composable
private fun TextAction(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            color = Color(0xFFB4B4B4),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun AccentPill(
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) = PillButton(
    label = label,
    background = accent.copy(alpha = 0.16f),
    content = accent,
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
)

// ---- 目的卡 ----

private const val FOCUS_DELAY_MS = 380L

/**
 * 目的卡：全屏幕布（轻、晚于卡片出现）+ 从黑点里拉出的液态卡片，
 * 提交后沿原路被吸回黑点。
 */
@Composable
fun PromptOverlay(
    prompt: Prompt,
    recents: List<String>,
    geometry: PromptGeometry,
    dot: CameraDot,
    motion: IslandMotion,
    exiting: Boolean,
    onExitFinished: () -> Unit,
    onStart: (String) -> Unit,
    onLeave: () -> Unit,
    onConfigure: () -> Unit,
    onRecentClick: (String) -> Unit,
) {
    val density = LocalDensity.current
    val profile = liquidProfileFor(motion)
    val reduce = motion == IslandMotion.OFF
    val scrim = remember { Animatable(if (reduce) 1f else 0f) }
    var text by remember(prompt.app) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val hasRecents = recents.isNotEmpty()
    val groups = if (hasRecents) 4 else 3

    val dotRadius = with(density) { dot.widthDp.dp.toPx() } / 2f
    val targets = liquidTargets(
        dotCx = geometry.dotX,
        dotCy = geometry.dotY,
        dotRadius = dotRadius,
        left = geometry.card.left,
        top = geometry.card.top,
        right = geometry.card.right,
        bottom = geometry.card.bottom,
    )

    LaunchedEffect(exiting) {
        if (reduce) {
            scrim.snapTo(if (exiting) 0f else 1f)
            return@LaunchedEffect
        }
        if (exiting) {
            scrim.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
        } else {
            delay(50L)
            scrim.animateTo(1f, tween(280, easing = FastOutSlowInEasing))
        }
    }

    LaunchedEffect(prompt.app) {
        kotlinx.coroutines.delay(FOCUS_DELAY_MS)
        runCatching { focus.requestFocus() }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.5f * scrim.value.coerceIn(0f, 1f)))
                .pointerInput(Unit) { detectTapGestures { } },
        )

        LiquidSurface(
            targets = targets,
            dotCx = geometry.dotX,
            dotCy = geometry.dotY,
            dotRadius = dotRadius,
            cornerDp = 26f,
            origin = Offset.Zero,
            profile = profile,
            reduce = reduce,
            exiting = exiting,
            onExitSettled = onExitFinished,
        ) { progress ->
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = PanelMetrics.PROMPT_PAD_H.dp,
                        vertical = PanelMetrics.PROMPT_PAD_V.dp,
                    ),
            ) {
                Text(
                    text = LocalYawStrings.current.promptTitle,
                    modifier = Modifier.stagger(progress, 0, groups),
                    color = TextPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (hasRecents) {
                    Spacer(Modifier.height(PanelMetrics.PROMPT_GAP.dp))
                    Row(
                        Modifier.stagger(progress, 1, groups),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        recents.take(3).forEach { recent ->
                            val label = if (recent.length > 10) recent.take(10) + "…" else recent
                            RecentChip(label = label) {
                                text = recent
                                onRecentClick(recent)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(PanelMetrics.PROMPT_GAP.dp))
                BasicTextField(
                    value = text,
                    onValueChange = { if (it.length <= Timing.PURPOSE_MAX_LEN) text = it },
                    singleLine = true,
                    textStyle = TextStyle(color = TextPrimary, fontSize = 15.sp),
                    cursorBrush = SolidColor(TextPrimary),
                    modifier = Modifier
                        .fillMaxWidth()
                        .stagger(progress, if (hasRecents) 2 else 1, groups)
                        .focusRequester(focus),
                    decorationBox = { inner ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF171717), RoundedCornerShape(14.dp))
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        ) { inner() }
                    },
                )
                Spacer(Modifier.weight(1f))
                Column(Modifier.stagger(progress, groups - 1, groups)) {
                    if (!prompt.modelConfigured) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(LocalYawStrings.current.modelNotConfigured, color = Color(0xFFB08040), fontSize = 12.sp)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = LocalYawStrings.current.configure,
                                color = Color(0xFF9A9A9A),
                                fontSize = 12.sp,
                                modifier = Modifier.clickable(onClick = onConfigure),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val ready = text.isNotBlank() && prompt.modelConfigured
                        PillButton(
                            label = LocalYawStrings.current.startAction,
                            background = if (ready) Color(0xFFF0F0F0) else Color(0xFF242424),
                            content = if (ready) Color(0xFF0A0A0A) else Color(0xFF6A6A6A),
                            onClick = { onStart(text) },
                            modifier = Modifier.weight(1f),
                            enabled = ready,
                            heightDp = PanelMetrics.PROMPT_PILL,
                        )
                        // 取消就是一段文字，不做胶囊底；横向留足可点宽度。
                        Box(
                            modifier = Modifier
                                .clickable(onClick = onLeave)
                                .padding(horizontal = 18.dp, vertical = 13.dp),
                        ) {
                            Text(
                                text = LocalYawStrings.current.leaveAction,
                                color = Color(0xFFB4B4B4),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecentChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(Color(0xFF1E1E1E))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, color = Color(0xFFCFCFCF), fontSize = 12.sp, maxLines = 1)
    }
}

private fun formatCountdown(ms: Long): String {
    val total = ((ms.coerceAtLeast(0L)) / 1000).toInt()
    return "%02d:%02d".format(total / 60, total % 60)
}

private fun formatElapsed(ms: Long): String {
    val total = (ms.coerceAtLeast(0L) / 1000).toInt()
    return if (total >= 3600) {
        "%d:%02d:%02d".format(total / 3600, (total % 3600) / 60, total % 60)
    } else {
        "%02d:%02d".format(total / 60, total % 60)
    }
}
