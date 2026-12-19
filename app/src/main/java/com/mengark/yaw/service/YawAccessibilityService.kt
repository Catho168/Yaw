package com.mengark.yaw.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.hardware.display.DisplayManager
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo
import android.view.inputmethod.InputMethodManager
import com.mengark.yaw.AppContainer
import com.mengark.yaw.YawApp
import com.mengark.yaw.capture.A11yScreenshotSource
import com.mengark.yaw.judge.JudgeResult
import com.mengark.yaw.judge.toOutcome
import com.mengark.yaw.overlay.IslandHost
import com.mengark.yaw.session.CheckOutcome
import com.mengark.yaw.session.ERROR_CAPTURE
import com.mengark.yaw.session.ERROR_NOT_CONFIGURED
import com.mengark.yaw.session.EngineHost
import com.mengark.yaw.session.Timing
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 只做翻译：窗口事件 → 前台应用，亮屏/锁屏 → 可用性，判定请求 → 截图 + 网络。
 * 业务决策全在 [com.mengark.yaw.session.SessionEngine]。
 */
class YawAccessibilityService : AccessibilityService(), EngineHost {

    private val tracker = ForegroundTracker()
    private val handler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val runner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var settleAt = Long.MAX_VALUE
    private var receiverRegistered = false
    private var lastHomeAt = 0L
    private val capturing = AtomicBoolean(false)

    private var islandHost: IslandHost? = null
    private var imePackages: Set<String> = emptySet()

    val container: AppContainer get() = (application as YawApp).container

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refreshScreen()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!receiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            registerReceiver(screenReceiver, filter)
            receiverRegistered = true
        }
        container.attachService(this)
        islandHost?.stop()
        islandHost = null
        imePackages = runCatching {
            getSystemService(InputMethodManager::class.java)
                ?.enabledInputMethodList
                ?.mapNotNull { it.packageName }
                ?.toSet()
                .orEmpty()
        }.getOrDefault(emptySet())
        tracker.reset(null)
        container.engine.attach(this)

        val host = IslandHost(
            context = this,
            engine = container.engine,
            recents = { app -> container.recentPurposes.get(app) },
            settings = container.settings,
            onConfigure = {
                startActivity(
                    Intent(this@YawAccessibilityService, com.mengark.yaw.MainActivity::class.java)
                        .putExtra(com.mengark.yaw.MainActivity.EXTRA_ROUTE, com.mengark.yaw.MainActivity.ROUTE_MODEL)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
        )
        islandHost = host
        host.start()
        runCatching {
            getSystemService(DisplayManager::class.java)?.registerDisplayListener(displayListener, handler)
        }

        container.engine.onServiceConnected()
        refreshScreen()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        // TYPE_WINDOWS_CHANGED 的 packageName 不可靠（覆盖层增删也会触发），
        // 只有 WINDOW_STATE_CHANGED 才代表前台应用真正切换。
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        // 规格 4.3：忽略输入法窗口，否则目的卡唤起键盘会被误判为切走。
        if (pkg in imePackages) return
        if (event.className?.toString()?.contains("inputmethod", ignoreCase = true) == true) return
        if (refreshOcclusion(pkg)) return
        // 目的卡等覆盖层抢焦点时，系统会补发容器窗口（FrameLayout 等）的
        // WINDOW_STATE_CHANGED，其包名不是真正切到的应用，丢弃。
        val cls = event.className?.toString().orEmpty()
        if (cls.startsWith("android.widget.") || cls.startsWith("android.view.")) return
        val now = SystemClock.elapsedRealtime()
        when (val result = tracker.onApplication(pkg, now)) {
            is TrackerResult.Committed -> {
                settleAt = Long.MAX_VALUE
                Log.d(TAG, "fg ${result.app}")
                container.engine.onAppForeground(result.app)
            }

            is TrackerResult.Pending -> {
                settleAt = result.settleAtElapsed
                handler.removeCallbacks(settleTick)
                handler.postDelayed(settleTick, (settleAt - now).coerceAtLeast(0L))
            }

            TrackerResult.Unchanged -> Unit
        }
    }

    /**
     * 规格 4.3：通知栏/音量条/来电横幅只暂停截图，不算离开目标。
     * 顶层是系统窗口即视为遮挡；遮挡期间不更新前台应用。
     */
    private fun refreshOcclusion(pkg: String? = null): Boolean {
        val stack = windows.orEmpty()
        val active = stack.firstOrNull { it.isFocused } ?: stack.firstOrNull { it.isActive }
        val occluded = if (active != null) {
            active.type == AccessibilityWindowInfo.TYPE_SYSTEM
        } else {
            pkg == SYSTEM_UI
        }
        Log.d(TAG, "occl=$occluded pkg=$pkg windows=${stack.size}")
        container.engine.onOcclusion(occluded)
        return occluded
    }

    private val settleTick = object : Runnable {
        override fun run() {
            val now = SystemClock.elapsedRealtime()
            when (val result = tracker.settle(now)) {
                is TrackerResult.Committed -> {
                    settleAt = Long.MAX_VALUE
                    Log.d(TAG, "fg ${result.app}")
                    container.engine.onAppForeground(result.app)
                }

                is TrackerResult.Pending -> {
                    settleAt = result.settleAtElapsed
                    handler.removeCallbacks(this)
                    handler.postDelayed(this, (settleAt - now).coerceAtLeast(0L))
                }

                TrackerResult.Unchanged -> settleAt = Long.MAX_VALUE
            }
        }
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        handler.post { islandHost?.onGeometryMaybeChanged() }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        handler.removeCallbacks(settleTick)
        runCatching {
            getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(displayListener)
        }
        islandHost?.stop()
        islandHost = null
        container.engine.detach()
        container.engine.onServiceDisconnected()
        container.detachService()
        if (receiverRegistered) {
            runCatching { unregisterReceiver(screenReceiver) }
            receiverRegistered = false
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        runCatching {
            getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(displayListener)
        }
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit

        override fun onDisplayRemoved(displayId: Int) = Unit

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) {
                handler.post { islandHost?.onGeometryMaybeChanged() }
            }
        }
    }

    private fun refreshScreen() {
        val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        val usable = power.isInteractive && !keyguard.isKeyguardLocked
        val now = SystemClock.elapsedRealtime()
        Log.d(TAG, "screen usable=$usable interactive=${power.isInteractive} locked=${keyguard.isKeyguardLocked}")
        if (usable) tracker.onUnlock(now) else tracker.onLock()
        container.engine.onScreenUsable(usable)
    }

    // ---- EngineHost ----

    /** 规格 4.4：HOME 节流 500ms；失败时由下一次窗口事件重试，不伪装成强杀。 */
    override fun goHome() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHomeAt < Timing.HOME_THROTTLE_MS) {
            Log.d(TAG, "goHome throttled")
            return
        }
        lastHomeAt = now
        if (!performGlobalAction(GLOBAL_ACTION_HOME)) Log.w(TAG, "goHome failed")
    }

    /**
     * 截图只藏呼吸环、保留黑点（黑点=前摄本身，不携带任何 UI 信息），
     * 且 takeScreenshot 一返回就恢复，网络请求在恢复之后才发。
     * 旧实现把恢复放在判定请求的 finally 里，导致每次判定岛都会消失数秒。
     */
    override fun startCheck(sessionId: Long, purpose: String) {
        if (!capturing.compareAndSet(false, true)) {
            Log.d(TAG, "check already in flight")
            return
        }
        val host = islandHost
        val runCapture = {
            runner.launch {
                try {
                    val source = A11yScreenshotSource(this@YawAccessibilityService, ioExecutor, SCREENSHOT_TIMEOUT_MS)
                    val jpeg = try {
                        source.grab()
                    } finally {
                        host?.endCapture()
                    }
                    if (jpeg == null) {
                        Log.d(TAG, "capture failed for session $sessionId")
                        container.engine.completeCheck(sessionId, CheckOutcome.Failed(ERROR_CAPTURE))
                        return@launch
                    }
                    val config = container.settings.value.providerConfig()
                    val outcome = if (config.isConfigured) {
                        runCatching { container.judgeClient.judge(config, purpose, jpeg) }
                            .getOrElse { JudgeResult.Failed(ERROR_CAPTURE, 0L) }
                            .toOutcome(config)
                    } else {
                        CheckOutcome.Failed(ERROR_NOT_CONFIGURED)
                    }
                    container.engine.completeCheck(sessionId, outcome)
                } finally {
                    host?.endCapture()
                    capturing.set(false)
                }
            }
            Unit
        }
        if (host != null) {
            host.beginCapture(runCapture)
        } else {
            runCapture()
        }
    }

    private companion object {
        const val TAG = "YawService"
        const val SYSTEM_UI = "com.android.systemui"

        /** 截图本身很快；挂起时不能把呼吸环藏 45 秒。 */
        const val SCREENSHOT_TIMEOUT_MS = 4_000L
    }
}
