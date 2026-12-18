package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Aura's Spatial Anchor as a link opens: off for Pocket XR's head tracking, left on for the user's own 6DoF. */
class AnchorAutoOffTest {
    @Test
    fun offWithHeadTrackingOn() {
        assertTrue(SteadyMode.anchorAutoOff(anchor = 1, steadyChanging = false, managed = true, sixDofHold = false, headTracking = true))
    }

    @Test
    fun leftOnWithHeadTrackingOff() {
        // Mike, 13 December 2026: Head tracking and 3D off, Spatial Anchor on in the glasses' menu is 6DoF in the Space.
        assertFalse(SteadyMode.anchorAutoOff(anchor = 1, steadyChanging = false, managed = true, sixDofHold = false, headTracking = false))
    }

    @Test
    fun leftAloneOtherwise() {
        assertFalse(SteadyMode.anchorAutoOff(anchor = 0, steadyChanging = false, managed = true, sixDofHold = false, headTracking = true))
        assertFalse(SteadyMode.anchorAutoOff(anchor = null, steadyChanging = false, managed = true, sixDofHold = false, headTracking = true))
        assertFalse(SteadyMode.anchorAutoOff(anchor = 1, steadyChanging = true, managed = true, sixDofHold = false, headTracking = true))
        assertFalse(SteadyMode.anchorAutoOff(anchor = 1, steadyChanging = false, managed = false, sixDofHold = false, headTracking = true))
        assertFalse(SteadyMode.anchorAutoOff(anchor = 1, steadyChanging = false, managed = true, sixDofHold = true, headTracking = true))
    }
}
