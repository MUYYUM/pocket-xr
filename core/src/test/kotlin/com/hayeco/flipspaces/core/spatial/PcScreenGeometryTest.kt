package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PC screens (a tester's S23 Ultra with a Mac, 7 Dec 2026: the PC's cursor reached only part of the desktop, then the
 * pointer went out of the window): the pointer is mapped on the panel's display with the fit the Space draws with.
 */
class PcScreenGeometryTest {
    @Test
    fun theWholeDisplayReachesTheWholeDesktop() {
        // A 1920 x 1080 panel showing a 1920 x 1080 stream: corner to corner.
        assertEquals(PcScreenGeometry.PicturePoint(0, 0, 1920, 1080), PcScreenGeometry.onPicture(0f, 0f, 1920, 1080, 1920, 1080))
        assertEquals(PcScreenGeometry.PicturePoint(1919, 1079, 1920, 1080), PcScreenGeometry.onPicture(1919f, 1079f, 1920, 1080, 1920, 1080))
        // The middle of the panel is the middle of the desktop, not its right edge.
        val mid = PcScreenGeometry.onPicture(960f, 540f, 1920, 1080, 1920, 1080)!!
        assertEquals(0.5f, mid.x.toFloat() / mid.width, 0.001f)
        assertEquals(0.5f, mid.y.toFloat() / mid.height, 0.001f)
    }

    @Test
    fun aHalfWidthWindowNoLongerHalvesTheReach() {
        // The old mapping: over a window of 960 x 1080 (its surface 960 x 540, 16:9) the panel's middle (x 960) was
        // already past the surface's right edge, so the PC's cursor sat at the desktop's edge half way across the panel.
        val oldW = 960
        val oldX = 960.coerceIn(0, oldW - 1)
        assertEquals(oldW - 1, oldX)
        // Now the display's own fit: the panel's middle is the desktop's middle.
        val p = PcScreenGeometry.onPicture(960f, 540f, 1920, 1080, 1920, 1080)!!
        assertEquals(960, p.x)
        assertEquals(1920, p.width)
    }

    @Test
    fun barsMapToTheNearestEdgeAndTheFitMatchesTheSpacesDrawing() {
        // A 1976 x 1080 panel with a 1920 x 1080 stream: 28 px bars left and right, as the Space draws it ([PcScreenGeometry.uv]).
        val uv = PcScreenGeometry.uv(1976, 1080, 1920, 1080)
        val left = uv[0] * 1976
        assertEquals(28f, left, 0.5f)
        assertEquals(0, PcScreenGeometry.onPicture(10f, 500f, 1976, 1080, 1920, 1080)!!.x)
        assertEquals(0, PcScreenGeometry.onPicture(28f, 500f, 1976, 1080, 1920, 1080)!!.x)
        assertEquals(1919, PcScreenGeometry.onPicture(1970f, 500f, 1976, 1080, 1920, 1080)!!.x)
        // A point on the drawn picture lands at the same share of the desktop as it is of the drawn picture.
        val x = left + 0.25f * (uv[2] - uv[0]) * 1976
        val p = PcScreenGeometry.onPicture(x, 540f, 1976, 1080, 1920, 1080)!!
        assertEquals(0.25f, p.x.toFloat() / p.width, 0.002f)
    }

    @Test
    fun aTallPanelHasBarsAboveAndBelow() {
        val p = PcScreenGeometry.onPicture(540f, 1260f, 1080, 2520, 1920, 1080)!!
        assertEquals(1080, p.width)
        assertEquals(607, p.height)
        assertEquals(540, p.x)
        assertEquals(303, p.y)
    }

    @Test
    fun unknownSizesGiveNothing() {
        assertNull(PcScreenGeometry.onPicture(1f, 1f, 0, 1080, 1920, 1080))
        assertNull(PcScreenGeometry.onPicture(1f, 1f, 1920, 1080, 0, 0))
    }
}
