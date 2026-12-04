package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 1.6.41 (Crr66, VITURE Luma XR, 1.6.38: "When I turn around ... the horizon of the image tilts up to about 45 degree ...
 * when I look behind me (180 degree turn), I have to look up to see it again"). Their log: "recentre 1: forward is now
 * yaw -73.0 deg, pitch -31.6 deg (recenter follows head tilt)". The wallpaper was drawn with the head pose against that
 * tilted straight ahead, so the whole sky was tipped 31.6 degrees with it. It is now drawn with [HeadFusion.recentreTilt]
 * taken back off: against the level room, the recentre's heading kept.
 */
class WallpaperLevel0141Test {
    /** A head turned on the gyro at 1 kHz from level, with gravity to match: [q] is the truth. */
    private class GyroHead(val f: HeadFusion) {
        var q = Quat.IDENTITY
        private var t = 0L

        fun run(seconds: Float, omega: Vec3) {
            repeat((seconds * 1000).toInt()) {
                q = (q * Quat.fromGyro(omega, 0.001f)).normalized()
                f.update(omega, q.conjugate().rotate(Vec3.UP) * 9.81f, t)
                t += 1_000_000L
            }
        }

        /** Turns about the room's vertical by [deg] (right positive) over a second. */
        fun turn(deg: Float) = run(1f, q.conjugate().rotate(Vec3.UP) * (-deg * DEG))
    }

    /** Where a point on the wallpaper's horizon at room heading [yawDeg] shows in a view drawn with [head]. */
    private fun horizonInView(head: Quat, yawDeg: Float): Angles = Angles.of(head.conjugate().rotate(Vec3.direction(yawDeg, 0f)))

    private fun wallpaperHead(f: HeadFusion): Quat = (f.recentreTilt * f.pose().orientation).normalized()

    @Test
    fun theWallpapersHorizonStaysLevelAfterARecentreLookingDown() {
        val head = GyroHead(HeadFusion(FusionSettings()))
        head.run(0.5f, Vec3.ZERO)
        // Crr66's head 31.6 degrees down, recentred there.
        head.run(1f, Vec3(-31.6f * DEG, 0f, 0f))
        head.run(0.5f, Vec3.ZERO)
        val line = head.f.recentre()
        assertEquals(line, -31.6f, head.f.recentrePitchDeg, 1f)
        // Looking down the 31.6 degrees, the horizon ahead is 31.6 above the middle of the view.
        assertEquals(31.6f, horizonInView(wallpaperHead(head.f), 0f).pitchDeg, 1f)
        // As 1.6.38 drew it: the horizon in the middle of the view, the sky tipped with the recentre.
        assertEquals(0f, horizonInView(head.f.pose().orientation, 0f).pitchDeg, 1f)

        // Back to level and turned half round, as in their video.
        head.run(1f, Vec3(31.6f * DEG, 0f, 0f))
        head.run(0.3f, Vec3.ZERO)
        head.turn(180f)
        head.run(0.3f, Vec3.ZERO)
        val behind = horizonInView(wallpaperHead(head.f), 180f)
        assertEquals(0f, behind.pitchDeg, 1.5f)
        assertEquals(0f, behind.yawDeg, 2f)
        // 1.6.38's sky: the horizon behind them 31.6 degrees up ("I have to look up to see it again").
        assertEquals(31.6f, horizonInView(head.f.pose().orientation, 180f).pitchDeg, 2f)

        // A quarter turn: the horizon no longer leans ("tilts up to about 45 degree").
        head.turn(-90f)
        head.run(0.3f, Vec3.ZERO)
        val side = wallpaperHead(head.f)
        val left = horizonInView(side, 80f)
        val right = horizonInView(side, 100f)
        assertEquals(left.pitchDeg, right.pitchDeg, 0.5f)
    }

    @Test
    fun aLevelRecentreLeavesTheWallpaperAsBefore() {
        val head = GyroHead(HeadFusion(FusionSettings()))
        head.run(0.5f, Vec3.ZERO)
        head.f.recentre()
        assertEquals(0f, head.f.recentrePitchDeg, 0.01f)
        assertEquals(1f, kotlin.math.abs(head.f.recentreTilt.w), 1e-6f)
        head.turn(120f)
        val q = head.f.pose().orientation
        val w = wallpaperHead(head.f)
        assertEquals(0f, (q.rotate(Vec3.FORWARD) - w.rotate(Vec3.FORWARD)).length, 1e-4f)
    }

    @Test
    fun aRecentreLyingBackPastStraightUpIsLevelledToo() {
        // 1.6.32's half turn (head tipped back past straight up) is part of the tilt taken off.
        val head = GyroHead(HeadFusion(FusionSettings()))
        head.run(0.5f, Vec3.ZERO)
        head.run(1f, Vec3(130f * DEG, 0f, 0f))
        head.run(0.5f, Vec3.ZERO)
        head.f.recentre()
        assertEquals(true, head.f.recentreFlipped)
        // Head tipped 130 degrees back, past straight up (1.6.32 flips past 110).
        val w = wallpaperHead(head.f)
        val up = w.rotate(Vec3.UP)
        // The head's crown points down behind it in the room: the wallpaper sees the truth, not the recentred frame.
        assertEquals(head.q.rotate(Vec3.UP).y, up.y, 0.05f)
        assertEquals(head.q.rotate(Vec3.FORWARD).y, w.rotate(Vec3.FORWARD).y, 0.05f)
    }
}
