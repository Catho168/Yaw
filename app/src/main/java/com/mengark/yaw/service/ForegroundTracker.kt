package com.mengark.yaw.service

import com.mengark.yaw.session.Timing

/**
 * 前台应用判定：只处理"应用窗口成为 active"这一件事。
 * 遮挡、锁屏由引擎单独处理，这里不掺和，保持可单测。
 *
 * 去抖语义：候选应用必须稳定存在 [Timing.FOREGROUND_DEBOUNCE_MS] 才提交，
 * 期间若换成别的应用，重新计时。解锁后的 [Timing.UNLOCK_PROTECT_MS] 内丢弃所有事件，
 * 避免解锁瞬间桌面抖动被误判为"离开目标"。
 */
class ForegroundTracker {

    private var committed: String? = null
    private var candidate: String? = null
    private var candidateSince = 0L
    private var protectUntil = Long.MIN_VALUE

    fun current(): String? = committed

    fun onApplication(pkg: String, now: Long): TrackerResult {
        if (pkg == committed) {
            candidate = null
            return TrackerResult.Unchanged
        }
        if (now < protectUntil) return TrackerResult.Unchanged
        if (pkg == candidate) {
            val due = candidateSince + Timing.FOREGROUND_DEBOUNCE_MS
            return if (now >= due) commit(pkg) else TrackerResult.Pending(due)
        }
        candidate = pkg
        candidateSince = now
        return TrackerResult.Pending(now + Timing.FOREGROUND_DEBOUNCE_MS)
    }

    /** 时间到达 [TrackerResult.Pending] 给出的截止点时调用。 */
    fun settle(now: Long): TrackerResult {
        val pending = candidate ?: return TrackerResult.Unchanged
        if (pending == committed) return TrackerResult.Unchanged
        if (now < protectUntil) return TrackerResult.Unchanged
        if (now < candidateSince + Timing.FOREGROUND_DEBOUNCE_MS) {
            return TrackerResult.Pending(candidateSince + Timing.FOREGROUND_DEBOUNCE_MS)
        }
        return commit(pending)
    }

    fun onUnlock(now: Long) {
        protectUntil = now + Timing.UNLOCK_PROTECT_MS
        candidate = null
    }

    fun onLock() {
        candidate = null
    }

    /** 服务重连后重新建立基线，不做去抖。 */
    fun reset(pkg: String?) {
        committed = pkg
        candidate = null
    }

    private fun commit(pkg: String): TrackerResult {
        committed = pkg
        candidate = null
        return TrackerResult.Committed(pkg)
    }
}

sealed interface TrackerResult {
    data object Unchanged : TrackerResult

    /** 去抖完成，前台应用已变化。 */
    data class Committed(val app: String) : TrackerResult

    /** 候选应用尚未稳定，请在 [settleAtElapsed] 时再次调用 settle。 */
    data class Pending(val settleAtElapsed: Long) : TrackerResult
}
