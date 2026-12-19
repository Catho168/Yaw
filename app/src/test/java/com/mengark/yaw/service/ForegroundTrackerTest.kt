package com.mengark.yaw.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ForegroundTrackerTest {

    @Test
    fun firstAppCommitsAfterDebounce() {
        val tracker = ForegroundTracker()
        assertEquals(TrackerResult.Pending(500L), tracker.onApplication(A, 0L))
        assertNull(tracker.current())
        assertEquals(TrackerResult.Pending(500L), tracker.settle(400L))
        assertEquals(TrackerResult.Committed(A), tracker.settle(500L))
        assertEquals(A, tracker.current())
    }

    @Test
    fun repeatedEventOfSameCandidateKeepsOriginalDeadline() {
        val tracker = ForegroundTracker()
        tracker.onApplication(A, 0L)
        assertEquals(TrackerResult.Pending(500L), tracker.onApplication(A, 200L))
        assertEquals(TrackerResult.Committed(A), tracker.settle(500L))
    }

    @Test
    fun switchingCandidateRestartsDebounce() {
        val tracker = ForegroundTracker()
        tracker.onApplication(A, 0L)
        assertEquals(TrackerResult.Pending(700L), tracker.onApplication(B, 200L))
        assertEquals(TrackerResult.Pending(700L), tracker.settle(500L))
        assertEquals(TrackerResult.Committed(B), tracker.settle(700L))
        assertEquals(B, tracker.current())
    }

    @Test
    fun returningToCommittedAppCancelsCandidate() {
        val tracker = ForegroundTracker()
        tracker.reset(A)
        assertEquals(TrackerResult.Pending(500L), tracker.onApplication(B, 0L))
        assertEquals(TrackerResult.Unchanged, tracker.onApplication(A, 100L))
        assertEquals(TrackerResult.Unchanged, tracker.settle(5_000L))
        assertEquals(A, tracker.current())
    }

    @Test
    fun unlockProtectionDropsEvents() {
        val tracker = ForegroundTracker()
        tracker.reset(A)
        tracker.onUnlock(1_000L)
        assertEquals(TrackerResult.Unchanged, tracker.onApplication(B, 1_200L))
        assertEquals(TrackerResult.Unchanged, tracker.settle(2_400L))
        assertEquals(A, tracker.current())

        assertEquals(TrackerResult.Pending(3_000L), tracker.onApplication(B, 2_500L))
        assertEquals(TrackerResult.Committed(B), tracker.settle(3_000L))
    }

    @Test
    fun lockDropsPendingCandidate() {
        val tracker = ForegroundTracker()
        tracker.reset(A)
        tracker.onApplication(B, 0L)
        tracker.onLock()
        assertEquals(TrackerResult.Unchanged, tracker.settle(5_000L))
        assertEquals(A, tracker.current())
    }

    @Test
    fun resetIsImmediateAndSkipsDebounce() {
        val tracker = ForegroundTracker()
        tracker.reset(A)
        assertEquals(A, tracker.current())
        assertEquals(TrackerResult.Pending(500L), tracker.onApplication(B, 0L))
    }

    private companion object {
        const val A = "app.a"
        const val B = "app.b"
    }
}