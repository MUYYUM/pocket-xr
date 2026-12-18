package com.hayeco.flipspaces.core

import com.hayeco.flipspaces.core.AfterUpdate.UNKNOWN_BOOT_COUNT
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AfterUpdateTest {
    private val boot = 1_765_400_000_000L

    @Test
    fun runningWhenTheUpdateCameStartsAgain() {
        assertTrue(AfterUpdate.restarts(wasRunning = true, notedBootCount = 42, nowBootCount = 42, notedBootTimeMs = boot, nowBootTimeMs = boot + 300))
    }

    @Test
    fun notRunningStartsNothing() {
        // Crr66: exited (the stop cleared the note), or never opened since a restart.
        assertFalse(AfterUpdate.restarts(wasRunning = false, notedBootCount = 42, nowBootCount = 42, notedBootTimeMs = boot, nowBootTimeMs = boot))
    }

    @Test
    fun aNoteFromBeforeARestartStartsNothing() {
        // The restart ended the process without the service's stop, so the note says running; the boot count tells.
        assertFalse(AfterUpdate.restarts(wasRunning = true, notedBootCount = 41, nowBootCount = 42, notedBootTimeMs = boot, nowBootTimeMs = boot))
    }

    @Test
    fun withoutABootCountTheBootTimeDecides() {
        val u = UNKNOWN_BOOT_COUNT
        assertTrue(AfterUpdate.restarts(true, u, u, boot, boot + AfterUpdate.SAME_BOOT_SLACK_MS))
        assertTrue(AfterUpdate.restarts(true, 42, u, boot, boot - 2_000))
        assertFalse(AfterUpdate.restarts(true, u, u, boot, boot + 3_600_000))
        assertFalse(AfterUpdate.restarts(true, u, u, 0L, 0L))
    }
}
