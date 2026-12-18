package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** 1.6.64: taps and the head shake read together ([GlassesGestures]), as the head reader runs them, at the bridge's 505 Hz. */
class GlassesGesturesTest {
    private val hz = 505.0

    /** What [GlassesGestures.feed] returned, as (time, 2 or 3), over [seconds]. */
    private fun gestures(seconds: Double, sensitivity: Int = 150, gyroAt: (Double) -> Vec3, accelAt: (Double) -> Vec3): List<Pair<Double, Int>> {
        val g = GlassesGestures().also { it.sensitivity = sensitivity }
        val out = ArrayList<Pair<Double, Int>>()
        var i = 0
        while (i < seconds * hz) {
            val t = i / hz
            val n = g.feed(t, gyroAt(t), accelAt(t))
            if (n != 0) out += t to n
            i++
        }
        return out
    }

    /** Taps ringing [g] g along z, 25 times a second, dying away over 50 ms, at each of [at]; gravity along y. */
    private fun taps(g: Double, vararg at: Double): (Double) -> Vec3 = { t ->
        var z = 0.0
        for (s in at) if (t >= s) z += g * exp(-(t - s) / 0.05) * cos(2 * PI * 25.0 * (t - s))
        Vec3(0f, 9.81f, (z * 9.81).toFloat())
    }

    @Test fun aDoubleTapSoonAfterLookingRoundCounts() {
        // Looking aside at 140 deg/s for 0.3 s, then two taps 0.6 and 0.9 s later. The old order (the shake's busy
        // reset the taps, which then warmed up for 0.5 s) lost both: Crr66's first try after looking round.
        val look: (Double) -> Vec3 = { t -> Vec3(0f, if (t in 1.0..1.3) 2.45f else 0f, 0f) }
        val accel = taps(1.5, 1.9, 2.2)
        assertEquals(listOf(2), gestures(4.0, gyroAt = look, accelAt = accel).map { it.second })

        val oldTaps = GlassesTaps().also { it.sensitivity = 150 }
        val oldShake = GlassesShake().also { it.sensitivity = 150 }
        val old = ArrayList<Int>()
        var i = 0
        while (i < 4.0 * hz) {
            val t = i / hz
            oldShake.feed(t, look(t), accel(t))
            if (oldShake.busy(t)) oldTaps.reset() else oldTaps.feed(t, look(t), accel(t)).let { if (it != 0) old += it }
            i++
        }
        assertEquals(emptyList<Int>(), old)
    }

    @Test fun aShakesOwnJoltsAreNotTaps() {
        // Bridge test 6 still holds: a short hard shake with a sharp jolt as it starts, at each turn and as it stops
        // recenters once, from the shake, and its jolts make no taps.
        val shake: (Double) -> Vec3 = { t -> Vec3(0f, if (t in 1.0..1.375) (4.0 * sin(2 * PI * 4.0 * (t - 1.0))).toFloat() else 0f, 0f) }
        val out = gestures(5.0, gyroAt = shake, accelAt = taps(1.0, 1.0, 1.125, 1.25, 1.375))
        assertEquals(1, out.size)
        assertEquals(2, out[0].second)
        assertEquals(1.3, out[0].first, 0.1)
    }

    @Test fun aQuickDoubleTapAndAShortShakeBothWorkFirstTime() {
        // Crr66's two misses in one go: a quick double tap (150 ms apart), then 3 s later a short hard shake.
        val shake: (Double) -> Vec3 = { t -> Vec3(0f, if (t in 4.0..4.375) (4.0 * sin(2 * PI * 4.0 * (t - 4.0))).toFloat() else 0f, 0f) }
        val out = gestures(6.0, gyroAt = shake, accelAt = taps(1.5, 1.0, 1.15))
        assertEquals(listOf(2, 2), out.map { it.second })
        assertEquals(true, out[0].first < 2.0 && out[1].first in 4.0..4.5)
    }

    @Test fun walkingAndLookingRoundDoNothing() {
        // Walking: the head bobs 0.3 g twice a second and sways 30 deg/s, while looking left and right every 2 s at up
        // to 120 deg/s, for 20 s, at 150 % and at 300 %.
        val gyro: (Double) -> Vec3 = { t -> Vec3(0.2f * sin(2 * PI * 2.0 * t).toFloat(), (0.5 * sin(2 * PI * t) + 1.6 * sin(PI * t)).toFloat(), 0f) }
        val accel: (Double) -> Vec3 = { t -> Vec3(0f, (9.81 * (1.0 + 0.3 * sin(2 * PI * 2.0 * t))).toFloat(), (0.1 * 9.81 * sin(2 * PI * t)).toFloat()) }
        assertEquals(emptyList<Pair<Double, Int>>(), gestures(20.0, gyroAt = gyro, accelAt = accel))
        assertEquals(emptyList<Pair<Double, Int>>(), gestures(20.0, sensitivity = 300, gyroAt = gyro, accelAt = accel))
    }
}
