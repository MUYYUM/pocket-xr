package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Unreleased (Crr66: YouTube's full player came back a split second after Back in a Fit video window). */
class FitVideoBackHintTest {
    @Test
    fun backInAFitVideoWindowHintsOnce() {
        assertTrue("first Back with Fit video on", VideoFit.backHint(fitVideo = true, hintedAlready = false))
        assertFalse("not again in the same window", VideoFit.backHint(fitVideo = true, hintedAlready = true))
    }

    @Test
    fun noHintWithoutFitVideo() {
        assertFalse(VideoFit.backHint(fitVideo = false, hintedAlready = false))
    }

    @Test
    fun fitVideoIsUnderTheTabletLine() {
        // The reason for the hint: Fit video's width is a phone's, under the 600 dp where apps take their tablet layout.
        assertTrue(VideoFit.VIDEO_SMALLEST_DP < 600f)
    }
}
