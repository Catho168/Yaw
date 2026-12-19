package com.mengark.yaw.session

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionEngineTest {

    private class FakeHost : EngineHost {
        var homes = 0
        val checks = mutableListOf<Pair<Long, String>>()

        override fun goHome() {
            homes++
        }

        override fun startCheck(sessionId: Long, purpose: String) {
            checks += sessionId to purpose
        }
    }

    private class FakeStore : SessionStore {
        var nextId = 1L
        val ended = mutableListOf<Pair<Long, String>>()
        val verdicts = mutableListOf<Triple<Long, CheckOutcome, Verdict?>>()
        val consequences = mutableListOf<String?>()
        var savedCooldowns: Map<String, Long>? = null
        var savedBudget: Pair<String, Int>? = null

        override suspend fun startSession(app: String, appName: String, purpose: String, wallNow: Long): Long =
            nextId++

        override suspend fun updateSession(session: Session, wallNow: Long) = Unit

        override suspend fun endSession(session: Session, endReason: String, wallNow: Long) {
            ended += session.id to endReason
        }

        override suspend fun recordVerdict(
            sessionId: Long,
            wallNow: Long,
            outcome: CheckOutcome,
            effective: Verdict?,
            consequence: String?,
        ) {
            verdicts += Triple(sessionId, outcome, effective)
            consequences += consequence
        }

        override suspend fun saveCooldowns(untilElapsed: Map<String, Long>) {
            savedCooldowns = untilElapsed
        }

        override suspend fun saveBudget(day: String, used: Int) {
            savedBudget = day to used
        }
    }

    private var cfg = defaults()

    private lateinit var host: FakeHost
    private lateinit var store: FakeStore

    private fun defaults() = EngineSettings(
        selectedApps = setOf(A, B),
        strictness = Strictness.STANDARD,
        firstCheckMs = 90_000L,
        modelConfigured = true,
        dailyLimit = 200,
    )

    private fun TestScope.create(cooldowns: Map<String, Long> = emptyMap()): SessionEngine {
        host = FakeHost()
        store = FakeStore()
        val engine = SessionEngine(
            scope = backgroundScope,
            clock = { testScheduler.currentTime },
            wallClock = { 1_700_000_000_000L + testScheduler.currentTime },
            dayKey = { "2026-11-25" },
            ownPackage = SELF,
            store = store,
            settings = { cfg },
            appNameOf = { "App $it" },
            cooldownsAtStart = cooldowns,
        )
        engine.attach(host)
        return engine
    }

    /** Runs tasks scheduled at the current virtual time only. */
    private fun TestScope.pump() = runCurrent()

    /** Advances the virtual clock to the deadline and runs the tasks firing at it. */
    private fun TestScope.advance(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    private fun TestScope.start(engine: SessionEngine, app: String = A, purpose: String = "查资料") {
        engine.onAppForeground(app)
        pump()
        engine.submitPrompt(purpose)
        pump()
    }

    private fun TestScope.dueCheck(engine: SessionEngine): Session {
        var guard = 0
        while (engine.current.session?.checkInFlight != true) {
            assertTrue("check never became due", guard++ < 5_000)
            advance(1_000L)
        }
        return engine.current.session!!
    }

    private fun TestScope.runCheck(
        engine: SessionEngine,
        verdict: Verdict,
        confidence: Double = 0.9,
    ) {
        val session = dueCheck(engine)
        engine.completeCheck(
            session.id,
            CheckOutcome.Judged(verdict, confidence, "reason", "openai", "vl", 1200L),
        )
        pump()
    }

    private fun TestScope.failCheck(engine: SessionEngine, category: String = ERROR_NETWORK) {
        val session = dueCheck(engine)
        engine.completeCheck(session.id, CheckOutcome.Failed(category))
        pump()
    }

    @Test
    fun firstScreenBehaviour_promptOnlyForSelectedApps() = runTest {
        val engine = create()
        engine.onAppForeground("com.other")
        pump()
        assertNull(engine.current.prompt)

        engine.onAppForeground(A)
        pump()
        assertEquals(A, engine.current.prompt?.app)
        assertEquals(0, host.homes)
    }

    @Test
    fun blankPurposeCannotStart() = runTest {
        val engine = create()
        engine.onAppForeground(A)
        pump()
        engine.submitPrompt("   ")
        pump()
        assertNotNull(engine.current.prompt)
        assertNull(engine.current.session)
    }

    @Test
    fun longPurposeCannotStart() = runTest {
        val engine = create()
        engine.onAppForeground(A)
        pump()
        engine.submitPrompt("字".repeat(81))
        pump()
        assertNotNull(engine.current.prompt)
        engine.submitPrompt("字".repeat(80))
        pump()
        assertNull(engine.current.prompt)
        assertNotNull(engine.current.session)
    }

    @Test
    fun firstCheckAt90sThenEvery180s() = runTest {
        val engine = create()
        start(engine)
        advance(89_000L)
        assertEquals(0, host.checks.size)
        advance(1_000L)
        assertEquals(1, host.checks.size)
        assertEquals(1L to "查资料", host.checks[0])

        runCheck(engine, Verdict.ON_TASK)
        advance(179_000L)
        assertEquals(1, host.checks.size)
        advance(1_000L)
        assertEquals(2, host.checks.size)
        runCheck(engine, Verdict.ON_TASK)
        advance(180_000L)
        assertEquals(3, host.checks.size)
    }

    @Test
    fun firstCheckOption180s() = runTest {
        cfg = defaults().copy(firstCheckMs = 180_000L)
        val engine = create()
        start(engine)
        advance(179_000L)
        assertEquals(0, host.checks.size)
        advance(1_000L)
        assertEquals(1, host.checks.size)
    }

    @Test
    fun configurableCheckInterval() = runTest {
        cfg = defaults().copy(checkIntervalMs = 60_000L)
        val engine = create()
        start(engine)
        advance(90_000L)
        assertEquals(1, host.checks.size)
        runCheck(engine, Verdict.ON_TASK)
        advance(59_000L)
        assertEquals(1, host.checks.size)
        advance(1_000L)
        assertEquals(2, host.checks.size)
    }

    @Test
    fun configurableCooldownDrivesInterceptLock() = runTest {
        cfg = defaults().copy(cooldownMs = 120_000L)
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.acknowledge()
        pump()
        runCheck(engine, Verdict.OFF_TASK)

        val notice = engine.current.notice as Notice.Intercept
        assertEquals(120_000L, notice.lockMs)
        val until = engine.current.cooldowns[A]!!.untilElapsed
        assertEquals(testScheduler.currentTime + 120_000L, until)

        engine.dismissIntercept()
        pump()
        engine.onAppForeground("com.other")
        pump()
        engine.onAppForeground(A)
        pump()
        assertNull(engine.current.prompt)

        advance(until - testScheduler.currentTime - 1_000L)
        assertNotNull(engine.current.cooldowns[A])
        advance(1_000L)
        assertNull(engine.current.cooldowns[A])
    }

    @Test
    fun configurableSuspendGrace() = runTest {
        cfg = defaults().copy(suspendGraceMs = 60_000L)
        val engine = create()
        start(engine)
        engine.onAppForeground("com.other")
        pump()
        advance(59_000L)
        assertNotNull(engine.current.session)
        advance(1_000L)
        assertNull(engine.current.session)
        assertEquals(END_LEFT, store.ended.single().second)
    }

    /**
     * 第一次判定偏航后，下一次判定仍按固定节拍：首检 90s + 间隔 180s = 会话开始后 270s。
     * 警告卡保持到“知道了”，确认本身不改变下一次判定时刻。
     */
    @Test
    fun offTaskWarningKeepsNextCheckOnCadence() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        assertTrue(engine.current.notice is Notice.Warning)
        val nextDue = engine.current.session!!.nextCheckAtElapsed
        assertEquals(90_000L + Timing.CHECK_INTERVAL_MS, nextDue)

        // 警告卡不会自动收回；确认之后下一次判定仍按原节拍。
        advance(30_000L)
        val kept = engine.current.notice
        assertTrue(kept is Notice.Warning && !kept.collapsed)
        engine.acknowledge()
        pump()
        assertEquals(nextDue, engine.current.session!!.nextCheckAtElapsed)

        // 监控卡展开后不会自己收起，也不再偷偷占掉一次判定。
        // 展开窗口整体落在下一次判定前 1s，避免推进越过判定时刻。
        advance(nextDue - testScheduler.currentTime - Timing.ISLAND_STAY_MS - 1_000L)
        engine.toggleIsland()
        advance(Timing.ISLAND_STAY_MS)
        assertEquals(nextDue, engine.current.session!!.nextCheckAtElapsed)
        assertTrue(engine.current.islandUi(testScheduler.currentTime) is IslandUi.Monitoring)
        engine.collapseIsland()
        pump()

        advance((nextDue - testScheduler.currentTime - 1_000L).coerceAtLeast(0L))
        assertEquals(1, host.checks.size)
        advance(1_000L)
        assertEquals(2, host.checks.size)
        // 两轮判定同属一个会话，sessionId 都是 1。
        assertEquals(1L to "查资料", host.checks[1])
    }

    @Test
    fun noCheckWhileAwayOrScreenOff() = runTest {
        val engine = create()
        start(engine)
        advance(60_000L)
        engine.onAppForeground("com.other")
        pump()
        advance(120_000L)
        assertEquals(0, host.checks.size)
        assertTrue(engine.current.session!!.suspendedSince != null)

        engine.onAppForeground(A)
        pump()
        advance(29_000L)
        assertEquals(0, host.checks.size)
        advance(1_000L)
        assertEquals(1, host.checks.size)

        runCheck(engine, Verdict.ON_TASK)
        engine.onScreenUsable(false)
        pump()
        advance(200_000L)
        assertEquals(1, host.checks.size)
    }

    @Test
    fun overdueCheckRuns15sAfterResuming() = runTest {
        val engine = create()
        start(engine)
        advance(89_000L)
        engine.onOcclusion(true)
        pump()
        advance(11_000L)
        engine.onAppForeground("com.other")
        pump()
        engine.onOcclusion(false)
        pump()
        advance(30_000L)
        engine.onAppForeground(A)
        pump()
        advance(14_000L)
        assertEquals(0, host.checks.size)
        advance(1_000L)
        assertEquals(1, host.checks.size)
    }

    @Test
    fun suspensionPausesTheSchedule() = runTest {
        val engine = create()
        start(engine)
        advance(30_000L)
        engine.onAppForeground("com.other")
        pump()
        advance(60_000L)
        engine.onAppForeground(A)
        pump()
        advance(59_000L)
        assertEquals(0, host.checks.size)
        advance(1_000L)
        assertEquals(1, host.checks.size)
    }

    @Test
    fun leavingOver3MinutesEndsSessionSilently() = runTest {
        val engine = create()
        start(engine)
        advance(10_000L)
        engine.onAppForeground("com.other")
        pump()
        advance(179_000L)
        assertNotNull(engine.current.session)
        advance(1_000L)
        assertNull(engine.current.session)
        assertEquals(1L to END_LEFT, store.ended.single())
        assertEquals(0, host.homes)
        assertEquals(IslandUi.Hidden, engine.current.islandUi(testScheduler.currentTime))
    }

    @Test
    fun returningWithin3MinutesResumes() = runTest {
        val engine = create()
        start(engine)
        engine.onAppForeground("com.other")
        pump()
        advance(100_000L)
        engine.onAppForeground(A)
        pump()
        assertNull(engine.current.session!!.suspendedSince)

        engine.onAppForeground("com.other")
        pump()
        advance(179_000L)
        assertNotNull(engine.current.session)
        advance(1_000L)
        assertNull(engine.current.session)
        assertEquals(END_LEFT, store.ended.single().second)
    }

    @Test
    fun offTaskOnceWarnsThenSecondIntercepts() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        val warned = engine.current.session!!
        assertEquals(1, warned.streak)
        assertEquals(1, warned.warnings)
        val notice = engine.current.notice as Notice.Warning
        assertEquals("查资料", notice.purpose)
        assertEquals(0, host.homes)

        engine.acknowledge()
        pump()
        runCheck(engine, Verdict.OFF_TASK)
        assertNull(engine.current.session)
        assertEquals(1, host.homes)
        assertEquals(1L to END_INTERCEPTED, store.ended.single())
        val cooldown = engine.current.cooldowns[A]!!
        assertEquals(testScheduler.currentTime + Timing.COOLDOWN_MS, cooldown.untilElapsed)
        assertTrue(engine.current.notice is Notice.Intercept)
    }

    @Test
    fun acknowledgeKeepsStreakSoNextOffTaskIntercepts() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.acknowledge()
        pump()
        assertNull(engine.current.notice)
        assertEquals(1, engine.current.session!!.streak)

        runCheck(engine, Verdict.OFF_TASK)
        assertNull(engine.current.session)
        assertEquals(1, host.homes)
        assertTrue(engine.current.notice is Notice.Intercept)
    }

    @Test
    fun onTaskResetsStreak() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.acknowledge()
        pump()
        runCheck(engine, Verdict.ON_TASK)
        assertEquals(0, engine.current.session!!.streak)
        assertNull(engine.current.notice)

        runCheck(engine, Verdict.OFF_TASK)
        assertNotNull(engine.current.session)
        assertEquals(0, host.homes)
        assertEquals(1, engine.current.session!!.streak)
        assertNotNull(engine.current.notice)
    }

    @Test
    fun unclearBetweenTwoOffTasksStillCountsAsConsecutive() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.acknowledge()
        pump()
        runCheck(engine, Verdict.UNCLEAR)
        assertEquals(1, engine.current.session!!.streak)
        runCheck(engine, Verdict.OFF_TASK)
        assertNull(engine.current.session)
        assertEquals(1, host.homes)
    }

    @Test
    fun lowConfidenceOffTaskIsUnclear() = runTest {
        cfg = defaults().copy(strictness = Strictness.STANDARD)
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK, confidence = 0.7)
        assertEquals(0, engine.current.session!!.streak)
        assertNull(engine.current.notice)
        assertEquals(Verdict.UNCLEAR, store.verdicts.single().third)

        cfg = cfg.copy(strictness = Strictness.STRICT)
        runCheck(engine, Verdict.OFF_TASK, confidence = 0.7)
        assertEquals(1, engine.current.session!!.streak)
        assertEquals(Verdict.OFF_TASK, store.verdicts.last().third)
    }

    @Test
    fun failuresNeverPunishAndShowErrorAfterThree() = runTest {        val engine = create()
        start(engine)
        failCheck(engine)
        failCheck(engine, ERROR_AUTH)
        assertEquals(120_000L, testScheduler.currentTime)
        assertEquals(0, engine.current.session!!.streak)
        assertEquals(ProviderHealth.UNKNOWN, engine.current.providerHealth)
        val t = testScheduler.currentTime
        assertEquals(IslandUi.Monitoring::class.java, engine.current.islandUi(t).javaClass)

        failCheck(engine, ERROR_PARSE)
        assertEquals(3, engine.current.session!!.failures)
        assertEquals(ProviderHealth.ERROR, engine.current.providerHealth)
        assertEquals(IslandUi.ErrorDot, engine.current.islandUi(testScheduler.currentTime))
        assertEquals(0, host.homes)

        runCheck(engine, Verdict.ON_TASK)
        assertEquals(ProviderHealth.OK, engine.current.providerHealth)
        assertEquals(0, engine.current.session!!.failures)
    }

    /** 后端连续失败后形同冷却：窗口内进入管控应用直接 HOME；窗口过后重新尝试，不永久拉黑。 */
    @Test
    fun providerDownBlocksEntryWithinRetryWindowThenAllowsFreshAttempt() = runTest {
        val engine = create()
        start(engine)
        failCheck(engine)
        failCheck(engine)
        failCheck(engine)
        assertEquals(ProviderHealth.ERROR, engine.current.providerHealth)
        assertNotNull(engine.current.providerDownSince)
        assertEquals(RingTone.ERROR, engine.current.ringVisual(testScheduler.currentTime)?.tone)

        val homesBefore = host.homes
        engine.onAppForeground(B)
        pump()
        assertNull(engine.current.prompt)
        assertEquals(homesBefore + 1, host.homes)
        assertTrue(engine.current.errorCardVisible(testScheduler.currentTime))
        assertEquals(ERROR_NETWORK, engine.current.lastError?.category)

        advance(Timing.PROVIDER_RETRY_MS + 1_000L)
        engine.onAppForeground(B)
        pump()
        assertEquals(B, engine.current.prompt?.app)
        assertEquals(ProviderHealth.UNKNOWN, engine.current.providerHealth)
        assertNull(engine.current.providerDownSince)
    }

    /** 截图失败是局部问题，不能把用户锁在管控应用外。 */
    @Test
    fun captureFailuresDoNotBlockEntry() = runTest {
        val engine = create()
        start(engine)
        failCheck(engine, ERROR_CAPTURE)
        failCheck(engine, ERROR_CAPTURE)
        failCheck(engine, ERROR_CAPTURE)
        assertEquals(ProviderHealth.ERROR, engine.current.providerHealth)
        assertNull(engine.current.providerDownSince)

        engine.onAppForeground(B)
        pump()
        assertEquals(B, engine.current.prompt?.app)
    }

    /** 改设置（修地址/密钥等）立即解除后端拦截。 */
    @Test
    fun settingsChangeClearsProviderBlock() = runTest {
        val engine = create()
        start(engine)
        failCheck(engine)
        failCheck(engine)
        failCheck(engine)
        assertEquals(ProviderHealth.ERROR, engine.current.providerHealth)

        engine.onSettingsChanged()
        pump()
        assertEquals(ProviderHealth.UNKNOWN, engine.current.providerHealth)
        assertNull(engine.current.providerDownSince)
        assertNull(engine.current.lastError)

        engine.onAppForeground(B)
        pump()
        assertEquals(B, engine.current.prompt?.app)
    }

    @Test
    fun outcomeIsDiscardedWhenSessionLeftForeground() = runTest {
        val engine = create()
        start(engine)
        advance(90_000L)
        assertEquals(1, host.checks.size)
        engine.onAppForeground("com.other")
        pump()
        engine.completeCheck(1L, CheckOutcome.Judged(Verdict.OFF_TASK, 0.95, "r", "p", "m", 1L))
        pump()
        assertEquals(0, engine.current.session!!.streak)
        assertEquals(0, engine.current.session!!.checks)
        assertTrue(store.verdicts.isEmpty())
        assertFalse(engine.current.session!!.checkInFlight)
    }

    @Test
    fun checkWatchdogRecoversFromSilentHost() = runTest {
        val engine = create()
        start(engine)
        advance(90_000L)
        assertTrue(engine.current.session!!.checkInFlight)
        advance(Timing.CHECK_WATCHDOG_MS)
        assertFalse(engine.current.session!!.checkInFlight)
        assertEquals(1, engine.current.session!!.failures)
        assertEquals(ERROR_TIMEOUT, (store.verdicts.single().second as CheckOutcome.Failed).category)
    }

    @Test
    fun cooldownReopenGoesHomeWithoutPromptAndExpires() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.acknowledge()
        pump()
        runCheck(engine, Verdict.OFF_TASK)
        engine.dismissIntercept()
        pump()
        val lock = engine.current.islandUi(testScheduler.currentTime)
        assertTrue(lock is IslandUi.CooldownLock)

        engine.onAppForeground("com.other")
        pump()
        engine.onAppForeground(A)
        pump()
        assertEquals(2, host.homes)
        assertNull(engine.current.prompt)
        assertTrue(engine.current.islandUi(testScheduler.currentTime) is IslandUi.CooldownLock)

        advance(Timing.COOLDOWN_MS - 1_000L)
        assertNotNull(engine.current.cooldowns[A])
        engine.onAppForeground("com.other")
        pump()
        engine.onAppForeground(A)
        pump()
        assertEquals(3, host.homes)
        assertNull(engine.current.prompt)

        advance(1_000L)
        assertNull(engine.current.cooldowns[A])
        assertNull(engine.current.notice)
        engine.onAppForeground("com.other")
        pump()
        engine.onAppForeground(A)
        pump()
        assertEquals(3, host.homes)
        assertEquals(A, engine.current.prompt?.app)
    }

    @Test
    fun cooldownSurvivesEngineRestartWithinBoot() = runTest {
        advance(10_000L)
        val engine = create(cooldowns = mapOf(A to 100_000L))
        pump()
        assertNotNull(engine.current.cooldowns[A])
        val expired = create(cooldowns = mapOf(A to 5_000L))
        pump()
        assertNull(expired.current.cooldowns[A])
    }

    @Test
    fun cooldownKeepsRunningWhileAnotherSessionIsMonitored() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.acknowledge()
        pump()
        runCheck(engine, Verdict.OFF_TASK)
        engine.dismissIntercept()
        pump()

        start(engine, B, "回消息")
        assertNotNull(engine.current.session)
        assertEquals(B, engine.current.session!!.app)
        assertTrue(engine.current.islandUi(testScheduler.currentTime) is IslandUi.Monitoring)
        assertNotNull(engine.current.cooldowns[A])

        engine.onAppForeground("com.other")
        pump()
        assertTrue(engine.current.islandUi(testScheduler.currentTime) is IslandUi.CooldownLock)

        advance(60_000L)
        engine.onAppForeground(B)
        pump()
        advance(Timing.COOLDOWN_MS - 60_000L)
        assertNull(engine.current.cooldowns[A])
        assertNotNull(engine.current.session)
        assertEquals(B, engine.current.session!!.app)
    }

    @Test
    fun switchingTargetPromptsAndReplacesOrKeepsOldSession() = runTest {
        val engine = create()
        start(engine, A)
        engine.onAppForeground(B)
        pump()
        assertEquals(B, engine.current.prompt?.app)
        assertEquals(A, engine.current.session!!.app)

        engine.cancelPrompt()
        pump()
        assertEquals(1, host.homes)
        assertTrue(store.ended.isEmpty())
        assertNotNull(engine.current.session)

        engine.onAppForeground(B)
        pump()
        assertEquals(B, engine.current.prompt?.app)
        engine.submitPrompt("回消息")
        pump()
        assertEquals(1L to END_REPLACED, store.ended.single())
        assertEquals(B, engine.current.session!!.app)
        assertEquals("回消息", engine.current.session!!.purpose)
    }

    @Test
    fun promptTimesOutAfter45sAndGoesHome() = runTest {
        val engine = create()
        engine.onAppForeground(A)
        pump()
        advance(44_000L)
        assertNotNull(engine.current.prompt)
        advance(1_000L)
        assertNull(engine.current.prompt)
        assertEquals(1, host.homes)
        assertNull(engine.current.session)
    }

    @Test
    fun leavingByHandCancelsPromptWithoutHome() = runTest {
        val engine = create()
        engine.onAppForeground(A)
        pump()
        engine.onAppForeground("com.other")
        pump()
        assertNull(engine.current.prompt)
        assertEquals(0, host.homes)
    }

    @Test
    fun screenOffCancelsPromptAndSuspendsSession() = runTest {
        val engine = create()
        engine.onAppForeground(A)
        pump()
        engine.onScreenUsable(false)
        pump()
        assertNull(engine.current.prompt)
        assertEquals(0, host.homes)

        engine.onScreenUsable(true)
        pump()
        start(engine)
        engine.onScreenUsable(false)
        pump()
        assertTrue(engine.current.session!!.suspendedSince != null)
        assertEquals(IslandUi.Hidden, engine.current.islandUi(testScheduler.currentTime))
        advance(180_000L)
        assertNull(engine.current.session)
    }

    @Test
    fun occlusionPausesCaptureOnly() = runTest {
        val engine = create()
        start(engine)
        advance(80_000L)
        engine.onOcclusion(true)
        pump()
        advance(30_000L)
        assertEquals(0, host.checks.size)
        assertNull(engine.current.session!!.suspendedSince)
        engine.onOcclusion(false)
        pump()
        assertEquals(1, host.checks.size)
    }

    @Test
    fun warningStaysUntilAcknowledged() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        val t0 = testScheduler.currentTime
        assertEquals(IslandUi.Warning::class.java, engine.current.islandUi(t0).javaClass)

        // 不会自动收回；点卡外/空白处的收回路径也动不了它。
        advance(60_000L)
        val kept = engine.current.notice
        assertTrue(kept is Notice.Warning && !kept.collapsed)
        engine.collapsePanels()
        pump()
        val still = engine.current.notice
        assertTrue(still is Notice.Warning && !still.collapsed)

        // 只有“知道了”能收回。
        engine.acknowledge()
        pump()
        assertNull(engine.current.notice)
    }

    @Test
    fun leavingHidesWarningButKeepsStreak() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.onAppForeground("com.other")
        pump()
        assertNull(engine.current.notice)
        assertEquals(1, engine.current.session!!.streak)
        engine.onAppForeground(A)
        pump()
        assertEquals(1, engine.current.session!!.streak)
    }

    @Test
    fun dailyBudgetStopsChecksAndShowsGreyDot() = runTest {
        cfg = defaults().copy(dailyLimit = 1)
        val engine = create()
        start(engine)
        advance(90_000L)
        assertEquals(1, host.checks.size)
        runCheck(engine, Verdict.ON_TASK)
        advance(180_000L)
        assertEquals(1, host.checks.size)
        assertTrue(engine.current.budget.blocked)
        assertEquals(IslandUi.ErrorDot, engine.current.islandUi(testScheduler.currentTime))
        assertNotNull(engine.current.session)
    }

    @Test
    fun unconfiguredModelBlocksStartAndChecks() = runTest {
        cfg = defaults().copy(modelConfigured = false)
        val engine = create()
        engine.onAppForeground(A)
        pump()
        assertEquals(false, engine.current.prompt!!.modelConfigured)
        engine.submitPrompt("查资料")
        pump()
        assertNull(engine.current.session)
        assertNotNull(engine.current.prompt)
    }

    @Test
    fun deselectingAppEndsItsSessionAndPrompt() = runTest {
        val engine = create()
        start(engine)
        engine.onAppForeground(B)
        pump()
        cfg = cfg.copy(selectedApps = setOf(B))
        engine.onSettingsChanged()
        pump()
        assertEquals(1L to END_DESELECTED, store.ended.single())
        assertNotNull(engine.current.prompt)

        cfg = cfg.copy(selectedApps = emptySet())
        engine.onSettingsChanged()
        pump()
        assertNull(engine.current.prompt)
        assertEquals(0, host.homes)
    }

    @Test
    fun serviceDisconnectEndsSessionKeepsCooldown() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.acknowledge()
        pump()
        runCheck(engine, Verdict.OFF_TASK)
        start(engine, B)
        engine.onServiceDisconnected()
        pump()
        assertNull(engine.current.session)
        assertEquals(END_SERVICE_STOPPED, store.ended.last().second)
        assertNotNull(engine.current.cooldowns[A])
        engine.onServiceConnected()
        pump()
        assertNull(engine.current.prompt)
    }

    @Test
    fun changePurposeEndsSessionAndAsksAgain() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        engine.changePurpose()
        pump()
        assertEquals(END_PURPOSE_CHANGED, store.ended.single().second)
        assertEquals(A, engine.current.prompt?.app)
        engine.submitPrompt("写周报")
        pump()
        assertEquals(0, engine.current.session!!.streak)
        assertEquals("写周报", engine.current.session!!.purpose)
    }

    @Test
    fun foregroundMillisExcludesTimeAway() = runTest {
        val engine = create()
        start(engine)
        advance(40_000L)
        engine.onAppForeground("com.other")
        pump()
        advance(100_000L)
        engine.onAppForeground(A)
        pump()
        advance(20_000L)
        assertEquals(60_000L, engine.current.session!!.foregroundMillis(testScheduler.currentTime))
    }

    @Test
    fun ownPackageDoesNotTriggerPromptButSuspendsSession() = runTest {
        val engine = create()
        engine.onAppForeground(SELF)
        pump()
        assertNull(engine.current.prompt)
        start(engine)
        engine.onAppForeground(SELF)
        pump()
        assertTrue(engine.current.session!!.suspendedSince != null)
        assertNull(engine.current.prompt)
    }

    @Test
    fun failureExposesActionableErrorAndRetryRunsImmediately() = runTest {
        val engine = create()
        start(engine)
        assertEquals(RingTone.MONITOR, engine.current.ringVisual(testScheduler.currentTime)?.tone)

        failCheck(engine)
        val error = engine.current.lastError
        assertNotNull(error)
        assertEquals(ERROR_NETWORK, error!!.category)
        assertTrue(engine.current.errorCardVisible(testScheduler.currentTime))
        // 单次失败不改变环色，也不惩罚。
        assertEquals(RingTone.MONITOR, engine.current.ringVisual(testScheduler.currentTime)?.tone)
        assertEquals(0, engine.current.session!!.streak)

        advance(Timing.ERROR_CARD_MS)
        assertFalse(engine.current.errorCardVisible(testScheduler.currentTime))
        engine.showError()
        pump()
        assertTrue(engine.current.lastError!!.expanded)
        assertTrue(engine.current.errorCardVisible(testScheduler.currentTime))

        engine.retryCheck()
        pump()
        assertTrue(engine.current.session!!.checkInFlight)
        assertEquals(2, host.checks.size)

        engine.completeCheck(
            engine.current.session!!.id,
            CheckOutcome.Judged(Verdict.ON_TASK, 0.9, "ok", "p", "m", 10L),
        )
        pump()
        assertNull(engine.current.lastError)
        assertEquals(RingTone.MONITOR, engine.current.ringVisual(testScheduler.currentTime)?.tone)
    }

    @Test
    fun ringTurnsYellowAfterFirstOffTaskAndRedOnLock() = runTest {
        val engine = create()
        start(engine)
        runCheck(engine, Verdict.OFF_TASK)
        assertEquals(RingTone.WARNING, engine.current.ringVisual(testScheduler.currentTime)?.tone)

        engine.acknowledge()
        pump()
        // 收起警告卡后黄色环仍在，streak 保持 1。
        assertEquals(RingTone.WARNING, engine.current.ringVisual(testScheduler.currentTime)?.tone)
        assertEquals(1, engine.current.session!!.streak)

        runCheck(engine, Verdict.OFF_TASK)
        val lock = engine.current.ringVisual(testScheduler.currentTime)
        assertNotNull(lock)
        assertEquals(RingTone.LOCKED, lock!!.tone)
        assertTrue(lock.countdownMs > 0L)
        assertNull(engine.current.session)
    }

    @Test
    fun suspendedRingIsDimmedAndErrorTurnsRingGray() = runTest {
        val engine = create()
        start(engine)
        engine.onAppForeground("com.other")
        pump()
        val suspended = engine.current.ringVisual(testScheduler.currentTime)
        assertNotNull(suspended)
        assertTrue(suspended!!.dimmed)

        engine.onAppForeground(A)
        pump()
        assertFalse(engine.current.ringVisual(testScheduler.currentTime)!!.dimmed)

        failCheck(engine)
        failCheck(engine, ERROR_AUTH)
        failCheck(engine, ERROR_PARSE)
        assertEquals(RingTone.ERROR, engine.current.ringVisual(testScheduler.currentTime)?.tone)
        assertEquals(ProviderHealth.ERROR, engine.current.providerHealth)
        assertEquals(0, host.homes)
    }

    companion object {
        private const val A = "app.a"
        private const val B = "app.b"
        private const val SELF = "com.mengark.yaw"
    }
}
