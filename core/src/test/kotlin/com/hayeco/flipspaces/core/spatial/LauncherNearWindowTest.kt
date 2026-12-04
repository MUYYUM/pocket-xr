package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.53 (Mike, 1 Dec 2026): with the launcher open, "the cursor dot hovers way in front" of the item under it, and a
 * floating window close to him "appears in front of the app launcher items". A window nearer than the launcher pulled the
 * dot in front of itself, and its 15 % ghost still sat in front of the icons in 3D.
 */
class LauncherNearWindowTest {
    private val launcherM = SpaceLauncher.DISTANCE_M
    private val near = SpacePanel(1, "Clock", "c", "a", 0f, 0f, distanceM = 0.45f, widthDeg = 40f, heightDeg = 25f)

    @Test
    fun overTheOpenLauncherTheDotStaysOnTheLauncherWithACloseWindowInTheWay() {
        for ((yaw, pitch) in listOf(0f to 0f, 6f to -4f, -10f to 3f)) {
            val ray = Ray(Vec3.ZERO, Vec3.direction(yaw, pitch))
            assertTrue("the close window is on the line of sight", PanelHitTester.hit(ray, near) != null)
            val p = CursorDepth.point(ray, hoverM = null, claimM = launcherM, openM = launcherM, panels = listOf(near), defaultM = ReticleAnim.DEFAULT_DISTANCE_M)
            assertEquals("on the launcher, just in front", launcherM - CursorDepth.IN_FRONT_M, p.length, 0.002f)
        }
    }

    @Test
    fun withNothingOpenTheDotIsStillKeptInFrontOfACloseWindow() {
        val ray = Ray(Vec3.ZERO, Vec3.direction(0f, 0f))
        val p = CursorDepth.point(ray, null, null, null, listOf(near), ReticleAnim.DEFAULT_DISTANCE_M)
        assertTrue("dot ${p.length} m before the window at ${near.distanceM} m", p.length < near.distanceM)
    }

    @Test
    fun aWindowNearerThanTheLauncherFadesOutWhileItIsOpen() {
        assertEquals(1f, XrLauncher.windowAlphaUnder(0f, 0.45f, launcherM), 1e-6f)
        assertEquals(0f, XrLauncher.windowAlphaUnder(1f, 0.45f, launcherM), 1e-6f)
        assertEquals(0.5f, XrLauncher.windowAlphaUnder(0.5f, 0.45f, launcherM), 1e-6f)
    }

    @Test
    fun aWindowBehindTheLauncherStillGhosts() {
        assertEquals(XrLauncher.GHOST_ALPHA, XrLauncher.windowAlphaUnder(1f, 1.4f, launcherM), 1e-6f)
        assertEquals(XrLauncher.GHOST_ALPHA, XrLauncher.windowAlphaUnder(1f, launcherM, launcherM), 1e-6f)
    }

    /** 1.6.53: MrPopkorn's S23 (1920 x 1080 on the 3D mode) and Mike's Flip 7 (1600 x 900) in DeX. */
    @Test
    fun aDexSizeOnTheSbsModeIsCleared() {
        assertTrue(StereoLayout.sizeOverrideHidesSbs(3840, 1080, 1920, 1080))
        assertTrue(StereoLayout.sizeOverrideHidesSbs(3840, 1080, 1600, 900))
        assertEquals(false, StereoLayout.sizeOverrideHidesSbs(3840, 1080, 3840, 1080))
        assertEquals(false, StereoLayout.sizeOverrideHidesSbs(1920, 1080, 1600, 900))
        assertEquals(false, StereoLayout.sizeOverrideHidesSbs(640, 480, 1600, 900))
    }
}
