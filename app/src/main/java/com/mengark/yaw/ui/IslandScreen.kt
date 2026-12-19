package com.mengark.yaw.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mengark.yaw.data.IslandAnchor
import com.mengark.yaw.data.IslandMotion
import com.mengark.yaw.data.Settings
import com.mengark.yaw.i18n.LocalYawStrings
import com.mengark.yaw.overlay.CameraDot
import com.mengark.yaw.overlay.CameraDotVisual
import com.mengark.yaw.overlay.CameraPanel
import com.mengark.yaw.overlay.CapsuleMount
import com.mengark.yaw.overlay.IslandActions
import com.mengark.yaw.overlay.IslandScreenReader
import com.mengark.yaw.overlay.PanelData
import com.mengark.yaw.overlay.PanelGeometry
import com.mengark.yaw.overlay.PanelMetrics
import com.mengark.yaw.overlay.RingStyle
import com.mengark.yaw.overlay.capsuleMount
import com.mengark.yaw.overlay.dotWindowPose
import com.mengark.yaw.overlay.placePanel
import com.mengark.yaw.overlay.resolveCameraDot
import com.mengark.yaw.overlay.ringReachDp
import com.mengark.yaw.session.RingTone
import com.mengark.yaw.session.RingVisual
import com.mengark.yaw.session.Timing
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.delay

private const val DEMO_HOLD_MS = 2_200L
private const val DEMO_EXIT_MS = 900L

/**
 * 监控环校准页：页面顶部留空，就是真实屏幕的顶部——预览点用和覆盖层同一套
 * [resolveCameraDot] 几何画在真实挖孔位置，直接压住物理摄像头，方便肉眼校准对齐。
 * 演示卡按真实卡片位置（[placePanel]）循环展开/收起，忠实回放所选动效。
 * 标定页锁竖屏：只有竖屏时“屏幕顶部”才等于物理摄像头所在的一边。
 */
@Composable
fun IslandScreen(
    settings: Settings,
    onBack: () -> Unit,
    onAnchor: (IslandAnchor) -> Unit,
    onOffsetX: (Int) -> Unit,
    onOffsetY: (Int) -> Unit,
    onDotSize: (Int) -> Unit,
    onRingWidth: (Int) -> Unit,
    onRingRadius: (Int) -> Unit,
    onMotion: (IslandMotion) -> Unit,
    onHaptics: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val palette = yawPalette()
    val s = LocalYawStrings.current
    LockPortrait()

    var localX by remember { mutableIntStateOf(settings.islandOffsetXDp) }
    var localY by remember { mutableIntStateOf(settings.islandOffsetDp) }
    var localDot by remember { mutableIntStateOf(settings.islandDotSizeDp) }
    var localRingWidth by remember { mutableIntStateOf(settings.islandRingWidthDp) }
    var localRingRadius by remember { mutableIntStateOf(settings.islandRingRadiusDp) }

    LaunchedEffect(settings.islandOffsetXDp) { localX = settings.islandOffsetXDp }
    LaunchedEffect(settings.islandOffsetDp) { localY = settings.islandOffsetDp }
    LaunchedEffect(settings.islandDotSizeDp) { localDot = settings.islandDotSizeDp }
    LaunchedEffect(settings.islandRingWidthDp) { localRingWidth = settings.islandRingWidthDp }
    LaunchedEffect(settings.islandRingRadiusDp) { localRingRadius = settings.islandRingRadiusDp }

    val configuration = LocalConfiguration.current
    // 挖孔 / 状态栏读数在窗口挂载后几帧内才稳定；短轮询重读，读数变了就跟随。
    var screen by remember { mutableStateOf(IslandScreenReader.read(context)) }
    LaunchedEffect(configuration) {
        screen = IslandScreenReader.read(context)
        repeat(4) {
            withFrameNanos { }
            screen = IslandScreenReader.read(context)
        }
    }
    val dot = remember(screen, settings.islandAnchor, localX, localY, localDot) {
        resolveCameraDot(screen, settings.islandAnchor, localX, localY, localDot)
    }
    val mount = remember(screen, dot) { capsuleMount(screen, dot) }
    val ringStyle = RingStyle(localRingWidth.toFloat(), localRingRadius.toFloat())
    // 演示只在点动效选项时播放一轮（点当前档位也可以重放），不自动循环。
    // demoMotion 记录点选的那一档，不等设置回写，保证这一轮用的就是刚选的动效。
    var demoRun by remember { mutableIntStateOf(0) }
    var demoMotion by remember { mutableStateOf<IslandMotion?>(null) }
    var demoExpanded by remember { mutableStateOf(false) }
    var demoExiting by remember { mutableStateOf(false) }

    // 每改一次动效换一张卡：第一次一次警告、第二次二次警告，轮流出现。
    val demoSecond = demoRun > 0 && demoRun % 2 == 0
    val demoRing = remember(demoSecond) {
        RingVisual(if (demoSecond) RingTone.LOCKED else RingTone.WARNING)
    }
    val demoGeometry = remember(screen, dot, demoSecond) {
        placePanel(
            screen = screen,
            dot = dot,
            cardWidthDp = 336f.coerceAtMost(screen.widthDp - 24f),
            cardHeightDp = if (demoSecond) {
                PanelMetrics.interceptHeightDp()
            } else {
                PanelMetrics.warningHeightDp()
            },
        )
    }
    // 预留高度按更高的拦截卡算，轮换时下方的设置项不跟着上下跳。
    val reserveGeometry = remember(screen, dot) {
        placePanel(
            screen = screen,
            dot = dot,
            cardWidthDp = 336f.coerceAtMost(screen.widthDp - 24f),
            cardHeightDp = PanelMetrics.interceptHeightDp(),
        )
    }

    // 页面内容整体被 MainActivity 的 safeDrawingPadding 内缩过；预览按真实屏幕坐标画，
    // 需要把这层安全区偏移减掉，点才能落在物理挖孔上。
    val safe = WindowInsets.safeDrawing
    val layoutDirection = LocalLayoutDirection.current
    val safeTopPx = safe.getTop(density).toFloat()
    val safeLeftPx = safe.getLeft(density, layoutDirection).toFloat()
    val safeBottomPx = safe.getBottom(density).toFloat()
    val contentHeightPx = (screen.heightPx - safeTopPx - safeBottomPx).coerceAtLeast(1f)
    // 预览区不能吃掉系统返回手势：左右边缘的返回热区里开始的手势不开拖，
    // 否则在预览区做预测性返回会把偏移一起拖走并写回设置，导致监控环错位。
    val systemGestures = WindowInsets.systemGestures
    val gestureEdgePx = maxOf(
        with(density) { 24.dp.toPx() },
        systemGestures.getLeft(density, layoutDirection).toFloat(),
        systemGestures.getRight(density, layoutDirection).toFloat(),
    )
    val previewReserveDp = remember(reserveGeometry, safeTopPx, contentHeightPx, density) {
        val needed = (reserveGeometry.window.bottom - safeTopPx) / density.density + 16f
        val cap = (contentHeightPx / density.density * 0.62f).coerceAtLeast(140f)
        needed.coerceIn(140f, cap)
    }

    LaunchedEffect(demoRun) {
        if (demoRun == 0) return@LaunchedEffect
        // 上一轮若还在组合里，先让它离场，新一轮从黑点重新展开。
        demoExpanded = false
        demoExiting = false
        delay(60L)
        demoExpanded = true
        delay(DEMO_HOLD_MS)
        demoExiting = true
        delay(DEMO_EXIT_MS)
        demoExpanded = false
        demoExiting = false
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(palette.bg),
    ) {
        // 预览区背景：彩色极光渐变 + 高斯模糊。纯黑背景上黑点/黑卡几乎无法辨认，
        // 这里用一层真实内容般的高饱和底色，让黑点与卡的轮廓、位置一眼可读。
        PreviewBackdrop(
            heightDp = with(density) { (safeTopPx + previewReserveDp * density.density).toDp() },
            offsetYPx = -safeTopPx.roundToInt(),
        )
        Column(Modifier.fillMaxSize()) {
            // 预览区：不摆任何控件，拖动空白处整体微调位置。
            // 左右各让出返回手势热区，热区内不接收拖动手势。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(previewReserveDp.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = with(density) { gestureEdgePx.toDp() },
                            end = with(density) { gestureEdgePx.toDp() },
                        )
                        .pointerInput(Unit) {
                            detectDragGestures(
                                onDrag = { change, delta ->
                                    change.consume()
                                    localX = (localX + delta.x / density.density)
                                        .roundToInt().coerceIn(-120, 120)
                                    localY = (localY + delta.y / density.density)
                                        .roundToInt().coerceIn(-120, 120)
                                },
                                onDragEnd = {
                                    onOffsetX(localX)
                                    onOffsetY(localY)
                                },
                                onDragCancel = {
                                    onOffsetX(localX)
                                    onOffsetY(localY)
                                },
                            )
                        },
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 24.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.monitorRing, color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = s.back,
                        color = palette.muted,
                        fontSize = 13.sp,
                        modifier = Modifier.clickable(onClick = onBack).padding(8.dp),
                    )
                }
                Spacer(Modifier.height(8.dp))

                SlotRow(
                    label = s.preset,
                    options = listOf(
                        IslandAnchor.AUTO to s.islandAnchorLabel(IslandAnchor.AUTO),
                        IslandAnchor.TOP_CENTER to s.islandAnchorLabel(IslandAnchor.TOP_CENTER),
                        IslandAnchor.TOP_LEFT to s.islandAnchorLabel(IslandAnchor.TOP_LEFT),
                        IslandAnchor.TOP_RIGHT to s.islandAnchorLabel(IslandAnchor.TOP_RIGHT),
                    ),
                    current = settings.islandAnchor,
                    onSelect = onAnchor,
                )
                Spacer(Modifier.height(14.dp))

                SliderRow(s.horizontal, localX, -120..120, onPreview = { localX = it }, onFinished = { onOffsetX(localX) })
                SliderRow(s.vertical, localY, -120..120, onPreview = { localY = it }, onFinished = { onOffsetY(localY) })
                SliderRow(s.dotSize, localDot, 10..30, signed = false, onPreview = { localDot = it }, onFinished = { onDotSize(localDot) })
                SliderRow(
                    label = s.ringWidth,
                    value = localRingWidth,
                    range = 1..5,
                    signed = false,
                    onPreview = { localRingWidth = it },
                    onFinished = { onRingWidth(localRingWidth) },
                )
                SliderRow(
                    label = s.ringRadius,
                    value = localRingRadius,
                    range = 0..12,
                    signed = false,
                    onPreview = { localRingRadius = it },
                    onFinished = { onRingRadius(localRingRadius) },
                )
                Spacer(Modifier.height(10.dp))

                SlotRow(
                    label = s.motion,
                    options = IslandMotion.entries.map { it to s.islandMotionLabel(it) },
                    current = settings.islandMotion,
                    onSelect = { motion ->
                        demoMotion = motion
                        demoRun++
                        onMotion(motion)
                    },
                )
                SlotRow(
                    label = s.haptics,
                    options = listOf(true to s.on, false to s.off),
                    current = settings.islandHaptics,
                    onSelect = onHaptics,
                )

                Spacer(Modifier.height(8.dp))
                Text(
                    text = s.resetDefaults,
                    color = palette.muted,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .clickable {
                            onAnchor(IslandAnchor.AUTO)
                            onOffsetX(0)
                            onOffsetY(0)
                            onDotSize(20)
                            onRingWidth(2)
                            onRingRadius(0)
                            onMotion(IslandMotion.SPRING)
                            onHaptics(true)
                        }
                        .padding(vertical = 12.dp),
                )
                Spacer(Modifier.height(28.dp))
            }
        }

        DemoIsland(
            dot = dot,
            mount = mount,
            geometry = demoGeometry,
            ring = demoRing,
            motion = demoMotion ?: settings.islandMotion,
            ringStyle = ringStyle,
            second = demoSecond,
            expanded = demoExpanded,
            exiting = demoExiting,
            safeLeftPx = safeLeftPx,
            safeTopPx = safeTopPx,
        )
    }
}

/**
 * 真实位置演示层：呼吸环 + 演示卡都按屏幕绝对坐标减去安全区偏移摆放。
 * 面板展开时黑点层让位（真实覆盖层也是同一时机隐藏），退出一开始就亮回，
 * 与真实实现的交接完全一致。
 */
@Composable
private fun DemoIsland(
    dot: CameraDot,
    mount: CapsuleMount,
    geometry: PanelGeometry,
    ring: RingVisual,
    motion: IslandMotion,
    ringStyle: RingStyle,
    second: Boolean,
    expanded: Boolean,
    exiting: Boolean,
    safeLeftPx: Float,
    safeTopPx: Float,
) {
    val density = LocalDensity.current
    Box(Modifier.fillMaxSize()) {
        if (!expanded || exiting) {
            val pose = dotWindowPose(
                dot = dot,
                mount = mount,
                ringReach = ringReachDp(ringStyle.widthDp, ringStyle.radiusDp),
                badge = false,
            )
            CameraDotVisual(
                dot = dot,
                ring = ring,
                captureHidden = false,
                motion = motion,
                ringStyle = ringStyle,
                modifier = Modifier.offset {
                    IntOffset(
                        (dot.centerX - safeLeftPx - pose.dotXDp * density.density).roundToInt(),
                        (dot.centerY - safeTopPx - pose.dotYDp * density.density).roundToInt(),
                    )
                },
                mount = mount,
            )
        }
        if (expanded) {
            Box(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (geometry.window.left - safeLeftPx).roundToInt(),
                            (geometry.window.top - safeTopPx).roundToInt(),
                        )
                    }
                    .size(
                        with(density) { geometry.window.width.toDp() },
                        with(density) { geometry.window.height.toDp() },
                    ),
            ) {
                val demoPurpose = LocalYawStrings.current.demoPurpose
                val data = if (second) {
                    PanelData.Intercept(purpose = demoPurpose, lockMs = Timing.COOLDOWN_MS)
                } else {
                    PanelData.Warning(purpose = demoPurpose)
                }
                CameraPanel(
                    data = data,
                    dot = dot,
                    ring = ring,
                    geometry = geometry,
                    motion = motion,
                    exiting = exiting,
                    onCollapse = {},
                    onExitFinished = {},
                    actions = IslandActions(),
                )
            }
        }
    }
}

/** 标定页只在竖屏下才有“屏幕顶部 = 物理摄像头所在边”的前提；离开时恢复原方向。 */
@Composable
private fun LockPortrait() {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val activity = context.findActivity()
        val previous = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        onDispose {
            activity?.requestedOrientation =
                previous ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
}

private fun Context.findActivity(): Activity? {
    var current: Context = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}

/**
 * 预览区背景：单层「日落坡」相邻色渐变，全程不透明、不叠任何异色半透明层。
 *
 * 三条已验证的规则：
 * ① 脏的根源是跨色相/互补插值穿过灰区、深饱和暖色=棕/橄榄、半透明多层互相稀释。
 *    这里所有端点取自同一色系内相邻色（偏移 ≤20°），明度下限 0.78——
 *    没有灰区、没有棕区、没有混层；
 * ② 「渐变感」靠坡道完整展开：渐变起止点按可视区定尺寸（≈1.0w × 1.2h 对角），
 *    不再用数倍超尺寸把坡道拉成肉眼只看到一小段（旧版「近乎纯色」的根因）；
 * ③ 「流动感」靠超大覆盖平面（1.8w × 2.7h，盖满旋转四角）以 18s 周期
 *    漂移 ±0.20w 并 ±6° 摇摆——坡道颜色整体缓缓滑过，不靠闪烁。
 *
 * 色相时间轴（108s 一整圈，首尾无缝，过渡恒速 ≈5.3°/s）：
 * 亮青蓝(208°) 首屏起步并停留 12s → 30s 经品红/玫瑰到亮橙(28°) → 亮黄(50°)
 * → 经红/品红/紫缓速回亮青蓝。首屏固定亮蓝：演示环是琥珀/红色，冷色背景对比最干净，
 * 也不会像黄/橙那样与环混在一起。
 */
@Composable
private fun PreviewBackdrop(heightDp: Dp, offsetYPx: Int) {
    val clock = rememberInfiniteTransition(label = "aurora").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(108_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "auroraClock",
    )
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .offset { IntOffset(0, offsetYPx) }
            .height(heightDp)
            .blur(40.dp, BlurredEdgeTreatment.Rectangle)
            .drawBehind {
                // 时钟只在绘制阶段读取：每帧只重绘这一层，不触发重组。
                // 相位 +66s：让 0s 落在原时间轴的亮青蓝停留段，首屏从蓝开始。
                val t = (clock.value * 108f + 66f) % 108f
                val motion = t / 18f
                val tau = 2f * PI.toFloat()
                val w = size.width
                val h = size.height

                // 色相时间轴：橙停留 12s → 4s 到黄 → 黄停留 12s → 38s 缓速经红/品红/紫
                // 到青蓝 → 蓝停留 12s → 30s 经品红/玫瑰回橙。
                fun smooth(x: Float): Float {
                    val c = x.coerceIn(0f, 1f)
                    return c * c * (3f - 2f * c)
                }
                val hue = when {
                    t < 12f -> 28f
                    t < 16f -> 28f + 22f * smooth((t - 12f) / 4f)
                    t < 28f -> 50f
                    t < 66f -> 50f - 202f * smooth((t - 28f) / 38f)
                    t < 78f -> 208f
                    else -> 208f + 180f * smooth((t - 78f) / 30f)
                }
                // 色相归一化：Kotlin 的 % 保留负号，色相走红区时会落到负值，
                // Color.hsv 对负色相直接抛 IllegalArgumentException（真机闪退根因）。
                fun tone(offset: Float, saturation: Float, value: Float): Color {
                    val h = (hue + offset) % 360f
                    return Color.hsv(if (h < 0f) h + 360f else h, saturation, value)
                }

                // 坡道中心缓慢漂移；平面与坡道一起摇摆。
                val cx = w * (0.5f + 0.20f * sin(tau * motion))
                val cy = h * (0.5f + 0.10f * cos(tau * motion + 0.8f))
                val tri = 0.5f - 0.5f * cos(tau * motion)
                rotate(degrees = -6f + 12f * tri, pivot = Offset(w / 2f, h / 2f)) {
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                tone(-20f, 0.86f, 0.78f),
                                tone(-6f, 0.85f, 0.88f),
                                tone(8f, 0.74f, 0.97f),
                                tone(16f, 0.60f, 1.00f),
                            ),
                            start = Offset(cx - w * 0.50f, cy - h * 0.60f),
                            end = Offset(cx + w * 0.50f, cy + h * 0.60f),
                        ),
                        topLeft = Offset(-w * 0.40f, -h * 0.85f),
                        size = Size(w * 1.80f, h * 2.70f),
                    )
                }
            },
    )
}

@Composable
private fun SliderRow(
    label: String,
    value: Int,
    range: IntRange,
    signed: Boolean = true,
    onPreview: (Int) -> Unit,
    onFinished: () -> Unit,
) {
    val palette = yawPalette()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            color = palette.text,
            fontSize = 14.sp,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(84.dp),
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { onPreview(it.roundToInt().coerceIn(range.first, range.last)) },
            onValueChangeFinished = onFinished,
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.weight(1f).height(30.dp),
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                inactiveTrackColor = palette.sliderInactive,
            ),
        )
        Text(
            text = if (signed) formatSigned(value) else "$value",
            color = palette.muted,
            fontSize = 11.sp,
            maxLines = 1,
            textAlign = androidx.compose.ui.text.style.TextAlign.End,
            modifier = Modifier.width(42.dp),
        )
    }
}

private fun formatSigned(value: Int): String = if (value > 0) "+$value" else "$value"
