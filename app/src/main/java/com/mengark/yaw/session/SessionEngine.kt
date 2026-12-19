package com.mengark.yaw.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class SessionEngine(
    private val scope: CoroutineScope,
    private val clock: MonotonicClock,
    private val wallClock: () -> Long,
    private val dayKey: () -> String,
    private val ownPackage: String,
    private val store: SessionStore,
    private val settings: () -> EngineSettings,
    private val appNameOf: (String) -> String,
    private val log: (String) -> Unit = {},
    cooldownsAtStart: Map<String, Long> = emptyMap(),
    budgetAtStart: Pair<String, Int> = "" to 0,
) {
    @Volatile
    private var host: EngineHost? = null

    private var timerJob: Job? = null

    @Volatile
    private var state: Runtime = initialRuntime(cooldownsAtStart, budgetAtStart)

    private val _runtime = MutableStateFlow(state)
    val runtime: StateFlow<Runtime> = _runtime.asStateFlow()

    val current: Runtime get() = state

    init {
        scope.launch { settle() }
    }

    private fun initialRuntime(cooldowns: Map<String, Long>, budget: Pair<String, Int>): Runtime {
        val now = clock.now()
        return Runtime(
            cooldowns = cooldowns
                .filterValues { it > now }
                .mapValues { (app, until) -> Cooldown(app, until, END_INTERCEPTED) },
            budget = BudgetState(budget.first, budget.second, settings().dailyLimit, false),
        )
    }

    fun attach(newHost: EngineHost) {
        host = newHost
    }

    fun detach() {
        host = null
    }

    fun onServiceConnected() = post { log("service connected") }

    fun onServiceDisconnected() = post {
        state.session?.let { endSessionInternal(it, END_SERVICE_STOPPED) }
        // 服务重连视为一次全新开始：不带着上一次进程内的后端状态继续拦人。
        state = state.copy(
            prompt = null,
            notice = null,
            islandExpanded = false,
            lastError = null,
            providerHealth = ProviderHealth.UNKNOWN,
            providerDownSince = null,
        )
    }

    fun onAppForeground(pkg: String?) = post { handleForeground(pkg) }

    fun onOcclusion(occluded: Boolean) = post {
        if (state.occluded != occluded) state = state.copy(occluded = occluded)
    }

    fun onScreenUsable(usable: Boolean) = post { handleScreen(usable) }

    fun submitPrompt(purpose: String) = post { handleSubmit(purpose) }

    fun cancelPrompt() = post { cancelPromptInternal(home = true) }

    fun acknowledge() = post {
        if (state.notice is Notice.Warning) state = state.copy(notice = null)
    }

    fun dismissIntercept() = post {
        val notice = state.notice as? Notice.Intercept ?: return@post
        state = state.copy(notice = notice.fold())
    }

    fun toggleIsland() = post {
        if (state.session == null) return@post
        state = state.copy(islandExpanded = !state.islandExpanded)
    }

    fun collapseIsland() = post {
        if (state.islandExpanded) state = state.copy(islandExpanded = false)
    }

    /** 点灰色错误环：把最近一次失败展开成可操作的卡片。 */
    fun showError() = post {
        val error = state.lastError ?: return@post
        state = state.copy(
            lastError = error.copy(expanded = true),
            islandExpanded = false,
        )
    }

    /** 收起错误卡片但保留错误内容，点环仍可再次查看。 */
    fun dismissError() = post {
        val error = state.lastError ?: return@post
        if (!error.expanded && !state.errorCardVisible(clock.now())) return@post
        state = state.copy(lastError = error.copy(expanded = false, shownAtElapsed = HIDDEN_AT))
    }

    /** 点卡片空白处/再次点环：监控卡与错误卡收回，环保留。偏航信息卡只能由按钮收回。 */
    fun collapsePanels() = post {
        state = state.copy(
            islandExpanded = false,
            lastError = state.lastError?.copy(expanded = false, shownAtElapsed = HIDDEN_AT),
        )
    }

    /** API 错误后用户点“重试”：跳过等待，马上补一次判定。 */
    fun retryCheck() = post {
        val session = state.session ?: return@post
        if (session.checkInFlight) return@post
        if (!state.screenUsable || state.foregroundApp != session.app || state.prompt != null) return@post
        val notice = state.notice
        if ((notice is Notice.Warning && !notice.collapsed) ||
            (notice is Notice.Intercept && !notice.collapsed)
        ) {
            return@post
        }
        state = state.copy(
            session = session.copy(nextCheckAtElapsed = clock.now()),
            lastError = state.lastError?.copy(expanded = false, shownAtElapsed = HIDDEN_AT),
        )
    }

    fun changePurpose() = post {
        val session = state.session ?: return@post
        val app = session.app
        val inFront = state.screenUsable && state.foregroundApp == app
        endSessionInternal(session, END_PURPOSE_CHANGED)
        val now = clock.now()
        val cooldown = state.cooldowns[app]
        if (inFront && state.prompt == null && (cooldown == null || cooldown.untilElapsed <= now)) {
            showPrompt(app, now)
        }
    }

    fun completeCheck(sessionId: Long, outcome: CheckOutcome) = post {
        applyOutcomeInternal(sessionId, outcome)
    }

    fun onSettingsChanged() = post {
        val cfg = settings()
        if (state.providerHealth == ProviderHealth.ERROR) {
            // 改设置（通常是修地址/密钥/网络）后立即允许重试，不等窗口过期。
            state = state.copy(
                providerHealth = ProviderHealth.UNKNOWN,
                providerDownSince = null,
                lastError = null,
            )
        }
        state.session?.let { if (it.app !in cfg.selectedApps) endSessionInternal(it, END_DESELECTED) }
        val prompt = state.prompt ?: return@post
        if (prompt.app !in cfg.selectedApps) {
            cancelPromptInternal(home = false)
        } else if (prompt.modelConfigured != cfg.modelConfigured) {
            state = state.copy(prompt = prompt.copy(modelConfigured = cfg.modelConfigured))
        }
    }

    private inline fun post(crossinline block: suspend () -> Unit) {
        scope.launch {
            block()
            settle()
        }
    }

    private fun handleForeground(pkg: String?) {
        if (pkg == null) return
        val prompt = state.prompt
        if (prompt != null && pkg != prompt.app && pkg != ownPackage) cancelPromptInternal(home = false)
        state = state.copy(foregroundApp = pkg)
        if (pkg == ownPackage || state.prompt != null) return
        val session = state.session
        if (session != null && session.app == pkg) return
        if (pkg !in settings().selectedApps) return
        val now = clock.now()
        val cooldown = state.cooldowns[pkg]
        if (cooldown != null && cooldown.untilElapsed > now) {
            state = state.copy(
                cooldownPulseApp = pkg,
                cooldownPulseUntilElapsed = now + Timing.COOLDOWN_PULSE_MS,
            )
            log("cooldown hit: $pkg")
            host?.goHome()
        } else {
            // 判定后端不可用期间形同冷却：进入即 HOME，不发目的卡；
            // 只在“进入时”判断，重试窗口过后自动放行一次新的会话。
            val downSince = state.providerDownSince
            if (state.providerHealth == ProviderHealth.ERROR && downSince != null) {
                if (now < downSince + Timing.PROVIDER_RETRY_MS) {
                    state = state.copy(
                        lastError = state.lastError?.copy(expanded = true, shownAtElapsed = now),
                        islandExpanded = false,
                    )
                    log("provider unavailable: blocked $pkg")
                    host?.goHome()
                    return
                }
                state = state.copy(
                    providerHealth = ProviderHealth.UNKNOWN,
                    providerDownSince = null,
                )
            }
            showPrompt(pkg, now)
        }
    }

    private fun handleScreen(usable: Boolean) {
        if (state.screenUsable == usable) return
        state = state.copy(screenUsable = usable)
        if (!usable) {
            cancelPromptInternal(home = false)
            state = state.copy(islandExpanded = false)
        }
    }

    private fun showPrompt(app: String, now: Long) {
        val cfg = settings()
        state = state.copy(
            prompt = Prompt(app, now, now + Timing.PROMPT_TIMEOUT_MS, cfg.modelConfigured),
            islandExpanded = false,
            lastError = null,
        )
        log("prompt for $app")
    }

    private fun cancelPromptInternal(home: Boolean) {
        if (state.prompt == null) return
        state = state.copy(prompt = null)
        if (home) host?.goHome()
    }

    private suspend fun handleSubmit(raw: String) {
        val prompt = state.prompt ?: return
        val purpose = raw.trim()
        if (purpose.isEmpty() || purpose.length > Timing.PURPOSE_MAX_LEN) return
        if (!settings().modelConfigured) return
        state.session?.let { endSessionInternal(it, END_REPLACED) }
        val now = clock.now()
        val id = store.startSession(prompt.app, appNameOf(prompt.app), purpose, wallClock())
        state = state.copy(
            prompt = null,
            foregroundApp = prompt.app,
            islandExpanded = false,
            session = Session(
                id = id,
                app = prompt.app,
                purpose = purpose,
                startedAtElapsed = now,
                foregroundSince = now,
                foregroundMs = 0,
                nextCheckAtElapsed = now + settings().firstCheckMs,
            ),
        )
        log("session $id started for ${prompt.app}")
    }

    private fun endSessionInternal(session: Session, reason: String) {
        val now = clock.now()
        val final = session.copy(
            foregroundMs = session.foregroundMillis(now),
            foregroundSince = null,
            checkInFlight = false,
        )
        scope.launch { store.endSession(final, reason, wallClock()) }
        var next = state.copy(session = null, islandExpanded = false)
        // 后端不可用时保留错误上下文：进入拦截需要它来弹出可操作的错误卡。
        if (next.providerHealth != ProviderHealth.ERROR) next = next.copy(lastError = null)
        if (next.notice is Notice.Warning) next = next.copy(notice = null)
        state = next
        log("session ${session.id} ended: $reason")
    }

    private fun applySuspension(now: Long) {
        val session = state.session ?: return
        val present = state.screenUsable && state.foregroundApp == session.app
        if (!present && session.suspendedSince == null) {
            val paused = session.copy(
                suspendedSince = now,
                foregroundMs = session.foregroundMillis(now),
                foregroundSince = null,
            )
            state = state.copy(session = paused)
            if (state.notice is Notice.Warning) state = state.copy(notice = null)
            if (state.islandExpanded) state = state.copy(islandExpanded = false)
            persist(paused)
        } else if (present && session.suspendedSince != null) {
            val away = now - session.suspendedSince
            val due = session.nextCheckAtElapsed + away
            val resumed = session.copy(
                suspendedSince = null,
                foregroundSince = now,
                nextCheckAtElapsed = if (due > now) due else now + Timing.RESUME_CHECK_DELAY_MS,
            )
            state = state.copy(session = resumed)
            persist(resumed)
        }
    }

    private fun isCapturable(session: Session): Boolean {
        val notice = state.notice
        val noticeBlocking = (notice is Notice.Warning && !notice.collapsed) ||
            (notice is Notice.Intercept && !notice.collapsed)
        return session.suspendedSince == null &&
            state.screenUsable &&
            state.foregroundApp == session.app &&
            !state.occluded &&
            state.prompt == null &&
            !state.islandExpanded &&
            !state.errorCardVisible(clock.now()) &&
            !noticeBlocking
    }

    private fun maybeStartCheck(now: Long) {
        val session = state.session ?: return
        if (session.checkInFlight || !isCapturable(session) || now < session.nextCheckAtElapsed) return
        val cfg = settings()
        if (!cfg.modelConfigured) return
        val day = dayKey()
        val used = if (state.budget.day == day) state.budget.used else 0
        val budget = BudgetState(day, used, cfg.dailyLimit, used >= cfg.dailyLimit)
        state = state.copy(budget = budget)
        if (budget.blocked) return
        val next = budget.copy(used = used + 1)
        state = state.copy(
            session = session.copy(checkInFlight = true, checkStartedAtElapsed = now),
            budget = next,
        )
        scope.launch { store.saveBudget(day, next.used) }
        log("check ${session.checks + 1} on ${session.app}")
        host?.startCheck(session.id, session.purpose)
    }

    private fun applyOutcomeInternal(sessionId: Long, outcome: CheckOutcome) {
        val session = state.session
        if (session == null || session.id != sessionId || !session.checkInFlight) {
            log("outcome dropped: stale session")
            return
        }
        val now = clock.now()
        val present = session.suspendedSince == null &&
            state.screenUsable &&
            state.foregroundApp == session.app
        if (!present) {
            state = state.copy(
                session = session.copy(
                    checkInFlight = false,
                    nextCheckAtElapsed = now + Timing.RESUME_CHECK_DELAY_MS,
                ),
            )
            log("outcome dropped: session no longer in foreground")
            return
        }
        when (outcome) {
            is CheckOutcome.Failed -> {
                val cfg = settings()
                val failures = session.failures + 1
                val thresholdReached = failures >= Timing.FAILURES_BEFORE_ERROR
                val retry = if (thresholdReached) {
                    cfg.checkIntervalMs
                } else {
                    Timing.FAILURE_RETRY_MS
                }
                // 截图失败是页面/系统层的局部问题，不代表判定后端不可用，不参与进入拦截。
                val providerKind = outcome.category != ERROR_CAPTURE &&
                    outcome.category != ERROR_NOT_CONFIGURED
                state = state.copy(
                    session = session.copy(
                        checkInFlight = false,
                        failures = failures,
                        nextCheckAtElapsed = now + retry,
                    ),
                    providerHealth = if (thresholdReached) {
                        ProviderHealth.ERROR
                    } else {
                        state.providerHealth
                    },
                    providerDownSince = if (thresholdReached && providerKind) {
                        state.providerDownSince ?: now
                    } else {
                        state.providerDownSince
                    },
                    islandExpanded = false,
                    lastError = CheckError(outcome.category, failures, now),
                )
                record(session.id, outcome, null, null)
                log("check failed: ${outcome.category}")
            }

            is CheckOutcome.Judged -> {
                val cfg = settings()
                val threshold = cfg.strictness.threshold
                val effective = if (outcome.verdict == Verdict.OFF_TASK && outcome.confidence < threshold) {
                    Verdict.UNCLEAR
                } else {
                    outcome.verdict
                }
                // 判定沿用固定节拍：从上一轮“应检时刻”再走一个间隔，不受请求耗时影响；
                // 只有上一轮判定刚好拖过间隔时才用最小间隔兜底。
                // 偏航警告不会让自己提前或延后下一次判定。
                val counted = session.copy(
                    checkInFlight = false,
                    checks = session.checks + 1,
                    failures = 0,
                    nextCheckAtElapsed = maxOf(
                        session.nextCheckAtElapsed + cfg.checkIntervalMs,
                        now + Timing.MIN_CHECK_GAP_MS,
                    ),
                )
                record(
                    session.id,
                    outcome,
                    effective,
                    if (effective == Verdict.OFF_TASK) {
                        if (session.streak == 0) CONSEQUENCE_WARNING else CONSEQUENCE_INTERCEPT
                    } else {
                        null
                    },
                )
                when (effective) {
                    Verdict.ON_TASK -> {
                        val back = counted.copy(streak = 0)
                        state = state.copy(
                            session = back,
                            providerHealth = ProviderHealth.OK,
                            providerDownSince = null,
                            lastError = null,
                        )
                        if (state.notice is Notice.Warning) state = state.copy(notice = null)
                        persist(back)
                    }

                    Verdict.OFF_TASK -> if (session.streak == 0) {
                        val warned = counted.copy(streak = 1, warnings = session.warnings + 1)
                        state = state.copy(
                            session = warned,
                            providerHealth = ProviderHealth.OK,
                            providerDownSince = null,
                            lastError = null,
                            islandExpanded = false,
                            notice = Notice.Warning(
                                session.purpose,
                                shownAtElapsed = now,
                            ),
                        )
                        persist(warned)
                        log("off_task: warning")
                    } else {
                        interceptInternal(counted, now)
                    }

                    Verdict.UNCLEAR -> {
                        state = state.copy(
                            session = counted,
                            providerHealth = ProviderHealth.OK,
                            providerDownSince = null,
                            lastError = null,
                        )
                        persist(counted)
                    }
                }
            }
        }
    }

    private fun interceptInternal(session: Session, now: Long) {
        val cfg = settings()
        val final = session.copy(
            streak = 2,
            intercepts = session.intercepts + 1,
            foregroundMs = session.foregroundMillis(now),
            foregroundSince = null,
            checkInFlight = false,
        )
        scope.launch { store.endSession(final, END_INTERCEPTED, wallClock()) }
        val cooldowns = state.cooldowns +
            (session.app to Cooldown(session.app, now + cfg.cooldownMs, END_INTERCEPTED))
        scope.launch { store.saveCooldowns(cooldowns.mapValues { it.value.untilElapsed }) }
        state = state.copy(
            session = null,
            cooldowns = cooldowns,
            notice = Notice.Intercept(session.app, session.purpose, now, lockMs = cfg.cooldownMs),
            islandExpanded = false,
            providerHealth = ProviderHealth.OK,
            providerDownSince = null,
            lastError = null,
        )
        log("off_task twice: intercept ${session.app}")
        host?.goHome()
    }

    private fun expireCooldowns(now: Long) {
        val expired = state.cooldowns.filterValues { it.untilElapsed <= now }
        if (expired.isEmpty()) return
        val remaining = state.cooldowns - expired.keys
        state = state.copy(cooldowns = remaining)
        val notice = state.notice
        if (notice is Notice.Intercept && notice.app in expired) state = state.copy(notice = null)
        scope.launch { store.saveCooldowns(remaining.mapValues { it.value.untilElapsed }) }
    }

    private fun persist(session: Session) {
        scope.launch { store.updateSession(session, wallClock()) }
    }

    private fun record(sessionId: Long, outcome: CheckOutcome, effective: Verdict?, consequence: String?) {
        scope.launch { store.recordVerdict(sessionId, wallClock(), outcome, effective, consequence) }
    }

    private fun settle() {
        val now = clock.now()
        val grace = settings().suspendGraceMs
        state.prompt?.let { if (now >= it.expiresAtElapsed) cancelPromptInternal(home = true) }
        state.session?.let { session ->
            session.suspendedSince?.let { since ->
                if (now >= since + grace) endSessionInternal(session, END_LEFT)
            }
        }
        state.session?.let { session ->
            if (session.checkInFlight && now >= session.checkStartedAtElapsed + Timing.CHECK_WATCHDOG_MS) {
                log("check watchdog fired")
                applyOutcomeInternal(session.id, CheckOutcome.Failed(ERROR_TIMEOUT))
            }
        }
        expireCooldowns(now)
        applySuspension(now)
        if (state.session == null && state.notice is Notice.Warning) state = state.copy(notice = null)
        maybeStartCheck(now)
        _runtime.value = state
        armTimers()
    }

    private fun armTimers() {
        timerJob?.cancel()
        val now = clock.now()
        var next = Long.MAX_VALUE

        fun consider(deadline: Long) {
            if (deadline > now && deadline < next) next = deadline
        }

        state.prompt?.let { consider(it.expiresAtElapsed) }
        state.session?.let { session ->
            session.suspendedSince?.let { consider(it + settings().suspendGraceMs) }
            if (session.checkInFlight) {
                consider(session.checkStartedAtElapsed + Timing.CHECK_WATCHDOG_MS)
            } else {
                consider(session.nextCheckAtElapsed)
                if (now >= session.nextCheckAtElapsed) consider(now + 60_000L)
            }
        }
        state.cooldowns.values.forEach { consider(it.untilElapsed) }
        if (next == Long.MAX_VALUE) return
        timerJob = scope.launch {
            delay(next - clock.now())
            settle()
        }
    }
}
