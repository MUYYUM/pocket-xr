package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.81 (a tester on a VITURE neckband, issue #273): opened from SpaceWalker the trackpad sits on the launcher's own
 * virtual display, and moving it to display 0 got Pocket XR stopped. A trackpad off the phone's screens stays put.
 */
class SpaceWalkerTrackpad1681Test {
    // The neckband: display 0 is its one screen (1920x945 landscape); SpaceWalker's window is virtual display 3.
    private val neckband = FoldPosture.read(listOf(PhoneScreen(0, 1920, 945, 240, on = true)))
    private val phoneIds = setOf(0)

    @Test
    fun aTrackpadInSpaceWalkersWindowStaysThere() {
        val h = FoldHandover()
        val s = h.spaceStarted(neckband, TrackpadPlace(3, inFront = true), 0, phoneIds)
        assertEquals(Handover.Keep("the Space started: the trackpad stays on display 3, a window of another app's (not one of the phone's screens)"), s)
        assertTrue(h.sessionActive)
    }

    @Test
    fun aTrackpadOnTheNeckbandsOwnScreenIsKeptAsBefore() {
        val h = FoldHandover()
        assertEquals(
            Handover.Relayout(false, "the Space started: the trackpad stays on display 0 with the main layout"),
            h.spaceStarted(neckband, TrackpadPlace(0, inFront = true), 0, phoneIds),
        )
    }

    @Test
    fun theFlipStillMovesTheTrackpadBetweenItsOwnScreens() {
        // Flip 7: main screen 0 and cover 1, both the phone's own. Folding moves the trackpad from 0 to the cover.
        val open = FoldPosture.read(listOf(PhoneScreen(0, 1080, 2520, 480, on = true), PhoneScreen(1, 948, 1048, 380, on = false)))
        val folded = FoldPosture.read(listOf(PhoneScreen(0, 1080, 2520, 480, on = false), PhoneScreen(1, 948, 1048, 380, on = true)))
        val h = FoldHandover(settleMs = 0)
        h.spaceStarted(open, TrackpadPlace(0, inFront = true), 0, setOf(0, 1))
        h.observe(folded, 10)
        assertEquals(
            Handover.Show(1, true, 0, "folded: the trackpad moves from display 0 to display 1"),
            h.step(TrackpadPlace(0, inFront = true), 20, setOf(0, 1)),
        )
    }

    @Test
    fun withoutTheListOfScreensItMovesAsBefore() {
        val h = FoldHandover()
        assertEquals(
            Handover.Show(0, false, 3, "the Space started: the trackpad moves from display 3 to display 0"),
            h.spaceStarted(neckband, TrackpadPlace(3, inFront = true), 0),
        )
    }
}
