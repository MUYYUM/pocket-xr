package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.61 (MrPopkorn, XREAL One + Eye on an S23 Ultra): opening Chrome made the Space miss frames, the guard blamed the
 * hand model, and hands ran on the CPU at 12 to 15 fps, about 200 ms late, while the Space still missed as many.
 */
class HandGpuGuard161Test {
    @Test fun aWindowOpeningIsNotBlamedOnABaselineLearnedWithoutIt() {
        val g = SpaceGpuGuard()
        // No window: 2.4 % missed with the hand model off the GPU, then fine on it.
        repeat(4) { assertNull(g.check(0.024, 0.5, handModelOnGpu = false, openWindows = 0)) }
        assertNull(g.check(0.02, 0.5, handModelOnGpu = true, openWindows = 0))
        // Chrome opens: one line at 4.5 %, over the old 3.9 % limit but under the 5 % of no baseline yet.
        assertNull(g.check(0.045, 6.0, handModelOnGpu = true, openWindows = 1))
        assertNull(g.check(0.045, 6.0, handModelOnGpu = true, openWindows = 1))
        assertEquals(null, g.baseline)
    }

    @Test fun aMoveThatDidNotHelpIsUndoneAndNotRepeated() {
        // His eyetest8 log, 23:00: 15 % twice with Chrome open, then 10.8 and 8.3 % with the hands on the CPU.
        val g = SpaceGpuGuard()
        assertNull(g.check(0.02, 0.5, handModelOnGpu = true, openWindows = 1))
        assertNull(g.check(0.15, 7.0, handModelOnGpu = true, openWindows = 1))
        val move = g.check(0.15, 7.0, handModelOnGpu = true, openWindows = 1)!!
        assertEquals(SpaceGpuGuard.Act.MOVE, move.act)
        assertNull(g.check(0.108, 7.0, handModelOnGpu = false, openWindows = 1))
        val back = g.check(0.083, 7.0, handModelOnGpu = false, openWindows = 1)!!
        assertEquals(SpaceGpuGuard.Act.RETURN, back.act)
        assertTrue(back.line.contains("not its doing"))
        assertTrue(g.blocked)
        // Back on the GPU with the same window: the same misses do not move it again.
        repeat(5) { assertNull(g.check(0.15, 7.0, handModelOnGpu = true, openWindows = 1)) }
        // The window closes: armed again.
        assertNull(g.check(0.15, 7.0, handModelOnGpu = true, openWindows = 0))
        assertFalse(g.blocked)
        assertEquals(SpaceGpuGuard.Act.MOVE, g.check(0.15, 7.0, handModelOnGpu = true, openWindows = 0)!!.act)
    }

    @Test fun aMoveThatHelpedStays() {
        val g = SpaceGpuGuard()
        g.check(0.15, 7.0, handModelOnGpu = true, openWindows = 0)
        assertEquals(SpaceGpuGuard.Act.MOVE, g.check(0.15, 7.0, handModelOnGpu = true, openWindows = 0)!!.act)
        assertNull(g.check(0.01, 0.2, handModelOnGpu = false, openWindows = 0))
        assertNull(g.check(0.01, 0.2, handModelOnGpu = false, openWindows = 0))
        assertFalse(g.blocked)
    }

    @Test fun theOldCallStillMovesAsBefore() {
        val g = SpaceGpuGuard()
        assertNull(g.window(0.10, 4.0, handModelOnGpu = true))
        assertTrue(g.window(0.12, 5.0, handModelOnGpu = true)!!.contains("moves to the CPU"))
        // and a return is not reported through it
        assertNull(g.window(0.10, 4.0, handModelOnGpu = false))
        assertNull(g.window(0.10, 4.0, handModelOnGpu = false))
    }

    @Test fun theWaitIsTheDrawLessTheGpuTime() {
        // His line: draw p90 7.9 ms, the passes' own GPU time p50 1.08 ms.
        assertEquals(6.82, SpaceGpuGuard.waitP90Ms(7.9, 1.08), 1e-9)
        assertEquals(0.0, SpaceGpuGuard.waitP90Ms(1.0, 2.0), 1e-9)
    }

    @Test fun aWrongMoveDoesNotLengthenTheNextHold() {
        val r = HandGpuReturn(firstHoldMs = 20_000L, maxHoldMs = 320_000L, handUpMs = 200L)
        r.movedOff(0)
        r.movedOffWrongly()
        r.movedOff(100_000)
        // the next hold is still the first one: back 20 s after this move with a hand up
        assertFalse(r.shouldReturn(119_000, true, true))
        assertTrue(r.shouldReturn(120_500, true, true))
        assertTrue(r.line().contains("next hold 20 s"))
    }

    /** 4 December 2026: Mike's 3.3 % misses while scrolling Chrome moved a hand in use to the CPU, 280 ms behind. */
    @Test fun aHandInUseStaysOnTheGpuForSmallMisses() {
        val g = SpaceGpuGuard()
        g.check(0.012, 2.0, handModelOnGpu = false, openWindows = 2)
        repeat(4) { assertNull(g.check(0.033, 2.1, handModelOnGpu = true, openWindows = 2, handInUse = true)) }
        val moved = (1..2).mapNotNull { g.check(0.12, 2.1, handModelOnGpu = true, openWindows = 2, handInUse = true) }
        assertEquals(SpaceGpuGuard.Act.MOVE, moved.single().act)
        val idle = SpaceGpuGuard()
        idle.check(0.012, 2.0, handModelOnGpu = false, openWindows = 2)
        val idleMoved = (1..2).mapNotNull { idle.check(0.033, 2.1, handModelOnGpu = true, openWindows = 2) }
        assertEquals(SpaceGpuGuard.Act.MOVE, idleMoved.single().act)
    }
}
