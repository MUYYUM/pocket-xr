package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class GlassesGestureAndDriftTest {

    private fun yawQuat(deg: Double): Quat {
        val r = Math.toRadians(deg) * 0.5
        return Quat(cos(r).toFloat(), 0f, sin(r).toFloat(), 0f)
    }

    private fun yawDegOf(q: Quat): Double {
        val f = q.rotate(Vec3(0f, 0f, -1f))
        return Math.toDegrees(kotlin.math.atan2(f.x.toDouble(), -f.z.toDouble()))
    }

    @Test
    fun poseYawDriftCompensatorCancelsTenMinuteMemsDriftWithoutEatingIntentionalTurns() {
        val comp = PoseYawDriftCompensator()
        val driftDegPerSec = 0.025 // ~1.5 deg/min -> 18 deg in 12 min
        val dtNs = 16_666_667L // 60 Hz
        val totalSeconds = 12 * 60
        val steps = totalSeconds * 60

        var tNs = 1_000_000_000L
        var lastOut = Quat.IDENTITY
        for (i in 0 until steps) {
            val driftDeg = driftDegPerSec * (i / 60.0)
            // Intentional 45 deg head turn held briefly between t=30s..36s, then back to 0 deg
            val userDeg = if (i in (30 * 60)..(36 * 60)) 45.0 else 0.0
            val gyroY = when (i) {
                30 * 60 -> Math.toRadians(45.0 * 60.0).toFloat()
                36 * 60 + 1 -> -Math.toRadians(45.0 * 60.0).toFloat()
                else -> Math.toRadians(driftDegPerSec).toFloat()
            }
            val rawQ = yawQuat(userDeg + driftDeg)
            lastOut = comp.update(rawQ, Vec3(0f, gyroY, 0f), tNs)
            if (i == 32 * 60) {
                val turnedYaw = abs(yawDegOf(lastOut))
                assertTrue("Intentional 45 deg turn must stay intact, got $turnedYaw", abs(turnedYaw - 45.0) < 2.0)
            }
            tNs += dtNs
        }

        val residualYawDeg = abs(yawDegOf(lastOut))
        val uncompensatedYawDeg = driftDegPerSec * totalSeconds // 18 deg
        assertTrue(
            "Expected residual 12-min drift < 2.5 deg (vs uncompensated $uncompensatedYawDeg deg), got $residualYawDeg",
            residualYawDeg < 2.5,
        )
    }

    @Test
    fun glassesGestureDetectorRecognizesTapsSidesHeavyAndHeadShakeAt60Hz() {
        val det = GlassesGestureDetector()
        val dtNs = 16_666_667L // 60 Hz
        var tNs = 1_000_000_000L
        val gDown = Vec3(0f, 9.81f, 0f)

        fun feedStill(frames: Int): DetectedGesture? {
            var hit: DetectedGesture? = null
            repeat(frames) {
                det.feed(tNs, Vec3.ZERO, gDown)?.let { hit = it }
                tNs += dtNs
            }
            return hit
        }

        fun feedTap(gyro: Vec3): DetectedGesture? {
            var hit: DetectedGesture? = null
            det.feed(tNs, gyro, gDown)?.let { hit = it }; tNs += dtNs
            det.feed(tNs, gyro * 0.4f, gDown)?.let { hit = it }; tNs += dtNs
            return hit
        }

        assertNull(feedStill(30))

        // 1. Slow gentle viewing turn must NOT trigger tap or head shake
        repeat(40) {
            assertNull(det.feed(tNs, Vec3(0.05f, 0.25f, 0.02f), gDown))
            tNs += dtNs
        }
        assertNull(feedStill(30))

        // 2. Heavy single tap (vertical Z/Y impact without dominant side or neutral heavy impulse)
        assertNull(feedTap(Vec3(1.6f, 0.05f, 0.05f)))
        val heavy = feedStill(35)
        assertNotNull(heavy)
        assertEquals(GlassesGesture.TAP_HEAVY, heavy!!.gesture)

        // 3. Single light tap
        assertNull(feedTap(Vec3(0.65f, 0.0f, 0.0f)))
        val single = feedStill(35)
        assertNotNull(single)
        assertEquals(GlassesGesture.TAP_SINGLE, single!!.gesture)

        // 4. Double tap on LEFT temple (push left temple inward -> -Y gyro)
        assertNull(feedTap(Vec3(0f, -0.75f, 0f)))
        assertNull(feedStill(10)) // ~167 ms gap
        assertNull(feedTap(Vec3(0f, -0.75f, 0f)))
        val leftDouble = feedStill(35)
        assertNotNull(leftDouble)
        assertEquals(GlassesGesture.TAP_LEFT, leftDouble!!.gesture)

        // 5. Double tap on RIGHT temple (+Y gyro) and invertSidePolarity swaps to LEFT
        assertNull(feedTap(Vec3(0f, 0.75f, 0f)))
        assertNull(feedStill(10))
        assertNull(feedTap(Vec3(0f, 0.75f, 0f)))
        val rightDouble = feedStill(35)
        assertNotNull(rightDouble)
        assertEquals(GlassesGesture.TAP_RIGHT, rightDouble!!.gesture)

        det.invertSidePolarity = true
        assertNull(feedTap(Vec3(0f, 0.75f, 0f)))
        assertNull(feedStill(10))
        assertNull(feedTap(Vec3(0f, 0.75f, 0f)))
        val swappedLeft = feedStill(35)
        assertNotNull(swappedLeft)
        assertEquals(GlassesGesture.TAP_LEFT, swappedLeft!!.gesture)
        det.invertSidePolarity = false

        // 6. Triple tap -> TAP_TRIPLE
        assertNull(feedTap(Vec3(0.60f, 0f, 0f)))
        assertNull(feedStill(10))
        assertNull(feedTap(Vec3(0.60f, 0f, 0f)))
        assertNull(feedStill(10))
        assertNull(feedTap(Vec3(0.60f, 0f, 0f)))
        val triple = feedStill(35)
        assertNotNull(triple)
        assertEquals(GlassesGesture.TAP_TRIPLE, triple!!.gesture)

        // 7. Rapid horizontal head shake (L -> R -> L -> R oscillating ~2.4 rad/s for ~12 deg swings)
        var shakeHit: DetectedGesture? = null
        for (cycle in 0 until 4) {
            val sign = if (cycle % 2 == 0) 1f else -1f
            repeat(6) {
                det.feed(tNs, Vec3(0f, sign * 2.4f, 0f), gDown)?.let { shakeHit = it }
                tNs += dtNs
            }
        }
        assertNotNull("Expected rapid alternating yaw swings to emit HEAD_SHAKE", shakeHit)
        assertEquals(GlassesGesture.HEAD_SHAKE, shakeHit!!.gesture)
    }
}
