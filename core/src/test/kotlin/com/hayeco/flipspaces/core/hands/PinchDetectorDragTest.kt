package com.hayeco.flipspaces.core.hands

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 3 December 2026, Mike's pinch scrolls (handjitter5, 22:08 to 22:11): 11 of 14 drags ended "opening fast", the ratio rising
 * two frames to 0.39 to 0.68 as the swiping hand blurred. A drag now ends only above the release ratio or the hard release.
 */
class PinchDetectorDragTest {
    private fun pressed(): PinchDetector = PinchDetector.quest().also { d ->
        d.update(0.10f)
        assertTrue(d.pinched)
    }

    @Test
    fun aDragHoldsThroughABlurredRiseBelowTheReleaseRatio() {
        val d = pressed()
        d.dragging = true
        for (r in listOf(0.20f, 0.30f, 0.39f, 0.43f, 0.45f, 0.30f, 0.25f)) assertTrue("ratio $r", d.update(r))
    }

    @Test
    fun theSameRiseReleasesAPinchThatIsNotDragging() {
        val d = pressed()
        var held = true
        for (r in listOf(0.20f, 0.30f, 0.39f, 0.43f, 0.45f)) held = held && d.update(r)
        assertFalse(held)
    }

    @Test
    fun aDragStillEndsWhenTheFingersOpen() {
        val d = pressed()
        d.dragging = true
        d.update(0.30f)
        d.update(0.50f)
        assertFalse(d.update(0.52f))
        assertFalse(d.dragging)
    }

    @Test
    fun aDragEndsOnTheHardRelease() {
        val d = pressed()
        d.dragging = true
        d.update(0.65f)
        assertFalse(d.update(0.66f))
    }
}
