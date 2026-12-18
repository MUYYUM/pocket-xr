package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * XREAL Eye test build (MrPopkorn's One, 1 December 2026): the camera-on set took the glasses off USB for 13 s, the
 * head moved meanwhile, and head tracking came back 54 degrees off gravity until it was restarted. A gap in the sensor
 * stream now re-arms the start gate, so roll and pitch come from gravity again.
 */
class HeadGapRearmTest {
    private val g = 9.81f
    private val stepNs = 1_000_000L

    /** [seconds] of a still head held at [q], from [startNs]; returns the next timestamp. */
    private fun still(f: HeadFusion, q: Quat, seconds: Float, startNs: Long): Long {
        var t = startNs
        repeat((seconds * 1000).toInt()) {
            f.update(Vec3.ZERO, q.conjugate().rotate(Vec3.UP) * g, t)
            t += stepNs
        }
        return t
    }

    private val tilted = (Quat.axisAngle(Vec3.FORWARD, Math.toRadians(50.0).toFloat()) * Quat.fromYawPitch(0f, -20f)).normalized()

    @Test
    fun aReconnectAfterTheHeadMovedLevelsFromGravityAgain() {
        val f = HeadFusion()
        var t = still(f, Quat.IDENTITY, 5f, 0L)
        assertTrue("the start gate passed before the gap", f.startAligned)
        // 13 s without samples (the glasses off USB), and the head tilted meanwhile.
        t += 13_000_000_000L
        t = still(f, tilted, 6f, t)
        val (_, pitch, roll) = f.pose().orientation.yawPitchRoll()
        val (_, wantPitch, wantRoll) = tilted.yawPitchRoll()
        assertEquals(wantPitch, pitch, 2f)
        assertEquals(wantRoll, roll, 2f)
        assertEquals(1, f.gapRearms)
        assertTrue(f.startGateLine(), f.startGateLine().contains("again after a 13.0 s gap"))
    }

    @Test
    fun theSensorClockGoingBackAlsoReArms() {
        val f = HeadFusion()
        val t = still(f, Quat.IDENTITY, 5f, 0L)
        still(f, tilted, 6f, t - 4_000_000_000L)
        val (_, pitch, roll) = f.pose().orientation.yawPitchRoll()
        val (_, wantPitch, wantRoll) = tilted.yawPitchRoll()
        assertEquals(wantPitch, pitch, 2f)
        assertEquals(wantRoll, roll, 2f)
        assertEquals(1, f.gapRearms)
    }

    @Test
    fun aLateReadDoesNotReArm() {
        val f = HeadFusion()
        var t = still(f, Quat.IDENTITY, 5f, 0L)
        t += 300_000_000L // 0.3 s: skipped as before, but no re-arm
        still(f, Quat.IDENTITY, 1f, t)
        assertEquals(0, f.gapRearms)
        assertTrue(f.startAligned)
    }

    @Test
    fun aGapBeforeTheGatePassedChangesNothing() {
        val f = HeadFusion()
        var t = still(f, Quat.IDENTITY, 0.05f, 0L)
        t += 2_000_000_000L
        still(f, Quat.IDENTITY, 0.05f, t)
        assertEquals(0, f.gapRearms)
    }
}
