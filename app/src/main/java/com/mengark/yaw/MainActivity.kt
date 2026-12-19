package com.mengark.yaw

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mengark.yaw.capture.TestImage
import com.mengark.yaw.data.AppLanguage
import com.mengark.yaw.data.IslandAnchor
import com.mengark.yaw.data.IslandMotion
import com.mengark.yaw.data.Retention
import com.mengark.yaw.data.SessionDetail
import com.mengark.yaw.data.StatsWindow
import com.mengark.yaw.data.ThemeMode
import com.mengark.yaw.i18n.yawStrings
import com.mengark.yaw.judge.PromptBuilder
import com.mengark.yaw.judge.ProviderConfig
import com.mengark.yaw.session.Strictness
import com.mengark.yaw.ui.AppEntry
import com.mengark.yaw.ui.BreakdownScreen
import com.mengark.yaw.ui.DarkPalette
import com.mengark.yaw.ui.HomeScreen
import com.mengark.yaw.ui.IslandScreen
import com.mengark.yaw.ui.LightPalette
import com.mengark.yaw.ui.LocalYawPalette
import com.mengark.yaw.ui.ModelScreen
import com.mengark.yaw.ui.SessionDetailScreen
import com.mengark.yaw.ui.SettingsScreen
import com.mengark.yaw.ui.StatsData
import com.mengark.yaw.ui.StatsScreen
import com.mengark.yaw.ui.TimelineState
import com.mengark.yaw.ui.YawTheme
import com.mengark.yaw.ui.accessibilityEnabled
import com.mengark.yaw.ui.launchableApps
import com.mengark.yaw.ui.openAccessibilitySettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var pendingRoute by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        pendingRoute = intent?.getStringExtra(EXTRA_ROUTE)
        super.onCreate(savedInstanceState)
        val container = (application as YawApp).container
        setContent {
            val settings by container.settings.collectAsStateWithLifecycle()
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            val strings = remember(settings.language) { yawStrings(settings.language) }
            val palette = if (dark) DarkPalette else LightPalette
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = if (dark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (dark) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                )
            }
            YawTheme(dark = dark, strings = strings) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(palette.bg)
                        .safeDrawingPadding(),
                ) {
                    YawNavigation(container, pendingRoute) { pendingRoute = null }
                }
            }
        }
        container.scope.launch { container.applyRetention() }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingRoute = intent.getStringExtra(EXTRA_ROUTE)
    }

    companion object {
        /** 无障碍服务里点“设置/配置”时直接落到模型页。 */
        const val EXTRA_ROUTE = "com.mengark.yaw.extra.ROUTE"
        const val ROUTE_MODEL = "model"
    }
}

private const val ROUTE_HOME = "home"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_ISLAND = "island"
private const val ROUTE_STATS = "stats"
private const val ROUTE_BREAKDOWN = "breakdown"
private const val ROUTE_DETAIL = "detail"

private const val PUSH_MS = 300
private const val POP_MS = 280
private const val PARALLAX = 0.30f
private const val DIM = 0.35f

private fun Modifier.swallowTouches(): Modifier = pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        }
    }
}

@Composable
private fun YawNavigation(
    container: AppContainer,
    deepLink: String?,
    onDeepLinkConsumed: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.collectAsStateWithLifecycle()

    var stack by rememberSaveable { mutableStateOf(arrayListOf(ROUTE_HOME)) }
    var leaving by remember { mutableStateOf<String?>(null) }
    var pushingFrom by remember { mutableStateOf<String?>(null) }
    val backAnim = remember { Animatable(0f) }
    val pushAnim = remember { Animatable(1f) }
    var pushJob by remember { mutableStateOf<Job?>(null) }
    var backJob by remember { mutableStateOf<Job?>(null) }

    val currentRoute = stack.lastOrNull() ?: ROUTE_HOME

    var detailId by rememberSaveable { mutableStateOf(-1L) }
    var windowIndex by rememberSaveable { mutableIntStateOf(0) }
    var moduleMode by rememberSaveable { mutableIntStateOf(0) }
    var recordsEpoch by rememberSaveable { mutableIntStateOf(0) }

    fun cancelMotion() {
        pushJob?.cancel()
        pushJob = null
        backJob?.cancel()
        backJob = null
    }

    fun push(route: String) {
        val top = stack.lastOrNull() ?: return
        if (route == top) return
        cancelMotion()
        pushJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            pushAnim.snapTo(0f)
            leaving = null
            stack = ArrayList(stack).apply { add(route) }
            pushingFrom = top
            pushAnim.animateTo(1f, tween(PUSH_MS, easing = FastOutSlowInEasing))
            pushingFrom = null
        }
    }

    fun pop() {
        if (stack.size <= 1) return
        val from = stack.last()
        cancelMotion()
        pushingFrom = null
        leaving = from
        stack = ArrayList(stack.dropLast(1))
        backJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            backAnim.snapTo(0f)
            backAnim.animateTo(1f, tween(POP_MS, easing = FastOutSlowInEasing))
            if (leaving == from) leaving = null
            backAnim.snapTo(0f)
        }
    }

    LaunchedEffect(deepLink) {
        if (deepLink == null) return@LaunchedEffect
        if (deepLink == MainActivity.ROUTE_MODEL) {
            cancelMotion()
            pushingFrom = null
            leaving = null
            stack = arrayListOf(ROUTE_HOME, MainActivity.ROUTE_MODEL)
        }
        onDeepLinkConsumed()
    }

    val window = StatsWindow.entries[windowIndex.coerceIn(0, StatsWindow.entries.lastIndex)]
    val statsList = rememberLazyListState()
    val timeline = remember(windowIndex, recordsEpoch) {
        TimelineState { offset, limit -> container.stats.sessions(window, offset, limit) }
    }

    LaunchedEffect(windowIndex) {
        statsList.scrollToItem(0)
    }

    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var accessibilityOn by remember { mutableStateOf(accessibilityEnabled(context)) }
    var statsData by remember { mutableStateOf<StatsData?>(null) }
    var detail by remember { mutableStateOf<SessionDetail?>(null) }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { launchableApps(context, context.packageName) }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibilityOn = accessibilityEnabled(context)
                scope.launch {
                    apps = withContext(Dispatchers.IO) { launchableApps(context, context.packageName) }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(currentRoute, windowIndex) {
        if (currentRoute != ROUTE_STATS && currentRoute != ROUTE_DETAIL && currentRoute != ROUTE_BREAKDOWN) {
            return@LaunchedEffect
        }
        val stats = container.stats
        statsData = StatsData(
            overview = stats.overview(window),
            trend = stats.trend(window),
            byApp = stats.byApp(window),
            byPurpose = stats.byPurpose(window),
            hours = stats.hours(window),
        )
    }

    LaunchedEffect(currentRoute, detailId) {
        if (currentRoute != ROUTE_DETAIL) return@LaunchedEffect
        detail = container.stats.detail(detailId)
    }

    val canBack = stack.size > 1
    PredictiveBackHandler(enabled = canBack) { progressFlow ->
        val top = stack.lastOrNull() ?: return@PredictiveBackHandler
        cancelMotion()
        pushingFrom = null
        leaving = top
        try {
            progressFlow.collect { event ->
                backAnim.snapTo(event.progress.coerceIn(0f, 1f))
            }
            val start = backAnim.value
            backJob = scope.launch {
                backAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = (POP_MS * (1f - start)).toInt().coerceAtLeast(80),
                        easing = FastOutSlowInEasing,
                    ),
                )
                if (stack.lastOrNull() == top && stack.size > 1) {
                    stack = ArrayList(stack.dropLast(1))
                }
                if (leaving == top) leaving = null
                backAnim.snapTo(0f)
            }
        } catch (e: CancellationException) {
            backJob = scope.launch {
                backAnim.animateTo(0f, tween(180, easing = FastOutSlowInEasing))
                if (leaving == top) leaving = null
                backAnim.snapTo(0f)
            }
            throw e
        }
    }

    val pageBg = LocalYawPalette.current.bg

    val page: @Composable (String) -> Unit = { route ->
        when (route) {
            ROUTE_HOME -> HomeScreen(
                apps = apps,
                selected = settings.selectedApps,
                accessibilityOn = accessibilityOn,
                modelConfigured = settings.modelConfigured,
                onToggle = { pkg, on ->
                    val next = if (on) settings.selectedApps + pkg else settings.selectedApps - pkg
                    scope.launch { container.settingsStore.setSelectedApps(next) }
                },
                onStats = { push(ROUTE_STATS) },
                onSettings = { push(ROUTE_SETTINGS) },
                onAccessibility = { openAccessibilitySettings(context) },
                onModel = { push(MainActivity.ROUTE_MODEL) },
            )

            ROUTE_SETTINGS -> SettingsScreen(
                settings = settings,
                onBack = { pop() },
                onStrictness = { value: Strictness -> scope.launch { container.settingsStore.setStrictness(value) } },
                onFirstCheck = { value: Long -> scope.launch { container.settingsStore.setFirstCheckMs(value) } },
                onCheckInterval = { value: Long -> scope.launch { container.settingsStore.setCheckIntervalMs(value) } },
                onCooldown = { value: Long -> scope.launch { container.settingsStore.setCooldownMs(value) } },
                onSuspendGrace = { value: Long -> scope.launch { container.settingsStore.setSuspendGraceMs(value) } },
                onResetTimings = { scope.launch { container.settingsStore.resetTimings() } },
                onRetention = { value: Retention ->
                    scope.launch {
                        container.settingsStore.setRetention(value)
                        container.applyRetention(value)
                    }
                },
                onSaveReason = { value: Boolean -> scope.launch { container.settingsStore.setSaveReason(value) } },
                onShowRecentPurposes = { value: Boolean ->
                    scope.launch { container.settingsStore.setShowRecentPurposes(value) }
                },
                onClearRecords = {
                    scope.launch {
                        container.stats.clearAll()
                        container.recentPurposes.clear()
                        statsData = null
                        recordsEpoch++
                    }
                },
                onModel = { push(MainActivity.ROUTE_MODEL) },
                onIsland = { push(ROUTE_ISLAND) },
                onThemeMode = { value: ThemeMode -> scope.launch { container.settingsStore.setThemeMode(value) } },
                onLanguage = { value: AppLanguage -> scope.launch { container.settingsStore.setLanguage(value) } },
            )

            ROUTE_ISLAND -> IslandScreen(
                settings = settings,
                onBack = { pop() },
                onAnchor = { value: IslandAnchor -> scope.launch { container.settingsStore.setIslandAnchor(value) } },
                onOffsetX = { value: Int -> scope.launch { container.settingsStore.setIslandOffsetXDp(value) } },
                onOffsetY = { value: Int -> scope.launch { container.settingsStore.setIslandOffsetDp(value) } },
                onDotSize = { value: Int -> scope.launch { container.settingsStore.setIslandDotSizeDp(value) } },
                onRingWidth = { value: Int -> scope.launch { container.settingsStore.setIslandRingWidthDp(value) } },
                onRingRadius = { value: Int -> scope.launch { container.settingsStore.setIslandRingRadiusDp(value) } },
                onMotion = { value: IslandMotion -> scope.launch { container.settingsStore.setIslandMotion(value) } },
                onHaptics = { value: Boolean -> scope.launch { container.settingsStore.setIslandHaptics(value) } },
            )

            MainActivity.ROUTE_MODEL -> ModelScreen(
                settings = settings,
                onBack = { pop() },
                onSave = { protocol, baseUrl, model, apiKey ->
                    scope.launch {
                        container.settingsStore.setProvider(protocol, baseUrl, model)
                        container.settingsStore.setApiKey(apiKey.trim())
                    }
                },
                onTest = { protocol, baseUrl, model, apiKey ->
                    val config = ProviderConfig(
                        protocol = protocol,
                        baseUrl = baseUrl.trim().trimEnd('/'),
                        apiKey = apiKey.trim(),
                        model = model.trim(),
                    )
                    withContext(Dispatchers.IO) {
                        container.judgeClient.judge(config, PromptBuilder.TEST_PURPOSE, TestImage.create())
                    }
                },
            )

            ROUTE_STATS -> StatsScreen(
                data = statsData,
                window = window,
                onWindow = { windowIndex = StatsWindow.entries.indexOf(it) },
                mode = moduleMode,
                onMode = { moduleMode = it },
                listState = statsList,
                timeline = timeline,
                onBack = { pop() },
                onSession = { id ->
                    detailId = id
                    detail = null
                    push(ROUTE_DETAIL)
                },
                onBreakdown = { push(ROUTE_BREAKDOWN) },
            )

            ROUTE_BREAKDOWN -> BreakdownScreen(
                mode = moduleMode,
                onMode = { moduleMode = it },
                apps = statsData?.byApp.orEmpty(),
                purposes = statsData?.byPurpose.orEmpty(),
                onBack = { pop() },
            )

            ROUTE_DETAIL -> SessionDetailScreen(
                detail = detail,
                onBack = { pop() },
            )
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(pageBg),
    ) {
        val widthPx = constraints.maxWidth.toFloat()
        val leavingRoute = leaving
        val pushSource = pushingFrom
        val popMode = leavingRoute != null
        val transitionAnim: Animatable<Float, *>? = when {
            popMode -> backAnim
            pushSource != null -> pushAnim
            else -> null
        }
        val lowerRoute: String? = when {
            leavingRoute != null -> if (stack.lastOrNull() == leavingRoute) {
                stack.getOrNull(stack.size - 2) ?: leavingRoute
            } else {
                stack.lastOrNull() ?: leavingRoute
            }
            pushSource != null -> pushSource
            else -> null
        }
        val upperRoute = if (leavingRoute != null) leavingRoute else currentRoute
        // 下层与上层页在固定的两个槽位里渲染，用 key(route) 保持同一页在转场前后的组合身份：
        // 转场开始/结束时页面不会被销毁重建，滚动位置、预览状态与竖屏锁都不会跳变。
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                if (lowerRoute != null && transitionAnim != null) {
                    key(lowerRoute) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val t = transitionAnim.value.coerceIn(0f, 1f)
                                    translationX = if (popMode) {
                                        -widthPx * PARALLAX * (1f - t)
                                    } else {
                                        -widthPx * PARALLAX * t
                                    }
                                },
                        ) {
                            page(lowerRoute)
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        val t = transitionAnim.value.coerceIn(0f, 1f)
                                        alpha = if (popMode) DIM * (1f - t) else DIM * t
                                    }
                                    .background(Color.Black)
                                    .swallowTouches(),
                            )
                            Box(Modifier.fillMaxSize().swallowTouches())
                        }
                    }
                }
            }
            Box(Modifier.fillMaxSize()) {
                key(upperRoute) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = when {
                                    transitionAnim == null -> 0f
                                    else -> {
                                        val t = transitionAnim.value.coerceIn(0f, 1f)
                                        if (popMode) widthPx * t else widthPx * (1f - t)
                                    }
                                }
                            }
                            .then(if (popMode) Modifier.swallowTouches() else Modifier),
                    ) {
                        page(upperRoute)
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose { cancelMotion() }
    }
}
