package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Mike's Flip 7 on 1.6.87 (13 Dec 2026): locking the phone with a Space open turned every window into App closed. The
 * log showed each window's display with its task still there but none visible (tasks=1, visibleTasks=0), the state
 * Android leaves apps in while the phone is locked.
 */
class PhoneLockPanelsTest {
    private val hidden = DisplayTasks(tasks = 1, visibleTasks = 0, topActivities = 1)
    private val running = DisplayTasks(tasks = 1, visibleTasks = 1, topActivities = 1)
    private val gone = DisplayTasks(0, 0, 0)

    @Test
    fun aLockedPhoneNeverClosesAWindow() {
        val d = EmptyPanelDetector(graceMs = 3000, confirmChecks = 2)
        d.launched(0)
        assertFalse(d.sample(running, 4000))
        // Locked: the app's task is hidden, check after check.
        for (t in 5000L..60_000L step 1500) assertFalse(d.sample(hidden, t, locked = true))
    }

    @Test
    fun afterUnlockTheAppGetsTheGraceToShowAgain() {
        val d = EmptyPanelDetector(graceMs = 3000, confirmChecks = 2)
        d.launched(0)
        assertFalse(d.sample(hidden, 10_000, locked = true))
        // Just unlocked: still hidden for a moment while Android resumes it.
        assertFalse(d.sample(hidden, 11_500))
        assertFalse(d.sample(hidden, 13_000))
        assertFalse(d.sample(running, 14_000))
    }

    @Test
    fun anAppThatReallyClosedAfterTheUnlockStillShowsAppClosed() {
        val d = EmptyPanelDetector(graceMs = 3000, confirmChecks = 2)
        d.launched(0)
        assertFalse(d.sample(hidden, 10_000, locked = true))
        assertFalse(d.sample(gone, 11_000))
        assertFalse(d.sample(gone, 15_000))
        assertTrue(d.sample(gone, 16_500))
    }

    @Test
    fun unlockedTheOldRuleHolds() {
        val d = EmptyPanelDetector(graceMs = 0, confirmChecks = 2)
        assertFalse(d.sample(hidden, 1))
        assertTrue(d.sample(hidden, 2))
    }
}
