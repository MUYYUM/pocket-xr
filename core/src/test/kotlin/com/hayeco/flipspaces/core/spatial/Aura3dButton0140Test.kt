package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.40 (Mike, 28 Nov 2026, XREAL Aura on the Flip 7: "I cannot enable 3D mode in Pocket XR nor my glasses"). Times are
 * from his log, in ms since 22:46:00.
 */
class Aura3dButton0140Test {
    private val twoD = listOf(Triple(1920, 1080, 120f))
    private val threeD = listOf(Triple(3840, 1080, 60f))

    @Test
    fun theLaunchersButtonTurns3dOnWhenTheGlassesShow2dThoughTheViewWants3d() {
        // 22:46:53: the view wanted 3D, the glasses were in 2D, and the press turned the view to 2D.
        val shown = ViewModeChoice.plan(GlassesView.SBS_3D, twoD)
        assertFalse(shown.eyesApart)
        assertEquals(GlassesView.SBS_3D, ViewModeChoice.afterPress(shown, GlassesView.SBS_3D))
        // In 3D the press still turns it off, as before.
        assertEquals(GlassesView.FLAT_2D, ViewModeChoice.afterPress(ViewModeChoice.plan(GlassesView.SBS_3D, threeD), GlassesView.SBS_3D))
        // The glasses in 3D with the view at 2D (the same picture in both halves): the press goes to 2D, the shown 3D off.
        val bothHalves = ViewModeChoice.plan(GlassesView.FLAT_2D, threeD)
        assertFalse(bothHalves.eyesApart)
        assertEquals(GlassesView.SBS_3D, ViewModeChoice.afterPress(bothHalves, GlassesView.FLAT_2D))
        // No plan yet: the view decides, as before.
        assertEquals(GlassesView.FLAT_2D, ViewModeChoice.afterPress(null, GlassesView.SBS_3D))
    }

    @Test
    fun theGlassesOwn3dSwitchIsFollowedNotUndone() {
        // 22:47:09.8 display 212 went, 22:47:11.98 display 213 came at 3840x1080 with the view at 2D. The Space was last up
        // at 22:47:09.7, the glasses stayed on USB (last unplug 22:46:29.1), Pocket XR's last 10274 was at 22:46:21.0.
        val own = GlassesOwnSwitch.likely(nowMs = 71_980, spaceSeenMs = 69_700, usbUnpluggedMs = 29_100, stereoSentMs = 21_000, busy = false)
        assertTrue(own)
        assertEquals(GlassesView.SBS_3D, ViewModeChoice.followOwnSwitch(GlassesView.FLAT_2D, threeD, own))
        // Already 3D, or a 2D display: nothing to follow.
        assertNull(ViewModeChoice.followOwnSwitch(GlassesView.SBS_3D, threeD, own))
        assertNull(ViewModeChoice.followOwnSwitch(GlassesView.FLAT_2D, twoD, own))
    }

    @Test
    fun pocketXrsOwnAsksAndNewPlugInsAreNotTheGlassesSwitch() {
        // Pocket XR sent 10274 5 s ago: its own re-plug.
        assertFalse(GlassesOwnSwitch.likely(nowMs = 71_980, spaceSeenMs = 69_700, usbUnpluggedMs = 29_100, stereoSentMs = 66_980, busy = false))
        // The glasses left USB since the Space was last up: a new plug-in, where the saved view decides.
        assertFalse(GlassesOwnSwitch.likely(nowMs = 71_980, spaceSeenMs = 69_700, usbUnpluggedMs = 70_000, stereoSentMs = 21_000, busy = false))
        // The Space was not up for over 10 s: a new plug-in too.
        assertFalse(GlassesOwnSwitch.likely(nowMs = 71_980, spaceSeenMs = 50_000, usbUnpluggedMs = 29_100, stereoSentMs = 21_000, busy = false))
        // Steady mode or a pending ask under way.
        assertFalse(GlassesOwnSwitch.likely(nowMs = 71_980, spaceSeenMs = 69_700, usbUnpluggedMs = 29_100, stereoSentMs = 21_000, busy = true))
        // The first display of the run.
        assertFalse(GlassesOwnSwitch.likely(nowMs = 71_980, spaceSeenMs = Long.MIN_VALUE / 2, usbUnpluggedMs = Long.MIN_VALUE / 2, stereoSentMs = Long.MIN_VALUE / 2, busy = false))
    }

    @Test
    fun a3dAskForTheNewPlugInSurvivesItsReset() {
        // 22:46:38.903 3D asked for on the new plug-in; the Space was last up at 22:46:28.88; the reset came at 22:46:39.006.
        assertTrue(GlassesOwnSwitch.askForThisPlug(pending = true, askedMs = 38_903, spaceSeenMs = 28_880))
        // An ask left from before the Space was last up is stale and reset, as before.
        assertFalse(GlassesOwnSwitch.askForThisPlug(pending = true, askedMs = 21_000, spaceSeenMs = 28_880))
        assertFalse(GlassesOwnSwitch.askForThisPlug(pending = false, askedMs = 38_903, spaceSeenMs = 28_880))
    }
}
