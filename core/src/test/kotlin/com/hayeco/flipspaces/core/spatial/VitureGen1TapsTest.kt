package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 1.6.73 (a tester, VITURE Pro XR on a Galaxy S23 Ultra: tapping the glasses to recenter did nothing; the 3D button did
 * not switch the glasses): first generation VITURE glasses read directly send a head pose, never the accelerometer, so
 * a tap cannot be seen, while the head shake, read from the turn, still recenters.
 */
class VitureGen1TapsTest {
    private val hz = 60.0

    /** The reports a [VitureGen1Framer] makes from angles (roll, pitch, heading, degrees) at [hz] for [seconds]. */
    private fun gen1Reports(seconds: Double, anglesAt: (Double) -> Vec3): List<ImuReport> {
        val framer = VitureGen1Framer(nominalHz = hz.toFloat())
        val out = ArrayList<ImuReport>()
        var i = 0
        while (i < seconds * hz) {
            val t = i / hz
            val a = anglesAt(t)
            framer.append(VitureGen1Encoder.imu(a.x, a.y, a.z), VitureGen1Protocol.PACKET_BYTES, (t * 1e9).toLong(), out)
            i++
        }
        return out
    }

    @Test fun theAccelerometerMadeFromTheirPoseIsGravityAlone() {
        // A tap shakes the frame for a few ms; in the pose it can only show as a small, quick wobble. Whatever the
        // angles do, the accelerometer the framer makes has gravity's size, so there is no jolt to find.
        val wobble: (Double) -> Vec3 = { t ->
            val ring = if (t >= 1.0) (2.0 * exp(-(t - 1.0) / 0.05) * cos(2 * PI * 25.0 * (t - 1.0))) else 0.0
            Vec3(ring.toFloat(), (ring * 0.5).toFloat(), 0f)
        }
        val reports = gen1Reports(3.0, wobble)
        assertTrue(reports.size > 100)
        for (r in reports) {
            val g = sqrt((r.accel.x * r.accel.x + r.accel.y * r.accel.y + r.accel.z * r.accel.z).toDouble())
            assertEquals(AirImuProtocol.G.toDouble(), g, 1e-3)
        }
    }

    @Test fun doubleTapsInTheirPoseAreNeverTaps() {
        // Two taps 0.3 s apart, as a 2 degree ringing of roll and pitch each (far more than a tap moves the head), at
        // the top of the Tap sensitivity slider: still no taps.
        val taps: (Double) -> Vec3 = { t ->
            var ring = 0.0
            for (s in doubleArrayOf(1.0, 1.3)) if (t >= s) ring += 2.0 * exp(-(t - s) / 0.05) * cos(2 * PI * 25.0 * (t - s))
            Vec3(ring.toFloat(), ring.toFloat(), 0f)
        }
        val g = GlassesTaps().also { it.sensitivity = GlassesTaps.SENSITIVITY_MAX }
        val found = gen1Reports(3.0, taps).map { g.feed(it.timestampNs / 1e9, it.gyro, it.accel) }.filter { it != 0 }
        assertEquals(emptyList<Int>(), found)
    }

    @Test fun aHeadShakeStillRecentersWithTapsUnreadable() {
        // A quick shake: heading swinging 12 degrees each way, 3 times a second (up to about 226 deg/s), at 60 Hz.
        val shake: (Double) -> Vec3 = { t -> Vec3(0f, 0f, if (t in 1.0..2.0) (12.0 * sin(2 * PI * 3.0 * (t - 1.0))).toFloat() else 0f) }
        val g = GlassesGestures().also { it.tapsReadable = false }
        val found = gen1Reports(4.0, shake).map { g.feed(it.timestampNs / 1e9, it.gyro, it.accel) }.filter { it != 0 }
        assertEquals(listOf(2), found)
    }

    @Test fun tapsUnreadableReadsNoTapsEvenFromARealJolt() {
        // The switch itself: with tapsReadable false, a measured double tap is not read (nothing guessed from it).
        val hz = 505.0
        val accel: (Double) -> Vec3 = { t ->
            var z = 0.0
            for (s in doubleArrayOf(1.0, 1.3)) if (t >= s) z += 1.5 * exp(-(t - s) / 0.05) * cos(2 * PI * 25.0 * (t - s))
            Vec3(0f, 9.81f, (z * 9.81).toFloat())
        }
        fun run(readable: Boolean): List<Int> {
            val g = GlassesGestures().also { it.tapsReadable = readable }
            val out = ArrayList<Int>()
            var i = 0
            while (i < 3.0 * hz) {
                val t = i / hz
                g.feed(t, Vec3.ZERO, accel(t)).let { if (it != 0) out += it }
                i++
            }
            return out
        }
        assertEquals(listOf(2), run(true))
        assertEquals(emptyList<Int>(), run(false))
    }

    @Test fun theThreeDButtonOnVitureGlassesNamesTheBridge() {
        val viture = DepthPress.decide(GlassesView.FLAT_2D, sbsOffered = true, wide = WideKind.BY_VIEW, canSwitchGlasses = false, glassesMenuOnly = true, bridgeWouldSwitch = true)
        assertEquals(DepthPress.Result.AskGlasses(DepthPress.GLASSES_BUTTON_BRIDGE), viture)
        assertTrue(DepthPress.GLASSES_BUTTON_BRIDGE.contains("Glasses Bridge"))
        // Other glasses only their own button switches keep the plain words.
        val other = DepthPress.decide(GlassesView.FLAT_2D, sbsOffered = true, wide = WideKind.BY_VIEW, canSwitchGlasses = false, glassesMenuOnly = true)
        assertEquals(DepthPress.Result.AskGlasses(DepthPress.GLASSES_BUTTON), other)
        assertFalse(VitureGen1Protocol.isGen1(0x1211))
        assertTrue(VitureGen1Protocol.isGen1(0x101D))
    }
}
