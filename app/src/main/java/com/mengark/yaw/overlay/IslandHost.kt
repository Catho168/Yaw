package com.mengark.yaw.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.mengark.yaw.data.IslandMotion
import com.mengark.yaw.data.Settings
import com.mengark.yaw.i18n.LocalYawStrings
import com.mengark.yaw.i18n.YawStrings
import com.mengark.yaw.i18n.yawStrings
import com.mengark.yaw.session.ERROR_NOT_CONFIGURED
import com.mengark.yaw.session.Notice
import com.mengark.yaw.session.Prompt
import com.mengark.yaw.session.RingTone
import com.mengark.yaw.session.RingVisual
import com.mengark.yaw.session.Runtime
import com.mengark.yaw.session.SessionEngine
import com.mengark.yaw.session.isCardVisible
import com.mengark.yaw.session.ringVisual
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 把引擎状态渲染成“前摄黑点 + 呼吸环 + 从黑点跃出的卡片”。
 *
 * 窗口策略（借鉴 Expressive Cutout / LiveIslandAndroid）：
 * - 黑点层是一个以相机为中心的固定小窗，常驻但空闲时 alpha=0 + 不可触摸，
 *   会话开始时不需要临时 addView，避免首帧慢和闪烁；
 * - 卡片层的窗口是“黑点 + 卡片”的最小并集，卡片在 Compose 里从黑点缩放弹出，
 *   不逐帧 resize 窗口；用户自行展开的监控卡点窗外任意位置收回，
 *   自动弹出的偏航信息卡不受点窗外影响，只由“知道了”收回；
 * - 目的卡层是真正的全屏窗口（高度 MATCH_PARENT），幕布铺满全屏；
 * - 截图时不再移除/重建窗口：只把呼吸环藏起来，黑点保留（正好盖住前摄），
 *   截完立即恢复，然后再发网络请求。
 */
class IslandHost(
    private val context: Context,
    private val engine: SessionEngine,
    private val recents: (String) -> List<String>,
    private val settings: StateFlow<Settings>,
    private val onConfigure: () -> Unit,
) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val haptics = Haptics(context) { currentSettings.islandHaptics }

    private var engineJob: Job? = null
    private var ticker: Job? = null
    private var settingsJob: Job? = null

    private var currentSettings: Settings = settings.value
    private var overlayStrings: YawStrings by mutableStateOf(yawStrings(currentSettings.language))
    private var screen: ScreenFrame = IslandScreenReader.read(context)
    private var dotValue by mutableStateOf(resolveDot())
    private var dotMount by mutableStateOf(capsuleMount(screen, dotValue))
    private var motionValue by mutableStateOf(effectiveMotion(currentSettings))
    private var ringStyleValue by mutableStateOf(ringStyleFor(currentSettings))
    private var captureHidden by mutableStateOf(false)

    // 黑点层
    private var dotView: View? = null
    private var dotOwner: OverlayLifecycleOwner? = null
    private var dotParams: WindowManager.LayoutParams? = null
    private var dotRing by mutableStateOf<RingVisual?>(null)
    private var dotWindowVisible = false

    // 卡片层
    private var panelView: View? = null
    private var panelOwner: OverlayLifecycleOwner? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var panelData by mutableStateOf<PanelData?>(null)
    private var panelRing by mutableStateOf<RingVisual?>(null)
    private var panelGeometry by mutableStateOf<PanelGeometry?>(null)
    private var panelExiting by mutableStateOf(false)

    // 目的卡层
    private var promptView: View? = null
    private var promptOwner: OverlayLifecycleOwner? = null
    private var promptState by mutableStateOf<Prompt?>(null)
    private var promptRecents by mutableStateOf<List<String>>(emptyList())
    private var promptGeometry by mutableStateOf<PromptGeometry?>(null)
    private var promptExiting by mutableStateOf(false)

    private var lastTone: RingTone? = null
    private var lastErrorShownAt = Long.MIN_VALUE
    private var lastPromptApp: String? = null
    private var lastCooldownPulse = 0L
    private var firstRender = true
    private var stopped = false

    fun start() {
        handler.post {
            stopped = false
            firstRender = true
            lastTone = null
            lastErrorShownAt = Long.MIN_VALUE
            lastPromptApp = null
            lastCooldownPulse = 0L
            screen = IslandScreenReader.read(context)
            overlayStrings = yawStrings(currentSettings.language)
            dotValue = resolveDot()
            dotMount = capsuleMount(screen, dotValue)
            motionValue = effectiveMotion(currentSettings)
            ringStyleValue = ringStyleFor(currentSettings)

            ensureDotWindow()
            warmUp()

            engineJob?.cancel()
            engineJob = scope.launch {
                engine.runtime.collect { runtime ->
                    runCatching { render(runtime) }
                        .onFailure { Log.w(TAG, "render failed", it) }
                }
            }
            ticker?.cancel()
            ticker = scope.launch {
                while (true) {
                    kotlinx.coroutines.delay(TICK_MS)
                    runCatching { render(engine.runtime.value) }
                }
            }
            settingsJob?.cancel()
            settingsJob = scope.launch {
                settings.collect { value ->
                    runCatching { onSettingsChanged(value) }
                        .onFailure { Log.w(TAG, "settings failed", it) }
                }
            }
        }
    }

    fun stop() {
        handler.post {
            stopped = true
            engineJob?.cancel()
            engineJob = null
            ticker?.cancel()
            ticker = null
            settingsJob?.cancel()
            settingsJob = null
            handler.removeCallbacks(geometryTick)
            captureHidden = false
            dotRing = null
            removePanelNow()
            removePromptNow()
            removeDotWindow()
        }
    }

    /** 旋转/折叠/分屏后重算挖孔与锚点；服务层同时会通过 DisplayListener 触发。 */
    fun onGeometryMaybeChanged() {
        handler.post {
            if (stopped) return@post
            handler.removeCallbacks(geometryTick)
            handler.postDelayed(geometryTick, ROTATE_SETTLE_MS)
        }
    }

    private val geometryTick = object : Runnable {
        override fun run() {
            if (stopped) return
            if (captureHidden) {
                handler.postDelayed(this, ROTATE_SETTLE_MS)
                return
            }
            applyGeometry(fade = true)
            runCatching { render(engine.runtime.value) }
                .onFailure { Log.w(TAG, "rerender failed", it) }
        }
    }

    // ---- 截图 ----

    /**
     * 进入截图态：隐藏呼吸环/倒计时/扫光，但保留黑点（黑点与前置摄像头重合，不泄露任何 UI 内容），
     * 等两帧画面稳定后回调。调用方必须在 takeScreenshot 返回后立即调用 [endCapture]，
     * 绝不能等网络请求结束——旧实现就是这样让胶囊消失好几秒的。
     */
    fun beginCapture(onReady: () -> Unit) {
        handler.post {
            if (stopped) {
                onReady()
                return@post
            }
            captureHidden = true
            // 截图只会在没有卡片/目的卡时发生；兜底清掉残留窗口。
            removePanelNow()
            removePromptNow()
            // 保留黑点本体（与挖孔重合，不泄露任何 UI 内容），环随 captureFade 隐藏。
            setDotVisible(true)
            val view = dotView
            if (view == null) {
                handler.post { onReady() }
            } else {
                view.postOnAnimation {
                    view.postOnAnimation { onReady() }
                }
            }
        }
    }

    fun endCapture() {
        handler.post {
            if (!captureHidden) return@post
            captureHidden = false
            runCatching { render(engine.runtime.value) }
                .onFailure { Log.w(TAG, "restore failed", it) }
        }
    }

    // ---- 渲染 ----

    private fun render(runtime: Runtime) {
        if (stopped || captureHidden) return
        val now = SystemClock.elapsedRealtime()

        if (runtime.prompt != null) {
            removePanelNow()
            showPrompt(runtime.prompt)
            // 目的卡窗口首帧合成有延迟（真机实测 ~85ms）：黑点窗口保持点亮且画黑点
            // 本体（dotRing 清空，只剩点），目的卡液面首帧即同位覆盖——零间隙，
            // 不会闪一段空白（旧实现先淡出黑点，真机录到 ~85ms 的无点空窗）。
            dotRing = null
            setDotVisible(true)
            announcePrompt(runtime.prompt)
            return
        }
        if (promptView != null) {
            if (!promptExiting) promptExiting = true
            // 退出动画一开始就把黑点窗口亮回来：面板黑 blob 全程盖住黑点，
            // 面板移除的瞬间黑点/环已在下层渲染好——零间隙，不会闪一帧空白。
            setDotVisible(true)
            return
        }

        val ring = runtime.ringVisual(now)
        announceRing(ring, runtime, now)

        val data = panelFor(runtime, now)
        if (data != null) {
            if (panelExiting) panelExiting = false
            showPanel(data, ring)
            dotRing = null
            setDotVisible(false, fadeMs = DOT_FADE_MS)
        } else if (panelView != null) {
            if (!panelExiting) panelExiting = true
            panelRing = ring
            // 退出动画一开始就亮回黑点窗口（含环）：面板黑 blob 全程盖住黑点，
            // 移除瞬间黑点/环已在下层渲染好——零间隙，不闪空白帧；
            // 环随 blob 收窄从边缘逐渐露出，收定即完整一圈。
            dotRing = ring
            setDotVisible(true)
        } else {
            dotRing = ring
            setDotVisible(ring != null)
        }
        // 环样式/胶囊（倒计时）都会改变窗口高度：宽度恒定 96dp，高度只包住环与胶囊。
        updateDotWindowGeometry()
    }

    private fun panelFor(runtime: Runtime, now: Long): PanelData? {
        val notice = runtime.notice
        if (notice is Notice.Intercept && !notice.collapsed) {
            return PanelData.Intercept(notice.purpose, notice.lockMs)
        }
        if (notice is Notice.Warning && !notice.collapsed) {
            return PanelData.Warning(notice.purpose)
        }
        if (runtime.errorCardVisible(now)) {
            val error = runtime.lastError ?: return null
            val session = runtime.session
            val retry = error.category != ERROR_NOT_CONFIGURED &&
                session != null &&
                runtime.screenUsable &&
                runtime.foregroundApp == session.app
            return PanelData.Error(error.category, retry, blockedEntry = session == null)
        }
        val session = runtime.session
        if (session != null && runtime.islandExpanded) {
            if (runtime.budget.blocked) {
                return PanelData.Budget(overlayStrings.budgetText(runtime.budget.limit))
            }
            return PanelData.Monitor(
                purpose = session.purpose,
                elapsedMs = session.foregroundMillis(now),
                judging = session.checkInFlight,
            )
        }
        return null
    }

    private fun announcePrompt(prompt: Prompt) {
        if (lastPromptApp == prompt.app) return
        lastPromptApp = prompt.app
        haptics.play(Haptics.Cue.PROMPT)
    }

    private fun announceRing(ring: RingVisual?, runtime: Runtime, now: Long) {
        if (ring?.tone != lastTone) {
            val previous = lastTone
            lastTone = ring?.tone
            if (!firstRender) {
                when (ring?.tone) {
                    RingTone.WARNING -> if (previous != RingTone.WARNING) {
                        haptics.play(Haptics.Cue.WARNING)
                    }

                    RingTone.LOCKED -> if (previous != RingTone.LOCKED) {
                        haptics.play(Haptics.Cue.LOCKED)
                    }

                    else -> Unit
                }
            }
        }
        val error = runtime.lastError
        if (!firstRender && error != null && error.shownAtElapsed != HIDE_AT &&
            error.shownAtElapsed != lastErrorShownAt
        ) {
            lastErrorShownAt = error.shownAtElapsed
            haptics.play(Haptics.Cue.ERROR)
        }
        if (!firstRender && runtime.cooldownPulseUntilElapsed > now &&
            runtime.cooldownPulseUntilElapsed != lastCooldownPulse
        ) {
            lastCooldownPulse = runtime.cooldownPulseUntilElapsed
            haptics.play(Haptics.Cue.PULSE)
        }
        firstRender = false
    }

    // ---- 黑点层 ----

    private fun ensureDotWindow() {
        if (dotView != null) return
        val owner = OverlayLifecycleOwner().also { it.attach() }
        val view = OverlayWindowFactory.composeView(context, owner) {
            // 黑点本体无条件绘制（盖住前摄是底线），环只是叠加层。
            // dotRing == null 时窗口也画黑点：卡片/目的卡窗口首帧合成有延迟
            // （真机实测 ~85ms），期间由这层黑点垫底，不会露出一段空白。
            CameraDotVisual(
                dot = dotValue,
                ring = dotRing,
                captureHidden = captureHidden,
                motion = motionValue,
                ringStyle = ringStyleValue,
                onTap = { handleDotTap() },
                mount = dotMount,
            )
        }
        val win = dotWindowNow()
        val params = OverlayWindowFactory.dotParams(win)
        params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        view.alpha = 0f
        runCatching { windowManager.addView(view, params) }.onFailure {
            Log.w(TAG, "dot add failed", it)
            owner.detach()
            return@onFailure
        }
        dotView = view
        dotOwner = owner
        dotParams = params
    }

    /** 窗口几何与 [CameraDotVisual] 的布局共用同一份 pose：环样式、倒计时胶囊都会改变高度。 */
    private fun dotWindowNow(): DotWindow = dotWindow(
        screen = screen,
        dot = dotValue,
        mount = dotMount,
        ringReach = ringReachDp(ringStyleValue.widthDp, ringStyleValue.radiusDp),
        badge = (dotRing?.countdownMs ?: 0L) > 0L,
    )

    private fun updateDotWindowGeometry() {
        val view = dotView ?: return
        val params = dotParams ?: return
        val win = dotWindowNow()
        if (params.width == win.widthPx && params.height == win.heightPx &&
            params.x == win.x && params.y == win.y
        ) {
            return
        }
        params.width = win.widthPx
        params.height = win.heightPx
        params.x = win.x
        params.y = win.y
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    /**
     * 显隐黑点层。`fadeMs > 0` 且隐藏时走淡出：卡片打开时呼吸环以淡出方式
     * 被卡片“吸回去”，而不是瞬间消失；显示与截图兜底路径保持瞬时。
     */
    private fun setDotVisible(visible: Boolean, fadeMs: Long = 0L) {
        val view = dotView ?: return
        dotWindowVisible = visible
        val params = dotParams ?: return
        val targetFlags = if (visible) {
            params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        } else {
            params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        }
        if (params.flags != targetFlags) {
            params.flags = targetFlags
            runCatching { windowManager.updateViewLayout(view, params) }
        }
        val targetAlpha = if (visible) 1f else 0f
        if (view.alpha != targetAlpha) {
            view.animate().cancel()
            if (!visible && fadeMs > 0L) {
                view.animate().alpha(0f).setDuration(fadeMs).start()
            } else {
                view.alpha = targetAlpha
            }
        }
    }

    private fun removeDotWindow() {
        dotView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        dotView = null
        dotOwner?.detach()
        dotOwner = null
        dotParams = null
        dotWindowVisible = false
    }

    private fun handleDotTap() {
        val runtime = engine.runtime.value
        val now = SystemClock.elapsedRealtime()
        val error = runtime.lastError
        when {
            runtime.prompt != null -> Unit
            // 错误卡在会话结束后也要能看/能重开（进入拦截时没有会话）。
            error != null && error.isCardVisible(now) -> {
                haptics.play(Haptics.Cue.COLLAPSE)
                engine.dismissError()
            }

            runtime.providerHealth == com.mengark.yaw.session.ProviderHealth.ERROR && error != null -> {
                haptics.play(Haptics.Cue.PULSE)
                engine.showError()
            }

            runtime.session == null -> haptics.play(Haptics.Cue.TAP)

            runtime.notice is Notice.Warning -> {
                // 警告卡保持到“知道了”；点黑点不再用作收回入口。
                haptics.play(Haptics.Cue.TAP)
            }

            runtime.islandExpanded -> {
                haptics.play(Haptics.Cue.COLLAPSE)
                engine.collapsePanels()
            }

            else -> {
                haptics.play(Haptics.Cue.EXPAND)
                engine.toggleIsland()
            }
        }
    }

    // ---- 卡片层 ----

    private fun showPanel(data: PanelData, ring: RingVisual?) {
        panelData = data
        panelRing = ring
        val geometry = placePanel(
            screen = screen,
            dot = dotValue,
            cardWidthDp = data.widthDp.coerceAtMost(screen.widthDp - 24f),
            cardHeightDp = data.heightDp,
        )
        panelGeometry = geometry
        val view = panelView
        val params = panelParams
        if (view == null || params == null) {
            addPanelView()
        } else {
            val w = geometry.window.width.roundToInt().coerceAtLeast(1)
            val h = geometry.window.height.roundToInt().coerceAtLeast(1)
            val x = geometry.window.left.roundToInt()
            val y = geometry.window.top.roundToInt()
            if (params.width != w || params.height != h || params.x != x || params.y != y) {
                applyPanelParams(params, geometry)
                runCatching { windowManager.updateViewLayout(view, params) }
            }
        }
    }

    private fun addPanelView() {
        val geometry = panelGeometry ?: return
        val owner = OverlayLifecycleOwner().also { it.attach() }
        val view = OverlayWindowFactory.composeView(context, owner) {
            CompositionLocalProvider(LocalYawStrings provides overlayStrings) {
                val data = panelData
                val geom = panelGeometry
                if (data != null && geom != null) {
                    CameraPanel(
                        data = data,
                        dot = dotValue,
                        ring = panelRing,
                        geometry = geom,
                        motion = motionValue,
                        exiting = panelExiting,
                        onCollapse = { handleOverlayCollapse() },
                        onExitFinished = { finishPanelExit() },
                        actions = islandActions,
                    )
                }
            }
        }
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                handleOverlayCollapse()
                true
            } else {
                false
            }
        }
        val params = OverlayWindowFactory.panelParams(geometry)
        runCatching { windowManager.addView(view, params) }.onFailure {
            Log.w(TAG, "panel add failed", it)
            owner.detach()
            return
        }
        panelView = view
        panelOwner = owner
        panelParams = params
    }

    private fun applyPanelParams(params: WindowManager.LayoutParams, geometry: PanelGeometry) {
        params.width = geometry.window.width.roundToInt().coerceAtLeast(1)
        params.height = geometry.window.height.roundToInt().coerceAtLeast(1)
        params.x = geometry.window.left.roundToInt()
        params.y = geometry.window.top.roundToInt()
    }

    private fun finishPanelExit() {
        handler.post {
            if (stopped) return@post
            if (!panelExiting) return@post
            removePanelNow()
            runCatching { render(engine.runtime.value) }
                .onFailure { Log.w(TAG, "panel exit render failed", it) }
        }
    }

    private fun removePanelNow() {
        panelView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        panelView = null
        panelOwner?.detach()
        panelOwner = null
        panelParams = null
        panelData = null
        panelRing = null
        panelGeometry = null
        panelExiting = false
    }

    private fun handleOverlayCollapse() {
        // 偏航信息卡（警告/拦截）只能由“知道了”收回：刷手机时误触点窗外不丢卡。
        val data = panelData
        if (data is PanelData.Warning || data is PanelData.Intercept) return
        haptics.play(Haptics.Cue.COLLAPSE)
        engine.collapsePanels()
    }

    private val islandActions: IslandActions
        get() = IslandActions(
            onChangePurpose = {
                haptics.play(Haptics.Cue.TAP)
                engine.changePurpose()
            },
            onAcknowledge = {
                haptics.play(Haptics.Cue.TAP)
                val notice = engine.runtime.value.notice
                if (notice is Notice.Intercept) engine.dismissIntercept() else engine.acknowledge()
            },
            onRetry = {
                haptics.play(Haptics.Cue.EXPAND)
                engine.retryCheck()
            },
            onConfigure = {
                haptics.play(Haptics.Cue.TAP)
                engine.dismissError()
                onConfigure()
            },
        )

    // ---- 目的卡层 ----

    private fun recentPurposesFor(app: String): List<String> =
        if (currentSettings.showRecentPurposes) recents(app) else emptyList()

    private fun showPrompt(prompt: Prompt) {
        val updated = promptState?.app != prompt.app
        promptState = prompt
        if (updated || promptRecents.isEmpty()) promptRecents = recentPurposesFor(prompt.app)
        if (promptExiting) promptExiting = false
        promptGeometry = placePrompt(screen, dotValue, promptRecents.isNotEmpty())
        if (promptView == null) {
            val owner = OverlayLifecycleOwner().also { it.attach() }
            val view = OverlayWindowFactory.composeView(context, owner) {
                CompositionLocalProvider(LocalYawStrings provides overlayStrings) {
                    val p = promptState
                    val geom = promptGeometry
                    if (p != null && geom != null) {
                        PromptOverlay(
                            prompt = p,
                            recents = promptRecents,
                            geometry = geom,
                            dot = dotValue,
                            motion = motionValue,
                            exiting = promptExiting,
                            onExitFinished = { finishPromptExit() },
                            onStart = {
                                haptics.play(Haptics.Cue.SUBMIT)
                                engine.submitPrompt(it)
                            },
                            onLeave = {
                                haptics.play(Haptics.Cue.COLLAPSE)
                                engine.cancelPrompt()
                            },
                            onConfigure = {
                                haptics.play(Haptics.Cue.TAP)
                                engine.cancelPrompt()
                                onConfigure()
                            },
                            onRecentClick = { haptics.play(Haptics.Cue.TAP) },
                        )
                    }
                }
            }
            runCatching {
                windowManager.addView(view, OverlayWindowFactory.promptParams())
            }.onFailure {
                Log.w(TAG, "prompt add failed", it)
                owner.detach()
                promptState = null
                promptGeometry = null
                return
            }
            promptView = view
            promptOwner = owner
            view.requestFocus()
        }
    }

    private fun finishPromptExit() {
        handler.post {
            if (stopped) return@post
            if (promptState != null && !promptExiting) return@post
            removePromptNow()
            runCatching { render(engine.runtime.value) }
                .onFailure { Log.w(TAG, "prompt exit render failed", it) }
        }
    }

    private fun removePromptNow() {
        promptView?.let { runCatching { windowManager.removeViewImmediate(it) } }
        promptView = null
        promptOwner?.detach()
        promptOwner = null
        promptState = null
        promptRecents = emptyList()
        promptGeometry = null
        promptExiting = false
        lastPromptApp = null
    }

    // ---- 设置 / 旋转 ----

    private fun onSettingsChanged(value: Settings) {
        if (stopped) return
        val recentsToggled = currentSettings.showRecentPurposes != value.showRecentPurposes
        currentSettings = value
        if (recentsToggled) {
            promptState?.let { prompt -> promptRecents = recentPurposesFor(prompt.app) }
        }
        overlayStrings = yawStrings(value.language)
        motionValue = effectiveMotion(value)
        ringStyleValue = ringStyleFor(value)
        applyGeometry(fade = false)
        runCatching { render(engine.runtime.value) }
            .onFailure { Log.w(TAG, "settings render failed", it) }
    }

    private fun applyGeometry(fade: Boolean) {
        val oldDot = dotValue
        screen = IslandScreenReader.read(context)
        dotValue = resolveDot()
        dotMount = capsuleMount(screen, dotValue)
        updateDotWindowGeometry()
        panelGeometry?.let { old ->
            val data = panelData ?: return@let
            val geometry = placePanel(
                screen = screen,
                dot = dotValue,
                cardWidthDp = data.widthDp.coerceAtMost(screen.widthDp - 24f),
                cardHeightDp = data.heightDp,
            )
            if (!geometry.window.approximately(old.window) || !geometry.card.approximately(old.card)) {
                panelGeometry = geometry
                panelParams?.let { params ->
                    applyPanelParams(params, geometry)
                    panelView?.let { view ->
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                }
            }
        }
        if (promptView != null) promptGeometry = placePrompt(screen, dotValue, promptRecents.isNotEmpty())
        // 只在黑点真的移动（旋转/折叠）时才做淡隐切换；Samsung 的 DisplayListener/
        // onConfigurationChanged 在刷新率切换、键盘收起等场景会频繁触发，
        // 静止时淡隐会让整张卡片在原地闪烁，所以必须挡掉。
        val dotMoved = oldDot.centerX != dotValue.centerX || oldDot.centerY != dotValue.centerY
        if (fade && dotMoved) {
            dotView?.let { view ->
                if (dotWindowVisible) {
                    view.animate().cancel()
                    view.animate().alpha(0f).setDuration(90).withEndAction {
                        view.animate().alpha(1f).setDuration(140).start()
                    }.start()
                }
            }
            panelView?.let { view ->
                view.animate().cancel()
                view.animate().alpha(0f).setDuration(90).withEndAction {
                    view.animate().alpha(1f).setDuration(140).start()
                }.start()
            }
        }
    }

    private fun resolveDot(): CameraDot = resolveCameraDot(
        screen = screen,
        anchor = currentSettings.islandAnchor,
        offsetXDp = currentSettings.islandOffsetXDp,
        offsetYDp = currentSettings.islandOffsetDp,
        dotSizeDp = currentSettings.islandDotSizeDp,
    )

    private fun ringStyleFor(settings: Settings): RingStyle = RingStyle(
        widthDp = settings.islandRingWidthDp.toFloat(),
        radiusDp = settings.islandRingRadiusDp.toFloat(),
    )

    private fun effectiveMotion(settings: Settings): IslandMotion {
        if (settings.islandMotion == IslandMotion.OFF) return IslandMotion.OFF
        val enabled = runCatching { android.animation.ValueAnimator.areAnimatorsEnabled() }
            .getOrDefault(true)
        return if (enabled) settings.islandMotion else IslandMotion.OFF
    }

    /**
     * 预热 ComposeView 的 addView 路径。首次弹目的卡时若首帧太慢，
     * 系统会报 "wait for adding window timeout" 并解绑无障碍服务。
     */
    private fun warmUp() {
        val owner = OverlayLifecycleOwner().also { it.attach() }
        val view = OverlayWindowFactory.composeView(context, owner) { Box(androidx.compose.ui.Modifier) }
        val params = WindowManager.LayoutParams(
            1,
            1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            x = 0
            y = 0
        }
        val added = runCatching { windowManager.addView(view, params) }.isSuccess
        handler.postDelayed({
            if (added) runCatching { windowManager.removeViewImmediate(view) }
            owner.detach()
        }, WARM_UP_MS)
    }

    private companion object {
        const val TAG = "YawIsland"
        const val TICK_MS = 1_000L
        const val WARM_UP_MS = 450L
        const val ROTATE_SETTLE_MS = 160L
        const val HIDE_AT = Long.MIN_VALUE

        /** 卡片/目的卡打开时，黑点层呼吸环淡出被“吸回”的时长。 */
        const val DOT_FADE_MS = 110L
    }
}
