package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.20: the smoothing step is now the time a new depth map fades in, and the default drains the phone less. */
class Depth3d1620Test {
    @Test
    fun fadeGrowsWithTheSmoothingStepAndOffIsZero() {
        assertEquals(0L, Depth3d.fadeMs(0))
        var last = 0L
        for (level in Depth3d.smoothingLevels()) {
            val fade = Depth3d.fadeMs(level)
            assertTrue("fade at $level", fade >= last)
            last = fade
        }
        assertTrue(last > 0L)
    }

    /** 1.6.38: the default rate is 30 Hz (what the GPU depth path sustains), not the 6 Hz the CPU one held. */
    @Test
    fun theDefaultsAreThirtyHertzAndA180msFade() {
        assertEquals(30, Depth3d.rateHz(Depth3d.DEFAULT_RATE))
        assertEquals(180L, Depth3d.fadeMs(Depth3d.DEFAULT_SMOOTHING))
    }

    @Test
    fun theSmoothingTextReadsInMilliseconds() {
        assertEquals("Off", Depth3d.smoothingText(0))
        assertEquals("180 ms", Depth3d.smoothingText(Depth3d.DEFAULT_SMOOTHING))
    }
}
