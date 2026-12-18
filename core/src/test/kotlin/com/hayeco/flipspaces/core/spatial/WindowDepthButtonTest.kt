package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.pointer.TrackpadMenu
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unreleased (discussion 303, VITURE Pro): a 3D button in each app window's top row while the Space is in 3D,
 * and half or full side by side for the window's app.
 */
class WindowDepthButtonTest {
    private val whole = floatArrayOf(0f, 0f, 1f, 1f)
    private val app = SpacePanel(1, "YouTube", "com.google.android.youtube", "Main", yawDeg = 0f, pitchDeg = 0f)
    private val own = SpacePanel(2, "Settings", "", "", yawDeg = 30f, pitchDeg = 0f)

    @After
    fun clear() {
        WindowControls.depthShown = false
    }

    @Test
    fun halfIsAsBefore() {
        assertArrayEquals(SideBySide.eyeUv(whole, 0, 2), SideBySide.eyeUv(whole, 0, 2, SbsFormat.HALF), 1e-6f)
        assertArrayEquals(floatArrayOf(0.5f, 0f, 1f, 1f), SideBySide.eyeUv(whole, 1, 2, SbsFormat.HALF), 1e-6f)
    }

    @Test
    fun fullKeepsEachHalfsShapeByLeavingOutTheBarsOverAndUnder() {
        assertArrayEquals(floatArrayOf(0f, 0.25f, 0.5f, 0.75f), SideBySide.eyeUv(whole, 0, 2, SbsFormat.FULL), 1e-6f)
        assertArrayEquals(floatArrayOf(0.5f, 0.25f, 1f, 0.75f), SideBySide.eyeUv(whole, 1, 2, SbsFormat.FULL), 1e-6f)
        // A 16:9 window: the sampled part is 8 by 4.5 of 16 by 9, a 16:9 shape again, so nothing is stretched.
        val uv = SideBySide.eyeUv(whole, 0, 2, SbsFormat.FULL)
        val shape = (uv[2] - uv[0]) * 16f / ((uv[3] - uv[1]) * 9f)
        assertEquals(16f / 9f, shape, 1e-5f)
    }

    @Test
    fun fullWithinACropAndWithOneEyePass() {
        val crop = floatArrayOf(0.1f, 0.2f, 0.9f, 0.6f)
        assertArrayEquals(floatArrayOf(0.1f, 0.3f, 0.5f, 0.5f), SideBySide.eyeUv(crop, 0, 2, SbsFormat.FULL), 1e-6f)
        assertArrayEquals(floatArrayOf(0.5f, 0.3f, 0.9f, 0.5f), SideBySide.eyeUv(crop, 1, 2, SbsFormat.FULL), 1e-6f)
        // The glasses in 2D: the left half alone, its shape kept too.
        assertArrayEquals(floatArrayOf(0.1f, 0.3f, 0.5f, 0.5f), SideBySide.eyeUv(crop, 0, 1, SbsFormat.FULL), 1e-6f)
    }

    @Test
    fun theStoreKeepsEachAppsFormatAndReads123Text() {
        val old = SideBySideStore("org.videolan.vlc\ncom.google.android.youtube\n")
        assertEquals(SbsFormat.HALF, old.format("org.videolan.vlc"))
        assertEquals(SbsFormat.HALF, old.format("com.google.android.youtube"))
        old.setFormat("com.google.android.youtube", SbsFormat.FULL)
        val back = SideBySideStore(old.encode())
        assertEquals(SbsFormat.HALF, back.format("org.videolan.vlc"))
        assertEquals(SbsFormat.FULL, back.format("com.google.android.youtube"))
        assertTrue(back.isOn("com.google.android.youtube"))
        // On again keeps the format; off forgets the app.
        back.set("com.google.android.youtube", true)
        assertEquals(SbsFormat.FULL, back.format("com.google.android.youtube"))
        back.set("com.google.android.youtube", false)
        assertNull(back.format("com.google.android.youtube"))
        assertFalse(SideBySideStore(back.encode()).isOn("com.google.android.youtube"))
        // A half app's line is a plain package, as 1.2.3 wrote it.
        assertEquals("org.videolan.vlc\n", back.encode())
    }

    @Test
    fun theFormatSwitchGoesBothWays() {
        assertEquals(SbsFormat.FULL, SideBySide.other(SbsFormat.HALF))
        assertEquals(SbsFormat.HALF, SideBySide.other(SbsFormat.FULL))
    }

    @Test
    fun the3dButtonIsInAnAppWindowsTopRowOnlyIn3d() {
        assertFalse(WindowControls.layout(app, depth = false).places.any { it.control == WindowControls.Control.DEPTH })
        assertFalse(WindowControls.layout(own, depth = true).places.any { it.control == WindowControls.Control.DEPTH })
        val l = WindowControls.layout(app, depth = true)
        val back = l.of(WindowControls.Control.BACK)
        val depth = l.of(WindowControls.Control.DEPTH)
        val move = l.of(WindowControls.Control.MOVE)
        // One space right of Back, the same size and row, clear of the Move pill.
        assertEquals(back.v0, depth.v0, 1e-6f)
        assertEquals(back.v1, depth.v1, 1e-6f)
        assertEquals(back.u1 - back.u0, depth.u1 - depth.u0, 1e-6f)
        assertTrue(depth.u0 > back.u1)
        assertTrue(depth.u1 < move.u0)
        // Nothing else moves for it.
        val without = WindowControls.layout(app, depth = false)
        for (p in without.places) assertEquals(p, l.of(p.control))
    }

    @Test
    fun the3dButtonSharesBacksCapsuleAndIsHitWhereItIsDrawn() {
        val l = WindowControls.layout(app, depth = true)
        val caps = WindowControls.capsules(app, l)
        assertEquals(listOf(WindowControls.Control.BACK, WindowControls.Control.DEPTH), caps.first().controls)
        val depth = l.of(WindowControls.Control.DEPTH)
        WindowControls.depthShown = true
        assertEquals(WindowControls.Control.DEPTH, WindowControls.at(app, depth.xCentre, depth.yCentre))
        WindowControls.depthShown = false
        assertTrue(WindowControls.at(app, depth.xCentre, depth.yCentre) != WindowControls.Control.DEPTH)
    }

    @Test
    fun aPressOnThe3dButtonAsksForSideBySide() {
        val l = WindowControls.layout(app, depth = true)
        val depth = l.of(WindowControls.Control.DEPTH)
        WindowControls.depthShown = true
        val hit = PanelHitTester.hit(rayTo(app, depth), app)
        assertEquals(PanelZone.DEPTH, hit?.zone)
    }

    @Test
    fun theMenuOffersHalfOrFullOnlyWhileTheWindowIsSideBySide() {
        val s = TrackpadMenu.State(spaceActive = true, sideBySideShown = true)
        assertFalse(TrackpadMenu.Item.SIDE_BY_SIDE_FORMAT in TrackpadMenu.items(s))
        assertTrue(TrackpadMenu.Item.SIDE_BY_SIDE_FORMAT in TrackpadMenu.items(s.copy(sideBySideOn = true)))
        val section = TrackpadMenu.sections(s.copy(sideBySideOn = true)).first { TrackpadMenu.Item.SIDE_BY_SIDE in it.second }.second
        assertEquals(section.indexOf(TrackpadMenu.Item.SIDE_BY_SIDE) + 1, section.indexOf(TrackpadMenu.Item.SIDE_BY_SIDE_FORMAT))
    }

    /** A ray from the eyes to the centre of control [p] on flat [panel]. */
    private fun rayTo(panel: SpacePanel, p: WindowControls.Place): Ray {
        val point = panel.centre + panel.right * (p.xCentre * panel.widthM) + panel.up * (p.yCentre * panel.heightM)
        return Ray(Vec3.ZERO, point.normalized())
    }
}
