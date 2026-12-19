package com.mengark.yaw.session

import kotlinx.coroutines.flow.StateFlow

object Timing {
    const val PROMPT_TIMEOUT_MS = 45_000L

    // 四个时间项都可配置；常量是默认值与输入范围。
    const val FIRST_CHECK_MS = 90_000L
    const val FIRST_CHECK_MIN_MS = 10_000L
    const val FIRST_CHECK_MAX_MS = 1_800_000L
    const val CHECK_INTERVAL_MS = 180_000L
    const val CHECK_INTERVAL_MIN_MS = 60_000L
    const val CHECK_INTERVAL_MAX_MS = 3_600_000L
    const val COOLDOWN_MS = 300_000L
    const val COOLDOWN_MIN_MS = 60_000L
    const val COOLDOWN_MAX_MS = 3_600_000L
    const val SUSPEND_GRACE_MS = 180_000L
    const val SUSPEND_GRACE_MIN_MS = 60_000L
    const val SUSPEND_GRACE_MAX_MS = 3_600_000L

    /** 判定后端不可用时的进入拦截窗口；窗口过后下一次进入重新尝试。 */
    const val PROVIDER_RETRY_MS = 60_000L

    const val MIN_CHECK_GAP_MS = 20_000L
    const val RESUME_CHECK_DELAY_MS = 15_000L
    const val FAILURE_RETRY_MS = 30_000L
    const val CHECK_WATCHDOG_MS = 150_000L
    const val ISLAND_STAY_MS = 8_000L
    const val COOLDOWN_PULSE_MS = 2_000L
    const val ERROR_CARD_MS = 8_000L
    const val FOREGROUND_DEBOUNCE_MS = 500L
    const val UNLOCK_PROTECT_MS = 1_500L
    const val HOME_THROTTLE_MS = 500L
    const val PURPOSE_MAX_LEN = 80
    const val FAILURES_BEFORE_ERROR = 3
}

const val END_LEFT = "left"
const val END_INTERCEPTED = "intercepted"
const val END_REPLACED = "replaced"
const val END_PURPOSE_CHANGED = "purpose_changed"
const val END_SERVICE_STOPPED = "service_stopped"
const val END_DESELECTED = "deselected"

const val ERROR_CAPTURE = "capture"
const val ERROR_NETWORK = "network"
const val ERROR_AUTH = "auth"
const val ERROR_QUOTA = "quota"
const val ERROR_SAFETY = "safety"
const val ERROR_PARSE = "parse"
const val ERROR_TIMEOUT = "timeout"
const val ERROR_NOT_CONFIGURED = "not_configured"
const val ERROR_OTHER = "other"

const val CONSEQUENCE_WARNING = "warning"
const val CONSEQUENCE_INTERCEPT = "intercept"

/**
 * 一次失败判定留下的反馈。`expanded` 表示用户主动点开了错误详情；
 * 否则只在 [Timing.ERROR_CARD_MS] 内自动弹出一次，避免每轮重试都打断用户。
 */
data class CheckError(
    val category: String,
    val failures: Int,
    val shownAtElapsed: Long,
    val expanded: Boolean = false,
)

fun CheckError.isCardVisible(now: Long): Boolean =
    expanded || now < shownAtElapsed + Timing.ERROR_CARD_MS

/** 把卡片时间拨到“已隐藏”，但保留错误内容供点开查看。 */
const val HIDDEN_AT = Long.MIN_VALUE

/** 相机黑点外圈的颜色语义。 */
enum class RingTone { MONITOR, WARNING, LOCKED, ERROR }

/**
 * 黑点呼吸环的纯展示状态。颜色只由会话/冷却/异常决定，
 * 与提示卡是否展开无关，因此卡片收起后环仍然保留状态。
 */
data class RingVisual(
    val tone: RingTone,
    val countdownMs: Long = 0L,
    val judging: Boolean = false,
    val pulsing: Boolean = false,
    val dimmed: Boolean = false,
)

fun Runtime.ringVisual(now: Long): RingVisual? {
    if (prompt != null || !screenUsable) return null
    val s = session
    val monitoringHere = s != null && s.suspendedSince == null && foregroundApp == s.app
    if (s != null && monitoringHere) {
        val warning = s.streak > 0 || notice is Notice.Warning
        val failed = s.failures >= Timing.FAILURES_BEFORE_ERROR || budget.blocked
        return RingVisual(
            tone = when {
                failed -> RingTone.ERROR
                warning -> RingTone.WARNING
                else -> RingTone.MONITOR
            },
            judging = s.checkInFlight,
        )
    }
    val lock = cooldowns.values
        .filter { it.untilElapsed > now }
        .maxByOrNull { it.untilElapsed }
    if (lock != null) {
        return RingVisual(
            tone = RingTone.LOCKED,
            countdownMs = (lock.untilElapsed - now).coerceAtLeast(0L),
            pulsing = now < cooldownPulseUntilElapsed && lock.app == cooldownPulseApp,
        )
    }
    if (providerHealth == ProviderHealth.ERROR && providerDownSince != null &&
        now < providerDownSince + Timing.PROVIDER_RETRY_MS
    ) {
        // 判定后端不可用：灰色呼吸环提示“进入了也会被拒”，点开是错误卡。
        return RingVisual(tone = RingTone.ERROR)
    }
    if (s != null) {
        // 目标不在前台：保留一枚更暗的环，不呼吸；回来后会恢复。
        return RingVisual(
            tone = if (s.streak > 0) RingTone.WARNING else RingTone.MONITOR,
            dimmed = true,
        )
    }
    return null
}

fun interface MonotonicClock {
    fun now(): Long
}

enum class Verdict { ON_TASK, OFF_TASK, UNCLEAR }

enum class Strictness(val threshold: Double) {
    LOOSE(0.85),
    STANDARD(0.75),
    STRICT(0.60),
}

enum class ProviderHealth { UNKNOWN, OK, ERROR }

data class EngineSettings(
    val selectedApps: Set<String>,
    val strictness: Strictness,
    val firstCheckMs: Long,
    val modelConfigured: Boolean,
    val dailyLimit: Int,
    val checkIntervalMs: Long = Timing.CHECK_INTERVAL_MS,
    val cooldownMs: Long = Timing.COOLDOWN_MS,
    val suspendGraceMs: Long = Timing.SUSPEND_GRACE_MS,
)

data class Session(
    val id: Long,
    val app: String,
    val purpose: String,
    val startedAtElapsed: Long,
    val foregroundSince: Long?,
    val foregroundMs: Long,
    val nextCheckAtElapsed: Long,
    val streak: Int = 0,
    val suspendedSince: Long? = null,
    val checkInFlight: Boolean = false,
    val checkStartedAtElapsed: Long = 0,
    val checks: Int = 0,
    val warnings: Int = 0,
    val intercepts: Int = 0,
    val failures: Int = 0,
) {
    fun foregroundMillis(now: Long): Long =
        foregroundMs + (foregroundSince?.let { (now - it).coerceAtLeast(0L) } ?: 0L)
}

data class Prompt(
    val app: String,
    val shownAtElapsed: Long,
    val expiresAtElapsed: Long,
    val modelConfigured: Boolean,
)

data class Cooldown(val app: String, val untilElapsed: Long, val reason: String)

sealed interface Notice {
    val shownAtElapsed: Long
    val collapsed: Boolean

    data class Warning(
        val purpose: String,
        override val shownAtElapsed: Long,
        override val collapsed: Boolean = false,
    ) : Notice

    data class Intercept(
        val app: String,
        val purpose: String,
        override val shownAtElapsed: Long,
        override val collapsed: Boolean = false,
        val lockMs: Long = Timing.COOLDOWN_MS,
    ) : Notice
}

/** 偏航信息卡不会自动收起，也不会被点卡外收回；只有“知道了”能让拦截卡折入红环。 */
internal fun Notice.fold(): Notice = when (this) {
    is Notice.Warning -> copy(collapsed = true)
    is Notice.Intercept -> copy(collapsed = true)
}

data class BudgetState(
    val day: String = "",
    val used: Int = 0,
    val limit: Int = 0,
    val blocked: Boolean = false,
)

data class Runtime(
    val session: Session? = null,
    val prompt: Prompt? = null,
    val cooldowns: Map<String, Cooldown> = emptyMap(),
    val notice: Notice? = null,
    val providerHealth: ProviderHealth = ProviderHealth.UNKNOWN,
    /** 判定后端连续失败的起点；用于“形同冷却”的进入拦截与自动重试窗口。 */
    val providerDownSince: Long? = null,
    val budget: BudgetState = BudgetState(),
    val foregroundApp: String? = null,
    val occluded: Boolean = false,
    val screenUsable: Boolean = true,
    val islandExpanded: Boolean = false,
    val cooldownPulseApp: String? = null,
    val cooldownPulseUntilElapsed: Long = 0,
    /** 最近一次判定失败；失败不惩罚，但要让用户看得见并能重试。 */
    val lastError: CheckError? = null,
) {
    fun errorCardVisible(now: Long): Boolean = lastError?.isCardVisible(now) == true
}

sealed interface CheckOutcome {
    data class Judged(
        val verdict: Verdict,
        val confidence: Double,
        val reason: String,
        val provider: String,
        val model: String,
        val latencyMs: Long,
        val errorCategory: String? = null,
    ) : CheckOutcome

    data class Failed(val category: String) : CheckOutcome
}

sealed interface IslandUi {
    data object Hidden : IslandUi

    data class Monitoring(
        val purpose: String,
        val elapsedMs: Long,
        val expanded: Boolean,
        val judging: Boolean,
        val streak: Int = 0,
    ) : IslandUi

    data class Suspended(
        val purpose: String,
        val elapsedMs: Long,
        val expanded: Boolean,
        val streak: Int = 0,
    ) : IslandUi

    data class Warning(val purpose: String, val collapsed: Boolean) : IslandUi

    data class Intercept(val purpose: String) : IslandUi

    data class CooldownLock(val remainingMs: Long, val pulsing: Boolean) : IslandUi

    data object ErrorDot : IslandUi
}

fun Runtime.islandUi(now: Long): IslandUi {
    if (prompt != null) return IslandUi.Hidden
    (notice as? Notice.Intercept)?.let { if (!it.collapsed) return IslandUi.Intercept(it.purpose) }
    val s = session
    val monitoringHere = s != null && s.suspendedSince == null && screenUsable
    val activeCooldowns = cooldowns.values.filter { it.untilElapsed > now }
    if (activeCooldowns.isNotEmpty() && !monitoringHere) {
        val lock = activeCooldowns.firstOrNull { it.app == foregroundApp }
            ?: activeCooldowns.maxBy { it.untilElapsed }
        val pulsing = now < cooldownPulseUntilElapsed && lock.app == cooldownPulseApp
        return IslandUi.CooldownLock(lock.untilElapsed - now, pulsing)
    }
    (notice as? Notice.Warning)?.let { return IslandUi.Warning(it.purpose, it.collapsed) }
    if (s == null || !screenUsable) return IslandUi.Hidden
    val elapsed = s.foregroundMillis(now)
    if (s.suspendedSince != null) return IslandUi.Suspended(s.purpose, elapsed, islandExpanded, s.streak)
    if (s.failures >= Timing.FAILURES_BEFORE_ERROR || budget.blocked) return IslandUi.ErrorDot
    return IslandUi.Monitoring(s.purpose, elapsed, islandExpanded, s.checkInFlight, s.streak)
}

interface SessionStore {
    suspend fun startSession(app: String, appName: String, purpose: String, wallNow: Long): Long
    suspend fun updateSession(session: Session, wallNow: Long)
    suspend fun endSession(session: Session, endReason: String, wallNow: Long)
    suspend fun recordVerdict(
        sessionId: Long,
        wallNow: Long,
        outcome: CheckOutcome,
        effective: Verdict?,
        consequence: String?,
    )
    suspend fun saveCooldowns(untilElapsed: Map<String, Long>)
    suspend fun saveBudget(day: String, used: Int)
}

interface EngineHost {
    fun goHome()

    fun startCheck(sessionId: Long, purpose: String)
}
