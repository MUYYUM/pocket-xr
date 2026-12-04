package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.6.61 (MrPopkorn, issue 12): new windows open at the size and distance set in the trackpad's Menu. */
class NewWindowSizeTest {
    @Test fun aNewWindowTakesTheChosenSizeAndDistance() {
        val (_, p) = SpaceLayout().addAt("Chrome", "com.android.chrome", "", 0f, 0f, sizePercent = 150, distanceM = 2.5f)!!
        assertEquals(60f, p.widthDeg, 1e-4f)
        assertEquals(33.75f, p.heightDeg, 1e-4f)
        assertEquals(2.5f, p.distanceM, 1e-4f)
    }

    @Test fun withoutAChoiceItIsAsBefore() {
        val (_, p) = SpaceLayout().add("Chrome", "com.android.chrome", "")!!
        assertEquals(PanelLimits.DEFAULT_WIDTH_DEG, p.widthDeg, 1e-4f)
        assertEquals(PanelLimits.DEFAULT_HEIGHT_DEG, p.heightDeg, 1e-4f)
        assertEquals(PanelLimits.DEFAULT_DISTANCE, p.distanceM, 1e-4f)
    }

    @Test fun theSecondWindowAlsoTakesItAndDoesNotOverlap() {
        val (l1, a) = SpaceLayout().addAt("A", "a", "", 0f, 0f, sizePercent = 200, distanceM = 3f)!!
        val (_, b) = l1.addAt("B", "b", "", 0f, 0f, sizePercent = 200, distanceM = 3f)!!
        assertEquals(80f, b.widthDeg, 1e-4f)
        assertEquals(3f, b.distanceM, 1e-4f)
        // stepped aside, not on top of the first
        org.junit.Assert.assertTrue(kotlin.math.abs(b.yawDeg - a.yawDeg) >= 80f || kotlin.math.abs(b.pitchDeg - a.pitchDeg) >= 45f)
    }

    @Test fun outOfRangeValuesAreKeptInRange() {
        val (_, p) = SpaceLayout().addAt("A", "a", "", 0f, 0f, sizePercent = 900, distanceM = 99f)!!
        assertEquals(80f, p.widthDeg, 1e-4f)
        assertEquals(NewWindowSize.MAX_DISTANCE_M, p.distanceM, 1e-4f)
        assertEquals(NewWindowSize.DEFAULT_DISTANCE_M, NewWindowSize.distance(Float.NaN), 1e-4f)
    }

    @Test fun theSlidersGoBothWays() {
        assertEquals(0, NewWindowSize.sizeSlider(50))
        assertEquals(100, NewWindowSize.sizeSlider(200))
        assertEquals(100, NewWindowSize.sizeFromSlider(NewWindowSize.sizeSlider(100)))
        assertEquals(150, NewWindowSize.sizeFromSlider(NewWindowSize.sizeSlider(150)))
        assertEquals(1.4f, NewWindowSize.distanceFromSlider(NewWindowSize.distanceSlider(1.4f)), 1e-4f)
        assertEquals(0.5f, NewWindowSize.distanceFromSlider(0), 1e-4f)
        assertEquals(5f, NewWindowSize.distanceFromSlider(100), 1e-4f)
        assertEquals("2.5", NewWindowSize.distanceText(2.5f))
    }
}
